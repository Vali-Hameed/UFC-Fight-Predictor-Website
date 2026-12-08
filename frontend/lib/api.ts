export const API_BASE_URL = typeof window === 'undefined'
  ? (process.env.INTERNAL_API_URL ?? "http://backend:8080")
  : (process.env.NEXT_PUBLIC_API_URL || "");

export type ApiError = {
  error?: string;
  message?: string;
  details?: Record<string, string>;
};

export class ApiResponseError extends Error {
  status: number;
  errorCode?: string;

  constructor(status: number, message: string, errorCode?: string) {
    super(message);
    this.name = "ApiResponseError";
    this.status = status;
    this.errorCode = errorCode;
  }
}

async function parseResponse<T>(response: Response): Promise<T> {
  const text = await response.text();

  if (!response.ok) {
    let errorMsg = "Request failed";
    let errorCode = undefined;
    if (text) {
      try {
        const errData = JSON.parse(text) as ApiError;
        errorMsg = errData.message ?? errorMsg;
        errorCode = errData.error;
      } catch {
        errorMsg = text;
      }
    }
    throw new ApiResponseError(response.status, errorMsg, errorCode);
  }

  if (!text) {
    return undefined as T;
  }

  let data: unknown;
  try {
    data = JSON.parse(text);
  } catch {
    data = text;
  }

  return data as T;
}

export type ApiFetchOptions = RequestInit & {
  next?: {
    revalidate?: number | false;
    tags?: string[];
  };
};

export async function apiFetch<T>(path: string, options: ApiFetchOptions = {}, token?: string | null): Promise<T> {
  const headers = new Headers(options.headers ?? {});
  if (token) {
    headers.set("Authorization", `Bearer ${token}`);
  }
  if (options.body && !headers.has("Content-Type")) {
    headers.set("Content-Type", "application/json");
  }

  const isCacheableServerGet =
    typeof window === "undefined" &&
    !token &&
    (!options.method || options.method.toUpperCase() === "GET") &&
    options.next?.revalidate !== undefined;

  const fetchInit: ApiFetchOptions = isCacheableServerGet
    ? {
        ...options,
        headers,
      }
    : {
        ...options,
        headers,
        credentials: "include",
        cache: "no-store",
      };

  const response = await fetch(`${API_BASE_URL}${path}`, fetchInit);

  if (response.status === 204) {
    return undefined as T;
  }

  return parseResponse<T>(response);
}

export async function markNotificationAsRead(id: number, token: string): Promise<void> {
  await apiFetch(`/api/v1/notifications/${id}/read`, { method: "PATCH" }, token);
}

export async function markAllNotificationsAsRead(token: string): Promise<void> {
  await apiFetch("/api/v1/notifications/read-all", { method: "PATCH" }, token);
}

export async function getUnreadNotificationCount(token: string): Promise<number> {
  return apiFetch<number>(`/api/v1/notifications/unread-count`, {}, token);
}

export async function toggleThreadSubscription(threadId: number, token: string): Promise<boolean> {
  return apiFetch<boolean>(`/api/v1/forum/threads/${threadId}/subscribe`, { method: "POST" }, token);
}

export async function getSubscriptionStatus(threadId: number, token?: string | null): Promise<boolean> {
  return apiFetch<boolean>(`/api/v1/forum/threads/${threadId}/subscription-status`, {}, token);
}

export async function warnUser(userId: number, token: string): Promise<void> {
  await apiFetch(`/api/v1/admin/users/${userId}/warn`, { method: "POST" }, token);
}

export async function banUser(userId: number, token: string, durationDays?: number): Promise<void> {
  const url = `/api/v1/admin/users/${userId}/ban` + (durationDays ? `?durationDays=${durationDays}` : "");
  await apiFetch(url, { method: "POST" }, token);
}

export async function unbanUser(userId: number, token: string): Promise<void> {
  await apiFetch(`/api/v1/admin/users/${userId}/unban`, { method: "POST" }, token);
}

export async function deletePost(postId: number, token: string): Promise<void> {
  await apiFetch(`/api/v1/forum/posts/${postId}/delete`, { method: "PATCH" }, token);
}

