package com.valihameed.ufcfightpredictor.scraper;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.valihameed.ufcfightpredictor.repository.FightRepository;
import com.valihameed.ufcfightpredictor.models.Event;
import com.valihameed.ufcfightpredictor.models.Fight;
import com.valihameed.ufcfightpredictor.repository.EventRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
public class EspnLiveScraperService {

    private final EventRepository eventRepository;
    private final FightRepository fightRepository;
    private final RestTemplate espnRestTemplate;
    private final RestTemplate fallbackRestTemplate;
    private final ObjectMapper objectMapper;
    private final com.valihameed.ufcfightpredictor.results.ResultProcessingService resultProcessingService;
    private final ApiSportsMmaService apiSportsMmaService;
    private final String scraperUrl;

    // --- Resilience state ---
    private int consecutiveFailures = 0;
    private long nextAllowedPollEpochMs = 0;       // backoff: earliest time we may poll
    private long circuitBreakerOpenUntilMs = 0;     // circuit breaker cooldown end
    private long lastNonLivePollEpochMs = 0;        // throttle non-live-event polling
    private long lastFallbackScrapeEpochMs = 0;     // throttle fallback ufc-scraper live triggers

    private static final String ESPN_SCOREBOARD_URL = "https://site.api.espn.com/apis/site/v2/sports/mma/ufc/scoreboard";

    // --- Tuning constants ---
    private static final int MAX_BACKOFF_SECONDS = 900;            // 15 minutes
    private static final int CIRCUIT_BREAKER_THRESHOLD = 10;       // consecutive failures before opening
    private static final long CIRCUIT_BREAKER_COOLDOWN_MS = 30 * 60 * 1000L; // 30 minutes
    private static final long NON_LIVE_POLL_INTERVAL_MS = 10 * 60 * 1000L;   // 10 minutes
    private static final long FALLBACK_SCRAPE_INTERVAL_MS = 2 * 60 * 1000L;  // 2 minutes
    private static final int LIVE_EVENT_WINDOW_HOURS = 10;         // max hours after event start to consider it live
    private static final int MIDNIGHT_FALLBACK_WINDOW_HOURS = 30;  // window when eventDate is a 00:00Z date-only fallback

    @Autowired
    public EspnLiveScraperService(
            EventRepository eventRepository,
            FightRepository fightRepository,
            @Qualifier("espnRestTemplate") RestTemplate espnRestTemplate,
            ObjectMapper objectMapper,
            com.valihameed.ufcfightpredictor.results.ResultProcessingService resultProcessingService,
            ApiSportsMmaService apiSportsMmaService,
            @Value("${scraper.url:http://localhost:8001}") String scraperUrl) {
        this(eventRepository, fightRepository, espnRestTemplate, new RestTemplate(), objectMapper,
                resultProcessingService, apiSportsMmaService, scraperUrl);
    }

    public EspnLiveScraperService(
            EventRepository eventRepository,
            FightRepository fightRepository,
            RestTemplate espnRestTemplate,
            ObjectMapper objectMapper,
            com.valihameed.ufcfightpredictor.results.ResultProcessingService resultProcessingService) {
        this(eventRepository, fightRepository, espnRestTemplate, new RestTemplate(), objectMapper,
                resultProcessingService, null, "http://localhost:8001");
    }

    EspnLiveScraperService(
            EventRepository eventRepository,
            FightRepository fightRepository,
            RestTemplate espnRestTemplate,
            RestTemplate fallbackRestTemplate,
            ObjectMapper objectMapper,
            com.valihameed.ufcfightpredictor.results.ResultProcessingService resultProcessingService,
            String scraperUrl) {
        this(eventRepository, fightRepository, espnRestTemplate, fallbackRestTemplate, objectMapper,
                resultProcessingService, null, scraperUrl);
    }

