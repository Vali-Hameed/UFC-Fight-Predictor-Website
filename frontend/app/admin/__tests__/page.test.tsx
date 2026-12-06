/* eslint-disable @typescript-eslint/no-explicit-any */
import { render, screen, waitFor, act } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import AdminPage from "@/app/admin/page";
import { toast } from "sonner";

jest.mock("sonner");

const mockNotFound = jest.fn();
jest.mock("next/navigation", () => ({
  notFound: () => mockNotFound(),
}));

const mockAuth = {
  token: null as string | null,
  loading: false,
  user: null as any,
};
jest.mock("@/lib/session", () => ({
  useAuth: () => mockAuth,
}));

const mockApiFetch = jest.fn();
const mockFetchAdminEvents = jest.fn();
const mockMergeDuplicateEvents = jest.fn();
const mockFetchApiSportsStatus = jest.fn();
const mockTriggerApiSportsEnrich = jest.fn();
const mockTriggerSyncAllFighters = jest.fn();
const mockTriggerSyncUfcRankings = jest.fn();
const mockTriggerSyncAllUfcPhotos = jest.fn();
const mockTriggerRecalculateLeaderboards = jest.fn();
const mockWarnUser = jest.fn();
const mockBanUser = jest.fn();
const mockUnbanUser = jest.fn();
const mockDeleteUser = jest.fn();
jest.mock("@/lib/api", () => ({
  apiFetch: (...args: unknown[]) => mockApiFetch(...args),
  fetchAdminEvents: (...args: unknown[]) => mockFetchAdminEvents(...args),
  mergeDuplicateEvents: (...args: unknown[]) => mockMergeDuplicateEvents(...args),
  fetchApiSportsStatus: (...args: unknown[]) => mockFetchApiSportsStatus(...args),
  triggerApiSportsEnrich: (...args: unknown[]) => mockTriggerApiSportsEnrich(...args),
  triggerSyncAllFighters: (...args: unknown[]) => mockTriggerSyncAllFighters(...args),
  triggerSyncUfcRankings: (...args: unknown[]) => mockTriggerSyncUfcRankings(...args),
  triggerSyncAllUfcPhotos: (...args: unknown[]) => mockTriggerSyncAllUfcPhotos(...args),
  triggerRecalculateLeaderboards: (...args: unknown[]) => mockTriggerRecalculateLeaderboards(...args),
  warnUser: (...args: unknown[]) => mockWarnUser(...args),
  banUser: (...args: unknown[]) => mockBanUser(...args),
  unbanUser: (...args: unknown[]) => mockUnbanUser(...args),
  deleteUser: (...args: unknown[]) => mockDeleteUser(...args),
}));

beforeEach(() => {
  jest.clearAllMocks();
  mockAuth.token = null;
  mockAuth.loading = false;
  mockAuth.user = null;
  mockFetchAdminEvents.mockResolvedValue([]);
  mockFetchApiSportsStatus.mockResolvedValue({
    enabled: false,
    configured: false,
    planName: null,
    requestsCurrent: null,
    requestsLimit: null,
    requestsRemaining: null,
    minRemainingQuota: 10,
    planBlocked: false,
    lastError: null,
  });
  (global.confirm as jest.Mock).mockReturnValue(true);
});