export async function deleteUser(userId: number, token: string): Promise<void> {
  await apiFetch(`/api/v1/admin/users/${userId}`, { method: "DELETE" }, token);
}

export async function deleteMyAccount(token: string): Promise<void> {
  await apiFetch(`/api/v1/users/me`, { method: "DELETE" }, token);
}

export async function deleteScrapeLog(logId: number, token: string): Promise<void> {
  const res = await fetch(`${API_BASE_URL}/api/v1/internal/scraper/logs/${logId}`, {
    method: "DELETE",
    headers: {
      Authorization: `Bearer ${token}`,
    },
  });

  if (!res.ok) {
    throw new Error("Failed to delete scrape log");
  }
}

export async function markAllNotificationsRead(token: string): Promise<void> {
  const res = await fetch(`${API_BASE_URL}/api/v1/notifications/read-all`, {
    method: "PATCH",
    headers: {
      Authorization: `Bearer ${token}`,
    },
  });

  if (!res.ok) {
    throw new Error("Failed to mark all notifications as read");
  }
}

export async function deleteNotification(id: number, token: string): Promise<void> {
  const res = await fetch(`${API_BASE_URL}/api/v1/notifications/${id}`, {
    method: "DELETE",
    headers: { Authorization: `Bearer ${token}` },
  });
  if (!res.ok) throw new Error("Failed to delete notification");
}

export async function deleteAllNotifications(token: string): Promise<void> {
  const res = await fetch(`${API_BASE_URL}/api/v1/notifications/all`, {
    method: "DELETE",
    headers: { Authorization: `Bearer ${token}` },
  });
  if (!res.ok) throw new Error("Failed to delete all notifications");
}

export async function deleteBatchNotifications(ids: number[], token: string): Promise<void> {
  const res = await fetch(`${API_BASE_URL}/api/v1/notifications/batch-delete`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      Authorization: `Bearer ${token}`,
    },
    body: JSON.stringify(ids),
  });
  if (!res.ok) throw new Error("Failed to delete batch notifications");
}

export async function deleteAllScrapeLogs(token: string): Promise<void> {
  const res = await fetch(`${API_BASE_URL}/api/v1/internal/scraper/logs`, {
    method: "DELETE",
    headers: {
      Authorization: `Bearer ${token}`,
    },
  });

  if (!res.ok) {
    throw new Error("Failed to delete all scrape logs");
  }
}

export async function deleteScrapeLogsBatch(logIds: number[], token: string): Promise<void> {
  const query = logIds.map((id) => `ids=${id}`).join("&");
  const res = await fetch(`${API_BASE_URL}/api/v1/internal/scraper/logs/batch?${query}`, {
    method: "DELETE",
    headers: {
      Authorization: `Bearer ${token}`,
    },
  });

  if (!res.ok) {
    throw new Error("Failed to delete selected scrape logs");
  }
}

export type AuthResponse = {
  accessToken: string;
  expiresInSeconds: number;
};

export type AvailableTitleDto = {
  id: string;
  label: string;
  type: string;
};

export async function getAvailableTitles(token: string): Promise<AvailableTitleDto[]> {
  return apiFetch<AvailableTitleDto[]>("/api/v1/users/me/available-titles", {}, token);
}

export type PageResponse<T> = {
  content: T[];
  pageable: {
    pageNumber: number;
    pageSize: number;
  };
  totalElements: number;
  totalPages: number;
  last: boolean;
};

export type EventDto = {
  id: number;
  name: string;
  eventDate: string | null;
  location: string | null;
  status: string | null;
  scrapedAt: string | null;
};

export async function getArchivedEvents(
  page: number,
  size: number = 20,
  excludeIds?: number[],
  revalidate?: number
): Promise<PageResponse<EventDto>> {
  let url = `/api/v1/events/archived?page=${page}&size=${size}`;
  if (excludeIds && excludeIds.length > 0) {
    url += `&excludeIds=${excludeIds.join(',')}`;
  }
  return apiFetch<PageResponse<EventDto>>(url, revalidate !== undefined ? { next: { revalidate } } : {});
}