    EspnLiveScraperService(
            EventRepository eventRepository,
            FightRepository fightRepository,
            RestTemplate espnRestTemplate,
            RestTemplate fallbackRestTemplate,
            ObjectMapper objectMapper,
            com.valihameed.ufcfightpredictor.results.ResultProcessingService resultProcessingService,
            ApiSportsMmaService apiSportsMmaService,
            String scraperUrl) {
        this.eventRepository = eventRepository;
        this.fightRepository = fightRepository;
        this.espnRestTemplate = espnRestTemplate;
        this.fallbackRestTemplate = fallbackRestTemplate;
        this.objectMapper = objectMapper;
        this.resultProcessingService = resultProcessingService;
        this.apiSportsMmaService = apiSportsMmaService;
        this.scraperUrl = scraperUrl;
    }

    @Scheduled(fixedRate = 30000) // Every 30 seconds
    public void pollLiveEvents() {
        long now = System.currentTimeMillis();
        List<Event> liveEvents = findLiveEvents(OffsetDateTime.now());

        if (liveEvents.isEmpty()) {
            // No live event — throttle orphaned fight cleanup to once every 10 minutes
            if (now - lastNonLivePollEpochMs < NON_LIVE_POLL_INTERVAL_MS) {
                return;
            }
            lastNonLivePollEpochMs = now;
            cleanupOrphanedUpcomingFights(OffsetDateTime.now());
            return;
        }

        // --- Circuit breaker check ---
        if (circuitBreakerOpenUntilMs > 0 && now < circuitBreakerOpenUntilMs) {
            handleLiveFallback(liveEvents, now);
            return;
        }
        if (circuitBreakerOpenUntilMs > 0 && now >= circuitBreakerOpenUntilMs) {
            log.info("ESPN circuit breaker CLOSED — attempting recovery poll");
            circuitBreakerOpenUntilMs = 0;
        }

        // --- Backoff check ---
        if (now < nextAllowedPollEpochMs) {
            handleLiveFallback(liveEvents, now);
            return;
        }

        try {
            log.info("Polling ESPN for {} live event(s): {}", liveEvents.size(),
                    liveEvents.stream().map(Event::getName).toList());
            String response = espnRestTemplate.getForObject(ESPN_SCOREBOARD_URL, String.class);

            // --- Response validation ---
            if (response == null || response.isBlank()) {
                handleFailure("ESPN returned null/empty response");
                handleLiveFallback(liveEvents, now);
                return;
            }
            String trimmed = response.trim();
            if (!trimmed.startsWith("{")) {
                // Likely an HTML error page (Akamai block, etc.)
                handleFailure("ESPN returned non-JSON response (likely blocked): " +
                        trimmed.substring(0, Math.min(200, trimmed.length())));
                handleLiveFallback(liveEvents, now);
                return;
            }

            JsonNode root = objectMapper.readTree(response);
            if (!root.has("events")) {
                handleFailure("ESPN JSON response missing 'events' key");
                handleLiveFallback(liveEvents, now);
                return;
            }

            // --- Success: reset resilience counters ---
            if (consecutiveFailures > 0) {
                log.info("ESPN poll recovered after {} consecutive failures", consecutiveFailures);
            }
            consecutiveFailures = 0;
            nextAllowedPollEpochMs = 0;

            JsonNode eventsNode = root.path("events");

            for (Event liveEvent : liveEvents) {
                processEspnEventsForLiveEvent(liveEvent, eventsNode);
            }

        } catch (Exception e) {
            handleFailure("Error polling ESPN live events: " + e.getMessage());
            handleLiveFallback(liveEvents, now);
        }
    }

    private List<Event> findLiveEvents(OffsetDateTime nowOdt) {
        List<Event> upcomingEvents = eventRepository.findByStatus("UPCOMING");
        List<Event> liveEvents = new ArrayList<>();
        for (Event event : upcomingEvents) {
            if (event.getEventDate() != null) {
                OffsetDateTime eventTime = event.getEventDate();
                boolean isMidnightFallback = eventTime.withOffsetSameInstant(ZoneOffset.UTC)
                        .toLocalTime().equals(LocalTime.MIDNIGHT);
                int windowHours = isMidnightFallback ? MIDNIGHT_FALLBACK_WINDOW_HOURS : LIVE_EVENT_WINDOW_HOURS;

                if (nowOdt.isAfter(eventTime) && nowOdt.isBefore(eventTime.plusHours(windowHours))) {
                    List<Fight> eventFights = fightRepository.findByEventIdOrderByFightOrderAsc(event.getId());
                    boolean allResolved = !eventFights.isEmpty() && eventFights.stream()
                            .allMatch(f -> "COMPLETED".equals(f.getStatus()) || "CANCELED".equals(f.getStatus()));
                    if (!allResolved) {
                        liveEvents.add(event);
                    }
                }
            }
        }
        return liveEvents;
    }

