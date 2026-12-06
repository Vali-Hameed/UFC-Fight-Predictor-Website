export const dynamic = "force-dynamic";

import type { Metadata } from "next";
import Link from "next/link";
import type { Route } from "next";
import { SectionCard } from "@/components/section-card";
import { abbreviateDivision, fetchFighterPhotos, FighterQuickDto } from "@/lib/api";

export const metadata: Metadata = {
  title: "UFC Rankings & Current Champions (Men's & Women's Divisions + P4P) | FightPicks",
  description:
    "Live official UFC champions, Pound-for-Pound (P4P) rankings, and Top 15 contenders across every UFC men's and women's weight class. Updated daily on FightPicks.",
  alternates: {
    canonical: "/rankings",
  },
  openGraph: {
    title: "UFC Rankings & Current Champions | FightPicks",
    description:
      "Current UFC champions, Top 15 division rankings, and Pound-for-Pound leaders across all UFC weight classes.",
    url: "https://fightpicks.net/rankings",
  },
};

const DIVISION_ORDER = [
  "Flyweight",
  "Bantamweight",
  "Featherweight",
  "Lightweight",
  "Welterweight",
  "Middleweight",
  "Light Heavyweight",
  "Heavyweight",
  "Women's Strawweight",
  "Women's Flyweight",
  "Women's Bantamweight",
] as const;

function getInitials(name: string): string {
  const parts = name.trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) return "?";
  if (parts.length === 1) return parts[0].slice(0, 2).toUpperCase();
  return `${parts[0][0]}${parts[parts.length - 1][0]}`.toUpperCase();
}

function isWomensDivision(div: string | null | undefined): boolean {
  return Boolean(div && div.toLowerCase().includes("women"));
}

