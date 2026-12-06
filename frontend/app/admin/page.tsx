"use client";

import { ChangeEvent, FormEvent, useEffect, useState } from "react";
import { SectionCard } from "@/components/section-card";
import {
  AdminUserDto,
  apiFetch,
  ApiSportsStatusDto,
  EventDto,
  fetchAdminEvents,
  fetchApiSportsStatus,
  mergeDuplicateEvents,
  ScrapeLogDto,
  triggerApiSportsEnrich,
  triggerSyncAllFighters,
  triggerSyncUfcRankings,
  triggerSyncAllUfcPhotos,
  triggerRecalculateLeaderboards,
  warnUser,
  banUser,
  unbanUser,
  deleteUser,
  deleteScrapeLog,
  deleteScrapeLogsBatch,
  deleteAllScrapeLogs
} from "@/lib/api";
import { useAuth } from "@/lib/session";
import { notFound } from "next/navigation";
import { toast } from "sonner";

export default function AdminPage() {
  const { token, loading, user } = useAuth();
  const [logs, setLogs] = useState<ScrapeLogDto[]>([]);
  const [users, setUsers] = useState<AdminUserDto[]>([]);
  const [events, setEvents] = useState<EventDto[]>([]);
  const [sourceEventId, setSourceEventId] = useState<string>("");
  const [targetEventId, setTargetEventId] = useState<string>("");
  const [mergingEvents, setMergingEvents] = useState(false);
  const [apiSportsStatus, setApiSportsStatus] = useState<ApiSportsStatusDto | null>(null);
  const [enrichingApiSports, setEnrichingApiSports] = useState(false);
  const [syncingFighters, setSyncingFighters] = useState(false);
  const [syncingRankings, setSyncingRankings] = useState(false);
  const [syncingUfcPhotos, setSyncingUfcPhotos] = useState(false);
  const [recalculatingLeaderboards, setRecalculatingLeaderboards] = useState(false);
  const [roleDrafts, setRoleDrafts] = useState<Record<number, string>>({});
  const [selectedLogs, setSelectedLogs] = useState<Set<number>>(new Set());

  const loadApiSportsStatus = async () => {
    if (!token) return;
    const status = await fetchApiSportsStatus(token);
    setApiSportsStatus(status);
  };

  const loadEvents = async () => {
    if (!token) return;
    const items = await fetchAdminEvents(token);
    if (!Array.isArray(items)) return;
    const sorted = [...items].sort(
      (a, b) => new Date(b.eventDate || 0).getTime() - new Date(a.eventDate || 0).getTime()
    );
    setEvents(sorted);
  };



  const loadUsers = async () => {
    if (!token) return;
    const items = await apiFetch<AdminUserDto[]>("/api/v1/admin/users", {}, token);
    setUsers(items);
    setRoleDrafts(Object.fromEntries(items.map((item) => [item.id, item.role?.name ?? ""])));
  };

  const loadLogs = async () => {
    if (!token) return;
    const items = await apiFetch<ScrapeLogDto[]>("/api/v1/internal/scraper/logs", {}, token);
    setLogs(items);
  };

  useEffect(() => {
    if (!token) return;

    void loadUsers().catch(() => toast.error("Could not load users."));
    void loadLogs().catch(() => toast.error("Could not load scraper logs."));
    void loadEvents().catch(() => {});
    void loadApiSportsStatus().catch(() => {});

    const interval = setInterval(() => {
      void loadLogs().catch(() => {});
    }, 5000);

    return () => clearInterval(interval);
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [token]);

  const triggerPrewarm = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (!token) return;
    try {
      await apiFetch("/api/v1/admin/prewarm/trigger", { method: "POST" }, token);
      toast.success("Prewarm triggered.");
    } catch {
      toast.error("Could not trigger prewarm.");
    }
  };

  const handleRefreshApiSportsStatus = async () => {
    if (!token) return;
    try {
      const status = await fetchApiSportsStatus(token);
      setApiSportsStatus(status);
      toast.success("Refreshed API-Sports quota status.");
    } catch {
      toast.error("Could not load API-Sports status.");
    }
  };

  const handleSyncAllFighters = async () => {
    if (!token) return;
    if (!confirm("Sync all UFC fighter profiles & headshots from API-Sports (~13 API requests) and backfill all existing fight cards?")) {
      return;
    }
    setSyncingFighters(true);
    try {
      const res = await triggerSyncAllFighters(token);
      if (res.lastError && res.ufcFightersSynced === 0) {
        toast.error(res.lastError);
      } else {
        toast.success(
          `Synced ${res.ufcFightersSynced} UFC fighters across ${res.categoriesQueried} divisions and backfilled ${res.fightsBackfilled} fights.${res.categoriesRemaining ? ` ${res.categoriesRemaining} division(s) left — click again in 1 min.` : ""}${res.requestsRemaining != null ? ` Quota left: ${res.requestsRemaining}` : ""}`
        );
      }
      await loadApiSportsStatus().catch(() => {});
    } catch (error: any) {
      toast.error(error?.message || "Failed to sync UFC fighters.");
    } finally {
      setSyncingFighters(false);
    }
  };

  const handleSyncUfcRankings = async () => {
    if (!token) return;
    setSyncingRankings(true);
    try {
      const res = await triggerSyncUfcRankings(token);
      if (res.lastError) {
        toast.error(res.lastError);
      } else {
        toast.success(
          `Synced ${res.championsSynced} champions, ${res.rankedFightersSynced} ranked contenders, and ${res.p4pSynced} P4P rankings.`
        );
      }
    } catch (error: any) {
      toast.error(error?.message || "Failed to sync UFC rankings.");
    } finally {
      setSyncingRankings(false);
    }
  };

  const handleSyncAllUfcPhotos = async () => {
    if (!token) return;
    setSyncingUfcPhotos(true);
    try {
      const res = await triggerSyncAllUfcPhotos(token);
      if (res.lastError) {
        toast.error(res.lastError);
      } else if (res.totalMissing === 0 && !res.running) {
        toast.success("All fighters already have headshots!");
      } else if (res.started) {
        toast.success(
          `Started background ufc.com headshot backfill for ${res.totalMissing} fighter(s) (0 API quota). Click again to check progress.`
        );
      } else {
        toast.success(
          `Photo backfill in progress: ${res.checked}/${res.totalMissing} checked, ${res.updated} photos found.`
        );
      }
    } catch (error: any) {
      toast.error(error?.message || "Failed to start ufc.com photo backfill.");
    } finally {
      setSyncingUfcPhotos(false);
    }
  };

  const handleRecalculateLeaderboards = async () => {
    if (!token) return;
    setRecalculatingLeaderboards(true);
    try {
      const res = await triggerRecalculateLeaderboards(token);
      toast.success(
        `Recalculated leaderboards: ${res.allTimeUsers} all-time users, ${res.seasonRows} season rows, ${res.eventRows} event rows.`
      );
    } catch (error: any) {
      toast.error(error?.message || "Failed to recalculate leaderboards.");
    } finally {
      setRecalculatingLeaderboards(false);
    }
  };

  const handleEnrichApiSports = async () => {
    if (!token) return;
    setEnrichingApiSports(true);
    try {
      const res = await triggerApiSportsEnrich(token);
      if (res.planBlocked || res.lastError) {
        toast.error(res.lastError || "API-Sports plan restriction encountered.");
      } else {
        toast.success(
          `Checked ${res.eventsChecked} event(s), enriched ${res.fightsUpdated} fight(s).${res.requestsRemaining != null ? ` Quota left: ${res.requestsRemaining}` : ""}`
        );
      }
      await loadApiSportsStatus().catch(() => {});
    } catch (error: any) {
      toast.error(error?.message || "Failed to sync fighter photos from API-Sports.");
    } finally {
      setEnrichingApiSports(false);
    }
  };

  const handleMergeEvents = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (!token || !sourceEventId || !targetEventId) return;
    const srcId = Number(sourceEventId);
    const tgtId = Number(targetEventId);
    if (srcId === tgtId) {
      toast.error("Source and target events must be different.");
      return;
    }
    const src = events.find((e) => e.id === srcId);
    const tgt = events.find((e) => e.id === tgtId);
    const msg = `Merge "${src?.name ?? srcId}" into "${tgt?.name ?? tgtId}" and delete "${src?.name ?? srcId}"? Predictions and forum posts on matching fights will be migrated.`;
    if (!confirm(msg)) return;

    setMergingEvents(true);
    try {
      const res = await mergeDuplicateEvents(srcId, tgtId, token);
      toast.success(
        `Merged into ${res.targetEventName}: ${res.mergedFights} fights merged, ${res.movedPredictions} predictions & ${res.movedForumPosts} forum posts moved.`
      );
      setSourceEventId("");
      setTargetEventId("");
      await loadEvents();
    } catch (error: any) {
      toast.error(error?.message || "Failed to merge events.");
    } finally {
      setMergingEvents(false);
    }
  };

  const triggerScraper = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (!token) return;
    try {
      await apiFetch("/api/v1/admin/scraper/trigger", { method: "POST" }, token);
      toast.success("Scraper triggered successfully. This may take a few minutes.");
    } catch {
      toast.error("Could not trigger scraper. Check backend logs.");
    }
  };

  const saveRole = async (userId: number) => {
    if (!token) return;
    const role = roleDrafts[userId]?.trim();
    if (!role) {
      toast.error("Role cannot be empty.");
      return;
    }

    try {
      const updatedUser = await apiFetch<AdminUserDto>(
        `/api/v1/admin/users/${userId}/role`,
        {
          method: "PATCH",
          body: JSON.stringify({ role })
        },
        token
      );
      setUsers((current) => current.map((user) => (user.id === userId ? updatedUser : user)));
      toast.success(`Updated role for ${updatedUser.username ?? `user #${userId}`}.`);
    } catch {
      toast.error("Could not update role.");
    }
  };

  const toggleLock = async (userId: number, locked: boolean) => {
    if (!token) return;

    try {
      const updatedUser = await apiFetch<AdminUserDto>(
        `/api/v1/admin/users/${userId}/ban?locked=${locked}`,
        { method: "PATCH" },
        token
      );
      setUsers((current) => current.map((user) => (user.id === userId ? updatedUser : user)));
      toast.success(`${updatedUser.username ?? `user #${userId}`} ${locked ? "locked" : "unlocked"}.`);
    } catch {
      toast.error("Could not update lock state.");
    }
  };

  const handleWarn = async (userId: number) => {
    if (!token) return;
    if (confirm("Warn this user?")) {
      try {
        await warnUser(userId, token);
        toast.success("User warned.");
      } // eslint-disable-next-line @typescript-eslint/no-explicit-any
    catch (error: any) {
        toast.error(error.message || "Failed to warn user.");
      }
    }
  };

  const handleBan = async (userId: number, durationDays?: number) => {
    if (!token) return;
    const msg = durationDays ? `Ban user for ${durationDays} days?` : "Permanently ban this user?";
    if (confirm(msg)) {
      try {
        await banUser(userId, token, durationDays);
        await loadUsers();
        toast.success("User banned.");
      } // eslint-disable-next-line @typescript-eslint/no-explicit-any
    catch (error: any) {
        toast.error(error.message || "Failed to ban user.");
      }
    }
  };

  const handleUnban = async (userId: number) => {
    if (!token) return;
    if (confirm("Remove this user's forum ban?")) {
      try {
        await unbanUser(userId, token);
        await loadUsers();
        toast.success("User unbanned.");
      } // eslint-disable-next-line @typescript-eslint/no-explicit-any
    catch (error: any) {
        toast.error(error.message || "Failed to unban user.");
      }
    }
  };

  const handleDelete = async (userId: number) => {
    if (!token) return;
    if (confirm("Permanently delete this user? This cannot be undone.")) {
      try {
        await deleteUser(userId, token);
        setUsers((current) => current.filter((u) => u.id !== userId));
        toast.success("User deleted.");
      } // eslint-disable-next-line @typescript-eslint/no-explicit-any
    catch (error: any) {
        toast.error(error.message || "Failed to delete user.");
      }
    }
  };

  const handleDeleteLog = async (logId: number) => {
    if (!token) return;
    if (confirm("Delete this scraper log?")) {
      try {
        await deleteScrapeLog(logId, token);
        setLogs((current) => current.filter((l) => l.id !== logId));
        setSelectedLogs((current) => {
          const next = new Set(current);
          next.delete(logId);
          return next;
        });
        toast.success("Scraper log deleted.");
      } catch (error: any) {
        toast.error(error.message || "Failed to delete log.");
      }
    }
  };

  const handleDeleteSelectedLogs = async () => {
    if (!token || selectedLogs.size === 0) return;
    if (confirm(`Delete ${selectedLogs.size} selected logs?`)) {
      try {
        await deleteScrapeLogsBatch(Array.from(selectedLogs), token);
        setLogs((current) => current.filter((l) => !selectedLogs.has(l.id)));
        setSelectedLogs(new Set());
        toast.success("Selected logs deleted.");
      } catch (error: any) {
        toast.error(error.message || "Failed to delete selected logs.");
      }
    }
  };

  const handleDeleteAllLogs = async () => {
    if (!token) return;
    if (confirm("Permanently delete ALL scraper logs? This cannot be undone.")) {
      try {
        await deleteAllScrapeLogs(token);
        setLogs([]);
        setSelectedLogs(new Set());
        toast.success("All scraper logs deleted.");
      } catch (error: any) {
        toast.error(error.message || "Failed to delete all logs.");
      }
    }
  };

  const toggleLogSelection = (logId: number) => {
    setSelectedLogs((current) => {
      const next = new Set(current);
      if (next.has(logId)) {
        next.delete(logId);
      } else {
        next.add(logId);
      }
      return next;
    });
  };

  const toggleSelectAllLogs = () => {
    if (selectedLogs.size === logs.length) {
      setSelectedLogs(new Set());
    } else {
      setSelectedLogs(new Set(logs.map((l) => l.id)));
    }
  };

  const handleRoleChange = (userId: number, event: ChangeEvent<HTMLInputElement>) => {
    setRoleDrafts((current) => ({
      ...current,
      [userId]: event.target.value
    }));
  };

  if (!loading && (!user || user.role !== "ROLE_ADMIN")) {
    notFound();
  }

  if (loading) {
    return null;
  }

  return (
    <div className="mx-auto max-w-6xl px-4 py-10 sm:px-6 lg:px-8">
      <div className="space-y-6">
        <SectionCard eyebrow="Admin" title="Operations panel" description="Manage events, fights, scrape runs, predictions, and moderation.">
          {!token ? <div className="rounded-2xl border border-white/10 bg-white/5 p-4 text-sm text-white/70">Sign in as an admin to use this panel.</div> : null}
          <div className="mb-6 flex flex-wrap gap-4 items-center">
            <form onSubmit={triggerPrewarm}>
              <button className="rounded-2xl bg-accent px-4 py-3 text-sm font-semibold text-white">Trigger ML prewarm</button>
            </form>
            <form onSubmit={triggerScraper}>
              <button className="rounded-2xl bg-accent px-4 py-3 text-sm font-semibold text-white">Trigger Scraper</button>
            </form>
            <button
              type="button"
              onClick={handleRecalculateLeaderboards}
              disabled={recalculatingLeaderboards}
              className="rounded-2xl border border-gold/40 bg-gold/15 px-4 py-3 text-sm font-semibold text-gold transition hover:bg-gold/25 disabled:opacity-40 disabled:cursor-not-allowed"
            >
              {recalculatingLeaderboards ? "Recalculating..." : "Recalculate Leaderboards"}
            </button>
            {logs.length > 0 && (
              <div className="flex gap-2 ml-auto">
                <button
                  type="button"
                  onClick={toggleSelectAllLogs}
                  className="rounded-xl border border-white/10 bg-white/5 px-4 py-2 text-sm font-semibold text-white transition hover:bg-white/10"
                >
                  {selectedLogs.size === logs.length ? "Deselect All" : "Select All"}
                </button>
                <button
                  type="button"
                  onClick={handleDeleteSelectedLogs}
                  disabled={selectedLogs.size === 0}
                  className="rounded-xl bg-red-500/20 px-4 py-2 text-sm font-semibold text-red-400 transition hover:bg-red-500/40 disabled:opacity-30 disabled:cursor-not-allowed"
                >
                  Delete Selected ({selectedLogs.size})
                </button>
                <button
                  type="button"
                  onClick={handleDeleteAllLogs}
                  className="rounded-xl bg-red-900/40 px-4 py-2 text-sm font-semibold text-red-500 transition hover:bg-red-900/60"
                >
                  Delete All
                </button>
              </div>
            )}
          </div>
          <div className="space-y-3">
            {logs.map((log) => (
              <div key={log.id} className="rounded-2xl border border-white/10 bg-white/5 p-4 text-sm text-white/75 flex items-center gap-4">
                <input
                  type="checkbox"
                  checked={selectedLogs.has(log.id)}
                  onChange={() => toggleLogSelection(log.id)}
                  className="w-5 h-5 rounded border-white/20 bg-white/5 accent-accent cursor-pointer"
                />
                <div className="flex-1 min-w-0">
                  <div className={`font-semibold ${log.status === "FAILED" ? "text-red-400" : "text-white"}`}>{log.status}</div>
                  {log.startedAt && <div className="text-xs text-white/50 mt-0.5">Started: {new Date(log.startedAt).toLocaleString()}</div>}
                  {log.completedAt && <div className="text-xs text-white/50">Completed: {new Date(log.completedAt).toLocaleString()}</div>}
                  <div className="mt-1 text-white/55">Events: {log.eventsFound ?? 0} • Fights: {log.fightsUpdated ?? 0}</div>
                  {log.errorMessage && (
                    <div className="mt-2 rounded-xl border border-red-500/30 bg-red-500/10 p-2.5 font-mono text-xs text-red-300 whitespace-pre-wrap break-words">
                      {log.errorMessage}
                    </div>
                  )}
                </div>
                <button
                  type="button"
                  onClick={() => handleDeleteLog(log.id)}
                  className="rounded bg-red-500/20 px-3 py-1.5 text-xs text-red-400 hover:bg-red-500/40 transition shrink-0"
                >
                  Delete
                </button>
              </div>
            ))}
            {logs.length === 0 ? <div className="rounded-2xl border border-white/10 bg-white/5 p-4 text-sm text-white/70">No scraper logs loaded yet.</div> : null}
          </div>

          <div className="mt-8 border-t border-white/10 pt-6">
            <h3 className="text-sm font-semibold uppercase tracking-[0.2em] text-gold">Merge duplicate events</h3>
            <p className="mt-1 text-xs text-white/60">
              Combine a stale/renamed duplicate event into the canonical event. Matching fight predictions, forum posts, and non-midnight start times are preserved before the duplicate is removed.
            </p>
            <form onSubmit={handleMergeEvents} className="mt-4 grid gap-3 sm:grid-cols-3 items-end">
              <div>
                <label htmlFor="merge-source-event" className="block text-xs text-white/60 mb-1">
                  Duplicate event (remove)
                </label>
                <select
                  id="merge-source-event"
                  value={sourceEventId}
                  onChange={(e) => setSourceEventId(e.target.value)}
                  className="w-full rounded-xl border border-white/15 bg-black/40 px-3 py-2.5 text-sm text-white"
                >
                  <option value="">Select stale duplicate...</option>
                  {events.slice(0, 30).map((ev) => (
                    <option key={ev.id} value={ev.id}>
                      {ev.name} ({ev.eventDate ? new Date(ev.eventDate).toLocaleString() : "No date"}) [{ev.status}]
                    </option>
                  ))}
                </select>
              </div>
              <div>
                <label htmlFor="merge-target-event" className="block text-xs text-white/60 mb-1">
                  Canonical event (keep)
                </label>
                <select
                  id="merge-target-event"
                  value={targetEventId}
                  onChange={(e) => setTargetEventId(e.target.value)}
                  className="w-full rounded-xl border border-white/15 bg-black/40 px-3 py-2.5 text-sm text-white"
                >
                  <option value="">Select event to keep...</option>
                  {events.slice(0, 30).map((ev) => (
                    <option key={ev.id} value={ev.id}>
                      {ev.name} ({ev.eventDate ? new Date(ev.eventDate).toLocaleString() : "No date"}) [{ev.status}]
                    </option>
                  ))}
                </select>
              </div>
              <button
                type="submit"
                disabled={!sourceEventId || !targetEventId || mergingEvents}
                className="rounded-xl bg-amber-500/20 border border-amber-500/40 px-4 py-2.5 text-sm font-semibold text-amber-300 transition hover:bg-amber-500/30 disabled:opacity-30 disabled:cursor-not-allowed"
              >
                {mergingEvents ? "Merging..." : "Merge Events"}
              </button>
            </form>
          </div>

          <div className="mt-8 border-t border-white/10 pt-6">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div>
                <h3 className="text-sm font-semibold uppercase tracking-[0.2em] text-gold">API-Sports MMA</h3>
                <p className="mt-1 text-xs text-white/60">
                  Tier-2 live fallback (5-min poll) &amp; fighter headshots / judges&apos; scorecards. Quota status check costs 0 requests.
                </p>
              </div>
              <div className="flex flex-wrap gap-2">
                <button
                  type="button"
                  onClick={handleRefreshApiSportsStatus}
                  className="rounded-xl border border-white/15 bg-white/5 px-3.5 py-2 text-xs font-semibold text-white transition hover:bg-white/10"
                >
                  Refresh Quota
                </button>
                <button
                  type="button"
                  onClick={handleEnrichApiSports}
                  disabled={enrichingApiSports || !apiSportsStatus?.configured}
                  className="rounded-xl bg-accent/80 px-3.5 py-2 text-xs font-semibold text-white transition hover:bg-accent disabled:opacity-30 disabled:cursor-not-allowed"
                >
                  {enrichingApiSports ? "Syncing..." : "Sync Fighter Photos"}
                </button>
                <button
                  type="button"
                  onClick={handleSyncAllFighters}
                  disabled={syncingFighters || !apiSportsStatus?.configured}
                  className="rounded-xl border border-gold/40 bg-gold/15 px-3.5 py-2 text-xs font-semibold text-gold transition hover:bg-gold/25 disabled:opacity-30 disabled:cursor-not-allowed"
                >
                  {syncingFighters ? "Syncing Roster..." : "Sync All UFC Fighters (~13 req)"}
                </button>
                <button
                  type="button"
                  onClick={handleSyncUfcRankings}
                  disabled={syncingRankings}
                  className="rounded-xl border border-emerald-400/40 bg-emerald-500/15 px-3.5 py-2 text-xs font-semibold text-emerald-300 transition hover:bg-emerald-500/25 disabled:opacity-30 disabled:cursor-not-allowed"
                >
                  {syncingRankings ? "Syncing Rankings..." : "Sync Champions & Rankings (0 req)"}
                </button>
                <button
                  type="button"
                  onClick={handleSyncAllUfcPhotos}
                  disabled={syncingUfcPhotos}
                  className="rounded-xl border border-sky-400/40 bg-sky-500/15 px-3.5 py-2 text-xs font-semibold text-sky-300 transition hover:bg-sky-500/25 disabled:opacity-30 disabled:cursor-not-allowed"
                >
                  {syncingUfcPhotos ? "Starting..." : "Backfill Missing Photos (ufc.com, 0 req)"}
                </button>
              </div>
            </div>
            {apiSportsStatus && (
              <div className="mt-3 rounded-2xl border border-white/10 bg-white/5 p-4 text-xs text-white/75 space-y-1.5">
                <div className="flex flex-wrap items-center gap-2">
                  <span
                    className={`rounded-full px-2.5 py-0.5 font-semibold ${
                      apiSportsStatus.planBlocked
                        ? "bg-red-500/20 text-red-300"
                        : apiSportsStatus.enabled && apiSportsStatus.configured
                        ? "bg-emerald-500/20 text-emerald-300"
                        : "bg-white/10 text-white/60"
                    }`}
                  >
                    {apiSportsStatus.planBlocked
                      ? "Plan Restricted"
                      : apiSportsStatus.enabled && apiSportsStatus.configured
                      ? "Enabled"
                      : apiSportsStatus.configured
                      ? "Key Set (Disabled)"
                      : "Not Configured"}
                  </span>
                  {apiSportsStatus.planName && <span className="text-white/60">Plan: {apiSportsStatus.planName}</span>}
                  {apiSportsStatus.requestsLimit != null && (
                    <span className="text-white/80 font-medium">
                      Quota: {apiSportsStatus.requestsCurrent ?? 0} / {apiSportsStatus.requestsLimit} used
                      {apiSportsStatus.requestsRemaining != null ? ` (${apiSportsStatus.requestsRemaining} remaining)` : ""}
                    </span>
                  )}
                </div>
                {apiSportsStatus.lastError && (
                  <div className="rounded-xl border border-red-500/30 bg-red-500/10 p-2 font-mono text-red-300 whitespace-pre-wrap break-words">
                    {apiSportsStatus.lastError}
                  </div>
                )}
              </div>
            )}
          </div>
        </SectionCard>

        <SectionCard eyebrow="Users" title="Moderation tools" description="Inspect accounts, adjust roles, and lock or unlock users.">
          {!token ? (
            <div className="rounded-2xl border border-white/10 bg-white/5 p-4 text-sm text-white/70">Sign in as an admin to manage users.</div>
          ) : (
            <div className="space-y-3">
              {users.map((user) => (
                <div key={user.id} className="rounded-2xl border border-white/10 bg-white/5 p-4">
                  <div className="flex flex-wrap items-start justify-between gap-4">
                    <div>
                      <p className="text-xs uppercase tracking-[0.3em] text-gold">User #{user.id}</p>
                      <h3 className="mt-2 text-lg font-semibold text-white">{user.username ?? "Unknown user"}</h3>
                      <p className="mt-1 text-sm text-white/55">{user.email ?? "No email"}</p>
                      <p className="mt-1 text-xs text-white/45">
                        {user.locked ? "Locked" : "Unlocked"} • {user.enabled ? "Enabled" : "Disabled"}
                      </p>
                    </div>
                    <button
                      type="button"
                      onClick={() => void toggleLock(user.id, !user.locked)}
                      disabled={user.role?.name === "ROLE_ADMIN"}
                      className="rounded-2xl border border-white/10 bg-bg/70 px-4 py-2 text-sm text-white/80 transition hover:bg-white/10 disabled:cursor-not-allowed disabled:opacity-30"
                    >
                      {user.locked ? "Unlock" : "Lock"}
                    </button>
                  </div>

                  <div className="mt-4 flex flex-wrap gap-2 pt-4 border-t border-white/5">
                    <button
                      type="button"
                      onClick={() => handleWarn(user.id)}
                      disabled={user.role?.name === "ROLE_ADMIN"}
                      className="rounded bg-yellow-500/20 px-3 py-1.5 text-xs text-yellow-400 hover:bg-yellow-500/40 transition disabled:opacity-30 disabled:cursor-not-allowed"
                    >
                      Warn
                    </button>
                    <button
                      type="button"
                      onClick={() => handleBan(user.id, 7)}
                      disabled={user.role?.name === "ROLE_ADMIN"}
                      className="rounded bg-orange-500/20 px-3 py-1.5 text-xs text-orange-400 hover:bg-orange-500/40 transition disabled:opacity-30 disabled:cursor-not-allowed"
                    >
                      Ban 7d
                    </button>
                    <button
                      type="button"
                      onClick={() => handleBan(user.id)}
                      disabled={user.role?.name === "ROLE_ADMIN"}
                      className="rounded bg-red-900/40 px-3 py-1.5 text-xs text-red-500 hover:bg-red-900/60 transition disabled:opacity-30 disabled:cursor-not-allowed"
                    >
                      Ban Perm
                    </button>
                    {user.bannedFromForumUntil && new Date(user.bannedFromForumUntil).getTime() > Date.now() && (
                      <button
                        type="button"
                        onClick={() => handleUnban(user.id)}
                        disabled={user.role?.name === "ROLE_ADMIN"}
                        className="rounded bg-green-500/20 px-3 py-1.5 text-xs text-green-400 hover:bg-green-500/40 transition disabled:opacity-30 disabled:cursor-not-allowed"
                      >
                        Unban
                      </button>
                    )}
                    <button
                      type="button"
                      onClick={() => handleDelete(user.id)}
                      disabled={user.role?.name === "ROLE_ADMIN"}
                      className="rounded bg-red-500/20 px-3 py-1.5 text-xs text-red-400 hover:bg-red-500/40 transition disabled:opacity-30 disabled:cursor-not-allowed ml-auto"
                    >
                      Delete User
                    </button>
                  </div>

                  <div className="mt-4 grid gap-3 md:grid-cols-[1fr_auto] md:items-end">
                    <label className="space-y-2 text-sm text-white/70">
                      <span>Role</span>
                      <input
                        value={roleDrafts[user.id] ?? user.role?.name ?? ""}
                        onChange={(event) => handleRoleChange(user.id, event)}
                        disabled={user.role?.name === "ROLE_ADMIN"}
                        className="w-full rounded-2xl border border-white/10 bg-bg/70 px-4 py-3 text-white outline-none placeholder:text-white/35 disabled:cursor-not-allowed disabled:opacity-50"
                        placeholder="ROLE_USER"
                      />
                    </label>
                    <button
                      type="button"
                      onClick={() => void saveRole(user.id)}
                      disabled={user.role?.name === "ROLE_ADMIN"}
                      className="rounded-2xl bg-accent px-4 py-3 text-sm font-semibold text-white disabled:cursor-not-allowed disabled:opacity-50"
                    >
                      Save role
                    </button>
                  </div>
                </div>
              ))}
              {users.length === 0 ? <div className="rounded-2xl border border-white/10 bg-white/5 p-4 text-sm text-white/70">No users loaded yet.</div> : null}
            </div>
          )}
        </SectionCard>
      </div>
    </div>
  );
}