export type FightDto = {
  id: number;
  eventId: number;
  fighter1Name: string | null;
  fighter2Name: string | null;
  weightClass: string | null;
  isMainEvent: boolean | null;
  fightOrder: number | null;
  status: string | null;
  resultWinner: string | null;
  resultMethod: string | null;
  resultRound: number | null;
  resultTime: string | null;
  currentRound: number | null;
  currentClock: string | null;
  liveStatus: string | null;
  apiSportsFightId?: number | null;
  fighter1ImageUrl?: string | null;
  fighter2ImageUrl?: string | null;
  resultMethodDetail?: string | null;
  resultScorecard?: string | null;
};

export type LeaderboardDto = {
  id: number;
  userId: number;
  username: string | null;
  totalPoints: number | null;
  correctPredictions: number | null;
  totalPredictions: number | null;
  currentStreak: number | null;
  bestStreak: number | null;
  lastUpdated: string | null;
  cosmeticGlowColor: string | null;
  cosmeticTitle: string | null;
  badges: BadgeDto[] | null;
};

export type BadgeDto = {
  id: number;
  badgeType: string;
  badgeLabel: string;
  awardedAt: string | null;
};

export async function getEventLeaderboard(eventId: number | string, revalidate?: number): Promise<LeaderboardDto[]> {
  return apiFetch<LeaderboardDto[]>(
    `/api/v1/leaderboard/event/${eventId}`,
    revalidate !== undefined ? { next: { revalidate } } : {}
  );
}

export async function getSeasonLeaderboard(seasonId: number | string, page: number = 0): Promise<LeaderboardDto[]> {
  return apiFetch<LeaderboardDto[]>(`/api/v1/leaderboard/season/${seasonId}?page=${page}`);
}

export async function getSeasonLeaderboardByName(seasonName: string, page: number = 0): Promise<LeaderboardDto[]> {
  return apiFetch<LeaderboardDto[]>(`/api/v1/leaderboard/season/name/${seasonName}?page=${page}`);
}

export type SeasonFilterDto = {
  id: number;
  name: string;
  active: boolean;
  championUserId: number | null;
  championUsername: string | null;
};

export type EventFilterDto = {
  id: number;
  name: string;
  eventDate: string | null;
  status: string | null;
};

export type LeaderboardFiltersDto = {
  seasons: SeasonFilterDto[];
  recentEvents: EventFilterDto[];
};

export async function getLeaderboardFilters(): Promise<LeaderboardFiltersDto> {
  return apiFetch<LeaderboardFiltersDto>('/api/v1/leaderboard/filters');
}

export type NotificationDto = {
  id: number;
  userId: number;
  type: string | null;
  message: string | null;
  read: boolean | null;
  link?: string | null;
  createdAt: string | null;
};

export type ForumThreadDto = {
  id: number;
  eventId: number | null;
  fightId: number | null;
  createdBy: number | null;
  title: string | null;
  createdAt: string | null;
};

export type ForumPostDto = {
  id: number;
  threadId: number | null;
  userId: number | null;
  username?: string | null;
  content: string | null;
  createdAt: string | null;
  updatedAt: string | null;
  isDeleted: boolean | null;
  cosmeticGlowColor?: string | null;
  cosmeticTitle?: string | null;
};

export type PredictionHistoryItemDto = {
  fightId: number;
  fighter1Name: string | null;
  fighter2Name: string | null;
  eventId: number | null;
  eventName: string | null;
  eventDate?: string | null;
  eventStatus?: string | null;
  fightStatus?: string | null;
  isMainEvent?: boolean | null;
  fightOrder?: number | null;
  predictedWinner: string | null;
  predictedMethod: string | null;
  predictedRound: number | null;
  resultWinner: string | null;
  resultMethod?: string | null;
  resultRound?: number | null;
  submittedAt: string | null;
  locked: boolean;
  pointsAwarded?: number | null;
  isWinnerCorrect?: boolean | null;
};

export type LeaderboardStatsDto = {
  rank: number | null;
  totalPoints: number;
  winRate: number;
  totalPredictions?: number;
  correctPredictions?: number;
};

export type SeasonStatsDto = {
  seasonId: number;
  seasonName: string;
  rank: number | null;
  totalPoints: number;
  winRate: number;
  totalPredictions: number;
  correctPredictions: number;
};

