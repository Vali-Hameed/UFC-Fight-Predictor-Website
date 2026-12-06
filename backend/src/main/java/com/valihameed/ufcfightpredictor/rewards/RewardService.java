package com.valihameed.ufcfightpredictor.rewards;

import com.valihameed.ufcfightpredictor.models.*;
import com.valihameed.ufcfightpredictor.repository.*;
import com.valihameed.ufcfightpredictor.users.user;
import lombok.AllArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;

@Service
@AllArgsConstructor
public class RewardService {
    private static final Logger log = LoggerFactory.getLogger(RewardService.class);

    private final LeaderboardRepository leaderboardRepository;
    private final EventLeaderboardRepository eventLeaderboardRepository;
    private final SeasonLeaderboardRepository seasonLeaderboardRepository;
    private final PredictionResultRepository predictionResultRepository;
    private final UserPredictionRepository userPredictionRepository;
    private final FightRepository fightRepository;
    private final UserBadgeRepository userBadgeRepository;
    private final SeasonRepository seasonRepository;
    private final EventRepository eventRepository;
    private final userRepository userRepository;
    private final com.valihameed.ufcfightpredictor.notifications.NotificationService notificationService;
    private final jakarta.persistence.EntityManager entityManager;

    /**
     * Award badges for the top predictor of a completed event.
     * Called automatically when an event is marked COMPLETED, or manually by admin.
     * Event winner glow is TEMPORARY — it gets cleared when the next event's rewards are distributed.
     */
    @Transactional
    public void distributeEventRewards(Long eventId) {
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Event not found: " + eventId));

        // --- Clear previous event winner glows (temporary cosmetics expire here) ---
        List<user> previousEventGlowUsers = userRepository.findByCosmeticGlowSourceEventIdNotNull();
        for (user u : previousEventGlowUsers) {
            if (!u.getCosmeticGlowSourceEventId().equals(eventId)) {
                u.setCosmeticGlowColor(null);
                u.setCosmeticGlowSourceEventId(null);
                userRepository.save(u);
                log.info("Cleared temporary event glow from user {} (was from event {})", u.getId(), eventId);
            }
        }

        var topEntries = eventLeaderboardRepository.findPublicByEventId(eventId, PageRequest.of(0, 3));
        if (topEntries.isEmpty()) {
            log.info("No event leaderboard data for event {}, skipping reward distribution.", eventId);
            return;
        }

        EventLeaderboard winner = topEntries.getContent().get(0);
        if (winner.getTotalPoints() <= 0) {
            log.info("Event {} winner has 0 points, skipping reward.", eventId);
            return;
        }

        // Award EVENT_WINNER badge if not already awarded
        if (!userBadgeRepository.existsByUserIdAndBadgeTypeAndEventId(winner.getUserId(), "EVENT_WINNER", eventId)) {
            UserBadge badge = UserBadge.builder()
                    .userId(winner.getUserId())
                    .badgeType("EVENT_WINNER")
                    .badgeLabel(event.getName() + " Winner")
                    .eventId(eventId)
                    .awardedAt(OffsetDateTime.now())
                    .build();
            userBadgeRepository.save(badge);

            // Update cosmetic title and temporary glow
            long eventWins = userBadgeRepository.countByUserIdAndBadgeType(winner.getUserId(), "EVENT_WINNER");
            userRepository.findById(winner.getUserId()).ifPresent(u -> {
                // If user doesn't have an active season glow (which is higher priority), apply event glow
                if (u.getCosmeticGlowSourceSeasonId() == null) {
                    u.setCosmeticTitle(eventWins + "x Event Winner");
                    u.setCosmeticGlowColor("linear-gradient(90deg, #E53E3E, #B91C1C)");
                    u.setCosmeticGlowSourceEventId(eventId);
                    userRepository.save(u);
                }
            });

            // Notify the winner
            Notification note = Notification.builder()
                    .userId(winner.getUserId())
                    .type("REWARD")
                    .message("🏆 Congratulations! You won the " + event.getName() + " prediction event! Your name glows red until the next event!")
                    .build();
            notificationService.createNotification(note);

            log.info("Awarded EVENT_WINNER badge to user {} for event {}", winner.getUserId(), event.getName());
        }

        // Check for PERFECT_EVENT (100% accuracy with at least 3 predictions)
        if (winner.getCorrectPredictions() != null && winner.getTotalPredictions() != null
                && winner.getCorrectPredictions().equals(winner.getTotalPredictions())
                && winner.getTotalPredictions() >= 3) {
            if (!userBadgeRepository.existsByUserIdAndBadgeTypeAndEventId(winner.getUserId(), "PERFECT_EVENT", eventId)) {
                UserBadge perfectBadge = UserBadge.builder()
                        .userId(winner.getUserId())
                        .badgeType("PERFECT_EVENT")
                        .badgeLabel(event.getName() + " Perfect Pick")
                        .eventId(eventId)
                        .awardedAt(OffsetDateTime.now())
                        .build();
                userBadgeRepository.save(perfectBadge);
                log.info("Awarded PERFECT_EVENT badge to user {} for event {}", winner.getUserId(), event.getName());
            }
        }
    }

