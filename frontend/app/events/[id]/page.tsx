import { cache } from "react";
import Link from "next/link";
import { SectionCard } from "@/components/section-card";
import { PredictionCard } from "@/components/prediction-card";
import { LocalTime } from "@/components/local-time";
import { LiveFightsList } from "./live-fights-list";
import { CosmeticUsername } from "@/components/cosmetic-username";
import { apiFetch, ApiResponseError, CommunityVoteDto, EventDto, FightDto, FighterQuickDto, ForumThreadDto, MlPredictionDto, fetchFighterPhotos, getEventLeaderboard, getEventDisplayStatus, formatEventDate, normalizeFighterName } from "@/lib/api";
import { notFound } from "next/navigation";
import type { Metadata } from "next";

export const revalidate = 900;

const getCachedEvent = cache(async (id: string): Promise<EventDto> => {
  return apiFetch<EventDto>(`/api/v1/events/${id}`, { next: { revalidate: 900 } });
});

export async function generateMetadata({ params }: { params: Promise<{ id: string }> }): Promise<Metadata> {
  const { id } = await params;
  try {
    const event = await getCachedEvent(id);
    if (event) {
      return {
        title: `${event.name} Predictions & Odds | FightPicks`,
        description: `Get AI and community predictions, stats, and odds for ${event.name} taking place in ${event.location ?? "TBD"}.`,
        alternates: {
          canonical: `/events/${id}`,
        },
        openGraph: {
          title: `${event.name} Predictions | FightPicks`,
          description: `Get AI and community predictions, stats, and odds for ${event.name}.`,
          url: `https://fightpicks.net/events/${id}`,
        },
      };
    }
  } catch (err) {
    // Fallback if fetch fails
  }
  return {
    title: "Event Predictions | FightPicks",
  };
}

type EventPageProps = {
  params: Promise<{ id: string }>;
};

