package com.valihameed.ufcfightpredictor.scraper;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.valihameed.ufcfightpredictor.fighters.FighterService;
import com.valihameed.ufcfightpredictor.models.Event;
import com.valihameed.ufcfightpredictor.models.Fight;
import com.valihameed.ufcfightpredictor.repository.EventRepository;
import com.valihameed.ufcfightpredictor.repository.FightRepository;
import com.valihameed.ufcfightpredictor.results.ResultProcessingService;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriUtils;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
@Service
public class ApiSportsMmaService {

    private static final int MAX_DAILY_ENRICH_EVENTS = 3;
    // Stay strictly under API-Sports Free Plan 10 req/min limit (1 /categories + up to 8 division calls = 9 req/click)
    private static final int MAX_CATEGORIES_PER_SYNC_RUN = 8;
    // Any UFC division with fewer than this many rows is treated as not yet fully synced
    private static final int MIN_POPULATED_CATEGORY_COUNT = 15;
    private static final Set<String> UFC_CATEGORIES = Set.of(
            "flyweight",
            "bantamweight",
            "featherweight",
            "lightweight",
            "welterweight",
            "middleweight",
            "light heavyweight",
            "heavyweight",
            "womens strawweight",
            "womens flyweight",
            "womens bantamweight",
            "womens featherweight"
    );

    private final EventRepository eventRepository;
    private final FightRepository fightRepository;
    private final RestTemplate apiSportsRestTemplate;
    private final ObjectMapper objectMapper;
    private final ResultProcessingService resultProcessingService;
    private final FighterService fighterService;

    private final boolean enabled;
    private final String apiKey;
    private final String baseUrl;
    private final int minRemainingQuota;
    private final long livePollIntervalMs;
    private final int enrichLookaheadDays;