    /**
     * Award badges for the season champion and top-3 finishers.
     * Called when a season ends or manually by admin.
     * Season cosmetics are TEMPORARY — they get cleared when the next season's rewards are distributed.
     */
    @Transactional
    public void distributeSeasonRewards(Long seasonId) {
        Season season = seasonRepository.findById(seasonId)
                .orElseThrow(() -> new IllegalArgumentException("Season not found: " + seasonId));

        // --- Clear previous season glows (temporary cosmetics expire here) ---
        List<user> previousSeasonGlowUsers = userRepository.findByCosmeticGlowSourceSeasonIdNotNull();
        for (user u : previousSeasonGlowUsers) {
            if (!u.getCosmeticGlowSourceSeasonId().equals(seasonId)) {
                u.setCosmeticGlowColor(null);
                u.setCosmeticGlowSourceSeasonId(null);
                userRepository.save(u);
                log.info("Cleared temporary season glow from user {} (was from season {})", u.getId(), seasonId);
            }
        }

        var topEntries = seasonLeaderboardRepository.findPublicBySeasonId(seasonId, PageRequest.of(0, 3));
        if (topEntries.isEmpty()) {
            log.info("No season leaderboard data for season {}, skipping.", season.getName());
            return;
        }

        List<SeasonLeaderboard> topList = topEntries.getContent();

        // 1st Place (Gold)
        if (topList.size() > 0) {
            SeasonLeaderboard champion = topList.get(0);
            if (champion.getTotalPoints() > 0 && !userBadgeRepository.existsByUserIdAndBadgeTypeAndSeasonId(champion.getUserId(), "SEASON_CHAMPION", seasonId)) {
                UserBadge badge = UserBadge.builder()
                        .userId(champion.getUserId())
                        .badgeType("SEASON_CHAMPION")
                        .badgeLabel(season.getName() + " Champion")
                        .seasonId(seasonId)
                        .awardedAt(OffsetDateTime.now())
                        .build();
                userBadgeRepository.save(badge);

                season.setChampionUserId(champion.getUserId());
                seasonRepository.save(season);

                userRepository.findById(champion.getUserId()).ifPresent(u -> {
                    u.setCosmeticGlowColor("linear-gradient(90deg, #FFD700, #FFA500)");
                    u.setCosmeticTitle(season.getName() + " Champion");
                    u.setCosmeticGlowSourceEventId(null); // Overwrite event glow if any
                    u.setCosmeticGlowSourceSeasonId(seasonId); // Temporary season reward
                    userRepository.save(u);
                });

                Notification note = Notification.builder()
                        .userId(champion.getUserId())
                        .type("REWARD")
                        .message("👑 You are the " + season.getName() + " Champion! Your name now glows gold across the platform.")
                        .build();
                notificationService.createNotification(note);
            }
        }

        // 2nd Place (Silver)
        if (topList.size() > 1) {
            SeasonLeaderboard second = topList.get(1);
            if (second.getTotalPoints() > 0 && !userBadgeRepository.existsByUserIdAndBadgeTypeAndSeasonId(second.getUserId(), "SEASON_SILVER", seasonId)) {
                UserBadge badge = UserBadge.builder()
                        .userId(second.getUserId())
                        .badgeType("SEASON_SILVER")
                        .badgeLabel(season.getName() + " Silver")
                        .seasonId(seasonId)
                        .awardedAt(OffsetDateTime.now())
                        .build();
                userBadgeRepository.save(badge);

                userRepository.findById(second.getUserId()).ifPresent(u -> {
                    if (u.getCosmeticGlowSourceSeasonId() == null || !u.getCosmeticGlowColor().contains("#FFD700")) {
                        u.setCosmeticGlowColor("linear-gradient(90deg, #C0C0C0, #A9A9A9)");
                        u.setCosmeticTitle(season.getName() + " Silver");
                        u.setCosmeticGlowSourceEventId(null);
                        u.setCosmeticGlowSourceSeasonId(seasonId);
                        userRepository.save(u);
                    }
                });

                Notification note = Notification.builder()
                        .userId(second.getUserId())
                        .type("REWARD")
                        .message("🥈 You finished 2nd in " + season.getName() + "! Your name now glows silver.")
                        .build();
                notificationService.createNotification(note);
            }
        }

        // 3rd Place (Bronze)
        if (topList.size() > 2) {
            SeasonLeaderboard third = topList.get(2);
            if (third.getTotalPoints() > 0 && !userBadgeRepository.existsByUserIdAndBadgeTypeAndSeasonId(third.getUserId(), "SEASON_BRONZE", seasonId)) {
                UserBadge badge = UserBadge.builder()
                        .userId(third.getUserId())
                        .badgeType("SEASON_BRONZE")
                        .badgeLabel(season.getName() + " Bronze")
                        .seasonId(seasonId)
                        .awardedAt(OffsetDateTime.now())
                        .build();
                userBadgeRepository.save(badge);

                userRepository.findById(third.getUserId()).ifPresent(u -> {
                    if (u.getCosmeticGlowSourceSeasonId() == null || (!u.getCosmeticGlowColor().contains("#FFD700") && !u.getCosmeticGlowColor().contains("#C0C0C0"))) {
                        u.setCosmeticGlowColor("linear-gradient(90deg, #CD7F32, #8B4513)");
                        u.setCosmeticTitle(season.getName() + " Bronze");
                        u.setCosmeticGlowSourceEventId(null);
                        u.setCosmeticGlowSourceSeasonId(seasonId);
                        userRepository.save(u);
                    }
                });

                Notification note = Notification.builder()
                        .userId(third.getUserId())
                        .type("REWARD")
                        .message("🥉 You finished 3rd in " + season.getName() + "! Your name now glows bronze.")
                        .build();
                notificationService.createNotification(note);
            }
        }
    }

