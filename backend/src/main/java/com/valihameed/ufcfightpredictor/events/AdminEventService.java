package com.valihameed.ufcfightpredictor.events;

import com.valihameed.ufcfightpredictor.models.*;
import com.valihameed.ufcfightpredictor.repository.*;
import com.valihameed.ufcfightpredictor.results.ResultProcessingService;
import com.valihameed.ufcfightpredictor.rewards.RewardService;
import com.valihameed.ufcfightpredictor.scraper.ScraperUtils;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;

@Slf4j
@Service
public class AdminEventService {

    private final EventRepository eventRepository;
    private final FightRepository fightRepository;
    private final UserPredictionRepository userPredictionRepository;
    private final PredictionResultRepository predictionResultRepository;
    private final CommunityVoteRepository communityVoteRepository;
    private final MlPredictionRepository mlPredictionRepository;
    private final ForumThreadRepository forumThreadRepository;
    private final ForumPostRepository forumPostRepository;
    private final ThreadSubscriptionRepository threadSubscriptionRepository;
    private final EventLeaderboardRepository eventLeaderboardRepository;
    private final UserBadgeRepository userBadgeRepository;
    private final ResultProcessingService resultProcessingService;
    private final RewardService rewardService;

    @Autowired
    public AdminEventService(
            EventRepository eventRepository,
            FightRepository fightRepository,
            UserPredictionRepository userPredictionRepository,
            PredictionResultRepository predictionResultRepository,
            CommunityVoteRepository communityVoteRepository,
            MlPredictionRepository mlPredictionRepository,
            ForumThreadRepository forumThreadRepository,
            ForumPostRepository forumPostRepository,
            ThreadSubscriptionRepository threadSubscriptionRepository,
            EventLeaderboardRepository eventLeaderboardRepository,
            UserBadgeRepository userBadgeRepository,
            ResultProcessingService resultProcessingService,
            RewardService rewardService) {
        this.eventRepository = eventRepository;
        this.fightRepository = fightRepository;
        this.userPredictionRepository = userPredictionRepository;
        this.predictionResultRepository = predictionResultRepository;
        this.communityVoteRepository = communityVoteRepository;
        this.mlPredictionRepository = mlPredictionRepository;
        this.forumThreadRepository = forumThreadRepository;
        this.forumPostRepository = forumPostRepository;
        this.threadSubscriptionRepository = threadSubscriptionRepository;
        this.eventLeaderboardRepository = eventLeaderboardRepository;
        this.userBadgeRepository = userBadgeRepository;
        this.resultProcessingService = resultProcessingService;
        this.rewardService = rewardService;
    }