    private void cleanupOrphanedUpcomingFights(OffsetDateTime nowOdt) {
        List<Fight> orphanedFights = fightRepository.findByStatus("UPCOMING");
        for (Fight f : orphanedFights) {
            eventRepository.findById(f.getEventId()).ifPresent(event -> {
                if (event.getEventDate() != null && nowOdt.isAfter(event.getEventDate().plusHours(24))) {
                    log.info("Fight {} vs {} is still UPCOMING 24h after event. Auto-cancelling.", f.getFighter1Name(), f.getFighter2Name());
                    f.setStatus("CANCELED");
                    f.setResultWinner("Canceled");
                    f.setResultMethod("Canceled");
                    fightRepository.save(f);
                    try {
                        resultProcessingService.processFightResult(f.getId());
                    } catch (Exception ex) {
                        log.error("Failed to process auto-cancelled fight {}: {}", f.getId(), ex.getMessage());
                    }
                }
            });
        }
    }

    /**
     * Tier-2 -> Tier-3 fallback chain when ESPN is unavailable:
     * 1) Try API-Sports MMA (5-min throttle, quota >= 10)
     * 2) If API-Sports is disabled, plan-blocked, low-quota, or fails, fall back to ufc-scraper /trigger/live (2-min throttle)
     */
    private void handleLiveFallback(List<Event> liveEvents, long now) {
        if (apiSportsMmaService != null && apiSportsMmaService.isAvailableForLivePolling()) {
            if (apiSportsMmaService.pollLiveEvents(liveEvents)) {
                return;
            }
        }
        triggerScraperLiveFallback(liveEvents, now);
    }

    private void triggerScraperLiveFallback(List<Event> liveEvents, long now) {
        if (scraperUrl == null || scraperUrl.isBlank()) {
            return;
        }
        if (lastFallbackScrapeEpochMs > 0 && (now - lastFallbackScrapeEpochMs) < FALLBACK_SCRAPE_INTERVAL_MS) {
            return;
        }
        lastFallbackScrapeEpochMs = now;
        for (Event liveEvent : liveEvents) {
            try {
                URI uri = UriComponentsBuilder.fromHttpUrl(scraperUrl)
                        .path("/trigger/live")
                        .queryParam("eventName", liveEvent.getName())
                        .encode(StandardCharsets.UTF_8)
                        .build()
                        .toUri();
                log.info("ESPN unavailable — triggering ufc-scraper live fallback for '{}' at {}", liveEvent.getName(), uri);
                fallbackRestTemplate.postForEntity(uri, null, String.class);
            } catch (Exception ex) {
                log.error("Failed to trigger ufc-scraper live fallback for '{}': {}", liveEvent.getName(), ex.getMessage());
            }
        }
    }