    /**
     * Check and award streak badges when a user's streak changes.
     */
    @Transactional
    public void checkStreakBadges(Long userId, int currentStreak) {
        if (currentStreak >= 25) {
            List<UserBadge> existing = userBadgeRepository.findByUserIdAndBadgeType(userId, "STREAK_25");
            if (existing.isEmpty()) {
                UserBadge badge = UserBadge.builder()
                        .userId(userId)
                        .badgeType("STREAK_25")
                        .badgeLabel("25+ Win Streak")
                        .awardedAt(OffsetDateTime.now())
                        .build();
                userBadgeRepository.save(badge);

                Notification note = Notification.builder()
                        .userId(userId)
                        .type("REWARD")
                        .message("🔥 Incredible! You hit a 25+ win streak! You've earned the legendary streak badge.")
                        .build();
                notificationService.createNotification(note);
            }
        } else if (currentStreak >= 10) {
            List<UserBadge> existing = userBadgeRepository.findByUserIdAndBadgeType(userId, "STREAK_10");
            if (existing.isEmpty()) {
                UserBadge badge = UserBadge.builder()
                        .userId(userId)
                        .badgeType("STREAK_10")
                        .badgeLabel("10+ Win Streak")
                        .awardedAt(OffsetDateTime.now())
                        .build();
                userBadgeRepository.save(badge);

                Notification note = Notification.builder()
                        .userId(userId)
                        .type("REWARD")
                        .message("🔥 You're on fire! 10+ win streak! You've earned the streak badge.")
                        .build();
                notificationService.createNotification(note);
            }
        }
    }