    // --- Quota & resilience state (auto-resets at 00:00 UTC) ---
    private LocalDate quotaDateUtc = LocalDate.now(ZoneOffset.UTC);
    private Integer requestsLimit;
    private Integer requestsRemaining;
    private Integer requestsCurrent;
    private String planName;
    private boolean planBlocked = false;
    private String lastError;
    private long lastLivePollSuccessEpochMs = 0;
    private final AtomicBoolean fighterSyncRunning = new AtomicBoolean(false);

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ApiSportsStatusDto {
        private boolean enabled;
        private boolean configured;
        private String planName;
        private Integer requestsCurrent;
        private Integer requestsLimit;
        private Integer requestsRemaining;
        private int minRemainingQuota;
        private boolean planBlocked;
        private String lastError;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class EnrichResultDto {
        private int eventsChecked;
        private int fightsUpdated;
        private Integer requestsRemaining;
        private boolean planBlocked;
        private String lastError;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SyncFightersResultDto {
        private int categoriesQueried;
        private int categoriesRemaining;
        private int ufcFightersSynced;
        private int fightsBackfilled;
        private Integer requestsRemaining;
        private boolean planBlocked;
        private String lastError;
    }

    @Autowired
    public ApiSportsMmaService(
            EventRepository eventRepository,
            FightRepository fightRepository,
            @Qualifier("apiSportsRestTemplate") RestTemplate apiSportsRestTemplate,
            ObjectMapper objectMapper,
            ResultProcessingService resultProcessingService,
            FighterService fighterService,
            @Value("${api-sports.enabled:false}") boolean enabled,
            @Value("${api-sports.api-key:}") String apiKey,
            @Value("${api-sports.base-url:https://v1.mma.api-sports.io}") String baseUrl,
            @Value("${api-sports.min-remaining-quota:10}") int minRemainingQuota,
            @Value("${api-sports.live-poll-interval-ms:300000}") long livePollIntervalMs,
            @Value("${api-sports.enrich-lookahead-days:1}") int enrichLookaheadDays) {
        this.eventRepository = eventRepository;
        this.fightRepository = fightRepository;
        this.apiSportsRestTemplate = apiSportsRestTemplate;
        this.objectMapper = objectMapper;
        this.resultProcessingService = resultProcessingService;
        this.fighterService = fighterService;
        this.enabled = enabled;
        this.apiKey = apiKey != null ? apiKey.trim() : "";
        this.baseUrl = baseUrl != null ? baseUrl.replaceAll("/+$", "") : "https://v1.mma.api-sports.io";
        this.minRemainingQuota = minRemainingQuota;
        this.livePollIntervalMs = livePollIntervalMs;
        this.enrichLookaheadDays = Math.max(0, enrichLookaheadDays);
    }

    ApiSportsMmaService(
            EventRepository eventRepository,
            FightRepository fightRepository,
            RestTemplate apiSportsRestTemplate,
            ObjectMapper objectMapper,
            ResultProcessingService resultProcessingService,
            boolean enabled,
            String apiKey,
            String baseUrl,
            int minRemainingQuota,
            long livePollIntervalMs) {
        this(eventRepository, fightRepository, apiSportsRestTemplate, objectMapper, resultProcessingService, null,
                enabled, apiKey, baseUrl, minRemainingQuota, livePollIntervalMs, 1);
    }

    ApiSportsMmaService(
            EventRepository eventRepository,
            FightRepository fightRepository,
            RestTemplate apiSportsRestTemplate,
            ObjectMapper objectMapper,
            ResultProcessingService resultProcessingService,
            FighterService fighterService,
            boolean enabled,
            String apiKey,
            String baseUrl,
            int minRemainingQuota,
            long livePollIntervalMs) {
        this(eventRepository, fightRepository, apiSportsRestTemplate, objectMapper, resultProcessingService, fighterService,
                enabled, apiKey, baseUrl, minRemainingQuota, livePollIntervalMs, 1);
    }

    private void resetDailyStateIfNewUtcDay() {
        LocalDate todayUtc = LocalDate.now(ZoneOffset.UTC);
        if (!todayUtc.equals(quotaDateUtc)) {
            quotaDateUtc = todayUtc;
            requestsRemaining = null;
            requestsCurrent = null;
            planBlocked = false;
            lastError = null;
            lastLivePollSuccessEpochMs = 0;
        }
    }

    public boolean isConfigured() {
        return !apiKey.isBlank();
    }

    public boolean isAvailableForLivePolling() {
        resetDailyStateIfNewUtcDay();
        if (!enabled || !isConfigured() || planBlocked) {
            return false;
        }
        return requestsRemaining == null || requestsRemaining >= minRemainingQuota;
    }

    /**
     * Checks API-Sports account status & quota via GET /status (does NOT count toward daily 100-req quota).
     */
    public ApiSportsStatusDto getStatus() {
        resetDailyStateIfNewUtcDay();
        if (isConfigured()) {
            try {
                ResponseEntity<String> resp = apiSportsRestTemplate.getForEntity(baseUrl + "/status", String.class);
                updateQuotaFromHeaders(resp.getHeaders());
                if (resp.getBody() != null && !resp.getBody().isBlank()) {
                    JsonNode root = objectMapper.readTree(resp.getBody());
                    JsonNode responseNode = root.path("response");
                    JsonNode sub = responseNode.path("subscription");
                    if (!sub.isMissingNode() && !sub.isNull()) {
                        String p = sub.path("plan").asText("");
                        if (!p.isBlank()) {
                            planName = p;
                        }
                    }
                    JsonNode req = responseNode.path("requests");
                    if (!req.isMissingNode() && !req.isNull()) {
                        if (req.has("current") && !req.get("current").isNull()) {
                            requestsCurrent = req.get("current").asInt();
                        }
                        if (req.has("limit_day") && !req.get("limit_day").isNull()) {
                            requestsLimit = req.get("limit_day").asInt();
                        }
                        if (requestsLimit != null && requestsCurrent != null) {
                            requestsRemaining = Math.max(0, requestsLimit - requestsCurrent);
                        }
                    }
                    checkAndRecordApiErrors(root);
                }
            } catch (Exception e) {
                lastError = "Status check failed: " + e.getMessage();
                log.warn("API-Sports /status check failed: {}", e.getMessage());
            }
        }

        return ApiSportsStatusDto.builder()
                .enabled(enabled)
                .configured(isConfigured())
                .planName(planName)
                .requestsCurrent(requestsCurrent)
                .requestsLimit(requestsLimit)
                .requestsRemaining(requestsRemaining)
                .minRemainingQuota(minRemainingQuota)
                .planBlocked(planBlocked)
                .lastError(lastError)
                .build();
    }

    /**
     * Tier-2 live event poller called by EspnLiveScraperService when ESPN is unavailable.
     *
     * @return true if API-Sports handled the live poll (or is within its 5-minute throttle window after a successful poll);
     *         false if unavailable, quota-exhausted, plan-restricted, or failed — signalling caller to fall back to Tier 3.
     */
    public boolean pollLiveEvents(List<Event> liveEvents) {
        resetDailyStateIfNewUtcDay();
        if (!isAvailableForLivePolling() || liveEvents == null || liveEvents.isEmpty()) {
            return false;
        }

        long now = System.currentTimeMillis();
        if (lastLivePollSuccessEpochMs > 0 && (now - lastLivePollSuccessEpochMs) < livePollIntervalMs) {
            return true; // Still inside 5-min throttle window after a healthy API-Sports poll
        }

        // Always query each live event's start UTC date first (1 call per 5 min keeps us under 100 req/day)
        Set<LocalDate> primaryDates = new LinkedHashSet<>();
        OffsetDateTime nowUtc = OffsetDateTime.now(ZoneOffset.UTC);
        LocalDate maxAllowedDate = nowUtc.toLocalDate().plusDays(1);
        for (Event ev : liveEvents) {
            if (ev.getEventDate() != null) {
                primaryDates.add(ev.getEventDate().withOffsetSameInstant(ZoneOffset.UTC).toLocalDate());
            }
        }
        if (primaryDates.isEmpty()) {
            primaryDates.add(nowUtc.toLocalDate());
        }

        List<JsonNode> allApiFights = new ArrayList<>();
        Set<LocalDate> queriedDates = new HashSet<>();
        for (LocalDate date : primaryDates) {
            if (!isAvailableForLivePolling()) {
                return false;
            }
            queriedDates.add(date);
            JsonNode root = fetchJson("/fights?date=" + date);
            if (root == null) {
                return false;
            }
            JsonNode respArray = root.path("response");
            if (respArray.isArray()) {
                for (JsonNode fNode : respArray) {
                    allApiFights.add(fNode);
                }
            }
        }

        // Only query startDate + 1 if any live event has unresolved fights missing from primaryDates (e.g. post-midnight US PPV main card)
        for (Event ev : liveEvents) {
            if (ev.getEventDate() == null) continue;
            LocalDate nextDate = ev.getEventDate().withOffsetSameInstant(ZoneOffset.UTC).toLocalDate().plusDays(1);
            if (nextDate.isAfter(maxAllowedDate) || queriedDates.contains(nextDate)) continue;
            List<Fight> dbFights = fightRepository.findByEventIdOrderByFightOrderAsc(ev.getId());
            boolean hasUnmatchedUnresolved = dbFights.stream()
                    .filter(f -> !"COMPLETED".equals(f.getStatus()) && !"CANCELED".equals(f.getStatus()))
                    .anyMatch(f -> !hasMatchingApiFight(f, allApiFights));
            if (hasUnmatchedUnresolved && isAvailableForLivePolling()) {
                queriedDates.add(nextDate);
                JsonNode nextRoot = fetchJson("/fights?date=" + nextDate);
                if (nextRoot != null && nextRoot.path("response").isArray()) {
                    for (JsonNode fNode : nextRoot.path("response")) {
                        allApiFights.add(fNode);
                    }
                }
            }
        }

        // Match & update fights across all live events, collecting newly finished fight IDs for 1 batched /fights/results call
        Map<Long, Fight> newlyFinishedByApiId = new LinkedHashMap<>();
        Map<Long, String> newlyFinishedWinners = new HashMap<>();
        Map<Long, JsonNode> newlyFinishedNodes = new HashMap<>();

        for (Event liveEvent : liveEvents) {
            List<Fight> dbFights = fightRepository.findByEventIdOrderByFightOrderAsc(liveEvent.getId());
            boolean anyUpdated = false;

            for (JsonNode apiFight : allApiFights) {
                JsonNode fightersNode = apiFight.path("fighters");
                String firstName = fightersNode.path("first").path("name").asText("");
                String secondName = fightersNode.path("second").path("name").asText("");
                if (firstName.isBlank() || secondName.isBlank()) continue;

                Fight matched = ScraperUtils.fuzzyMatchFight(dbFights, firstName, secondName);
                if (matched == null) continue;

                long apiFightId = apiFight.path("id").asLong(0L);
                if (apiFightId > 0) {
                    matched.setApiSportsFightId(apiFightId);
                }

                applyFighterImages(matched, fightersNode);

                String shortStatus = apiFight.path("status").path("short").asText("").toUpperCase(Locale.ROOT);
                switch (shortStatus) {
                    case "NS" -> matched.setLiveStatus("STATUS_SCHEDULED");
                    case "IN", "LIVE" -> matched.setLiveStatus("STATUS_IN_PROGRESS");
                    case "FT" -> matched.setLiveStatus("STATUS_FINAL");
                    case "CANC", "CAN", "PST" -> {
                        matched.setLiveStatus("STATUS_CANCELED");
                        if (!"CANCELED".equals(matched.getStatus()) && !"COMPLETED".equals(matched.getStatus())) {
                            matched.setStatus("CANCELED");
                            matched.setResultWinner("Canceled");
                            matched.setResultMethod("Canceled");
                            fightRepository.save(matched);
                            safeProcessResult(matched.getId());
                        }
                    }
                    default -> {
                        if (!shortStatus.isBlank()) {
                            matched.setLiveStatus(shortStatus);
                        }
                    }
                }

                if ("FT".equals(shortStatus)
                        && !"COMPLETED".equals(matched.getStatus())
                        && !"CANCELED".equals(matched.getStatus())) {
                    String winnerName = extractWinnerName(apiFight, matched);
                    if (apiFightId > 0) {
                        newlyFinishedByApiId.put(apiFightId, matched);
                        if (winnerName != null) {
                            newlyFinishedWinners.put(apiFightId, winnerName);
                        }
                        newlyFinishedNodes.put(apiFightId, apiFight);
                    } else if (winnerName != null) {
                        applyInlineFinishAndComplete(matched, winnerName, apiFight);
                    }
                }

                anyUpdated = true;
            }

            if (anyUpdated) {
                fightRepository.saveAll(dbFights);
            }
            if (fillRemainingFighterLogosByName(dbFights, allApiFights)) {
                fightRepository.saveAll(dbFights);
            }
        }

        // Batched /fights/results?ids=... call ONLY when 1+ bouts newly finished
        if (!newlyFinishedByApiId.isEmpty()) {
            Map<Long, JsonNode> resultsByFightId = fetchBatchedResults(newlyFinishedByApiId.keySet());
            for (Map.Entry<Long, Fight> entry : newlyFinishedByApiId.entrySet()) {
                Long apiId = entry.getKey();
                Fight fight = entry.getValue();
                JsonNode resNode = resultsByFightId.get(apiId);
                String winner = newlyFinishedWinners.get(apiId);
                JsonNode fightNode = newlyFinishedNodes.get(apiId);

                if (resNode != null) {
                    applyBatchedResultAndComplete(fight, winner, resNode);
                } else {
                    applyInlineFinishAndComplete(fight, winner, fightNode);
                }
            }
        }

        // Mark any live event COMPLETED if all fights are now resolved
        for (Event liveEvent : liveEvents) {
            List<Fight> refreshedFights = fightRepository.findByEventIdOrderByFightOrderAsc(liveEvent.getId());
            boolean allResolved = !refreshedFights.isEmpty() && refreshedFights.stream()
                    .allMatch(f -> "COMPLETED".equals(f.getStatus()) || "CANCELED".equals(f.getStatus()));
            if (allResolved && !"COMPLETED".equals(liveEvent.getStatus())) {
                liveEvent.setStatus("COMPLETED");
                eventRepository.save(liveEvent);
                log.info("API-Sports marked event '{}' as COMPLETED after all fights resolved.", liveEvent.getName());
            }
        }

        lastLivePollSuccessEpochMs = now;
        lastError = null;
        return true;
    }

    /**
     * Lightweight daily pre-fight enrichment (runs 02:30 UTC) — populates fighter headshots & API-Sports IDs
     * for up to 3 upcoming events missing photos within the next 14 days (~1-3 requests/day).
     */
    @Scheduled(cron = "0 30 2 * * *")
    public void scheduledEnrichUpcomingEvents() {
        if (!enabled || !isConfigured()) {
            return;
        }
        resetDailyStateIfNewUtcDay();
        if (planBlocked || (requestsRemaining != null && requestsRemaining < Math.max(minRemainingQuota + 10, 20))) {
            return;
        }
        enrichUpcomingEvents();
    }

    public EnrichResultDto enrichUpcomingEvents() {
        resetDailyStateIfNewUtcDay();
        if (!isConfigured()) {
            return EnrichResultDto.builder()
                    .eventsChecked(0)
                    .fightsUpdated(0)
                    .requestsRemaining(requestsRemaining)
                    .planBlocked(planBlocked)
                    .lastError("API_SPORTS_KEY is not configured.")
                    .build();
        }
        if (planBlocked) {
            return EnrichResultDto.builder()
                    .eventsChecked(0)
                    .fightsUpdated(0)
                    .requestsRemaining(requestsRemaining)
                    .planBlocked(true)
                    .lastError(lastError)
                    .build();
        }
        if (requestsRemaining != null && requestsRemaining < minRemainingQuota) {
            return EnrichResultDto.builder()
                    .eventsChecked(0)
                    .fightsUpdated(0)
                    .requestsRemaining(requestsRemaining)
                    .planBlocked(false)
                    .lastError("Remaining daily quota (" + requestsRemaining + ") is below safety buffer (" + minRemainingQuota + ").")
                    .build();
        }

        LocalDate todayUtc = LocalDate.now(ZoneOffset.UTC);
        LocalDate earliestDate = todayUtc.minusDays(1);
        LocalDate latestDate = todayUtc.plusDays(enrichLookaheadDays);

        List<Event> candidateEvents = new ArrayList<>(eventRepository.findByStatus("UPCOMING"));
        candidateEvents.addAll(eventRepository.findByStatus("COMPLETED"));
        candidateEvents.sort(Comparator.comparing(e -> e.getEventDate() != null ? e.getEventDate() : OffsetDateTime.MAX));

        int eventsChecked = 0;
        int fightsUpdated = 0;
        Set<LocalDate> queriedDates = new HashSet<>();

        for (Event event : candidateEvents) {
            if (eventsChecked >= MAX_DAILY_ENRICH_EVENTS) break;
            if (event.getEventDate() == null) continue;
            LocalDate dateUtc = event.getEventDate().withOffsetSameInstant(ZoneOffset.UTC).toLocalDate();
            if (dateUtc.isBefore(earliestDate) || dateUtc.isAfter(latestDate)) continue;

            List<Fight> dbFights = fightRepository.findByEventIdOrderByFightOrderAsc(event.getId());
            boolean needsEnrichment = dbFights.stream()
                    .anyMatch(f -> !"CANCELED".equals(f.getStatus())
                            && (f.getFighter1ImageUrl() == null || f.getFighter2ImageUrl() == null || f.getApiSportsFightId() == null));
            if (!needsEnrichment) continue;

            if (!queriedDates.add(dateUtc)) continue;

            if (requestsRemaining != null && requestsRemaining < minRemainingQuota) {
                break;
            }

            eventsChecked++;
            int beforeEnrichedCount = countEnrichedFights(dbFights);
            List<JsonNode> fetchedFights = new ArrayList<>();
            JsonNode root = fetchJson("/fights?date=" + dateUtc);
            if (root == null) {
                break;
            }
            JsonNode respArray = root.path("response");
            if (respArray.isArray()) {
                for (JsonNode n : respArray) fetchedFights.add(n);
            }

            boolean eventFightsChanged = applyEnrichmentFromApiFights(dbFights, fetchedFights);

            // If some bouts are still missing IDs/photos (e.g. main card after 00:00 UTC), also check next UTC day
            LocalDate nextDate = dateUtc.plusDays(1);
            boolean stillMissing = dbFights.stream()
                    .anyMatch(f -> !"CANCELED".equals(f.getStatus())
                            && (f.getFighter1ImageUrl() == null || f.getFighter2ImageUrl() == null || f.getApiSportsFightId() == null));
            if (stillMissing && !nextDate.isAfter(latestDate) && queriedDates.add(nextDate)
                    && (requestsRemaining == null || requestsRemaining >= minRemainingQuota)) {
                JsonNode nextRoot = fetchJson("/fights?date=" + nextDate);
                if (nextRoot != null && nextRoot.path("response").isArray()) {
                    for (JsonNode n : nextRoot.path("response")) fetchedFights.add(n);
                    if (applyEnrichmentFromApiFights(dbFights, fetchedFights)) {
                        eventFightsChanged = true;
                    }
                }
            }

            // Fallback: match individual fighter logos even if a bout had a late opponent pullout (0 extra calls)
            if (fillRemainingFighterLogosByName(dbFights, fetchedFights)) {
                eventFightsChanged = true;
            }

            if (eventFightsChanged) {
                fightsUpdated += Math.max(1, countEnrichedFights(dbFights) - beforeEnrichedCount);
                fightRepository.saveAll(dbFights);
            }
        }

        return EnrichResultDto.builder()
                .eventsChecked(eventsChecked)
                .fightsUpdated(fightsUpdated)
                .requestsRemaining(requestsRemaining)
                .planBlocked(planBlocked)
                .lastError(lastError)
                .build();
    }

    /**
     * One-off UFC fighter catalog sync (~13 API calls: GET /categories + GET /fighters?category=<division>).
     * Strictly imports fighters present in Postgres fights table or data/fighters.json, then backfills all existing fights.
     */
    public SyncFightersResultDto syncUfcFightersCatalog() {
        resetDailyStateIfNewUtcDay();
        if (!isConfigured()) {
            return SyncFightersResultDto.builder()
                    .lastError("API_SPORTS_KEY is not configured.")
                    .build();
        }
        if (fighterService == null) {
            return SyncFightersResultDto.builder()
                    .lastError("FighterService is unavailable.")
                    .build();
        }
        if (requestsRemaining != null && requestsRemaining < minRemainingQuota) {
            return SyncFightersResultDto.builder()
                    .requestsRemaining(requestsRemaining)
                    .planBlocked(planBlocked)
                    .lastError("Remaining daily quota (" + requestsRemaining + ") is below safety buffer (" + minRemainingQuota + ").")
                    .build();
        }
        if (!fighterSyncRunning.compareAndSet(false, true)) {
            return SyncFightersResultDto.builder()
                    .requestsRemaining(requestsRemaining)
                    .planBlocked(planBlocked)
                    .lastError("Fighter catalog sync is already in progress.")
                    .build();
        }
        try {
            return doSyncUfcFightersCatalog();
        } finally {
            fighterSyncRunning.set(false);
        }
    }

    private SyncFightersResultDto doSyncUfcFightersCatalog() {

        // 1. Collect known UFC fighters from Postgres fights + data/fighters.json (Active vs Inactive)
        Map<String, String> knownNormalizedToDisplay = new LinkedHashMap<>();
        Map<String, Boolean> knownActiveStatus = new HashMap<>();
        List<String> knownDisplayNames = new ArrayList<>();

        for (Fight f : fightRepository.findAll()) {
            registerKnownFighter(f.getFighter1Name(), null, knownNormalizedToDisplay, knownActiveStatus, knownDisplayNames);
            registerKnownFighter(f.getFighter2Name(), null, knownNormalizedToDisplay, knownActiveStatus, knownDisplayNames);
        }
        loadRosterJsonFighters(knownNormalizedToDisplay, knownActiveStatus, knownDisplayNames);

        // 2. Fetch weight-class categories (1 API call)
        JsonNode catRoot = fetchJson("/categories");
        if (catRoot == null || !catRoot.path("response").isArray()) {
            return SyncFightersResultDto.builder()
                    .categoriesQueried(0)
                    .ufcFightersSynced(0)
                    .fightsBackfilled(0)
                    .requestsRemaining(requestsRemaining)
                    .planBlocked(planBlocked)
                    .lastError(lastError != null ? lastError : "Could not load categories from API-Sports.")
                    .build();
        }

        // Filter strictly to the 12 UFC divisions, prioritizing divisions not yet populated in Postgres
        List<String> allReturnedCategories = new ArrayList<>();
        List<String> allUfcCategories = new ArrayList<>();
        Map<String, Long> categoryCounts = new HashMap<>();
        for (JsonNode catNode : catRoot.path("response")) {
            String category = catNode.isTextual() ? catNode.asText("") : catNode.path("name").asText("");
            if (category == null || category.isBlank()) continue;
            String trimmedCat = category.trim();
            allReturnedCategories.add(trimmedCat);
            if (!UFC_CATEGORIES.contains(normalizeCategoryKey(trimmedCat))) {
                continue;
            }
            allUfcCategories.add(trimmedCat);
            // Count only fighters that actually have a headshot photo so photo-less rows created by
            // UfcRankingsService never trick the catalog sync into skipping an unsynced division.
            categoryCounts.put(trimmedCat, fighterService.countWithPhotoByCategory(trimmedCat));
        }
        log.info("API-Sports /categories returned {} total ({} matched UFC): {}",
                allReturnedCategories.size(), allUfcCategories.size(), allReturnedCategories);

        List<String> targetCategories = new ArrayList<>();
        for (String cat : allUfcCategories) {
            if (categoryCounts.getOrDefault(cat, 0L) < MIN_POPULATED_CATEGORY_COUNT) {
                targetCategories.add(cat);
            }
        }
        // If all UFC divisions are already populated, refresh smallest/least-populated ones (still capped at 8/click)
        if (targetCategories.isEmpty()) {
            targetCategories.addAll(allUfcCategories);
        }
        targetCategories.sort(Comparator.comparingLong(cat -> categoryCounts.getOrDefault(cat, 0L)));

        int categoriesQueried = 0;
        int fightersSynced = 0;
        int categoriesToRunNow = Math.min(targetCategories.size(), MAX_CATEGORIES_PER_SYNC_RUN);

        for (int i = 0; i < categoriesToRunNow; i++) {
            String category = targetCategories.get(i);

            if (requestsRemaining != null && requestsRemaining < minRemainingQuota) {
                log.warn("Stopping fighter sync early to preserve daily quota buffer (remaining={})", requestsRemaining);
                break;
            }

            // Encode spaces (%20) and apostrophes (%27) explicitly, then pass URI so RestTemplate does NOT double-encode
            String encodedCat = UriUtils.encodeQueryParam(category, StandardCharsets.UTF_8).replace("'", "%27");
            URI catUri = URI.create(baseUrl + "/fighters?category=" + encodedCat);
            JsonNode fightersRoot = fetchJson(catUri);
            if (fightersRoot == null || !fightersRoot.path("response").isArray()) {
                if (lastError != null) {
                    String errLower = lastError.toLowerCase(Locale.ROOT);
                    if (errLower.contains("ratelimit") || errLower.contains("rate limit") || errLower.contains("too many requests")) {
                        log.warn("API-Sports per-minute rate limit hit during fighter sync; stopping batch early.");
                        break;
                    }
                }
                categoriesQueried++;
                continue;
            }
            categoriesQueried++;

            int matchedInCategory = 0;
            for (JsonNode fNode : fightersRoot.path("response")) {
                String apiName = fNode.path("name").asText("").trim();
                if (apiName.isBlank()) continue;

                String matchedUfcName = matchKnownUfcFighter(apiName, knownNormalizedToDisplay, knownDisplayNames);
                if (matchedUfcName == null) {
                    continue; // Strictly UFC fighters only
                }

                long apiId = fNode.path("id").asLong(0L);
                String nickname = cleanNullableText(fNode.path("nickname").asText(""));
                String photoUrl = cleanLogoUrl(fNode.path("photo").asText(""));
                if (photoUrl == null) {
                    photoUrl = cleanLogoUrl(fNode.path("logo").asText(""));
                }
                String height = cleanNullableText(fNode.path("height").asText(""));
                String weight = cleanNullableText(fNode.path("weight").asText(""));
                String reach = cleanNullableText(fNode.path("reach").asText(""));
                String stance = cleanNullableText(fNode.path("stance").asText(""));
                String catVal = cleanNullableText(fNode.path("category").asText(""));
                if (catVal == null) catVal = category;
                String teamName = cleanNullableText(fNode.path("team").path("name").asText(""));
                String gender = cleanNullableText(fNode.path("gender").asText(""));
                Boolean active = knownActiveStatus.get(FighterService.normalizeName(matchedUfcName));

                fighterService.upsertFighter(
                        apiId > 0 ? apiId : null,
                        matchedUfcName,
                        nickname,
                        photoUrl,
                        height,
                        weight,
                        reach,
                        stance,
                        catVal,
                        teamName,
                        gender,
                        active
                );
                fightersSynced++;
                matchedInCategory++;
            }
            log.info("API-Sports category '{}': {} total fighters returned, {} matched UFC roster",
                    category, fightersRoot.path("response").size(), matchedInCategory);
        }

        int categoriesRemaining = Math.max(0, targetCategories.size() - categoriesQueried);

        // 3. Immediately backfill all existing fights in Postgres with newly cached headshots (0 API calls)
        int fightsBackfilled = fighterService.backfillAllFightPhotos();
        log.info("API-Sports UFC fighter catalog sync complete: categoriesQueried={}, categoriesRemaining={}, ufcFightersSynced={}, fightsBackfilled={}, remainingQuota={}",
                categoriesQueried, categoriesRemaining, fightersSynced, fightsBackfilled, requestsRemaining);

        return SyncFightersResultDto.builder()
                .categoriesQueried(categoriesQueried)
                .categoriesRemaining(categoriesRemaining)
                .ufcFightersSynced(fightersSynced)
                .fightsBackfilled(fightsBackfilled)
                .requestsRemaining(requestsRemaining)
                .planBlocked(planBlocked)
                .lastError(lastError)
                .build();
    }

    private void registerKnownFighter(
            String name,
            Boolean active,
            Map<String, String> knownNormalizedToDisplay,
            Map<String, Boolean> knownActiveStatus,
            List<String> knownDisplayNames) {
        if (name == null || name.isBlank()) return;
        String trimmed = name.trim();
        String norm = FighterService.normalizeName(trimmed);
        if (norm.isBlank()) return;
        if (!knownNormalizedToDisplay.containsKey(norm)) {
            knownNormalizedToDisplay.put(norm, trimmed);
            knownDisplayNames.add(trimmed);
        }
        if (active != null) {
            knownActiveStatus.put(norm, active);
        }
    }

    private void loadRosterJsonFighters(
            Map<String, String> knownNormalizedToDisplay,
            Map<String, Boolean> knownActiveStatus,
            List<String> knownDisplayNames) {
        try {
            Path path = Paths.get("data/fighters.json");
            if (!Files.exists(path)) return;
            JsonNode root = objectMapper.readTree(Files.readString(path));
            for (String statusKey : List.of("Active", "Inactive")) {
                boolean isActive = "Active".equals(statusKey);
                JsonNode group = root.path(statusKey);
                if (!group.isObject()) continue;
                Iterator<Map.Entry<String, JsonNode>> fields = group.fields();
                while (fields.hasNext()) {
                    JsonNode arr = fields.next().getValue();
                    if (!arr.isArray()) continue;
                    for (JsonNode n : arr) {
                        registerKnownFighter(n.asText(""), isActive, knownNormalizedToDisplay, knownActiveStatus, knownDisplayNames);
                    }
                }
            }
        } catch (Exception e) {
            log.warn("Could not read data/fighters.json during UFC roster filter load: {}", e.getMessage());
        }
    }

    private String matchKnownUfcFighter(
            String apiName,
            Map<String, String> knownNormalizedToDisplay,
            List<String> knownDisplayNames) {
        String norm = FighterService.normalizeName(apiName);
        String exact = knownNormalizedToDisplay.get(norm);
        if (exact != null) return exact;
        for (String known : knownDisplayNames) {
            if (FighterService.isStrictNameMatch(known, apiName)) {
                return known;
            }
        }
        return null;
    }

    private String cleanNullableText(String val) {
        if (val == null) return null;
        String t = val.trim();
        return (t.isBlank() || "null".equalsIgnoreCase(t) || "n/a".equalsIgnoreCase(t)) ? null : t;
    }

    private static String normalizeCategoryKey(String category) {
        if (category == null) return "";
        return category.trim()
                .replace("'", "")
                .replace("\u2019", "")
                .replace("`", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ");
    }

    private boolean applyEnrichmentFromApiFights(List<Fight> dbFights, List<JsonNode> apiFights) {
        boolean anyChanged = false;
        for (JsonNode apiFight : apiFights) {
            JsonNode fightersNode = apiFight.path("fighters");
            String firstName = fightersNode.path("first").path("name").asText("");
            String secondName = fightersNode.path("second").path("name").asText("");
            if (firstName.isBlank() || secondName.isBlank()) continue;

            Fight matched = ScraperUtils.fuzzyMatchFight(dbFights, firstName, secondName);
            if (matched == null) continue;

            long apiFightId = apiFight.path("id").asLong(0L);
            if (apiFightId > 0 && !Long.valueOf(apiFightId).equals(matched.getApiSportsFightId())) {
                matched.setApiSportsFightId(apiFightId);
                anyChanged = true;
            }
            if (applyFighterImages(matched, fightersNode)) {
                anyChanged = true;
            }
        }
        return anyChanged;
    }

    private boolean fillRemainingFighterLogosByName(List<Fight> dbFights, List<JsonNode> apiFights) {
        Map<String, String> logosByName = new LinkedHashMap<>();
        for (JsonNode apiFight : apiFights) {
            JsonNode fightersNode = apiFight.path("fighters");
            for (String side : List.of("first", "second")) {
                String name = fightersNode.path(side).path("name").asText("");
                String logo = cleanLogoUrl(fightersNode.path(side).path("logo").asText(""));
                if (!name.isBlank() && logo != null) {
                    logosByName.putIfAbsent(name, logo);
                }
            }
        }
        if (logosByName.isEmpty()) return false;

        boolean anyChanged = false;
        for (Fight fight : dbFights) {
            if (fight.getFighter1ImageUrl() == null && fight.getFighter1Name() != null) {
                for (Map.Entry<String, String> entry : logosByName.entrySet()) {
                    if (ScraperUtils.isMatch(fight.getFighter1Name(), entry.getKey())) {
                        fight.setFighter1ImageUrl(entry.getValue());
                        anyChanged = true;
                        break;
                    }
                }
            }
            if (fight.getFighter2ImageUrl() == null && fight.getFighter2Name() != null) {
                for (Map.Entry<String, String> entry : logosByName.entrySet()) {
                    if (ScraperUtils.isMatch(fight.getFighter2Name(), entry.getKey())) {
                        fight.setFighter2ImageUrl(entry.getValue());
                        anyChanged = true;
                        break;
                    }
                }
            }
        }
        return anyChanged;
    }

    private boolean hasMatchingApiFight(Fight dbFight, List<JsonNode> apiFights) {
        for (JsonNode apiFight : apiFights) {
            JsonNode fightersNode = apiFight.path("fighters");
            String firstName = fightersNode.path("first").path("name").asText("");
            String secondName = fightersNode.path("second").path("name").asText("");
            if (firstName.isBlank() || secondName.isBlank()) continue;
            if ((ScraperUtils.isMatch(dbFight.getFighter1Name(), firstName) && ScraperUtils.isMatch(dbFight.getFighter2Name(), secondName))
                    || (ScraperUtils.isMatch(dbFight.getFighter1Name(), secondName) && ScraperUtils.isMatch(dbFight.getFighter2Name(), firstName))) {
                return true;
            }
        }
        return false;
    }

    private int countEnrichedFights(List<Fight> dbFights) {
        int count = 0;
        for (Fight f : dbFights) {
            if (f.getFighter1ImageUrl() != null || f.getFighter2ImageUrl() != null || f.getApiSportsFightId() != null) {
                count++;
            }
        }
        return count;
    }

    private JsonNode fetchJson(String pathAndQuery) {
        try {
            ResponseEntity<String> resp = apiSportsRestTemplate.getForEntity(baseUrl + pathAndQuery, String.class);
            return handleJsonResponse(pathAndQuery, resp);
        } catch (Exception e) {
            lastError = "Request to " + pathAndQuery + " failed: " + e.getMessage();
            log.warn("API-Sports request failed for {}: {}", pathAndQuery, e.getMessage());
            return null;
        }
    }

    private JsonNode fetchJson(URI uri) {
        try {
            ResponseEntity<String> resp = apiSportsRestTemplate.getForEntity(uri, String.class);
            return handleJsonResponse(uri.toString(), resp);
        } catch (Exception e) {
            lastError = "Request to " + uri + " failed: " + e.getMessage();
            log.warn("API-Sports request failed for {}: {}", uri, e.getMessage());
            return null;
        }
    }

    private JsonNode handleJsonResponse(String label, ResponseEntity<String> resp) throws Exception {
        updateQuotaFromHeaders(resp.getHeaders());
        String body = resp.getBody();
        if (body == null || body.isBlank()) {
            lastError = "Empty response from API-Sports for " + label;
            return null;
        }
        JsonNode root = objectMapper.readTree(body);
        if (checkAndRecordApiErrors(root)) {
            return null;
        }
        return root;
    }

    private Map<Long, JsonNode> fetchBatchedResults(Set<Long> apiFightIds) {
        Map<Long, JsonNode> map = new HashMap<>();
        if (apiFightIds.isEmpty() || !isAvailableForLivePolling()) {
            return map;
        }
        String idsParam = String.join("-", apiFightIds.stream().map(String::valueOf).toList());
        JsonNode root = fetchJson("/fights/results?ids=" + idsParam);
        if (root == null) {
            return map;
        }
        JsonNode respArray = root.path("response");
        if (respArray.isArray()) {
            for (JsonNode item : respArray) {
                long fightId = item.path("fight").path("id").asLong(0L);
                if (fightId > 0) {
                    map.put(fightId, item);
                }
            }
        }
        return map;
    }

    private void updateQuotaFromHeaders(HttpHeaders headers) {
        if (headers == null) return;
        String rem = headers.getFirst("x-ratelimit-requests-remaining");
        if (rem != null && !rem.isBlank()) {
            try {
                requestsRemaining = Integer.parseInt(rem.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        String lim = headers.getFirst("x-ratelimit-requests-limit");
        if (lim != null && !lim.isBlank()) {
            try {
                requestsLimit = Integer.parseInt(lim.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        if (requestsLimit != null && requestsRemaining != null) {
            requestsCurrent = Math.max(0, requestsLimit - requestsRemaining);
        }
    }

    private boolean checkAndRecordApiErrors(JsonNode root) {
        JsonNode errors = root.path("errors");
        if (errors.isMissingNode() || errors.isNull()) return false;
        if (errors.isArray() && errors.isEmpty()) return false;
        if (errors.isObject() && errors.isEmpty()) return false;

        String errorText = errors.toString();
        lastError = errorText;
        String lower = errorText.toLowerCase(Locale.ROOT);
        boolean isDateWindowOnly = lower.contains("do not have access to this date");
        if (isDateWindowOnly) {
            // Free plans allow yesterday..tomorrow; an out-of-window date should NOT block today's live polling
            log.warn("API-Sports date outside plan window (live polling remains enabled): {}", errorText);
        } else if (lower.contains("free plan") || lower.contains("do not have access") || errors.has("plan")) {
            planBlocked = true;
            log.warn("API-Sports plan restriction detected: {}", errorText);
        } else {
            log.warn("API-Sports returned errors: {}", errorText);
        }
        return true;
    }

    private boolean applyFighterImages(Fight fight, JsonNode fightersNode) {
        String firstName = fightersNode.path("first").path("name").asText("");
        String secondName = fightersNode.path("second").path("name").asText("");
        String firstLogo = cleanLogoUrl(fightersNode.path("first").path("logo").asText(""));
        String secondLogo = cleanLogoUrl(fightersNode.path("second").path("logo").asText(""));

        String f1Img = null;
        String f2Img = null;
        Long f1ApiId = null;
        Long f2ApiId = null;
        long firstApiId = fightersNode.path("first").path("id").asLong(0L);
        long secondApiId = fightersNode.path("second").path("id").asLong(0L);
        if (ScraperUtils.isMatch(fight.getFighter1Name(), firstName)) {
            f1Img = firstLogo;
            f2Img = secondLogo;
            f1ApiId = firstApiId > 0 ? firstApiId : null;
            f2ApiId = secondApiId > 0 ? secondApiId : null;
        } else if (ScraperUtils.isMatch(fight.getFighter1Name(), secondName)) {
            f1Img = secondLogo;
            f2Img = firstLogo;
            f1ApiId = secondApiId > 0 ? secondApiId : null;
            f2ApiId = firstApiId > 0 ? firstApiId : null;
        }

        boolean changed = false;
        if (f1Img != null && !f1Img.equals(fight.getFighter1ImageUrl())) {
            fight.setFighter1ImageUrl(f1Img);
            changed = true;
        }
        if (f2Img != null && !f2Img.equals(fight.getFighter2ImageUrl())) {
            fight.setFighter2ImageUrl(f2Img);
            changed = true;
        }
        // Auto-cache fighter headshots into permanent fighters table for future cards
        if (fighterService != null) {
            if (f1Img != null) fighterService.cacheFighterPhoto(f1ApiId, fight.getFighter1Name(), f1Img, fight.getWeightClass());
            if (f2Img != null) fighterService.cacheFighterPhoto(f2ApiId, fight.getFighter2Name(), f2Img, fight.getWeightClass());
        }
        return changed;
    }

    private String cleanLogoUrl(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        return (trimmed.startsWith("http://") || trimmed.startsWith("https://")) ? trimmed : null;
    }

    private String extractWinnerName(JsonNode apiFight, Fight dbFight) {
        JsonNode fighters = apiFight.path("fighters");
        JsonNode first = fighters.path("first");
        JsonNode second = fighters.path("second");

        String rawWinner = null;
        if (first.path("winner").asBoolean(false)) {
            rawWinner = first.path("name").asText(null);
        } else if (second.path("winner").asBoolean(false)) {
            rawWinner = second.path("name").asText(null);
        } else if (!apiFight.path("winner").path("name").asText("").isBlank()) {
            rawWinner = apiFight.path("winner").path("name").asText();
        }

        if (rawWinner == null || rawWinner.isBlank()) {
            return null;
        }
        if (ScraperUtils.isMatch(dbFight.getFighter1Name(), rawWinner)) {
            return dbFight.getFighter1Name();
        }
        if (ScraperUtils.isMatch(dbFight.getFighter2Name(), rawWinner)) {
            return dbFight.getFighter2Name();
        }
        return rawWinner;
    }

    private void applyBatchedResultAndComplete(Fight fight, String winnerName, JsonNode resNode) {
        String wonType = resNode.path("won_type").asText("");
        String method = normalizeMethod(wonType);
        String detail = firstNonBlank(resNode.path("sub_type").asText(""), resNode.path("ko_type").asText(""));
        int round = resNode.path("round").asInt(0);
        String minute = resNode.path("minute").asText("");

        JsonNode scoreArray = resNode.path("score");
        String scorecard = null;
        if (scoreArray.isArray() && !scoreArray.isEmpty()) {
            List<String> cards = new ArrayList<>();
            for (JsonNode s : scoreArray) {
                String txt = s.asText("").trim();
                if (!txt.isBlank()) cards.add(txt);
            }
            if (!cards.isEmpty()) {
                scorecard = String.join(", ", cards);
            }
        }

        String resolvedWinner = resolveWinnerOrDraw(winnerName, wonType);
        if (resolvedWinner == null) {
            return;
        }

        fight.setResultWinner(resolvedWinner);
        fight.setResultMethod(method);
        if (detail != null) fight.setResultMethodDetail(detail);
        if (round > 0) fight.setResultRound(round);
        if (!minute.isBlank()) fight.setResultTime(minute);
        if (scorecard != null) fight.setResultScorecard(scorecard);
        fight.setStatus("COMPLETED");
        fightRepository.save(fight);
        safeProcessResult(fight.getId());
    }

    private void applyInlineFinishAndComplete(Fight fight, String winnerName, JsonNode fightNode) {
        JsonNode details = fightNode != null ? fightNode.path("details") : null;
        String rawMethod = details != null ? details.path("method").asText("") : "";
        String method = normalizeMethod(rawMethod);
        String detail = details != null ? firstNonBlank(details.path("details").asText(""), null) : null;
        int round = details != null ? details.path("round").asInt(0) : 0;
        String timeStr = details != null ? details.path("time").asText("") : "";

        String resolvedWinner = resolveWinnerOrDraw(winnerName, rawMethod);
        if (resolvedWinner == null) {
            return;
        }

        fight.setResultWinner(resolvedWinner);
        if (!method.isBlank()) fight.setResultMethod(method);
        if (detail != null) fight.setResultMethodDetail(detail);
        if (round > 0) fight.setResultRound(round);
        if (!timeStr.isBlank()) fight.setResultTime(timeStr);
        fight.setStatus("COMPLETED");
        fightRepository.save(fight);
        safeProcessResult(fight.getId());
    }

    private String resolveWinnerOrDraw(String winnerName, String wonType) {
        if (winnerName != null && !winnerName.isBlank()) return winnerName;
        String lower = wonType != null ? wonType.toLowerCase(Locale.ROOT) : "";
        if (lower.contains("no contest") || lower.equals("nc")) return "No Contest";
        if (lower.contains("draw")) return "Draw";
        return null;
    }

    private String normalizeMethod(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (upper.equals("KO") || upper.equals("TKO") || upper.contains("KO")) return "KO/TKO";
        if (upper.equals("SUB") || upper.contains("SUB")) return "Submission";
        if (upper.equals("POINTS") || upper.contains("DEC")) return "Decision";
        if (upper.contains("DRAW")) return "Draw";
        if (upper.equals("NC") || upper.contains("NO CONTEST")) return "No Contest";
        return raw.trim();
    }

    private String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank() && !"null".equalsIgnoreCase(a.trim())) return a.trim();
        if (b != null && !b.isBlank() && !"null".equalsIgnoreCase(b.trim())) return b.trim();
        return null;
    }

    private void safeProcessResult(Long fightId) {
        try {
            resultProcessingService.processFightResult(fightId);
        } catch (Exception ex) {
            log.error("Failed to process results for fight {} via API-Sports: {}", fightId, ex.getMessage());
        }
    }
}
