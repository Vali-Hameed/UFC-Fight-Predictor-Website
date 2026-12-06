package com.valihameed.ufcfightpredictor.rewards;

import com.valihameed.ufcfightpredictor.models.*;
import com.valihameed.ufcfightpredictor.notifications.NotificationService;
import com.valihameed.ufcfightpredictor.repository.*;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RewardServiceTest {

    @Mock private LeaderboardRepository leaderboardRepository;
    @Mock private EventLeaderboardRepository eventLeaderboardRepository;
    @Mock private SeasonLeaderboardRepository seasonLeaderboardRepository;
    @Mock private PredictionResultRepository predictionResultRepository;
    @Mock private UserPredictionRepository userPredictionRepository;
    @Mock private FightRepository fightRepository;
    @Mock private UserBadgeRepository userBadgeRepository;
    @Mock private SeasonRepository seasonRepository;
    @Mock private EventRepository eventRepository;
    @Mock private userRepository userRepository;
    @Mock private NotificationService notificationService;
    @Mock private EntityManager entityManager;

    private RewardService rewardService;

    @BeforeEach
    void setUp() {
        rewardService = new RewardService(
                leaderboardRepository,
                eventLeaderboardRepository,
                seasonLeaderboardRepository,
                predictionResultRepository,
                userPredictionRepository,
                fightRepository,
                userBadgeRepository,
                seasonRepository,
                eventRepository,
                userRepository,
                notificationService,
                entityManager
        );
    }

    @Test
    @SuppressWarnings("unchecked")
    void recalculateAllLeaderboards_RebuildsConsistentAllTimeSeasonAndEventTotals() {
        Long userId = 7L;
        Event ev2025 = Event.builder().id(1L).name("UFC 315").eventDate(OffsetDateTime.parse("2025-11-15T22:00:00Z")).build();
        Event ev2026 = Event.builder().id(2L).name("UFC 325").eventDate(OffsetDateTime.parse("2026-05-10T22:00:00Z")).build();

        Fight f1 = Fight.builder().id(10L).eventId(1L).fightOrder(1).status("COMPLETED").resultWinner("Fighter A").build();
        Fight f2 = Fight.builder().id(11L).eventId(2L).fightOrder(1).status("COMPLETED").resultWinner("Fighter B").build();
        Fight fCanceled = Fight.builder().id(12L).eventId(2L).fightOrder(2).status("CANCELED").resultWinner("Canceled").build();

        UserPrediction up1 = UserPrediction.builder().id(100L).userId(userId).fightId(10L).predictedWinner("Fighter A").build();
        UserPrediction up2 = UserPrediction.builder().id(101L).userId(userId).fightId(11L).predictedWinner("Fighter B").build();
        UserPrediction upCanceled = UserPrediction.builder().id(102L).userId(userId).fightId(12L).predictedWinner("Fighter C").build();

        // Include a duplicate PredictionResult row for up2 to verify deduplication
        PredictionResult pr1 = PredictionResult.builder().id(1L).userPredictionId(100L).isWinnerCorrect(true).pointsAwarded(14).build();
        PredictionResult pr2Old = PredictionResult.builder().id(2L).userPredictionId(101L).isWinnerCorrect(true).pointsAwarded(10).build();
        PredictionResult pr2Latest = PredictionResult.builder().id(3L).userPredictionId(101L).isWinnerCorrect(true).pointsAwarded(31).build();
        PredictionResult prCanceled = PredictionResult.builder().id(4L).userPredictionId(102L).isWinnerCorrect(false).pointsAwarded(0).build();

        Season ss25 = Season.builder().id(25L).name("SS25").active(false).build();
        Season ss26 = Season.builder().id(26L).name("SS26").active(true).build();

        when(predictionResultRepository.findAll()).thenReturn(List.of(pr1, pr2Old, pr2Latest, prCanceled));
        when(userPredictionRepository.findAll()).thenReturn(List.of(up1, up2, upCanceled));
        when(fightRepository.findAll()).thenReturn(List.of(f1, f2, fCanceled));
        when(eventRepository.findAll()).thenReturn(List.of(ev2025, ev2026));
        when(seasonRepository.findByName("SS25")).thenReturn(Optional.of(ss25));
        when(seasonRepository.findByName("SS26")).thenReturn(Optional.of(ss26));

        Map<String, Integer> summary = rewardService.recalculateAllLeaderboards();

        assertThat(summary).containsEntry("allTimeUsers", 1);
        assertThat(summary).containsEntry("seasonRows", 2);
        assertThat(summary).containsEntry("eventRows", 2);

        ArgumentCaptor<Iterable<Leaderboard>> lbCaptor = ArgumentCaptor.forClass(Iterable.class);
        verify(leaderboardRepository).saveAll(lbCaptor.capture());
        Collection<Leaderboard> savedAllTime = (Collection<Leaderboard>) lbCaptor.getValue();
        Leaderboard userAllTime = savedAllTime.iterator().next();

        // 14 (2025) + 31 (2026) = 45 points, 2 predictions (canceled excluded, duplicate deduped)
        assertThat(userAllTime.getTotalPoints()).isEqualTo(45);
        assertThat(userAllTime.getCorrectPredictions()).isEqualTo(2);
        assertThat(userAllTime.getTotalPredictions()).isEqualTo(2);
        assertThat(userAllTime.getCurrentStreak()).isEqualTo(2);
        assertThat(userAllTime.getBestStreak()).isEqualTo(2);

        ArgumentCaptor<Iterable<SeasonLeaderboard>> slbCaptor = ArgumentCaptor.forClass(Iterable.class);
        verify(seasonLeaderboardRepository).saveAll(slbCaptor.capture());
        Collection<SeasonLeaderboard> savedSeasons = (Collection<SeasonLeaderboard>) slbCaptor.getValue();
        int sumOfSeasons = savedSeasons.stream().mapToInt(SeasonLeaderboard::getTotalPoints).sum();

        assertThat(sumOfSeasons).isEqualTo(userAllTime.getTotalPoints());
        assertThat(savedSeasons).anySatisfy(s -> {
            assertThat(s.getSeasonId()).isEqualTo(25L);
            assertThat(s.getTotalPoints()).isEqualTo(14);
        });
        assertThat(savedSeasons).anySatisfy(s -> {
            assertThat(s.getSeasonId()).isEqualTo(26L);
            assertThat(s.getTotalPoints()).isEqualTo(31);
        });
        verify(predictionResultRepository).deleteAll(List.of(pr2Old));
    }

    @Test
    void getOrCreateSeasonForDate_DeactivatesPreviousActiveSeasonOnCurrentYearRollover() {
        int currentYear = OffsetDateTime.now(java.time.ZoneOffset.UTC).getYear();
        String currentName = "SS" + (currentYear % 100);
        Season oldActive = Season.builder().id(1L).name("SS" + ((currentYear - 1) % 100)).active(true).build();

        when(seasonRepository.findByName(currentName)).thenReturn(Optional.empty());
        when(seasonRepository.findAll()).thenReturn(List.of(oldActive));
        when(seasonRepository.save(any(Season.class))).thenAnswer(inv -> inv.getArgument(0));

        Season created = rewardService.getOrCreateSeasonForDate(OffsetDateTime.now(java.time.ZoneOffset.UTC));

        assertThat(oldActive.isActive()).isFalse();
        assertThat(created.getName()).isEqualTo(currentName);
        assertThat(created.isActive()).isTrue();
    }
}