export type SeasonHistoryDto = {
  seasonId: number;
  seasonName: string;
  active: boolean;
  rank: number | null;
  totalPoints: number;
  winRate: number;
  totalPredictions: number;
  correctPredictions: number;
  bestStreak: number;
  badgeLabel?: string | null;
};

export type GlobalAccuracyDto = {
  aiAccuracy: number;
  communityAccuracy: number;
  totalAiFights: number;
  totalCommunityPredictions: number;
};

export async function getGlobalAccuracy(revalidate?: number): Promise<GlobalAccuracyDto> {
  return apiFetch<GlobalAccuracyDto>(
    "/api/v1/stats/global-accuracy",
    revalidate !== undefined ? { next: { revalidate } } : {}
  );
}

export type ProfileDto = {
  id: number;
  username: string | null;
  firstName: string | null;
  lastName: string | null;
  profileImageUrl: string | null;
  role: string | null;
  enabled: boolean;
  publicProfile: boolean;
  optOutEmailNotifications?: boolean;
  leaderboardStats?: LeaderboardStatsDto | null;
  currentSeasonStats?: SeasonStatsDto | null;
  seasonHistory?: SeasonHistoryDto[] | null;
  bestSeasonRank?: number | null;
  predictionHistory?: PredictionHistoryItemDto[] | null;
  cosmeticGlowColor?: string | null;
  cosmeticTitle?: string | null;
  badges?: BadgeDto[] | null;
};

export type UpdateProfileRequest = {
  firstName?: string;
  lastName?: string;
  profileImageUrl?: string;
  publicProfile?: boolean;
  optOutEmailNotifications?: boolean;
  cosmeticTitle?: string | null;
};

export type UserPredictionRequest = {
  fightId: number;
  predictedWinner: string;
  predictedMethod: string;
  predictedRound: number;
  optOutResultNotification?: boolean;
};

export type MlPredictionDto = {
  id: number;
  fightId: number | null;
  fighter1Name?: string | null;
  fighter2Name?: string | null;
  predictedWinner: string | null;
  confidenceScore: number | null;
  cachedAt: string | null;
};

export type CommunityVoteDto = {
  id: number;
  fightId: number;
  fighter1Votes: number | null;
  fighter2Votes: number | null;
  lastUpdated: string | null;
};

export type ScrapeLogDto = {
  id: number;
  startedAt: string | null;
  completedAt: string | null;
  eventsFound: number | null;
  fightsUpdated: number | null;
  status: string | null;
  errorMessage: string | null;
};

export type MergeEventsResultDto = {
  sourceEventId: number;
  targetEventId: number;
  targetEventName: string;
  targetEventDate: string | null;
  mergedFights: number;
  removedStaleFights: number;
  movedPredictions: number;
  skippedDuplicatePredictions: number;
  movedForumPosts: number;
};

export async function fetchAdminEvents(token: string): Promise<EventDto[]> {
  return apiFetch<EventDto[]>("/api/v1/events", {}, token);
}

export async function mergeDuplicateEvents(
  sourceEventId: number,
  targetEventId: number,
  token: string
): Promise<MergeEventsResultDto> {
  return apiFetch<MergeEventsResultDto>(
    "/api/v1/admin/events/merge",
    {
      method: "POST",
      body: JSON.stringify({ sourceEventId, targetEventId })
    },
    token
  );
}

export type ApiSportsStatusDto = {
  enabled: boolean;
  configured: boolean;
  planName: string | null;
  requestsCurrent: number | null;
  requestsLimit: number | null;
  requestsRemaining: number | null;
  minRemainingQuota: number;
  planBlocked: boolean;
  lastError: string | null;
};

export type ApiSportsEnrichResultDto = {
  eventsChecked: number;
  fightsUpdated: number;
  requestsRemaining: number | null;
  planBlocked: boolean;
  lastError: string | null;
};

export async function fetchApiSportsStatus(token: string): Promise<ApiSportsStatusDto> {
  return apiFetch<ApiSportsStatusDto>("/api/v1/admin/api-sports/status", {}, token);
}

export async function triggerApiSportsEnrich(token: string): Promise<ApiSportsEnrichResultDto> {
  return apiFetch<ApiSportsEnrichResultDto>("/api/v1/admin/api-sports/enrich", { method: "POST" }, token);
}