    private void processEspnEventsForLiveEvent(Event liveEvent, JsonNode eventsNode) {
        List<Fight> dbFights = fightRepository.findByEventIdOrderByFightOrderAsc(liveEvent.getId());
        boolean anyFightUpdated = false;

        for (JsonNode espnEvent : eventsNode) {
            JsonNode competitions = espnEvent.path("competitions");
            for (JsonNode comp : competitions) {
                JsonNode competitors = comp.path("competitors");
                if (competitors.size() != 2) continue;

                String f1Name = competitors.get(0).path("athlete").path("fullName").asText();
                String f2Name = competitors.get(1).path("athlete").path("fullName").asText();

                // Find matching fight in DB
                Fight matchedFight = ScraperUtils.fuzzyMatchFight(dbFights, f1Name, f2Name);
                if (matchedFight != null) {
                    JsonNode statusNode = comp.path("status");
                    String displayClock = statusNode.path("displayClock").asText("");
                    int period = statusNode.path("period").asInt(0);
                    JsonNode typeNode = statusNode.path("type");
                    boolean completed = typeNode.path("completed").asBoolean(false);
                    String statusName = typeNode.path("name").asText("");

                    matchedFight.setCurrentRound(period);
                    matchedFight.setCurrentClock(displayClock);
                    matchedFight.setLiveStatus(statusName);

                    boolean isCanceledStatus = statusName != null && statusName.toLowerCase().contains("canceled");

                    if (isCanceledStatus && !"CANCELED".equals(matchedFight.getStatus())) {
                        log.info("Fight canceled on ESPN: {} vs {}", f1Name, f2Name);
                        matchedFight.setStatus("CANCELED");
                        matchedFight.setResultWinner("Canceled");
                        matchedFight.setResultMethod("Canceled");
                        fightRepository.save(matchedFight);

                        try {
                            resultProcessingService.processFightResult(matchedFight.getId());
                        } catch (Exception ex) {
                            log.error("Failed to process results for canceled fight {}: {}", matchedFight.getId(), ex.getMessage());
                        }
                        anyFightUpdated = true;
                        continue;
                    }

                    if (completed && !"COMPLETED".equals(matchedFight.getStatus()) && !"CANCELED".equals(matchedFight.getStatus())) {
                        // Fight just finished (or got stuck previously), update official results!
                        log.info("Fight completed on ESPN: {} vs {}", f1Name, f2Name);
                        matchedFight.setResultRound(period);
                        matchedFight.setResultTime(displayClock);

                        // Determine winner correctly by mapping ESPN names to our DB names
                        boolean f1Winner = competitors.get(0).path("winner").asBoolean(false);
                        boolean f2Winner = competitors.get(1).path("winner").asBoolean(false);

                        String winningEspnName = null;
                        if (f1Winner) winningEspnName = f1Name;
                        else if (f2Winner) winningEspnName = f2Name;

                        String espnEventId = espnEvent.path("id").asText("");
                        String compId = comp.path("id").asText("");

                        // 1. Try to fetch exact method from ESPN's core competition status API
                        String detail = fetchCoreCompetitionMethod(espnEventId, compId);

                        // 2. Fallback to scoreboard typeNode.detail if not found
                        if (detail == null || detail.isBlank()) {
                            String typeDetail = typeNode.path("detail").asText("");
                            if (!typeDetail.equalsIgnoreCase("Final") && !typeDetail.contains("STATUS_")) {
                                detail = typeDetail;
                            }
                        }

                        // 3. Fallback to live scoreboard 'details' array with flexible matching
                        if (detail == null || detail.isBlank()) {
                            JsonNode detailsArray = comp.path("details");
                            if (detailsArray.isArray()) {
                                for (JsonNode dObj : detailsArray) {
                                    String text = dObj.path("type").path("text").asText("").toLowerCase();
                                    if (text.contains("ko") || text.contains("tko") || text.contains("stoppage")) {
                                        detail = "KO/TKO";
                                        break;
                                    } else if (text.contains("sub")) {
                                        detail = "Submission";
                                        break;
                                    } else if (text.contains("dec")) {
                                        detail = "Decision";
                                        break;
                                    } else if (text.contains("draw")) {
                                        detail = "Draw";
                                        break;
                                    } else if (text.contains("no contest") || text.contains("no-contest")) {
                                        detail = "No Contest";
                                        break;
                                    }
                                }
                            }
                        }

                        if (detail == null) {
                            detail = "";
                        }

                        if (winningEspnName != null || "Draw".equalsIgnoreCase(detail) || "No Contest".equalsIgnoreCase(detail)) {
                            if (winningEspnName != null) {
                                if (ScraperUtils.isMatch(matchedFight.getFighter1Name(), winningEspnName)) {
                                    matchedFight.setResultWinner(matchedFight.getFighter1Name());
                                } else if (ScraperUtils.isMatch(matchedFight.getFighter2Name(), winningEspnName)) {
                                    matchedFight.setResultWinner(matchedFight.getFighter2Name());
                                } else {
                                    matchedFight.setResultWinner(winningEspnName); // fallback
                                }
                            } else if ("No Contest".equalsIgnoreCase(detail)) {
                                matchedFight.setResultWinner("No Contest");
                            } else {
                                matchedFight.setResultWinner("Draw/NC"); // Legacy fallback for true draw
                            }

                            matchedFight.setResultMethod(detail);
                            matchedFight.setStatus("COMPLETED");

                            // Save the fight immediately so the processing service can read it
                            fightRepository.save(matchedFight);

                            // Trigger the point calculation and notifications!
                            try {
                                resultProcessingService.processFightResult(matchedFight.getId());
                            } catch (Exception ex) {
                                log.error("Failed to process results for fight {}: {}", matchedFight.getId(), ex.getMessage());
                            }
                        } else {
                            log.info("ESPN marked completed but no winner yet. Waiting for update.");
                        }
                    }

                    anyFightUpdated = true;
                }
            }
        }

        if (anyFightUpdated) {
            fightRepository.saveAll(dbFights);
            boolean allResolved = !dbFights.isEmpty() && dbFights.stream()
                    .allMatch(f -> "COMPLETED".equals(f.getStatus()) || "CANCELED".equals(f.getStatus()));
            if (allResolved && !"COMPLETED".equals(liveEvent.getStatus())) {
                liveEvent.setStatus("COMPLETED");
                eventRepository.save(liveEvent);
                log.info("Marked event '{}' as COMPLETED after all fights resolved.", liveEvent.getName());
            }
        }
    }