    public AdminEventService(
            EventRepository eventRepository,
            FightRepository fightRepository,
            UserPredictionRepository userPredictionRepository,
            PredictionResultRepository predictionResultRepository,
            CommunityVoteRepository communityVoteRepository,
            MlPredictionRepository mlPredictionRepository,
            ForumThreadRepository forumThreadRepository,
            ForumPostRepository forumPostRepository,
            ThreadSubscriptionRepository threadSubscriptionRepository,
            EventLeaderboardRepository eventLeaderboardRepository,
            UserBadgeRepository userBadgeRepository,
            ResultProcessingService resultProcessingService) {
        this(eventRepository, fightRepository, userPredictionRepository, predictionResultRepository,
                communityVoteRepository, mlPredictionRepository, forumThreadRepository, forumPostRepository,
                threadSubscriptionRepository, eventLeaderboardRepository, userBadgeRepository,
                resultProcessingService, null);
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MergeEventsResponse {
        private Long sourceEventId;
        private Long targetEventId;
        private String targetEventName;
        private OffsetDateTime targetEventDate;
        private int mergedFights;
        private int removedStaleFights;
        private int movedPredictions;
        private int skippedDuplicatePredictions;
        private int movedForumPosts;
    }

    @Transactional
    public MergeEventsResponse mergeEvents(Long sourceEventId, Long targetEventId) {
        if (sourceEventId == null || targetEventId == null) {
            throw new IllegalArgumentException("Both sourceEventId and targetEventId are required.");
        }
        if (sourceEventId.equals(targetEventId)) {
            throw new IllegalArgumentException("sourceEventId and targetEventId must be different.");
        }

        Event source = eventRepository.findById(sourceEventId)
                .orElseThrow(() -> new IllegalArgumentException("Source event not found: " + sourceEventId));
        Event target = eventRepository.findById(targetEventId)
                .orElseThrow(() -> new IllegalArgumentException("Target event not found: " + targetEventId));

        // 1. Preserve exact non-midnight timestamp if target fell back to 00:00:00Z
        if (source.getEventDate() != null && target.getEventDate() != null) {
            boolean targetIsMidnight = isMidnightUtc(target.getEventDate());
            boolean sourceIsMidnight = isMidnightUtc(source.getEventDate());
            long hoursDiff = Math.abs(Duration.between(source.getEventDate(), target.getEventDate()).toHours());
            if (targetIsMidnight && !sourceIsMidnight && hoursDiff <= 36) {
                target.setEventDate(source.getEventDate());
                eventRepository.save(target);
            }
        } else if (target.getEventDate() == null && source.getEventDate() != null) {
            target.setEventDate(source.getEventDate());
            eventRepository.save(target);
        }

        List<Fight> sourceFights = fightRepository.findByEventIdOrderByFightOrderAsc(sourceEventId);
        List<Fight> targetFights = fightRepository.findByEventIdOrderByFightOrderAsc(targetEventId);

        int mergedFights = 0;
        int removedStaleFights = 0;
        int movedPredictions = 0;
        int skippedDuplicatePredictions = 0;
        int movedForumPosts = 0;

        Set<Long> targetFightsNeedingReprocess = new HashSet<>();

        // 2. Merge or clean up each fight from source event
        for (Fight sourceFight : sourceFights) {
            Fight targetFight = ScraperUtils.fuzzyMatchFight(
                    targetFights, sourceFight.getFighter1Name(), sourceFight.getFighter2Name());

            if (targetFight != null) {
                mergedFights++;

                // Migrate UserPredictions
                List<UserPrediction> sourcePreds = userPredictionRepository.findByFightId(sourceFight.getId());
                boolean anyPredMovedToTarget = false;
                for (UserPrediction pred : sourcePreds) {
                    Optional<UserPrediction> existingTargetPred =
                            userPredictionRepository.findFirstByUserIdAndFightId(pred.getUserId(), targetFight.getId());
                    if (existingTargetPred.isPresent()) {
                        // User already predicted on the target fight — keep target prediction and remove duplicate
                        List<PredictionResult> staleResults = predictionResultRepository.findByUserPredictionId(pred.getId());
                        if (!staleResults.isEmpty()) {
                            predictionResultRepository.deleteAll(staleResults);
                        }
                        userPredictionRepository.delete(pred);
                        skippedDuplicatePredictions++;
                    } else {
                        pred.setFightId(targetFight.getId());
                        // Normalize winner spelling to match target fight
                        if (pred.getPredictedWinner() != null) {
                            if (ScraperUtils.isMatch(targetFight.getFighter1Name(), pred.getPredictedWinner())) {
                                pred.setPredictedWinner(targetFight.getFighter1Name());
                            } else if (ScraperUtils.isMatch(targetFight.getFighter2Name(), pred.getPredictedWinner())) {
                                pred.setPredictedWinner(targetFight.getFighter2Name());
                            }
                        }
                        userPredictionRepository.save(pred);
                        movedPredictions++;
                        anyPredMovedToTarget = true;
                    }
                }

                // Recompute CommunityVote totals for target fight and delete source vote
                communityVoteRepository.findByFightId(sourceFight.getId())
                        .ifPresent(communityVoteRepository::delete);
                if (anyPredMovedToTarget) {
                    recomputeCommunityVote(targetFight);
                    if ("COMPLETED".equals(targetFight.getStatus()) || "CANCELED".equals(targetFight.getStatus())) {
                        targetFightsNeedingReprocess.add(targetFight.getId());
                    }
                }

                // Remove source ML prediction cache (target has its own)
                mlPredictionRepository.findByFightId(sourceFight.getId())
                        .ifPresent(mlPredictionRepository::delete);

                // Merge fight-level forum threads
                movedForumPosts += mergeFightThreads(sourceFight.getId(), targetFight, targetEventId);

                // Delete source fight
                fightRepository.delete(sourceFight);
            } else {
                // Unmatched / canceled pullout bout (e.g., Adesanya vs. Magomedov)
                removedStaleFights++;
                deleteStaleFight(sourceFight);
            }
        }

        // 3. Merge event-level forum threads (fightId == null)
        movedForumPosts += mergeEventThreads(sourceEventId, target);

        // 4. Re-point badges and remove stale source event leaderboard rows
        List<UserBadge> sourceBadges = userBadgeRepository.findByEventId(sourceEventId);
        for (UserBadge badge : sourceBadges) {
            if (!userBadgeRepository.existsByUserIdAndBadgeTypeAndEventId(
                    badge.getUserId(), badge.getBadgeType(), targetEventId)) {
                badge.setEventId(targetEventId);
                userBadgeRepository.save(badge);
            } else {
                userBadgeRepository.delete(badge);
            }
        }

        List<EventLeaderboard> sourceLeaderboards = eventLeaderboardRepository.findByEventId(sourceEventId);
        if (!sourceLeaderboards.isEmpty()) {
            eventLeaderboardRepository.deleteAll(sourceLeaderboards);
        }

        // 5. Re-process already-completed target fights that received newly migrated predictions
        for (Long fightId : targetFightsNeedingReprocess) {
            try {
                resultProcessingService.processFightResult(fightId);
            } catch (Exception ex) {
                log.warn("Failed to reprocess results for merged fight {}: {}", fightId, ex.getMessage());
            }
        }

        // 6. Delete duplicate source event
        eventRepository.delete(source);

        // 7. If any source event had scored leaderboards or removed fights, keep all leaderboards strictly in sync
        if (rewardService != null && (!sourceLeaderboards.isEmpty() || removedStaleFights > 0 || skippedDuplicatePredictions > 0)) {
            rewardService.recalculateAllLeaderboards();
        }

        log.info("Merged duplicate event {} ('{}') into {} ('{}'): mergedFights={}, removedStaleFights={}, movedPredictions={}, movedForumPosts={}",
                sourceEventId, source.getName(), targetEventId, target.getName(),
                mergedFights, removedStaleFights, movedPredictions, movedForumPosts);

        return MergeEventsResponse.builder()
                .sourceEventId(sourceEventId)
                .targetEventId(targetEventId)
                .targetEventName(target.getName())
                .targetEventDate(target.getEventDate())
                .mergedFights(mergedFights)
                .removedStaleFights(removedStaleFights)
                .movedPredictions(movedPredictions)
                .skippedDuplicatePredictions(skippedDuplicatePredictions)
                .movedForumPosts(movedForumPosts)
                .build();
    }

    private void deleteStaleFight(Fight fight) {
        List<UserPrediction> preds = userPredictionRepository.findByFightId(fight.getId());
        for (UserPrediction pred : preds) {
            List<PredictionResult> results = predictionResultRepository.findByUserPredictionId(pred.getId());
            if (!results.isEmpty()) {
                predictionResultRepository.deleteAll(results);
            }
        }
        if (!preds.isEmpty()) {
            userPredictionRepository.deleteAll(preds);
        }
        communityVoteRepository.findByFightId(fight.getId()).ifPresent(communityVoteRepository::delete);
        mlPredictionRepository.findByFightId(fight.getId()).ifPresent(mlPredictionRepository::delete);

        List<ForumThread> threads = forumThreadRepository.findByFightId(fight.getId());
        for (ForumThread thread : threads) {
            List<ForumPost> posts = forumPostRepository.findByThreadId(thread.getId());
            if (!posts.isEmpty()) forumPostRepository.deleteAll(posts);
            List<ThreadSubscription> subs = threadSubscriptionRepository.findByThreadId(thread.getId());
            if (!subs.isEmpty()) threadSubscriptionRepository.deleteAll(subs);
            forumThreadRepository.delete(thread);
        }
        fightRepository.delete(fight);
    }

    private int mergeFightThreads(Long sourceFightId, Fight targetFight, Long targetEventId) {
        List<ForumThread> sourceThreads = forumThreadRepository.findByFightId(sourceFightId);
        if (sourceThreads.isEmpty()) return 0;

        List<ForumThread> targetThreads = forumThreadRepository.findByFightId(targetFight.getId());
        ForumThread targetThread = targetThreads.isEmpty()
                ? forumThreadRepository.save(ForumThread.builder()
                        .eventId(targetEventId)
                        .fightId(targetFight.getId())
                        .title(targetFight.getFighter1Name() + " vs " + targetFight.getFighter2Name() + " Discussion")
                        .createdAt(OffsetDateTime.now())
                        .build())
                : targetThreads.get(0);

        return mergeThreadsIntoTarget(sourceThreads, targetThread);
    }

    private int mergeEventThreads(Long sourceEventId, Event targetEvent) {
        List<ForumThread> sourceEventThreads = forumThreadRepository.findByEventId(sourceEventId)
                .stream()
                .filter(t -> t.getFightId() == null)
                .toList();
        if (sourceEventThreads.isEmpty()) return 0;

        List<ForumThread> targetEventThreads = forumThreadRepository.findByEventId(targetEvent.getId())
                .stream()
                .filter(t -> t.getFightId() == null)
                .toList();
        ForumThread targetThread = targetEventThreads.isEmpty()
                ? forumThreadRepository.save(ForumThread.builder()
                        .eventId(targetEvent.getId())
                        .title(targetEvent.getName() + " Discussion")
                        .createdAt(OffsetDateTime.now())
                        .build())
                : targetEventThreads.get(0);

        return mergeThreadsIntoTarget(sourceEventThreads, targetThread);
    }

    private int mergeThreadsIntoTarget(List<ForumThread> sourceThreads, ForumThread targetThread) {
        int movedPosts = 0;
        for (ForumThread sourceThread : sourceThreads) {
            if (sourceThread.getId().equals(targetThread.getId())) continue;

            List<ForumPost> posts = forumPostRepository.findByThreadId(sourceThread.getId());
            for (ForumPost post : posts) {
                post.setThreadId(targetThread.getId());
                forumPostRepository.save(post);
                movedPosts++;
            }

            List<ThreadSubscription> subs = threadSubscriptionRepository.findByThreadId(sourceThread.getId());
            for (ThreadSubscription sub : subs) {
                if (threadSubscriptionRepository.findByUserIdAndThreadId(sub.getUserId(), targetThread.getId()).isEmpty()) {
                    sub.setThreadId(targetThread.getId());
                    threadSubscriptionRepository.save(sub);
                } else {
                    threadSubscriptionRepository.delete(sub);
                }
            }

            forumThreadRepository.delete(sourceThread);
        }
        return movedPosts;
    }

    private void recomputeCommunityVote(Fight targetFight) {
        List<UserPrediction> allPreds = userPredictionRepository.findByFightId(targetFight.getId());
        int f1Votes = 0;
        int f2Votes = 0;
        for (UserPrediction p : allPreds) {
            if (p.getPredictedWinner() == null) continue;
            if (ScraperUtils.isMatch(targetFight.getFighter1Name(), p.getPredictedWinner())) {
                f1Votes++;
            } else if (ScraperUtils.isMatch(targetFight.getFighter2Name(), p.getPredictedWinner())) {
                f2Votes++;
            }
        }
        CommunityVote vote = communityVoteRepository.findByFightId(targetFight.getId())
                .orElseGet(() -> CommunityVote.builder().fightId(targetFight.getId()).build());
        vote.setFighter1Votes(f1Votes);
        vote.setFighter2Votes(f2Votes);
        vote.setLastUpdated(OffsetDateTime.now());
        communityVoteRepository.save(vote);
    }

    private static boolean isMidnightUtc(OffsetDateTime dt) {
        return dt != null && dt.withOffsetSameInstant(ZoneOffset.UTC).toLocalTime().equals(LocalTime.MIDNIGHT);
    }
}