export type SyncFightersResultDto = {
  categoriesQueried: number;
  categoriesRemaining?: number;
  ufcFightersSynced: number;
  fightsBackfilled: number;
  requestsRemaining: number | null;
  planBlocked: boolean;
  lastError: string | null;
};

export type RankingsSyncResultDto = {
  championsSynced: number;
  interimChampionsSynced: number;
  rankedFightersSynced: number;
  p4pSynced: number;
  lastError: string | null;
};

export type FighterSummaryDto = {
  id: number;
  name: string;
  slug: string;
  nickname: string | null;
  photoUrl: string | null;
  category: string | null;
  stance: string | null;
  teamName: string | null;
  active: boolean | null;
  isChampion?: boolean | null;
  isInterimChampion?: boolean | null;
  championDivision?: string | null;
  rankedDivision?: string | null;
  divisionRank?: number | null;
  divisionRankTied?: boolean | null;
  p4pRank?: number | null;
  ufcWins: number;
  ufcLosses: number;
  ufcDraws: number;
};

export type FighterQuickDto = {
  name: string;
  slug: string;
  photoUrl: string | null;
  nickname: string | null;
  category: string | null;
  isChampion?: boolean | null;
  isInterimChampion?: boolean | null;
  championDivision?: string | null;
  rankedDivision?: string | null;
  divisionRank?: number | null;
  divisionRankTied?: boolean | null;
  p4pRank?: number | null;
};

export type FighterBoutDto = {
  fightId: number;
  eventId: number | null;
  eventName: string | null;
  eventDate: string | null;
  opponentName: string | null;
  opponentSlug: string | null;
  opponentImageUrl: string | null;
  weightClass: string | null;
  status: string | null;
  result: string;
  method: string | null;
  methodDetail: string | null;
  round: number | null;
  time: string | null;
  scorecard: string | null;
  isMainEvent: boolean | null;
};

export type FighterProfileDto = {
  id: number | null;
  apiSportsId: number | null;
  name: string;
  slug: string;
  nickname: string | null;
  photoUrl: string | null;
  height: string | null;
  weight: string | null;
  reach: string | null;
  stance: string | null;
  category: string | null;
  teamName: string | null;
  gender: string | null;
  active: boolean | null;
  isChampion?: boolean | null;
  isInterimChampion?: boolean | null;
  championDivision?: string | null;
  rankedDivision?: string | null;
  divisionRank?: number | null;
  divisionRankTied?: boolean | null;
  p4pRank?: number | null;
  ufcWins: number;
  ufcLosses: number;
  ufcDraws: number;
  ufcNoContests: number;
  winsByKo: number;
  winsBySubmission: number;
  winsByDecision: number;
  currentWinStreak: number;
  longestWinStreak: number;
  upcomingFight: FighterBoutDto | null;
  fightHistory: FighterBoutDto[];
};