export default async function RankingsPage() {
  const photoMap = await fetchFighterPhotos().catch(() => ({} as Record<string, FighterQuickDto>));

  // Deduplicate fighters by slug
  const uniqueFighters: FighterQuickDto[] = [];
  const seenSlugs = new Set<string>();
  for (const f of Object.values(photoMap)) {
    if (!f?.slug || seenSlugs.has(f.slug)) continue;
    seenSlugs.add(f.slug);
    uniqueFighters.push(f);
  }

  const divisions = DIVISION_ORDER.map((division) => {
    const champion =
      uniqueFighters.find(
        (f) => f.isChampion && (f.championDivision || f.rankedDivision || f.category) === division
      ) ?? null;
    const interim =
      uniqueFighters.find(
        (f) => f.isInterimChampion && (f.championDivision || f.rankedDivision || f.category) === division
      ) ?? null;
    const contenders = uniqueFighters
      .filter(
        (f) =>
          !f.isChampion &&
          !f.isInterimChampion &&
          f.divisionRank != null &&
          (f.rankedDivision || f.category) === division
      )
      .sort((a, b) => (a.divisionRank ?? 99) - (b.divisionRank ?? 99));
    return { division, champion, interim, contenders };
  });

  const mensP4p = uniqueFighters
    .filter((f) => f.p4pRank != null && !isWomensDivision(f.rankedDivision || f.category))
    .sort((a, b) => (a.p4pRank ?? 99) - (b.p4pRank ?? 99));

  const womensP4p = uniqueFighters
    .filter((f) => f.p4pRank != null && isWomensDivision(f.rankedDivision || f.category))
    .sort((a, b) => (a.p4pRank ?? 99) - (b.p4pRank ?? 99));

  const championsList = divisions
    .filter((d) => d.champion)
    .map((d) => ({ division: d.division, fighter: d.champion! }));

  const jsonLd = {
    "@context": "https://schema.org",
    "@type": "ItemList",
    name: "Current UFC Champions",
    description: "Official current UFC division champions synced daily from ufc.com/rankings.",
    itemListElement: championsList.map((entry, idx) => ({
      "@type": "ListItem",
      position: idx + 1,
      item: {
        "@type": "Person",
        name: entry.fighter.name,
        jobTitle: `UFC ${entry.division} Champion`,
        url: `https://fightpicks.net/fighters/${entry.fighter.slug}`,
      },
    })),
  };

  return (
    <div className="mx-auto max-w-7xl px-4 py-10 sm:px-6 lg:px-8 space-y-8">
      <script
        type="application/ld+json"
        dangerouslySetInnerHTML={{ __html: JSON.stringify(jsonLd) }}
      />

      <SectionCard
        eyebrow="Official UFC Rankings"
        title="UFC Champions & Top 15 Division Rankings"
        description="Updated daily and after every UFC event scrape. Click any champion or ranked contender to view their full Tale of the Tape, UFC record, and fight history."
      >
        {championsList.length > 0 && (
          <p className="mb-6 rounded-2xl border border-white/10 bg-white/[0.03] p-4 text-sm leading-relaxed text-white/75">
            <strong className="text-gold">Current UFC Champions:</strong>{" "}
            {championsList.map((c, idx) => (
              <span key={c.division}>
                {idx > 0 ? " • " : ""}
                <span className="text-white/55">{c.division}:</span>{" "}
                <Link
                  href={`/fighters/${c.fighter.slug}` as Route}
                  className="font-semibold text-white hover:text-gold hover:underline"
                >
                  {c.fighter.name}
                </Link>
              </span>
            ))}
            .
          </p>
        )}

        {/* Pound-for-Pound Cards */}
        {(mensP4p.length > 0 || womensP4p.length > 0) && (
          <div className="mb-8 grid gap-6 md:grid-cols-2">
            {[
              { title: "Men's Pound-for-Pound", list: mensP4p },
              { title: "Women's Pound-for-Pound", list: womensP4p },
            ]
              .filter((g) => g.list.length > 0)
              .map((group) => (
                <div
                  key={group.title}
                  className="min-w-0 overflow-hidden rounded-3xl border border-gold/25 bg-gradient-to-br from-gold/10 via-white/5 to-black/30 p-4 sm:p-5"
                >
                  <h2 className="text-sm font-bold uppercase tracking-[0.2em] text-gold">
                    {group.title}
                  </h2>
                  <ol className="mt-4 space-y-2">
                    {group.list.map((fighter) => {
                      const fullDiv = fighter.championDivision || fighter.rankedDivision || fighter.category || "";
                      const shortDiv = abbreviateDivision(fullDiv) || fullDiv;
                      const fullLabel = fighter.championDivision ? `${fighter.championDivision} C` : fullDiv;
                      const shortLabel = fighter.championDivision ? `${shortDiv} C` : shortDiv;
                      return (
                        <li key={fighter.slug} className="min-w-0">
                          <Link
                            href={`/fighters/${fighter.slug}` as Route}
                            className="flex min-w-0 items-center justify-between gap-2 sm:gap-3 rounded-xl border border-white/5 bg-black/25 px-3 py-2 text-sm transition hover:border-gold/40 hover:bg-white/10"
                          >
                            <span className="flex min-w-0 flex-1 items-center gap-2 sm:gap-3">
                              <span className="w-6 shrink-0 text-xs font-bold text-gold">#{fighter.p4pRank}</span>
                              <span className="truncate font-semibold text-white">{fighter.name}</span>
                            </span>
                            {fullLabel && (
                              <>
                                <span className="shrink-0 text-[11px] font-medium text-white/55 sm:hidden">
                                  {shortLabel}
                                </span>
                                <span className="hidden shrink-0 max-w-[45%] truncate text-right text-xs text-white/50 sm:inline">
                                  {fullLabel}
                                </span>
                              </>
                            )}
                          </Link>
                        </li>
                      );
                    })}
                  </ol>
                </div>
              ))}
          </div>
        )}

        {/* Division-by-Division Grid */}
        <div className="grid gap-6 md:grid-cols-2 lg:grid-cols-3">
          {divisions.map(({ division, champion, interim, contenders }) => (
            <section
              key={division}
              className="flex min-w-0 flex-col overflow-hidden rounded-3xl border border-white/10 bg-white/5 p-4 sm:p-5"
            >
              <div className="flex items-center justify-between gap-2 border-b border-white/10 pb-3">
                <h2 className="text-sm font-bold uppercase tracking-[0.18em] text-white">
                  {division}
                </h2>
                <span className="text-[11px] uppercase tracking-wider text-white/45">
                  Top {contenders.length}
                </span>
              </div>

              {champion && (
                <Link
                  href={`/fighters/${champion.slug}` as Route}
                  className="mt-4 flex items-center gap-3 rounded-2xl border border-gold/40 bg-gold/10 p-3 transition hover:bg-gold/20"
                >
                  {champion.photoUrl ? (
                    // eslint-disable-next-line @next/next/no-img-element
                    <img
                      src={champion.photoUrl}
                      alt={champion.name}
                      loading="lazy"
                      className="h-12 w-12 shrink-0 rounded-full border border-gold/40 bg-black/50 object-cover object-top"
                    />
                  ) : (
                    <div className="flex h-12 w-12 shrink-0 items-center justify-center rounded-full border border-gold/40 bg-gold/20 text-xs font-bold text-gold">
                      {getInitials(champion.name)}
                    </div>
                  )}
                  <div className="min-w-0">
                    <span className="inline-block rounded-full bg-gold/20 px-2 py-0.5 text-[10px] font-bold uppercase tracking-wider text-gold">
                      Champion
                    </span>
                    <div className="mt-0.5 truncate text-base font-bold text-white">
                      {champion.name}
                    </div>
                  </div>
                </Link>
              )}

              {interim && (
                <Link
                  href={`/fighters/${interim.slug}` as Route}
                  className="mt-2 flex items-center justify-between rounded-xl border border-amber-400/35 bg-amber-500/10 px-3 py-2 text-sm transition hover:bg-amber-500/20"
                >
                  <span className="font-semibold text-white">{interim.name}</span>
                  <span className="text-[10px] font-bold uppercase tracking-wider text-amber-300">
                    Interim
                  </span>
                </Link>
              )}

              <ol className="mt-3 space-y-1.5">
                {contenders.map((fighter) => (
                  <li key={fighter.slug}>
                    <Link
                      href={`/fighters/${fighter.slug}` as Route}
                      className="flex items-center gap-3 rounded-xl px-2.5 py-1.5 text-sm text-white/85 transition hover:bg-white/10 hover:text-gold"
                    >
                      <span className="w-6 text-xs font-bold text-white/45">
                        #{fighter.divisionRank}
                      </span>
                      <span className="truncate font-medium">{fighter.name}</span>
                    </Link>
                  </li>
                ))}
                {!champion && contenders.length === 0 && (
                  <li className="py-4 text-center text-xs text-white/45">
                    No rankings synced yet.
                  </li>
                )}
              </ol>
            </section>
          ))}
        </div>
      </SectionCard>
    </div>
  );
}