    /**
     * Handles a polling failure: logs, increments the consecutive failure counter,
     * applies exponential backoff, and opens the circuit breaker if threshold is reached.
     */
    private void handleFailure(String message) {
        consecutiveFailures++;
        log.error("{} (failure #{} consecutive)", message, consecutiveFailures);

        // Exponential backoff: 2^failures * 30s, capped at 15 minutes
        long backoffSeconds = Math.min((long) Math.pow(2, consecutiveFailures) * 30, MAX_BACKOFF_SECONDS);
        nextAllowedPollEpochMs = System.currentTimeMillis() + (backoffSeconds * 1000);
        log.warn("ESPN backoff: next poll allowed in {} seconds", backoffSeconds);

        // Circuit breaker: after N consecutive failures, pause for a long cooldown
        if (consecutiveFailures >= CIRCUIT_BREAKER_THRESHOLD) {
            circuitBreakerOpenUntilMs = System.currentTimeMillis() + CIRCUIT_BREAKER_COOLDOWN_MS;
            log.warn("ESPN circuit breaker OPEN — pausing polling for 30 minutes after {} consecutive failures",
                    consecutiveFailures);
        }
    }

    protected String fetchCoreCompetitionMethod(String espnEventId, String compId) {
        if (espnEventId == null || espnEventId.isBlank() || compId == null || compId.isBlank()) {
            return null;
        }
        try {
            String statusUrl = String.format("https://sports.core.api.espn.com/v2/sports/mma/leagues/ufc/events/%s/competitions/%s/status?lang=en&region=us", espnEventId, compId);
            String statusResp = espnRestTemplate.getForObject(statusUrl, String.class);
            if (statusResp != null && !statusResp.isBlank()) {
                JsonNode stRoot = objectMapper.readTree(statusResp);
                JsonNode resNode = stRoot.path("result");
                if (!resNode.isMissingNode() && !resNode.isNull()) {
                    String displayName = resNode.path("displayName").asText("");
                    if (!displayName.isBlank() && !displayName.equalsIgnoreCase("Final")) {
                        return displayName;
                    }
                    String shortName = resNode.path("shortDisplayName").asText("");
                    if (!shortName.isBlank() && !shortName.equalsIgnoreCase("Final")) {
                        return shortName;
                    }
                    String name = resNode.path("name").asText("");
                    if (!name.isBlank() && !name.equalsIgnoreCase("Final")) {
                        return name;
                    }
                }
            }
        } catch (Exception ex) {
            log.warn("Failed to fetch ESPN core competition status for event {} comp {}: {}", espnEventId, compId, ex.getMessage());
        }
        return null;
    }
}
