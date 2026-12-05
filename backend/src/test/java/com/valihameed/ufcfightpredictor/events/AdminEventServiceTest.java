package com.valihameed.ufcfightpredictor.events;

import com.valihameed.ufcfightpredictor.models.*;
import com.valihameed.ufcfightpredictor.repository.*;
import com.valihameed.ufcfightpredictor.results.ResultProcessingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AdminEventServiceTest {

    @Mock private EventRepository eventRepository;
    @Mock private FightRepository fightRepository;
    @Mock private UserPredictionRepository userPredictionRepository;
    @Mock private PredictionResultRepository predictionResultRepository;
    @Mock private CommunityVoteRepository communityVoteRepository;
    @Mock private MlPredictionRepository mlPredictionRepository;
    @Mock private ForumThreadRepository forumThreadRepository;
    @Mock private ForumPostRepository forumPostRepository;
    @Mock private ThreadSubscriptionRepository threadSubscriptionRepository;
    @Mock private EventLeaderboardRepository eventLeaderboardRepository;
    @Mock private UserBadgeRepository userBadgeRepository;
    @Mock private ResultProcessingService resultProcessingService;

    private AdminEventService service;

    @BeforeEach
    void setUp() {
        service = new AdminEventService(
                eventRepository, fightRepository, userPredictionRepository, predictionResultRepository,
                communityVoteRepository, mlPredictionRepository, forumThreadRepository, forumPostRepository,
                threadSubscriptionRepository, eventLeaderboardRepository, userBadgeRepository, resultProcessingService);
    }

    @Test
    void mergeEvents_PreservesExactTimeMigratesPredictionsAndForumPostsAndDeletesSource() {
        OffsetDateTime exactTime = OffsetDateTime.parse("2026-12-05T15:00:00Z");
        OffsetDateTime midnightTime = OffsetDateTime.parse("2026-12-05T00:00:00Z");

        Event source = Event.builder()
                .id(10L)
                .name("UFC Fight Night: Adesanya vs. Magomedov")
                .eventDate(exactTime)
                .status("UPCOMING")
                .build();
        Event target = Event.builder()
                .id(11L)
                .name("UFC Fight Night: Adesanya vs. Kopylov")
                .eventDate(midnightTime)
                .status("UPCOMING")
                .build();

        Fight staleMain = Fight.builder().id(100L).eventId(10L).fighter1Name("Israel Adesanya").fighter2Name("Sharabutdin Magomedov").status("UPCOMING").build();
        Fight sourceCoMain = Fight.builder().id(101L).eventId(10L).fighter1Name("Ian Machado Garry").fighter2Name("Yaroslav Amosov").status("UPCOMING").build();
        Fight targetCoMain = Fight.builder().id(201L).eventId(11L).fighter1Name("Ian Machado Garry").fighter2Name("Yaroslav Amosov").status("COMPLETED").resultWinner("Ian Machado Garry").build();

        UserPrediction migratedPred = UserPrediction.builder().id(500L).userId(1L).fightId(101L).predictedWinner("Ian Machado Garry").build();
        UserPrediction dupPred = UserPrediction.builder().id(501L).userId(2L).fightId(101L).predictedWinner("Yaroslav Amosov").build();
        UserPrediction existingTargetPred = UserPrediction.builder().id(601L).userId(2L).fightId(201L).predictedWinner("Ian Machado Garry").build();

        ForumThread sourceEventThread = ForumThread.builder().id(700L).eventId(10L).fightId(null).title("Old").build();
        ForumThread targetEventThread = ForumThread.builder().id(701L).eventId(11L).fightId(null).title("New").build();
        ForumPost eventPost = ForumPost.builder().id(800L).threadId(700L).userId(1L).content("Hyped!").build();

        when(eventRepository.findById(10L)).thenReturn(Optional.of(source));
        when(eventRepository.findById(11L)).thenReturn(Optional.of(target));
        when(fightRepository.findByEventIdOrderByFightOrderAsc(10L)).thenReturn(List.of(staleMain, sourceCoMain));
        when(fightRepository.findByEventIdOrderByFightOrderAsc(11L)).thenReturn(List.of(targetCoMain));

        when(userPredictionRepository.findByFightId(100L)).thenReturn(List.of());
        when(userPredictionRepository.findByFightId(101L)).thenReturn(List.of(migratedPred, dupPred));
        when(userPredictionRepository.findByFightId(201L)).thenReturn(List.of(migratedPred, existingTargetPred));
        when(userPredictionRepository.findFirstByUserIdAndFightId(1L, 201L)).thenReturn(Optional.empty());
        when(userPredictionRepository.findFirstByUserIdAndFightId(2L, 201L)).thenReturn(Optional.of(existingTargetPred));
        when(predictionResultRepository.findByUserPredictionId(501L)).thenReturn(List.of());

        when(communityVoteRepository.findByFightId(any())).thenReturn(Optional.empty());
        when(mlPredictionRepository.findByFightId(any())).thenReturn(Optional.empty());
        when(forumThreadRepository.findByFightId(any())).thenReturn(List.of());
        when(forumThreadRepository.findByEventId(10L)).thenReturn(List.of(sourceEventThread));
        when(forumThreadRepository.findByEventId(11L)).thenReturn(List.of(targetEventThread));
        when(forumPostRepository.findByThreadId(700L)).thenReturn(List.of(eventPost));
        when(threadSubscriptionRepository.findByThreadId(700L)).thenReturn(List.of());
        when(userBadgeRepository.findByEventId(10L)).thenReturn(List.of());
        when(eventLeaderboardRepository.findByEventId(10L)).thenReturn(List.of());

        AdminEventService.MergeEventsResponse res = service.mergeEvents(10L, 11L);

        assertEquals(1, res.getMergedFights());
        assertEquals(1, res.getRemovedStaleFights());
        assertEquals(1, res.getMovedPredictions());
        assertEquals(1, res.getSkippedDuplicatePredictions());
        assertEquals(1, res.getMovedForumPosts());
        assertEquals(exactTime, target.getEventDate());
        assertEquals(201L, migratedPred.getFightId());
        assertEquals(701L, eventPost.getThreadId());

        verify(userPredictionRepository).delete(dupPred);
        verify(fightRepository).delete(staleMain);
        verify(fightRepository).delete(sourceCoMain);
        verify(eventRepository).delete(source);
        verify(resultProcessingService).processFightResult(201L);
    }

    @Test
    void mergeEvents_SameId_ThrowsIllegalArgument() {
        assertThrows(IllegalArgumentException.class, () -> service.mergeEvents(10L, 10L));
    }
}
