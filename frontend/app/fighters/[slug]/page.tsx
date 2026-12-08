export const revalidate = 86400;

import { cache } from "react";
import type { Metadata } from "next";
import Link from "next/link";
import type { Route } from "next";
import { notFound } from "next/navigation";
import { SectionCard } from "@/components/section-card";
import { LocalTime } from "@/components/local-time";
import { FighterHeroAvatar } from "@/components/fighter-hero-avatar";
import { fetchFighterProfile, FighterProfileDto } from "@/lib/api";

const getCachedFighterProfile = cache(async (slug: string): Promise<FighterProfileDto | null> => {
  try {
    return await fetchFighterProfile(slug, 86400);
  } catch {
    return null;
  }
});

export async function generateMetadata({
  params,
}: {
  params: Promise<{ slug: string }>;
}): Promise<Metadata> {
  const { slug } = await params;
  const fighter = await getCachedFighterProfile(slug);
  if (fighter) {
      const statusLabel = fighter.isChampion
        ? `UFC ${fighter.championDivision || fighter.category || ""} Champion`.trim()
        : fighter.isInterimChampion
        ? `Interim ${fighter.championDivision || fighter.category || ""} Champion`.trim()
        : fighter.divisionRank != null
        ? `#${fighter.divisionRank} ${fighter.rankedDivision || fighter.category || "UFC"}`.trim()
        : fighter.category || "UFC Fighter";

      const recordStr = `${fighter.ufcWins}-${fighter.ufcLosses}${fighter.ufcDraws > 0 ? `-${fighter.ufcDraws}` : ""}`;
      const title = `${fighter.name} (${statusLabel}) — UFC Record, Stats & Fight History | FightPicks`;
      const description = `${fighter.name}${fighter.nickname ? ` "${fighter.nickname}"` : ""} UFC profile: ${recordStr} UFC record (${fighter.winsByKo} KO/TKO, ${fighter.winsBySubmission} Sub, ${fighter.winsByDecision} Dec)${fighter.teamName ? `, training at ${fighter.teamName}` : ""}. View Tale of the Tape stats, upcoming bouts, and fight history on FightPicks.`;

      return {
        title,
        description,
        alternates: {
          canonical: `/fighters/${fighter.slug}`,
        },
        openGraph: {
          title,
          description,
          url: `https://fightpicks.net/fighters/${fighter.slug}`,
          type: "profile",
          images: fighter.photoUrl
            ? [{ url: fighter.photoUrl, alt: fighter.name }]
            : [{ url: "/icon.png", alt: "FightPicks" }],
        },
        twitter: {
          card: "summary_large_image",
          title,
          description,
          images: fighter.photoUrl ? [fighter.photoUrl] : ["/icon.png"],
        },
      };
    }
  return {
    title: "UFC Fighter Profile | FightPicks",
    description: "UFC fighter profile, physical measurements, record, and fight history on FightPicks.",
  };
}

function resultBadgeClasses(result: string): string {
  switch (result) {
    case "WIN":
      return "bg-emerald-500/20 text-emerald-300 border-emerald-500/30";
    case "LOSS":
      return "bg-red-500/20 text-red-300 border-red-500/30";
    case "DRAW":
    case "NC":
      return "bg-amber-500/20 text-amber-300 border-amber-500/30";
    default:
      return "bg-white/10 text-white/70 border-white/15";
  }
}