export default async function EventPage({ params }: EventPageProps) {
  const { id } = await params;

  // Fetch event — only call notFound() for genuine 404s.
  // For any other error (429, 500, network), show an error message instead
  // so events don't "disappear" when the backend is temporarily overloaded.
  let event: EventDto | null = null;
  let fetchError: string | null = null;

  try {
    event = await getCachedEvent(id);
  } catch (err) {
    if (err instanceof ApiResponseError && err.status === 404) {
      notFound();
    }
    fetchError = err instanceof Error ? err.message : "Failed to load event";
  }

  if (!event && !fetchError) {
    notFound();
  }

  if (fetchError || !event) {
    return (
      <div className="mx-auto max-w-7xl px-4 py-10 sm:px-6 lg:px-8">
        <SectionCard eyebrow="Error" title="Could not load event" description={fetchError ?? "The backend may be temporarily unavailable. Please refresh the page."}>
          <a
            href={`/events/${id}`}
            className="inline-block rounded-2xl bg-accent px-6 py-3 font-semibold text-white transition hover:bg-accent/80"
          >
            Retry
          </a>
        </SectionCard>
      </div>
    );
  }

  const [fights, threads, leaderboard, fullFighterMetaMap] = await Promise.all([
    apiFetch<FightDto[]>(`/api/v1/events/${id}/fights`, { next: { revalidate: 900 } }).catch(() => [] as FightDto[]),
    apiFetch<ForumThreadDto[]>(`/api/v1/forum/threads?eventId=${id}`, { next: { revalidate: 900 } }).catch(() => [] as ForumThreadDto[]),
    getEventLeaderboard(id, 900).catch(() => []),
    fetchFighterPhotos(21600).catch(() => ({} as Record<string, FighterQuickDto>)),
  ]);

  // Only serialize fighter metadata for the ~24 fighters on THIS card (avoids embedding ~1 MB JSON in every HTML response!)
  const fighterMetaMap: Record<string, FighterQuickDto> = {};
  for (const fight of fights) {
    for (const name of [fight.fighter1Name, fight.fighter2Name]) {
      if (!name) continue;
      const norm = normalizeFighterName(name);
      const match = fullFighterMetaMap[name] ?? fullFighterMetaMap[norm];
      if (match) {
        fighterMetaMap[name] = match;
        if (norm) fighterMetaMap[norm] = match;
      }
    }
  }

  const fightCards = await Promise.all(
    fights.map(async (fight) => {
      const [mlPrediction, communityVote] = await Promise.all([
        apiFetch<MlPredictionDto>(`/api/v1/ml/fight/${fight.id}`, { next: { revalidate: 900 } }).catch(() => null),
        apiFetch<CommunityVoteDto>(`/api/v1/community-votes/${fight.id}`, { next: { revalidate: 900 } }).catch(() => null),
      ]);
      return { fight, mlPrediction, communityVote };
    })
  );

  fightCards.sort((a, b) => {
    if (a.fight.isMainEvent && !b.fight.isMainEvent) return -1;
    if (!a.fight.isMainEvent && b.fight.isMainEvent) return 1;
    return (a.fight.fightOrder ?? 999) - (b.fight.fightOrder ?? 999);
  });

  let aiCorrect = 0;
  let completedFightsCount = 0;

  fightCards.forEach(({ fight, mlPrediction }) => {
    if (fight.status === "COMPLETED" && fight.resultWinner) {
      completedFightsCount++;
      if (mlPrediction && mlPrediction.predictedWinner === fight.resultWinner) {
        aiCorrect++;
      }
    }
  });

  let totalEventPredictions = 0;
  let correctEventPredictions = 0;
  leaderboard.forEach(row => {
    totalEventPredictions += (row.totalPredictions ?? 0);
    correctEventPredictions += (row.correctPredictions ?? 0);
  });

  const communityAccuracy = totalEventPredictions > 0 ? Math.round((correctEventPredictions / totalEventPredictions) * 100) : 0;
  const aiAccuracy = completedFightsCount > 0 ? Math.round((aiCorrect / completedFightsCount) * 100) : 0;

  const isEventStarted = event.eventDate ? new Date(event.eventDate) < new Date() : false;
  const mainFightStatus = fightCards.find(f => f.fight.isMainEvent)?.fight.status || fightCards[0]?.fight.status;
  const displayStatus = getEventDisplayStatus(event, mainFightStatus);
  const isArchived = displayStatus === "COMPLETED";

  const mainCardEntry = fightCards.find((f) => f.fight.isMainEvent) ?? fightCards[0] ?? null;

  const jsonLd = {
    "@context": "https://schema.org",
    "@graph": [
      {
        "@type": "SportsEvent",
        name: event.name,
        url: `https://fightpicks.net/events/${id}`,
        startDate: event.eventDate,
        location: {
          "@type": "Place",
          name: event.location || "TBD",
        },
        sport: "Mixed Martial Arts",
        competitor: fightCards
          .map((f) => [
            { "@type": "Person", name: f.fight.fighter1Name },
            { "@type": "Person", name: f.fight.fighter2Name },
          ])
          .flat(),
      },
      {
        "@type": "BreadcrumbList",
        itemListElement: [
          { "@type": "ListItem", position: 1, name: "Home", item: "https://fightpicks.net" },
          { "@type": "ListItem", position: 2, name: "UFC Events", item: "https://fightpicks.net/events" },
          { "@type": "ListItem", position: 3, name: event.name, item: `https://fightpicks.net/events/${id}` },
        ],
      },
    ],
  };

  return (
    <div className="mx-auto max-w-7xl px-4 py-10 sm:px-6 lg:px-8">
      <script
        type="application/ld+json"
        dangerouslySetInnerHTML={{ __html: JSON.stringify(jsonLd) }}
      />
      <div className="grid gap-6 lg:grid-cols-[1.2fr_0.8fr]">
        <SectionCard eyebrow="Event detail" title={event.name} description={<>{event.location ?? "Unknown location"} • {displayStatus}{event.eventDate ? <> • <LocalTime dateStr={event.eventDate} /></> : ""}</>}>
          {mainCardEntry?.fight.fighter1Name && mainCardEntry?.fight.fighter2Name && (
            <p className="mb-4 rounded-2xl border border-white/10 bg-white/[0.03] p-4 text-sm leading-relaxed text-white/75">
              <strong className="text-white">{event.name}</strong> features{" "}
              <strong className="text-white">{fightCards.length} scheduled bout{fightCards.length === 1 ? "" : "s"}</strong>,
              headlined by <strong className="text-white">{mainCardEntry.fight.fighter1Name} vs. {mainCardEntry.fight.fighter2Name}</strong>
              {mainCardEntry.mlPrediction?.predictedWinner
                ? ` — FightPicks AI favors ${mainCardEntry.mlPrediction.predictedWinner} (${Math.round((mainCardEntry.mlPrediction.confidenceScore ?? 0) * 100)}% confidence)`
                : ""}.
            </p>
          )}
          <div className="mb-6 rounded-2xl border border-white/10 bg-white/5 p-4 text-sm text-white/70">
            <strong>Pro Tip:</strong> Want to know how prediction scoring works? Check out the <Link href="/leaderboard" className="font-semibold text-gold hover:underline">Scoring Rules</Link> before you lock in your picks!
          </div>
          <div className="space-y-4">
            <LiveFightsList 
              eventId={id} 
              initialFights={fightCards} 
              isEventStarted={isEventStarted} 
              isArchived={isArchived} 
              eventDate={event.eventDate}
              fighterMetaMap={fighterMetaMap}
            />
          </div>
        </SectionCard>

        <div className="space-y-6">
          <SectionCard eyebrow="Community vs AI" title="Accuracy" description="Compare the community's overall prediction accuracy against our machine learning model for this event.">
            <div className="space-y-4">
              <div className="rounded-2xl border border-white/10 bg-white/5 p-4">
                <div className="flex items-center justify-between text-sm text-white/70">
                  <span>Community Accuracy</span>
                  <span>{communityAccuracy}%</span>
                </div>
                <div className="mt-3 h-2 overflow-hidden rounded-full bg-white/10">
                  <div className="h-full rounded-full bg-accent" style={{ width: `${communityAccuracy}%` }} />
                </div>
              </div>
              <div className="rounded-2xl border border-white/10 bg-white/5 p-4">
                <div className="flex items-center justify-between text-sm text-white/70">
                  <span>AI</span>
                  <span className="text-gold">{aiAccuracy}%</span>
                </div>
                <div className="mt-3 h-2 overflow-hidden rounded-full bg-white/10">
                  <div className="h-full rounded-full bg-gold" style={{ width: `${aiAccuracy}%` }} />
                </div>
              </div>
            </div>
          </SectionCard>
          
          <SectionCard eyebrow="Event Leaderboard" title="Top Predictors" description="See who is dominating the predictions for this specific event.">
            <div className="space-y-3 max-h-[400px] overflow-y-auto pr-2 custom-scrollbar">
              {leaderboard.map((row, index) => (
                <div key={row.userId} className="grid grid-cols-[auto_1fr_auto] items-center gap-4 rounded-2xl border border-white/10 bg-white/5 px-4 py-3">
                  <div className="text-lg font-semibold text-gold">#{index + 1}</div>
                  <div>
                    <CosmeticUsername 
                      username={row.username ?? `User #${row.userId}`}
                      cosmeticGlowColor={row.cosmeticGlowColor}
                      cosmeticTitle={row.cosmeticTitle}
                      size="sm"
                      showTitle={index < 3}
                    />
                    <div className="text-sm text-white/50">{row.correctPredictions ?? 0} correct predictions • {Math.round(((row.correctPredictions ?? 0) / Math.max(row.totalPredictions ?? 1, 1)) * 100)}% win rate</div>
                  </div>
                  <div className="text-right">
                    <div className="font-semibold text-white">{row.totalPoints ?? 0} pts</div>
                  </div>
                </div>
              ))}
              {leaderboard.length === 0 ? <div className="rounded-2xl border border-white/10 bg-white/5 p-4 text-sm text-white/70">Leaderboard has not been populated yet.</div> : null}
            </div>
          </SectionCard>

          <SectionCard eyebrow="Forum" title="Event threads" description="Discuss the fights with the community. ML predictions and vote splits are highlighted for each fight.">
            <div className="space-y-3">
              {threads.map((thread) => {
                const threadFight = fightCards.find(f => f.fight.id === thread.fightId);
                return (
                  <Link key={thread.id} href={`/forum/${thread.id}`} className="block rounded-2xl border border-white/10 bg-white/5 p-4 text-sm text-white/70 transition hover:bg-white/10">
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <div className="text-xs uppercase tracking-[0.3em] text-gold">Thread</div>
                      {threadFight?.mlPrediction ? (
                        <div className="rounded-xl border border-gold/20 bg-gold/10 px-2 py-1 text-xs font-semibold text-gold">
                          ML: {threadFight.mlPrediction.predictedWinner} • {Math.round((threadFight.mlPrediction.confidenceScore ?? 0) * 100)}%
                        </div>
                      ) : null}
                    </div>
                    <div className="mt-2 font-semibold text-white">{thread.title}</div>
                    <div className="mt-1 text-xs text-white/45">Open discussion</div>
                  </Link>
                );
              })}
              {threads.length === 0 ? (
                <div className="rounded-2xl border border-white/10 bg-white/5 p-4 text-sm text-white/70">
                  No forum threads available yet for this event.
                </div>
              ) : null}
            </div>
          </SectionCard>
        </div>
      </div>
    </div>
  );
}