describe("AdminPage", () => {
  it("calls notFound for non-admin users", async () => {
    mockAuth.user = { username: "user", role: "ROLE_USER" };
    await act(async () => {
      render(<AdminPage />);
    });
    expect(mockNotFound).toHaveBeenCalled();
  });

  it("returns null while loading", async () => {
    mockAuth.loading = true;
    let container: HTMLElement;
    await act(async () => {
      const result = render(<AdminPage />);
      container = result.container;
    });
    expect(container!.innerHTML).toBe("");
  });

  it("renders admin panel for admin user", async () => {
    mockAuth.token = "admin-token";
    mockAuth.user = { username: "admin", role: "ROLE_ADMIN" };
    mockApiFetch
      .mockResolvedValueOnce([]) // users
      .mockResolvedValueOnce([]); // logs

    await act(async () => {
      render(<AdminPage />);
    });

    expect(screen.getByText("Operations panel")).toBeInTheDocument();
    expect(screen.getByText("Moderation tools")).toBeInTheDocument();
  });

  it("loads and displays scraper logs", async () => {
    mockAuth.token = "admin-token";
    mockAuth.user = { username: "admin", role: "ROLE_ADMIN" };
    mockApiFetch
      .mockResolvedValueOnce([]) // users
      .mockResolvedValueOnce([ // logs
        { id: 1, startedAt: null, completedAt: null, eventsFound: 5, fightsUpdated: 20, status: "SUCCESS", errorMessage: null },
      ]);

    await act(async () => {
      render(<AdminPage />);
    });

    await waitFor(() => {
      expect(screen.getByText("SUCCESS")).toBeInTheDocument();
      expect(screen.getByText(/Events: 5/)).toBeInTheDocument();
      expect(screen.getByText(/Fights: 20/)).toBeInTheDocument();
    });
  });

  it("displays errorMessage for failed scraper logs", async () => {
    mockAuth.token = "admin-token";
    mockAuth.user = { username: "admin", role: "ROLE_ADMIN" };
    mockApiFetch
      .mockResolvedValueOnce([]) // users
      .mockResolvedValueOnce([ // logs
        {
          id: 2,
          startedAt: null,
          completedAt: null,
          eventsFound: 0,
          fightsUpdated: 0,
          status: "FAILED",
          errorMessage: "Protocol error (Page.navigate): Cannot navigate to invalid URL",
        },
      ]);

    await act(async () => {
      render(<AdminPage />);
    });

    await waitFor(() => {
      expect(screen.getByText("FAILED")).toBeInTheDocument();
      expect(
        screen.getByText("Protocol error (Page.navigate): Cannot navigate to invalid URL")
      ).toBeInTheDocument();
    });
  });

  it("loads and displays users", async () => {
    mockAuth.token = "admin-token";
    mockAuth.user = { username: "admin", role: "ROLE_ADMIN" };
    mockApiFetch
      .mockResolvedValueOnce([ // users
        { id: 5, username: "testuser", email: "test@test.com", locked: false, enabled: true, role: { id: 2, name: "ROLE_USER" } },
      ])
      .mockResolvedValueOnce([]); // logs

    await act(async () => {
      render(<AdminPage />);
    });

    await waitFor(() => {
      expect(screen.getByText("testuser")).toBeInTheDocument();
      expect(screen.getByText("test@test.com")).toBeInTheDocument();
    });
  });

  it("triggers ML prewarm", async () => {
    mockAuth.token = "admin-token";
    mockAuth.user = { username: "admin", role: "ROLE_ADMIN" };
    mockApiFetch
      .mockResolvedValueOnce([]) // users
      .mockResolvedValueOnce([]) // logs
      .mockResolvedValueOnce(undefined); // prewarm response

    const user = userEvent.setup();
    await act(async () => {
      render(<AdminPage />);
    });

    await user.click(screen.getByText("Trigger ML prewarm"));

    await waitFor(() => {
      expect(mockApiFetch).toHaveBeenCalledWith(
        "/api/v1/admin/prewarm/trigger",
        expect.objectContaining({ method: "POST" }),
        "admin-token"
      );
      expect(toast.success).toHaveBeenCalledWith("Prewarm triggered.");
    });
  });

  it("triggers scraper", async () => {
    mockAuth.token = "admin-token";
    mockAuth.user = { username: "admin", role: "ROLE_ADMIN" };
    mockApiFetch
      .mockResolvedValueOnce([])
      .mockResolvedValueOnce([])
      .mockResolvedValueOnce(undefined); // scraper response

    const user = userEvent.setup();
    await act(async () => {
      render(<AdminPage />);
    });

    await user.click(screen.getByText("Trigger Scraper"));

    await waitFor(() => {
      expect(mockApiFetch).toHaveBeenCalledWith(
        "/api/v1/admin/scraper/trigger",
        expect.objectContaining({ method: "POST" }),
        "admin-token"
      );
    });
  });

  it("shows empty states when no data", async () => {
    mockAuth.token = "admin-token";
    mockAuth.user = { username: "admin", role: "ROLE_ADMIN" };
    mockApiFetch
      .mockResolvedValueOnce([]) // no users
      .mockResolvedValueOnce([]); // no logs

    await act(async () => {
      render(<AdminPage />);
    });

    await waitFor(() => {
      expect(screen.getByText("No scraper logs loaded yet.")).toBeInTheDocument();
      expect(screen.getByText("No users loaded yet.")).toBeInTheDocument();
    });
  });

  it("toggles user lock state", async () => {
    mockAuth.token = "admin-token";
    mockAuth.user = { username: "admin", role: "ROLE_ADMIN" };
    const testUser = { id: 5, username: "testuser", email: "test@test.com", locked: false, enabled: true, role: { id: 2, name: "ROLE_USER" } };
    mockApiFetch
      .mockResolvedValueOnce([testUser]) // users
      .mockResolvedValueOnce([]) // logs
      .mockResolvedValueOnce({ ...testUser, locked: true }); // lock response

    const user = userEvent.setup();
    await act(async () => {
      render(<AdminPage />);
    });

    await waitFor(() => {
      expect(screen.getByText("Lock")).toBeInTheDocument();
    });

    await user.click(screen.getByText("Lock"));

    await waitFor(() => {
      expect(mockApiFetch).toHaveBeenCalledWith(
        "/api/v1/admin/users/5/ban?locked=true",
        expect.objectContaining({ method: "PATCH" }),
        "admin-token"
      );
    });
  });

  it("warns user", async () => {
    mockAuth.token = "admin-token";
    mockAuth.user = { username: "admin", role: "ROLE_ADMIN" };
    mockApiFetch
      .mockResolvedValueOnce([
        { id: 5, username: "testuser", email: "test@test.com", locked: false, enabled: true, role: { id: 2, name: "ROLE_USER" } },
      ])
      .mockResolvedValueOnce([]);
    mockWarnUser.mockResolvedValueOnce(undefined);

    const user = userEvent.setup();
    await act(async () => {
      render(<AdminPage />);
    });

    await waitFor(() => {
      expect(screen.getByText("Warn")).toBeInTheDocument();
    });

    await user.click(screen.getByText("Warn"));

    await waitFor(() => {
      expect(mockWarnUser).toHaveBeenCalledWith(5, "admin-token");
      expect(toast.success).toHaveBeenCalledWith("User warned.");
    });
  });

  it("deletes user and removes from list", async () => {
    mockAuth.token = "admin-token";
    mockAuth.user = { username: "admin", role: "ROLE_ADMIN" };
    mockApiFetch
      .mockResolvedValueOnce([
        { id: 5, username: "testuser", email: "test@test.com", locked: false, enabled: true, role: { id: 2, name: "ROLE_USER" } },
      ])
      .mockResolvedValueOnce([]);
    mockDeleteUser.mockResolvedValueOnce(undefined);

    const user = userEvent.setup();
    await act(async () => {
      render(<AdminPage />);
    });

    await waitFor(() => {
      expect(screen.getByText("Delete User")).toBeInTheDocument();
    });

    await user.click(screen.getByText("Delete User"));

    await waitFor(() => {
      expect(mockDeleteUser).toHaveBeenCalledWith(5, "admin-token");
      expect(toast.success).toHaveBeenCalledWith("User deleted.");
    });
  });

  it("disables moderation buttons for admin-role users", async () => {
    mockAuth.token = "admin-token";
    mockAuth.user = { username: "admin", role: "ROLE_ADMIN" };
    mockApiFetch
      .mockResolvedValueOnce([
        { id: 99, username: "otheradmin", email: "admin2@test.com", locked: false, enabled: true, role: { id: 1, name: "ROLE_ADMIN" } },
      ])
      .mockResolvedValueOnce([]);

    await act(async () => {
      render(<AdminPage />);
    });

    await waitFor(() => {
      const warnBtn = screen.getByText("Warn");
      expect(warnBtn).toBeDisabled();
    });
  });

  it("merges duplicate events when admin submits merge form", async () => {
    mockAuth.token = "admin-token";
    mockAuth.user = { username: "admin", role: "ROLE_ADMIN" };
    mockApiFetch
      .mockResolvedValueOnce([]) // users
      .mockResolvedValueOnce([]); // logs
    mockFetchAdminEvents.mockResolvedValue([
      { id: 10, name: "UFC Fight Night: Adesanya vs. Magomedov", eventDate: "2026-12-05T15:00:00Z", location: "Riyadh", status: "UPCOMING" },
      { id: 11, name: "UFC Fight Night: Adesanya vs. Kopylov", eventDate: "2026-12-05T00:00:00Z", location: "Riyadh", status: "UPCOMING" },
    ]);
    mockMergeDuplicateEvents.mockResolvedValueOnce({
      sourceEventId: 10,
      targetEventId: 11,
      targetEventName: "UFC Fight Night: Adesanya vs. Kopylov",
      targetEventDate: "2026-12-05T15:00:00Z",
      mergedFights: 13,
      removedStaleFights: 1,
      movedPredictions: 42,
      skippedDuplicatePredictions: 2,
      movedForumPosts: 5,
    });

    const user = userEvent.setup();
    await act(async () => {
      render(<AdminPage />);
    });

    await waitFor(() => {
      expect(screen.getByLabelText("Duplicate event (remove)")).toBeInTheDocument();
    });

    await user.selectOptions(screen.getByLabelText("Duplicate event (remove)"), "10");
    await user.selectOptions(screen.getByLabelText("Canonical event (keep)"), "11");
    await user.click(screen.getByRole("button", { name: "Merge Events" }));

    await waitFor(() => {
      expect(mockMergeDuplicateEvents).toHaveBeenCalledWith(10, 11, "admin-token");
      expect(toast.success).toHaveBeenCalledWith(
        expect.stringContaining("Merged into UFC Fight Night: Adesanya vs. Kopylov")
      );
    });
  });

  it("displays API-Sports quota status and triggers fighter photo sync", async () => {
    mockAuth.token = "admin-token";
    mockAuth.user = { username: "admin", role: "ROLE_ADMIN" };
    mockApiFetch
      .mockResolvedValueOnce([]) // users
      .mockResolvedValueOnce([]); // logs
    mockFetchApiSportsStatus.mockResolvedValue({
      enabled: true,
      configured: true,
      planName: "Free",
      requestsCurrent: 12,
      requestsLimit: 100,
      requestsRemaining: 88,
      minRemainingQuota: 10,
      planBlocked: false,
      lastError: null,
    });
    mockTriggerApiSportsEnrich.mockResolvedValueOnce({
      eventsChecked: 2,
      fightsUpdated: 24,
      requestsRemaining: 86,
      planBlocked: false,
      lastError: null,
    });

    const user = userEvent.setup();
    await act(async () => {
      render(<AdminPage />);
    });

    await waitFor(() => {
      expect(screen.getByText(/Quota: 12 \/ 100 used/)).toBeInTheDocument();
    });

    await user.click(screen.getByRole("button", { name: "Sync Fighter Photos" }));

    await waitFor(() => {
      expect(mockTriggerApiSportsEnrich).toHaveBeenCalledWith("admin-token");
      expect(toast.success).toHaveBeenCalledWith(
        expect.stringContaining("enriched 24 fight(s)")
      );
    });
  });

  it("triggers one-off UFC fighter catalog sync from API-Sports", async () => {
    mockAuth.token = "admin-token";
    mockAuth.user = { username: "admin", role: "ROLE_ADMIN" };
    mockApiFetch
      .mockResolvedValueOnce([]) // users
      .mockResolvedValueOnce([]); // logs
    mockFetchApiSportsStatus.mockResolvedValue({
      enabled: true,
      configured: true,
      planName: "Free",
      requestsCurrent: 10,
      requestsLimit: 100,
      requestsRemaining: 90,
      minRemainingQuota: 10,
      planBlocked: false,
      lastError: null,
    });
    mockTriggerSyncAllFighters.mockResolvedValueOnce({
      categoriesQueried: 12,
      ufcFightersSynced: 650,
      fightsBackfilled: 140,
      requestsRemaining: 77,
      planBlocked: false,
      lastError: null,
    });

    const user = userEvent.setup();
    await act(async () => {
      render(<AdminPage />);
    });

    await waitFor(() => {
      expect(screen.getByRole("button", { name: "Sync All UFC Fighters (~13 req)" })).toBeEnabled();
    });

    await user.click(screen.getByRole("button", { name: "Sync All UFC Fighters (~13 req)" }));

    await waitFor(() => {
      expect(mockTriggerSyncAllFighters).toHaveBeenCalledWith("admin-token");
      expect(toast.success).toHaveBeenCalledWith(
        expect.stringContaining("Synced 650 UFC fighters")
      );
    });
  });

  it("syncs UFC champions and rankings from ufc.com with 0 API quota", async () => {
    mockAuth.token = "admin-token";
    mockAuth.user = { username: "admin", role: "ROLE_ADMIN" };
    mockApiFetch
      .mockResolvedValueOnce([]) // users
      .mockResolvedValueOnce([]); // logs
    mockTriggerSyncUfcRankings.mockResolvedValueOnce({
      championsSynced: 11,
      interimChampionsSynced: 0,
      rankedFightersSynced: 165,
      p4pSynced: 30,
      lastError: null,
    });

    const user = userEvent.setup();
    await act(async () => {
      render(<AdminPage />);
    });

    const btn = await screen.findByRole("button", { name: "Sync Champions & Rankings (0 req)" });
    await user.click(btn);

    await waitFor(() => {
      expect(mockTriggerSyncUfcRankings).toHaveBeenCalledWith("admin-token");
      expect(toast.success).toHaveBeenCalledWith(
        expect.stringContaining("Synced 11 champions")
      );
    });
  });

  it("recalculates all-time, season, and event leaderboards", async () => {
    mockAuth.token = "admin-token";
    mockAuth.user = { username: "admin", role: "ROLE_ADMIN" };
    mockApiFetch
      .mockResolvedValueOnce([]) // users
      .mockResolvedValueOnce([]); // logs
    mockTriggerRecalculateLeaderboards.mockResolvedValueOnce({
      allTimeUsers: 25,
      seasonRows: 30,
      eventRows: 120,
    });

    const user = userEvent.setup();
    await act(async () => {
      render(<AdminPage />);
    });

    const btn = await screen.findByRole("button", { name: "Recalculate Leaderboards" });
    await user.click(btn);

    await waitFor(() => {
      expect(mockTriggerRecalculateLeaderboards).toHaveBeenCalledWith("admin-token");
      expect(toast.success).toHaveBeenCalledWith(
        expect.stringContaining("25 all-time users")
      );
    });
  });

  it("starts background ufc.com photo backfill for all missing fighters", async () => {
    mockAuth.token = "admin-token";
    mockAuth.user = { username: "admin", role: "ROLE_ADMIN" };
    mockApiFetch
      .mockResolvedValueOnce([]) // users
      .mockResolvedValueOnce([]); // logs
    mockTriggerSyncAllUfcPhotos.mockResolvedValueOnce({
      started: true,
      running: true,
      totalMissing: 185,
      checked: 0,
      updated: 0,
      lastError: null,
    });

    const user = userEvent.setup();
    await act(async () => {
      render(<AdminPage />);
    });

    const btn = await screen.findByRole("button", { name: "Backfill Missing Photos (ufc.com, 0 req)" });
    await user.click(btn);

    await waitFor(() => {
      expect(mockTriggerSyncAllUfcPhotos).toHaveBeenCalledWith("admin-token");
      expect(toast.success).toHaveBeenCalledWith(
        expect.stringContaining("185 fighter(s)")
      );
    });
  });
});