export default async function FighterProfilePage({
  params,
}: {
  params: Promise<{ slug: string }>;
}) {
  const { slug } = await params;

  const fighter = await getCachedFighterProfile(slug);

  if (!fighter) {
    notFound();
  }

  const totalCompleted = fighter.ufcWins + fighter.ufcLosses + fighter.ufcDraws + fighter.ufcNoContests;
  const finishRate =
    fighter.ufcWins > 0
      ? Math.round(((fighter.winsByKo + fighter.winsBySubmission) / fighter.ufcWins) * 100)
      : 0;

  const jsonLd = {
    "@context": "https://schema.org",
    "@graph": [
      {
        "@type": "Person",
        name: fighter.name,
        alternateName: fighter.nickname || undefined,
        image: fighter.photoUrl || undefined,
        url: `https://fightpicks.net/fighters/${fighter.slug}`,
        jobTitle: fighter.isChampion
          ? `UFC ${fighter.championDivision || fighter.category || ""} Champion`.trim()
          : "UFC Mixed Martial Artist",
        affiliation: fighter.teamName
          ? { "@type": "SportsTeam", name: fighter.teamName }
          : { "@type": "SportsOrganization", name: "UFC" },
        description: `${fighter.name} UFC profile with ${fighter.ufcWins}-${fighter.ufcLosses}${fighter.ufcDraws > 0 ? `-${fighter.ufcDraws}` : ""} UFC record${fighter.category ? ` in ${fighter.category}` : ""}.`,
      },
      {
        "@type": "BreadcrumbList",
        itemListElement: [
          { "@type": "ListItem", position: 1, name: "Home", item: "https://fightpicks.net" },
          { "@type": "ListItem", position: 2, name: "UFC Fighters", item: "https://fightpicks.net/fighters" },
          { "@type": "ListItem", position: 3, name: fighter.name, item: `https://fightpicks.net/fighters/${fighter.slug}` },
        ],
      },
    ],
  };

  const statusPhrase = fighter.isChampion
    ? `the current UFC ${fighter.championDivision || fighter.category || ""} Champion`.trim()
    : fighter.isInterimChampion
    ? `the Interim UFC ${fighter.championDivision || fighter.category || ""} Champion`.trim()
    : fighter.divisionRank != null
    ? `ranked #${fighter.divisionRank} in the UFC ${fighter.rankedDivision || fighter.category || ""} division`.trim()
    : `a UFC ${fighter.category ? `${fighter.category} ` : ""}fighter`;

  return (
    <div className="mx-auto max-w-6xl px-4 py-10 sm:px-6 lg:px-8 space-y-6">
      <script
        type="application/ld+json"
        dangerouslySetInnerHTML={{ __html: JSON.stringify(jsonLd) }}
      />
      <div className="flex items-center justify-between">
        <Link
          href={"/fighters" as Route}
          className="inline-flex items-center gap-2 text-sm text-white/60 transition hover:text-white"
        >
          ← Back to Fighters
        </Link>
      </div>

      {/* Hero Banner */}
      <div
        className={`rounded-[2rem] border p-6 sm:p-8 ${
          fighter.isChampion
            ? "border-gold/45 bg-gradient-to-br from-gold/15 via-white/5 to-black/40"
            : "border-white/10 bg-gradient-to-br from-white/8 via-white/5 to-black/40"
        }`}
      >
        <div className="flex flex-col sm:flex-row items-center sm:items-start gap-6">
          <FighterHeroAvatar name={fighter.name} photoUrl={fighter.photoUrl} />

          <div className="flex-1 text-center sm:text-left">
            <div className="flex flex-wrap items-center justify-center sm:justify-start gap-2">
              {fighter.isChampion && (
                <span className="rounded-full border border-gold/60 bg-gold/25 px-3 py-1 text-xs font-bold uppercase tracking-[0.18em] text-gold">
                  UFC {fighter.championDivision || fighter.rankedDivision || fighter.category || ""} Champion
                </span>
              )}
              {!fighter.isChampion && fighter.isInterimChampion && (
                <span className="rounded-full border border-amber-400/50 bg-amber-500/20 px-3 py-1 text-xs font-bold uppercase tracking-[0.18em] text-amber-300">
                  Interim {fighter.championDivision || fighter.rankedDivision || fighter.category || ""} Champion
                </span>
              )}
              {!fighter.isChampion && !fighter.isInterimChampion && fighter.divisionRank != null && (
                <span className="rounded-full border border-white/25 bg-white/10 px-3 py-1 text-xs font-bold uppercase tracking-[0.15em] text-white">
                  #{fighter.divisionRank} {fighter.rankedDivision || fighter.category || "Ranked"}
                </span>
              )}
              {fighter.category &&
                ((!fighter.isChampion && !fighter.isInterimChampion && fighter.divisionRank == null) ||
                  ((fighter.championDivision || fighter.rankedDivision) &&
                    (fighter.championDivision || fighter.rankedDivision)?.toLowerCase() !== fighter.category.toLowerCase())) && (
                  <span className="rounded-full border border-gold/30 bg-gold/10 px-3 py-1 text-xs font-semibold uppercase tracking-[0.2em] text-gold">
                    {fighter.category}
                  </span>
                )}
              {fighter.p4pRank != null && (
                <span className="rounded-full border border-amber-400/35 bg-amber-500/15 px-3 py-1 text-xs font-semibold uppercase tracking-[0.15em] text-amber-200">
                  #{fighter.p4pRank} Pound-for-Pound
                </span>
              )}
              {fighter.active != null && (
                <span
                  className={`rounded-full px-3 py-1 text-xs font-semibold uppercase tracking-[0.15em] ${
                    fighter.active
                      ? "bg-emerald-500/20 text-emerald-300"
                      : "bg-white/10 text-white/55"
                  }`}
                >
                  {fighter.active ? "Active Roster" : "Former / Inactive"}
                </span>
              )}
            </div>

            <h1 className="mt-3 text-3xl sm:text-4xl font-bold text-white">{fighter.name}</h1>
            {fighter.nickname && (
              <p className="mt-1 text-base italic text-white/60">&ldquo;{fighter.nickname}&rdquo;</p>
            )}
            {fighter.teamName && (
              <p className="mt-2 text-sm text-white/70">Gym / Team: {fighter.teamName}</p>
            )}
            <p className="mt-3 max-w-2xl text-sm leading-relaxed text-white/65">
              {fighter.name}
              {fighter.nickname ? ` ("${fighter.nickname}")` : ""} is {statusPhrase}
              {fighter.p4pRank != null ? ` (#${fighter.p4pRank} Pound-for-Pound)` : ""}, holding a{" "}
              <strong className="text-white/90">
                {fighter.ufcWins}-{fighter.ufcLosses}
                {fighter.ufcDraws > 0 ? `-${fighter.ufcDraws}` : ""}
              </strong>{" "}
              UFC record
              {fighter.ufcWins > 0
                ? ` (${fighter.winsByKo} KO/TKO, ${fighter.winsBySubmission} Sub, ${fighter.winsByDecision} Dec — ${finishRate}% finish rate)`
                : ""}
              .
            </p>

            <div className="mt-5 flex flex-wrap items-center justify-center sm:justify-start gap-3">
              <Link
                href={`/simulator?fighter1=${encodeURIComponent(fighter.name)}` as Route}
                className="rounded-full bg-accent px-5 py-2.5 text-sm font-semibold text-white transition hover:bg-accent/90"
              >
                Simulate Fight →
              </Link>
              {fighter.upcomingFight?.eventId && (
                <Link
                  href={`/events/${fighter.upcomingFight.eventId}` as Route}
                  className="rounded-full border border-gold/40 bg-gold/10 px-5 py-2.5 text-sm font-semibold text-gold transition hover:bg-gold/20"
                >
                  Predict Next Fight →
                </Link>
              )}
            </div>
          </div>

          {/* UFC Record Summary Pill */}
          <div className="rounded-3xl border border-white/10 bg-black/40 px-6 py-4 text-center shrink-0">
            <div className="text-[11px] font-semibold uppercase tracking-[0.25em] text-white/50">UFC Record</div>
            <div className="mt-1 text-3xl font-black text-white">
              {fighter.ufcWins}-{fighter.ufcLosses}
              {fighter.ufcDraws > 0 ? `-${fighter.ufcDraws}` : ""}
            </div>
            {fighter.ufcNoContests > 0 && (
              <div className="text-xs text-white/50">{fighter.ufcNoContests} NC</div>
            )}
            {fighter.currentWinStreak > 1 && (
              <div className="mt-2 inline-block rounded-full bg-emerald-500/20 px-2.5 py-0.5 text-xs font-semibold text-emerald-300">
                {fighter.currentWinStreak} Win Streak
              </div>
            )}
          </div>
        </div>
      </div>

      {/* Upcoming Fight Banner */}
      {fighter.upcomingFight && (
        <div className="rounded-3xl border border-gold/30 bg-gold/10 p-5 flex flex-wrap items-center justify-between gap-4">
          <div>
            <p className="text-xs font-semibold uppercase tracking-[0.25em] text-gold">Upcoming Bout</p>
            <h2 className="mt-1 text-lg font-bold text-white">
              vs. {fighter.upcomingFight.opponentName}
            </h2>
            <p className="text-sm text-white/70">
              {fighter.upcomingFight.eventName}
              {fighter.upcomingFight.eventDate ? (
                <>
                  {" "}• <LocalTime dateStr={fighter.upcomingFight.eventDate} />
                </>
              ) : null}
            </p>
          </div>
          {fighter.upcomingFight.eventId && (
            <Link
              href={`/events/${fighter.upcomingFight.eventId}` as Route}
              className="rounded-2xl bg-gold px-4 py-2.5 text-sm font-semibold text-black transition hover:bg-gold/90"
            >
              View Fight Card
            </Link>
          )}
        </div>
      )}

      {/* Tale of the Tape + UFC Finish Breakdown */}
      <div className="grid gap-6 md:grid-cols-2">
        <SectionCard eyebrow="Physicals" title="Tale of the tape" description="Official fighter measurements and fighting stance.">
          <div className="grid grid-cols-2 gap-3">
            {[
              { label: "Height", value: fighter.height },
              { label: "Weight", value: fighter.weight },
              { label: "Reach", value: fighter.reach },
              { label: "Stance", value: fighter.stance },
            ].map((item) => (
              <div key={item.label} className="rounded-2xl border border-white/10 bg-black/30 p-4">
                <div className="text-xs uppercase tracking-[0.2em] text-white/45">{item.label}</div>
                <div className="mt-1 text-lg font-semibold text-white">{item.value || "—"}</div>
              </div>
            ))}
          </div>
        </SectionCard>

        <SectionCard
          eyebrow="UFC Analytics"
          title="Finish breakdown"
          description={`Computed from ${totalCompleted} recorded UFC bout${totalCompleted === 1 ? "" : "s"} in FightPicks.`}
        >
          <div className="grid grid-cols-2 sm:grid-cols-3 gap-3">
            <div className="rounded-2xl border border-white/10 bg-black/30 p-4">
              <div className="text-xs uppercase tracking-[0.15em] text-white/45">KO / TKO</div>
              <div className="mt-1 text-2xl font-bold text-white">{fighter.winsByKo}</div>
            </div>
            <div className="rounded-2xl border border-white/10 bg-black/30 p-4">
              <div className="text-xs uppercase tracking-[0.15em] text-white/45">Submissions</div>
              <div className="mt-1 text-2xl font-bold text-white">{fighter.winsBySubmission}</div>
            </div>
            <div className="rounded-2xl border border-white/10 bg-black/30 p-4">
              <div className="text-xs uppercase tracking-[0.15em] text-white/45">Decisions</div>
              <div className="mt-1 text-2xl font-bold text-white">{fighter.winsByDecision}</div>
            </div>
            <div className="rounded-2xl border border-white/10 bg-black/30 p-4">
              <div className="text-xs uppercase tracking-[0.15em] text-white/45">Finish Rate</div>
              <div className="mt-1 text-2xl font-bold text-gold">{finishRate}%</div>
            </div>
            <div className="rounded-2xl border border-white/10 bg-black/30 p-4">
              <div className="text-xs uppercase tracking-[0.15em] text-white/45">Win Streak</div>
              <div className="mt-1 text-2xl font-bold text-white">{fighter.currentWinStreak}</div>
            </div>
            <div className="rounded-2xl border border-white/10 bg-black/30 p-4">
              <div className="text-xs uppercase tracking-[0.15em] text-white/45">Best Streak</div>
              <div className="mt-1 text-2xl font-bold text-white">{fighter.longestWinStreak}</div>
            </div>
          </div>
        </SectionCard>
      </div>

      {/* UFC Fight History */}
      <SectionCard eyebrow="History" title="UFC Fight Log" description="Recorded bouts, results, methods, and judges' scorecards.">
        {fighter.fightHistory.length === 0 ? (
          <div className="rounded-2xl border border-white/10 bg-white/5 p-6 text-sm text-white/60">
            No completed UFC bouts recorded in the database yet.
          </div>
        ) : (
          <div className="space-y-3">
            {fighter.fightHistory.map((bout) => (
              <div
                key={bout.fightId}
                className="flex flex-wrap items-center justify-between gap-4 rounded-2xl border border-white/10 bg-white/5 p-4"
              >
                <div className="flex items-center gap-3 min-w-0">
                  <span
                    className={`rounded-lg border px-2.5 py-1 text-xs font-bold uppercase tracking-wider shrink-0 ${resultBadgeClasses(
                      bout.result
                    )}`}
                  >
                    {bout.result}
                  </span>
                  <div className="min-w-0">
                    <div className="flex flex-wrap items-center gap-2">
                      <span className="text-sm text-white/55">vs.</span>
                      {bout.opponentSlug ? (
                        <Link
                          href={`/fighters/${bout.opponentSlug}` as Route}
                          className="font-semibold text-white hover:text-gold hover:underline transition"
                        >
                          {bout.opponentName}
                        </Link>
                      ) : (
                        <span className="font-semibold text-white">{bout.opponentName}</span>
                      )}
                    </div>
                    <div className="mt-0.5 text-xs text-white/55">
                      {bout.eventId ? (
                        <Link href={`/events/${bout.eventId}` as Route} className="hover:text-white hover:underline">
                          {bout.eventName}
                        </Link>
                      ) : (
                        bout.eventName
                      )}
                      {bout.eventDate && (
                        <>
                          {" "}• <LocalTime dateStr={bout.eventDate} />
                        </>
                      )}
                    </div>
                  </div>
                </div>

                <div className="text-right text-xs text-white/75">
                  <div className="font-medium text-white">
                    {bout.method || "—"}
                    {bout.methodDetail ? ` (${bout.methodDetail})` : ""}
                  </div>
                  {(bout.round || bout.time) && (
                    <div className="text-white/55">
                      {bout.round ? `R${bout.round}` : ""}
                      {bout.round && bout.time ? " • " : ""}
                      {bout.time ?? ""}
                    </div>
                  )}
                  {bout.scorecard && (
                    <div className="mt-0.5 text-[11px] text-gold/80">{bout.scorecard}</div>
                  )}
                </div>
              </div>
            ))}
          </div>
        )}
      </SectionCard>
    </div>
  );
}
