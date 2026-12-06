import type { MetadataRoute } from "next";
import { apiFetch, EventDto, fetchFighterPhotos, FighterQuickDto } from "@/lib/api";

export const revalidate = 3600;

export default async function sitemap(): Promise<MetadataRoute.Sitemap> {
  const baseUrl = "https://fightpicks.net";
  const now = new Date();

  const staticEntries: MetadataRoute.Sitemap = [
    {
      url: baseUrl,
      lastModified: now,
      changeFrequency: "daily",
      priority: 1,
    },
    {
      url: `${baseUrl}/events`,
      lastModified: now,
      changeFrequency: "daily",
      priority: 0.9,
    },
    {
      url: `${baseUrl}/fighters`,
      lastModified: now,
      changeFrequency: "daily",
      priority: 0.9,
    },
    {
      url: `${baseUrl}/rankings`,
      lastModified: now,
      changeFrequency: "daily",
      priority: 0.95,
    },
    {
      url: `${baseUrl}/simulator`,
      lastModified: now,
      changeFrequency: "weekly",
      priority: 0.8,
    },
    {
      url: `${baseUrl}/leaderboard`,
      lastModified: now,
      changeFrequency: "daily",
      priority: 0.7,
    },
    {
      url: `${baseUrl}/privacy`,
      lastModified: now,
      changeFrequency: "yearly",
      priority: 0.3,
    },
    {
      url: `${baseUrl}/terms`,
      lastModified: now,
      changeFrequency: "yearly",
      priority: 0.3,
    },
  ];

  // Dynamically include upcoming & recent UFC events
  const eventEntries: MetadataRoute.Sitemap = [];
  try {
    const events = await apiFetch<EventDto[]>("/api/v1/events");
    if (Array.isArray(events)) {
      for (const ev of events.slice(0, 250)) {
        if (!ev?.id) continue;
        const isUpcomingOrLive = ev.status === "UPCOMING" || ev.status === "LIVE";
        eventEntries.push({
          url: `${baseUrl}/events/${ev.id}`,
          lastModified: ev.eventDate ? new Date(ev.eventDate) : now,
          changeFrequency: isUpcomingOrLive ? "hourly" : "monthly",
          priority: isUpcomingOrLive ? 0.9 : 0.6,
        });
      }
    }
  } catch {
    // Keep static sitemap intact if backend is unreachable during build
  }

  // Dynamically include all UFC fighter profile pages (deduplicated by slug)
  const fighterEntries: MetadataRoute.Sitemap = [];
  try {
    const photoMap = await fetchFighterPhotos();
    if (photoMap && typeof photoMap === "object") {
      const seenSlugs = new Set<string>();
      for (const fighter of Object.values(photoMap) as FighterQuickDto[]) {
        const slug = fighter?.slug?.trim();
        if (!slug || seenSlugs.has(slug)) continue;
        seenSlugs.add(slug);
        const isRankedOrChamp = Boolean(
          fighter.isChampion || fighter.isInterimChampion || fighter.divisionRank != null
        );
        fighterEntries.push({
          url: `${baseUrl}/fighters/${encodeURIComponent(slug)}`,
          lastModified: now,
          changeFrequency: isRankedOrChamp ? "daily" : "weekly",
          priority: isRankedOrChamp ? 0.85 : 0.65,
        });
      }
    }
  } catch {
    // Keep static sitemap intact if backend is unreachable during build
  }

  return [...staticEntries, ...eventEntries, ...fighterEntries];
}