    /**
     * Find or create the current season based on current date.
     * Seasons run Jan 1 – Dec 31 of each year. Name format: SS{YY}
     */
    public Season getOrCreateCurrentSeason() {
        return getOrCreateSeasonForDate(OffsetDateTime.now(ZoneOffset.UTC));
    }

    /**
     * Find or create the season for a given event date (Jan 1 – Dec 31).
     * Automatically rolls over active status when the current calendar year advances,
     * while historical years are created inactive so only one season is active at a time.
     */
    public Season getOrCreateSeasonForDate(OffsetDateTime date) {
        OffsetDateTime effectiveDate = date != null ? date : OffsetDateTime.now(ZoneOffset.UTC);
        int year = effectiveDate.getYear();
        String seasonName = "SS" + (year % 100);
        int currentYear = OffsetDateTime.now(ZoneOffset.UTC).getYear();
        boolean isCurrentYear = (year == currentYear);

        Optional<Season> existingOpt = seasonRepository.findByName(seasonName);
        if (existingOpt.isPresent()) {
            Season existing = existingOpt.get();
            if (isCurrentYear && !existing.isActive()) {
                deactivateOtherActiveSeasons(seasonName);
                existing.setActive(true);
                return seasonRepository.save(existing);
            }
            return existing;
        }

        if (isCurrentYear) {
            deactivateOtherActiveSeasons(seasonName);
        }

        Season season = Season.builder()
                .name(seasonName)
                .startDate(OffsetDateTime.parse(year + "-01-01T00:00:00Z"))
                .endDate(OffsetDateTime.parse(year + "-12-31T23:59:59Z"))
                .active(isCurrentYear)
                .build();
        return seasonRepository.save(season);
    }

    private void deactivateOtherActiveSeasons(String keepSeasonName) {
        for (Season s : seasonRepository.findAll()) {
            if (s.isActive() && !keepSeasonName.equals(s.getName())) {
                s.setActive(false);
                seasonRepository.save(s);
            }
        }
    }

