"use client";

import { useEffect, useRef, useState } from "react";
import Link from "next/link";
import type { Route } from "next";
import { SectionCard } from "@/components/section-card";
import { fetchFighterDirectory, FighterDirectoryPageDto, FighterSummaryDto, formatRankBadge } from "@/lib/api";

function getInitials(name: string): string {
  const parts = name.trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) return "?";
  if (parts.length === 1) return parts[0].slice(0, 2).toUpperCase();
  return `${parts[0][0]}${parts[parts.length - 1][0]}`.toUpperCase();
}

function FighterCardAvatar({ name, photoUrl }: { name: string; photoUrl: string | null }) {
  const [failed, setFailed] = useState(false);

  if (!photoUrl || failed) {
    return (
      <div className="flex h-14 w-14 shrink-0 items-center justify-center rounded-full border border-white/15 bg-white/10 text-sm font-bold text-white/75">
        {getInitials(name)}
      </div>
    );
  }

  return (
    // eslint-disable-next-line @next/next/no-img-element
    <img
      src={photoUrl}
      alt={name}
      loading="lazy"
      onError={() => setFailed(true)}
      className="h-14 w-14 shrink-0 rounded-full border border-white/15 bg-black/40 object-cover object-top"
    />
  );
}

export function FightersDirectoryClient({ initialData }: { initialData: FighterDirectoryPageDto | null }) {
  const [query, setQuery] = useState("");
  const [debouncedQuery, setDebouncedQuery] = useState("");
  const [category, setCategory] = useState("");
  const [activeOnly, setActiveOnly] = useState(false);
  const [rankFilter, setRankFilter] = useState<"all" | "champions" | "ranked">("all");
  const [page, setPage] = useState(0);
  const [fighters, setFighters] = useState<FighterSummaryDto[]>(initialData?.content ?? []);
  const [categories, setCategories] = useState<string[]>(initialData?.categories ?? []);
  const [totalElements, setTotalElements] = useState(initialData?.totalElements ?? 0);
  const [totalPages, setTotalPages] = useState(initialData?.totalPages ?? 0);
  const [loading, setLoading] = useState(initialData === null);
  const isInitialRender = useRef(true);

  useEffect(() => {
    const t = setTimeout(() => {
      setDebouncedQuery(query.trim());
      setPage(0);
    }, 250);
    return () => clearTimeout(t);
  }, [query]);

  useEffect(() => {
    // Skip redundant client fetch on initial mount when SSR already hydrated page 0 with default filters
    if (isInitialRender.current) {
      isInitialRender.current = false;
      if (initialData !== null) {
        return;
      }
    }

    let cancelled = false;
    setLoading(true);
    fetchFighterDirectory({
      q: debouncedQuery || undefined,
      category: category || undefined,
      activeOnly,
      championsOnly: rankFilter === "champions" ? true : undefined,
      rankedOnly: rankFilter === "ranked" ? true : undefined,
      page,
      size: 24,
    })
      .then((res) => {
        if (cancelled) return;
        setFighters(res.content ?? []);
        setCategories(res.categories ?? []);
        setTotalElements(res.totalElements ?? 0);
        setTotalPages(res.totalPages ?? 0);
      })
      .catch(() => {
        if (!cancelled) setFighters([]);
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });

    return () => {
      cancelled = true;
    };
  }, [debouncedQuery, category, activeOnly, rankFilter, page, initialData]);

  return (
    <div className="mx-auto max-w-7xl px-4 py-10 sm:px-6 lg:px-8 space-y-6">
      <SectionCard
        eyebrow="Roster"
        title="UFC Fighters"
        description="Browse UFC fighter profiles, official champions, Top 15 division rankings, physical stats, headshots, records, and full UFC fight histories."
      >
        <div className="mb-6 grid gap-3 sm:grid-cols-3 items-center">
          <input
            type="search"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="Search by fighter name or nickname..."
            className="w-full rounded-2xl border border-white/15 bg-black/40 px-4 py-3 text-sm text-white placeholder:text-white/40"
          />
          <select
            aria-label="Filter by weight class"
            value={category}
            onChange={(e) => {
              setCategory(e.target.value);
              setPage(0);
            }}
            className="w-full rounded-2xl border border-white/15 bg-black/40 px-4 py-3 text-sm text-white"
          >
            <option value="">All Weight Classes</option>
            {categories.map((cat) => (
              <option key={cat} value={cat}>
                {cat}
              </option>
            ))}
          </select>
          <label className="flex items-center gap-2.5 rounded-2xl border border-white/10 bg-white/5 px-4 py-3 text-sm text-white/80 cursor-pointer">
            <input
              type="checkbox"
              checked={activeOnly}
              onChange={(e) => {
                setActiveOnly(e.target.checked);
                setPage(0);
              }}
              className="h-4 w-4 rounded border-white/20 bg-black/40 accent-accent"
            />
            Active roster only
          </label>
        </div>

        <div className="mb-5 flex flex-wrap items-center justify-between gap-2">
          <div className="flex flex-wrap items-center gap-2">
            {([
              { id: "all", label: "All Fighters" },
              { id: "champions", label: "Champions" },
              { id: "ranked", label: "Top 15 Ranked" },
            ] as const).map((tab) => (
              <button
                key={tab.id}
                type="button"
                onClick={() => {
                  setRankFilter(tab.id);
                  setPage(0);
                }}
                className={`rounded-full px-3.5 py-1.5 text-xs font-semibold transition ${
                  rankFilter === tab.id
                    ? tab.id === "champions"
                      ? "border border-gold/50 bg-gold/20 text-gold"
                      : "border border-accent/50 bg-accent/20 text-white"
                    : "border border-white/10 bg-white/5 text-white/65 hover:bg-white/10 hover:text-white"
                }`}
              >
                {tab.label}
              </button>
            ))}
          </div>
          <Link
            href={"/rankings" as Route}
            className="text-xs font-semibold text-gold hover:underline"
          >
            View Full UFC Division Rankings →
          </Link>
        </div>

        <div className="mb-4 text-xs text-white/50">
          {loading ? "Loading fighters..." : `Showing ${fighters.length} of ${totalElements} UFC fighters`}
        </div>

        {loading ? (
          <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
            {Array.from({ length: 6 }).map((_, idx) => (
              <div key={idx} className="h-28 animate-pulse rounded-3xl border border-white/10 bg-white/5" />
            ))}
          </div>
        ) : fighters.length === 0 ? (
          <div className="rounded-3xl border border-white/10 bg-white/5 p-8 text-center text-sm text-white/60">
            No fighters found. Try adjusting your search or sync the UFC fighter catalog in the Admin Panel.
          </div>
        ) : (
          <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
            {fighters.map((fighter) => {
              const badge = formatRankBadge(fighter, fighter.category, false);
              return (
                <Link
                  key={fighter.id}
                  href={`/fighters/${fighter.slug}` as Route}
                  className={`group flex items-center gap-4 rounded-3xl border p-4 transition hover:-translate-y-0.5 hover:border-gold/50 hover:bg-white/10 ${
                    fighter.isChampion
                      ? "border-gold/40 bg-gradient-to-br from-gold/10 via-white/5 to-white/5"
                      : "border-white/10 bg-white/5"
                  }`}
                >
                  <FighterCardAvatar name={fighter.name} photoUrl={fighter.photoUrl} />
                  <div className="min-w-0 flex-1">
                    <div className="flex flex-wrap items-center gap-1.5">
                      {badge && (
                        <span
                          title={badge.title}
                          className={`shrink-0 rounded-full border px-2 py-0.5 text-[10px] font-bold uppercase tracking-wider ${
                            badge.variant === "champion"
                              ? "border-gold/50 bg-gold/20 text-gold"
                              : badge.variant === "interim"
                              ? "border-amber-400/40 bg-amber-500/20 text-amber-300"
                              : "border-white/20 bg-white/10 text-white/90"
                          }`}
                        >
                          {badge.label}
                        </span>
                      )}
                      <h3 className="truncate text-base font-semibold text-white group-hover:text-gold transition">
                        {fighter.name}
                      </h3>
                      {fighter.active && (
                        <span className="shrink-0 rounded-full bg-emerald-500/20 px-2 py-0.5 text-[10px] font-semibold uppercase text-emerald-300">
                          Active
                        </span>
                      )}
                    </div>
                    {fighter.nickname && (
                      <p className="truncate text-xs italic text-white/55">&ldquo;{fighter.nickname}&rdquo;</p>
                    )}
                    <div className="mt-1.5 flex flex-wrap items-center gap-2 text-xs text-white/60">
                      {fighter.category && <span>{fighter.category}</span>}
                      {fighter.p4pRank != null && (
                        <span className="rounded-lg border border-amber-400/25 bg-amber-500/10 px-1.5 py-0.5 text-[10px] font-semibold text-amber-300">
                          #{fighter.p4pRank} P4P
                        </span>
                      )}
                      {(fighter.ufcWins > 0 || fighter.ufcLosses > 0 || fighter.ufcDraws > 0) && (
                        <span className="rounded-lg border border-gold/20 bg-gold/10 px-2 py-0.5 font-semibold text-gold">
                          UFC {fighter.ufcWins}-{fighter.ufcLosses}
                          {fighter.ufcDraws > 0 ? `-${fighter.ufcDraws}` : ""}
                        </span>
                      )}
                    </div>
                  </div>
                </Link>
              );
            })}
          </div>
        )}

        {totalPages > 1 && (
          <div className="mt-6 flex items-center justify-between border-t border-white/10 pt-4 text-sm">
            <button
              type="button"
              disabled={page <= 0}
              onClick={() => setPage((p) => Math.max(0, p - 1))}
              className="rounded-xl border border-white/15 bg-white/5 px-4 py-2 text-white/80 transition hover:bg-white/10 disabled:opacity-30"
            >
              Previous
            </button>
            <span className="text-xs text-white/55">
              Page {page + 1} of {totalPages}
            </span>
            <button
              type="button"
              disabled={page + 1 >= totalPages}
              onClick={() => setPage((p) => Math.min(totalPages - 1, p + 1))}
              className="rounded-xl border border-white/15 bg-white/5 px-4 py-2 text-white/80 transition hover:bg-white/10 disabled:opacity-30"
            >
              Next
            </button>
          </div>
        )}
      </SectionCard>
    </div>
  );
}