export type FighterDirectoryPageDto = {
  content: FighterSummaryDto[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  last: boolean;
  categories: string[];
};

export function normalizeFighterName(name: string | null | undefined): string {
  if (!name) return "";
  const transliterated = name
    .replace(/ł/g, "l").replace(/Ł/g, "L")
    .replace(/ø/g, "o").replace(/Ø/g, "O")
    .replace(/đ/g, "d").replace(/Đ/g, "D")
    .replace(/ð/g, "d").replace(/Ð/g, "D")
    .replace(/þ/g, "th").replace(/Þ/g, "Th")
    .replace(/ß/g, "ss")
    .replace(/æ/g, "ae").replace(/Æ/g, "Ae")
    .replace(/œ/g, "oe").replace(/Œ/g, "Oe")
    .replace(/ı/g, "i").replace(/İ/g, "I");
  return transliterated
    .normalize("NFD")
    .replace(/[\u0300-\u036f]/g, "")
    .replace(/['’`]/g, "")
    .replace(/[^a-zA-Z0-9\s]/g, " ")
    .toLowerCase()
    .trim()
    .replace(/\s+/g, " ");
}

export function toFighterSlug(name: string | null | undefined): string {
  const normalized = normalizeFighterName(name);
  return normalized ? normalized.replace(/\s+/g, "-") : "unknown-fighter";
}

export type RankBadgeInfo = {
  label: string;
  title: string;
  variant: "champion" | "interim" | "ranked";
};

export function normalizeDivisionName(raw: string | null | undefined): string | null {
  if (!raw) return null;
  const lower = raw.trim().replace(/['’`]/g, "").toLowerCase().replace(/\s+/g, " ");
  if (lower.includes("catch weight") || lower.includes("catchweight") || lower.includes("open weight") || lower.includes("superfight")) {
    return null;
  }
  if (lower.includes("women") || lower.includes("strawweight")) {
    if (lower.includes("strawweight")) return "Women's Strawweight";
    if (lower.includes("flyweight")) return "Women's Flyweight";
    if (lower.includes("bantamweight")) return "Women's Bantamweight";
    if (lower.includes("featherweight")) return "Women's Featherweight";
  }
  if (lower.includes("light heavyweight")) return "Light Heavyweight";
  if (lower.includes("heavyweight")) return "Heavyweight";
  if (lower.includes("middleweight")) return "Middleweight";
  if (lower.includes("welterweight")) return "Welterweight";
  if (lower.includes("lightweight")) return "Lightweight";
  if (lower.includes("featherweight")) return "Featherweight";
  if (lower.includes("bantamweight")) return "Bantamweight";
  if (lower.includes("flyweight")) return "Flyweight";
  return null;
}

const DIVISION_ABBR: Record<string, string> = {
  Flyweight: "FLW",
  Bantamweight: "BW",
  Featherweight: "FW",
  Lightweight: "LW",
  Welterweight: "WW",
  Middleweight: "MW",
  "Light Heavyweight": "LHW",
  Heavyweight: "HW",
  "Women's Strawweight": "WSW",
  "Women's Flyweight": "WFLW",
  "Women's Bantamweight": "WBW",
  "Women's Featherweight": "WFW",
};

export function abbreviateDivision(division: string | null | undefined): string | null {
  const canonical = normalizeDivisionName(division);
  return canonical ? (DIVISION_ABBR[canonical] ?? null) : null;
}

export function formatRankBadge(
  meta: {
    isChampion?: boolean | null;
    isInterimChampion?: boolean | null;
    championDivision?: string | null;
    rankedDivision?: string | null;
    category?: string | null;
    divisionRank?: number | null;
    divisionRankTied?: boolean | null;
  } | null | undefined,
  contextDivision?: string | null,
  compact = true
): RankBadgeInfo | null {
  if (!meta) return null;
  const ctxCanon = normalizeDivisionName(contextDivision);
  const rankDiv = normalizeDivisionName(meta.championDivision || meta.rankedDivision || meta.category);
  const isCrossDivision = Boolean(ctxCanon && rankDiv && ctxCanon !== rankDiv);
  const divAbbr = isCrossDivision ? abbreviateDivision(rankDiv) : null;

  if (meta.isChampion) {
    const base = compact ? "C" : "Champion";
    return {
      label: divAbbr ? `${base} (${divAbbr})` : base,
      title: `UFC ${rankDiv ?? ""} Champion`.trim(),
      variant: "champion",
    };
  }
  if (meta.isInterimChampion) {
    const base = compact ? "IC" : "Interim";
    return {
      label: divAbbr ? `${base} (${divAbbr})` : base,
      title: `Interim ${rankDiv ?? ""} Champion`.trim(),
      variant: "interim",
    };
  }
  if (meta.divisionRank != null) {
    const rankStr = `#${meta.divisionRank}`;
    return {
      label: divAbbr ? `${rankStr} ${divAbbr}` : rankStr,
      title: `${rankStr} ${rankDiv ?? "Ranked"}`.trim(),
      variant: "ranked",
    };
  }
  return null;
}

export async function fetchFighterDirectory(params: {
  q?: string;
  category?: string;
  activeOnly?: boolean;
  championsOnly?: boolean;
  rankedOnly?: boolean;
  page?: number;
  size?: number;
}, revalidate?: number): Promise<FighterDirectoryPageDto> {
  const qs = new URLSearchParams();
  if (params.q) qs.set("q", params.q);
  if (params.category) qs.set("category", params.category);
  if (params.activeOnly) qs.set("activeOnly", "true");
  if (params.championsOnly) qs.set("championsOnly", "true");
  if (params.rankedOnly) qs.set("rankedOnly", "true");
  qs.set("page", String(params.page ?? 0));
  qs.set("size", String(params.size ?? 24));
  return apiFetch<FighterDirectoryPageDto>(
    `/api/v1/fighters/directory?${qs.toString()}`,
    revalidate !== undefined ? { next: { revalidate } } : {}
  );
}

export async function fetchFighterProfile(slug: string, revalidate?: number): Promise<FighterProfileDto> {
  return apiFetch<FighterProfileDto>(
    `/api/v1/fighters/profile/${encodeURIComponent(slug)}`,
    revalidate !== undefined ? { next: { revalidate } } : {}
  );
}

export async function fetchFighterPhotos(revalidate?: number): Promise<Record<string, FighterQuickDto>> {
  return apiFetch<Record<string, FighterQuickDto>>(
    "/api/v1/fighters/photos",
    revalidate !== undefined ? { next: { revalidate } } : {}
  );
}

export async function triggerSyncAllFighters(token: string): Promise<SyncFightersResultDto> {
  return apiFetch<SyncFightersResultDto>("/api/v1/admin/api-sports/sync-fighters", { method: "POST" }, token);
}

export async function triggerSyncUfcRankings(token: string): Promise<RankingsSyncResultDto> {
  return apiFetch<RankingsSyncResultDto>("/api/v1/admin/api-sports/sync-rankings", { method: "POST" }, token);
}

export type PhotoBackfillStatusDto = {
  started: boolean;
  running: boolean;
  totalMissing: number;
  checked: number;
  updated: number;
  lastError: string | null;
};

export async function triggerSyncAllUfcPhotos(token: string): Promise<PhotoBackfillStatusDto> {
  return apiFetch<PhotoBackfillStatusDto>("/api/v1/admin/api-sports/sync-ufc-photos", { method: "POST" }, token);
}

export type RecalculateLeaderboardsResultDto = {
  allTimeUsers: number;
  eventRows: number;
  seasonRows: number;
};

export async function triggerRecalculateLeaderboards(token: string): Promise<RecalculateLeaderboardsResultDto> {
  return apiFetch<RecalculateLeaderboardsResultDto>(
    "/api/v1/admin/rewards/recalculate-leaderboards",
    { method: "POST" },
    token
  );
}

export type AdminRoleDto = {
  id: number | null;
  name: string | null;
};

export type AdminUserDto = {
  id: number;
  firstName: string | null;
  lastName: string | null;
  username: string | null;
  email: string | null;
  profileImageUrl: string | null;
  role: AdminRoleDto | null;
  locked: boolean;
  enabled: boolean;
  bannedFromForumUntil?: string | null;
};

export function getEventDisplayStatus(event: EventDto, mainFightStatus?: string | null): string {
  if (!event.eventDate) return event.status ?? "UNKNOWN";
  const eventTime = new Date(event.eventDate).getTime();
  const now = Date.now();
  const hoursSinceStart = (now - eventTime) / (1000 * 60 * 60);

  if (hoursSinceStart < 0) return "UPCOMING";

  const effectiveStatus = mainFightStatus || event.status;

  if (effectiveStatus === "COMPLETED" || effectiveStatus === "CANCELED") {
    return "COMPLETED";
  }

  if (hoursSinceStart >= 0 && hoursSinceStart <= 12) {
    return "LIVE";
  }

  if (effectiveStatus === "UPCOMING") {
    return "UPCOMING";
  }

  return "COMPLETED";
}

export function formatEventDate(dateString: string | null): string | null {
  if (!dateString) return null;
  
  let normalizedDateString = dateString;
  if (normalizedDateString.length === 10) {
    normalizedDateString += "T00:00:00Z";
  } else if (!normalizedDateString.includes("Z") && !normalizedDateString.includes("+") && !normalizedDateString.match(/-\d\d:\d\d$/)) {
    normalizedDateString += "Z";
  }

  const d = new Date(normalizedDateString);
  if (isNaN(d.getTime())) return dateString;

  return d.toLocaleString(undefined, { dateStyle: "medium", timeStyle: "short" });
}