    /**
     * Recalculate All-Time, Season, and Event leaderboards from prediction_results (single source of truth).
     * Guarantees All-Time points == sum of all seasons' points (never less than any single season),
     * excludes canceled/no-contest non-matching picks, deduplicates prediction results, and computes exact streaks.
     */
    @Transactional
    public Map<String, Integer> recalculateAllLeaderboards() {
        log.info("Starting full recalculation of All-Time, Season, and Event leaderboards...");

        // 1. Load source-of-truth records
        List<PredictionResult> allResults = predictionResultRepository.findAll();
        Map<Long, UserPrediction> predictionMap = new HashMap<>();
        for (UserPrediction up : userPredictionRepository.findAll()) {
            predictionMap.put(up.getId(), up);
        }
        Map<Long, Fight> fightMap = new HashMap<>();
        for (Fight f : fightRepository.findAll()) {
            fightMap.put(f.getId(), f);
        }
        Map<Long, Event> eventMap = new HashMap<>();
        for (Event e : eventRepository.findAll()) {
            eventMap.put(e.getId(), e);
        }

        // Deduplicate by userPredictionId (keep latest PredictionResult id and prune stale duplicates)
        Map<Long, PredictionResult> dedupedByPrediction = new LinkedHashMap<>();
        List<PredictionResult> duplicateResultsToDelete = new ArrayList<>();
        for (PredictionResult pr : allResults) {
            if (pr.getUserPredictionId() == null) continue;
            PredictionResult existing = dedupedByPrediction.get(pr.getUserPredictionId());
            if (existing == null) {
                dedupedByPrediction.put(pr.getUserPredictionId(), pr);
            } else if (pr.getId() != null && (existing.getId() == null || pr.getId() > existing.getId())) {
                duplicateResultsToDelete.add(existing);
                dedupedByPrediction.put(pr.getUserPredictionId(), pr);
            } else {
                duplicateResultsToDelete.add(pr);
            }
        }
        if (!duplicateResultsToDelete.isEmpty()) {
            predictionResultRepository.deleteAll(duplicateResultsToDelete);
            log.info("Pruned {} duplicate prediction_results rows during recalculation.", duplicateResultsToDelete.size());
        }

        // Sort chronologically so currentStreak and bestStreak are exact
        record ScoredEntry(
                PredictionResult pr,
                UserPrediction up,
                Fight fight,
                Event event,
                OffsetDateTime sortDate) {}

        List<ScoredEntry> entries = new ArrayList<>();
        for (PredictionResult pr : dedupedByPrediction.values()) {
            UserPrediction up = predictionMap.get(pr.getUserPredictionId());
            if (up == null || up.getUserId() == null) continue;
            Fight fight = up.getFightId() != null ? fightMap.get(up.getFightId()) : null;
            if (fight == null) continue;
            Event event = fight.getEventId() != null ? eventMap.get(fight.getEventId()) : null;

            int points = pr.getPointsAwarded() != null ? pr.getPointsAwarded() : 0;
            boolean isFightCancelledOrNC = isCancelledOrNoContest(fight.getResultWinner())
                    || ("CANCELED".equalsIgnoreCase(fight.getStatus()) && points == 0);
            boolean userPredictedCancelledOrNC = isCancelledOrNoContest(up.getPredictedWinner());
            if (!Boolean.TRUE.equals(pr.getIsWinnerCorrect()) && isFightCancelledOrNC && !userPredictedCancelledOrNC) {
                continue;
            }

            OffsetDateTime sortDate = event != null && event.getEventDate() != null
                    ? event.getEventDate()
                    : (up.getSubmittedAt() != null ? up.getSubmittedAt() : OffsetDateTime.MIN);
            entries.add(new ScoredEntry(pr, up, fight, event, sortDate));
        }

        entries.sort(Comparator
                .comparing(ScoredEntry::sortDate)
                .thenComparing(e -> e.fight().getFightOrder() != null ? e.fight().getFightOrder() : Integer.MAX_VALUE)
                .thenComparing(e -> e.pr().getId() != null ? e.pr().getId() : 0L));

        OffsetDateTime now = OffsetDateTime.now();
        Map<Long, Leaderboard> allTimeByUser = new LinkedHashMap<>();
        Map<String, EventLeaderboard> eventLbMap = new LinkedHashMap<>();
        Map<String, SeasonLeaderboard> seasonLbMap = new LinkedHashMap<>();
        Map<Integer, Season> seasonCacheByYear = new HashMap<>();

        for (ScoredEntry entry : entries) {
            Long userId = entry.up().getUserId();
            int points = entry.pr().getPointsAwarded() != null ? entry.pr().getPointsAwarded() : 0;
            boolean correct = points > 0;

            // All-Time Leaderboard
            Leaderboard lb = allTimeByUser.computeIfAbsent(userId, uid -> Leaderboard.builder()
                    .userId(uid)
                    .totalPoints(0)
                    .correctPredictions(0)
                    .totalPredictions(0)
                    .currentStreak(0)
                    .bestStreak(0)
                    .lastUpdated(now)
                    .build());
            lb.setTotalPoints(lb.getTotalPoints() + points);
            lb.setTotalPredictions(lb.getTotalPredictions() + 1);
            if (correct) {
                lb.setCorrectPredictions(lb.getCorrectPredictions() + 1);
                lb.setCurrentStreak(lb.getCurrentStreak() + 1);
                lb.setBestStreak(Math.max(lb.getBestStreak(), lb.getCurrentStreak()));
            } else {
                lb.setCurrentStreak(0);
            }

            // Event Leaderboard
            if (entry.fight().getEventId() != null) {
                Long eventId = entry.fight().getEventId();
                String evKey = eventId + ":" + userId;
                EventLeaderboard elb = eventLbMap.computeIfAbsent(evKey, k -> EventLeaderboard.builder()
                        .eventId(eventId)
                        .userId(userId)
                        .totalPoints(0)
                        .correctPredictions(0)
                        .totalPredictions(0)
                        .lastUpdated(now)
                        .build());
                elb.setTotalPoints(elb.getTotalPoints() + points);
                elb.setTotalPredictions(elb.getTotalPredictions() + 1);
                if (correct) {
                    elb.setCorrectPredictions(elb.getCorrectPredictions() + 1);
                }
            }

            // Season Leaderboard (bucketed by event's actual year/season)
            OffsetDateTime seasonDate = entry.event() != null && entry.event().getEventDate() != null
                    ? entry.event().getEventDate()
                    : (entry.up().getSubmittedAt() != null ? entry.up().getSubmittedAt() : now);
            int year = seasonDate.getYear();
            Season season = seasonCacheByYear.computeIfAbsent(year, y -> getOrCreateSeasonForDate(seasonDate));
            if (season != null) {
                String sKey = season.getId() + ":" + userId;
                SeasonLeaderboard slb = seasonLbMap.computeIfAbsent(sKey, k -> SeasonLeaderboard.builder()
                        .seasonId(season.getId())
                        .userId(userId)
                        .totalPoints(0)
                        .correctPredictions(0)
                        .totalPredictions(0)
                        .currentStreak(0)
                        .bestStreak(0)
                        .lastUpdated(now)
                        .build());
                slb.setTotalPoints(slb.getTotalPoints() + points);
                slb.setTotalPredictions(slb.getTotalPredictions() + 1);
                if (correct) {
                    slb.setCorrectPredictions(slb.getCorrectPredictions() + 1);
                    slb.setCurrentStreak(slb.getCurrentStreak() + 1);
                    slb.setBestStreak(Math.max(slb.getBestStreak(), slb.getCurrentStreak()));
                } else {
                    slb.setCurrentStreak(0);
                }
            }
        }

        // 2. Replace all three summary tables cleanly in one transaction
        eventLeaderboardRepository.deleteAllInBatch();
        seasonLeaderboardRepository.deleteAllInBatch();
        leaderboardRepository.deleteAllInBatch();
        if (entityManager != null) {
            entityManager.flush();
        }

        if (!allTimeByUser.isEmpty()) {
            leaderboardRepository.saveAll(allTimeByUser.values());
        }
        if (!eventLbMap.isEmpty()) {
            eventLeaderboardRepository.saveAll(eventLbMap.values());
        }
        if (!seasonLbMap.isEmpty()) {
            seasonLeaderboardRepository.saveAll(seasonLbMap.values());
        }

        log.info("Recalculated leaderboards: allTimeUsers={}, eventRows={}, seasonRows={}",
                allTimeByUser.size(), eventLbMap.size(), seasonLbMap.size());

        return Map.of(
                "allTimeUsers", allTimeByUser.size(),
                "eventRows", eventLbMap.size(),
                "seasonRows", seasonLbMap.size()
        );
    }

    /**
     * Backfill all all-time, event, and season leaderboards based on existing prediction results,
     * and distribute rewards for all past events.
     */
    @Transactional
    public void backfillAllRewards() {
        log.info("Starting backfill of leaderboards and rewards...");
        recalculateAllLeaderboards();

        // Distribute rewards for all events present in event_leaderboard
        Set<Long> eventIds = new LinkedHashSet<>();
        for (EventLeaderboard elb : eventLeaderboardRepository.findAll()) {
            if (elb.getEventId() != null) {
                eventIds.add(elb.getEventId());
            }
        }
        for (Long eventId : eventIds) {
            try {
                distributeEventRewards(eventId);
            } catch (Exception e) {
                log.error("Failed to distribute rewards for event {}: {}", eventId, e.getMessage());
            }
        }
        log.info("Finished distributing past event rewards.");
    }

    private static boolean isCancelledOrNoContest(String label) {
        if (label == null) return false;
        return "Canceled".equalsIgnoreCase(label)
                || "No Contest".equalsIgnoreCase(label)
                || "Canceled/No Contest".equalsIgnoreCase(label);
    }
}
