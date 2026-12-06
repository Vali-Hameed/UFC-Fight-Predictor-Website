package com.valihameed.ufcfightpredictor.results;

import com.valihameed.ufcfightpredictor.models.*;
import com.valihameed.ufcfightpredictor.repository.*;
import com.valihameed.ufcfightpredictor.repository.EventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class ResultProcessingServiceTest {

    @Mock private FightRepository fightRepository;
    @Mock private UserPredictionRepository userPredictionRepository;
    @Mock private PredictionResultRepository predictionResultRepository;
    @Mock private LeaderboardRepository leaderboardRepository;
    @Mock private com.valihameed.ufcfightpredictor.notifications.NotificationService notificationService;
    @Mock private EventRepository eventRepository;
    @Mock private EventLeaderboardRepository eventLeaderboardRepository;
    @Mock private SeasonLeaderboardRepository seasonLeaderboardRepository;
    @Mock private com.valihameed.ufcfightpredictor.rewards.RewardService rewardService;
    @Mock private com.valihameed.ufcfightpredictor.github.GitHubActionsTriggerService gitHubActionsTriggerService;

    private ResultProcessingService underTest;

    @BeforeEach
    void setUp() {
        underTest = new ResultProcessingService(
                fightRepository,
                userPredictionRepository,
                predictionResultRepository,
                leaderboardRepository,
                notificationService,
                eventRepository,
                eventLeaderboardRepository,
                seasonLeaderboardRepository,
                rewardService,
                gitHubActionsTriggerService
        );
    }

    @Test
    void processFightResultPerfectPrediction() {
        // Given
        Long fightId = 1L;
        Fight fight = new Fight();
        fight.setId(fightId);
        fight.setResultWinner("Conor McGregor");
        fight.setResultMethod("KO/TKO");
        fight.setResultRound(2);

        UserPrediction prediction = new UserPrediction();
        prediction.setId(10L);
        prediction.setUserId(100L);
        prediction.setPredictedWinner("Conor McGregor");
        prediction.setPredictedMethod("KO/TKO");
        prediction.setPredictedRound(2);

        Leaderboard leaderboard = Leaderboard.builder()
                .userId(100L)
                .totalPoints(0)
                .totalPredictions(0)
                .correctPredictions(0)
                .currentStreak(0)
                .bestStreak(0)
                .build();

        given(fightRepository.findById(fightId)).willReturn(Optional.of(fight));
        given(userPredictionRepository.findByFightId(fightId)).willReturn(List.of(prediction));
        given(predictionResultRepository.findByUserPredictionId(10L)).willReturn(Collections.emptyList());
        given(leaderboardRepository.findByUserId(100L)).willReturn(Optional.of(leaderboard));

        // When
        underTest.processFightResult(fightId);

        // Then
        ArgumentCaptor<PredictionResult> resultCaptor = ArgumentCaptor.forClass(PredictionResult.class);
        verify(predictionResultRepository).save(resultCaptor.capture());
        PredictionResult savedResult = resultCaptor.getValue();
        
        assertThat(savedResult.getIsWinnerCorrect()).isTrue();
        assertThat(savedResult.getIsMethodCorrect()).isTrue();
        assertThat(savedResult.getIsRoundCorrect()).isTrue();
        assertThat(savedResult.getPointsAwarded()).isEqualTo(10 + 4 + 7 + 10); // 31 points

        ArgumentCaptor<Leaderboard> lbCaptor = ArgumentCaptor.forClass(Leaderboard.class);
        verify(leaderboardRepository).save(lbCaptor.capture());
        Leaderboard savedLb = lbCaptor.getValue();
        
        assertThat(savedLb.getTotalPoints()).isEqualTo(31);
        assertThat(savedLb.getCorrectPredictions()).isEqualTo(1);
        assertThat(savedLb.getCurrentStreak()).isEqualTo(1);
    }

    @Test
    void processFightResultIncorrectPrediction() {
        // Given
        Long fightId = 1L;
        Fight fight = new Fight();
        fight.setId(fightId);
        fight.setResultWinner("Conor McGregor");
        fight.setResultMethod("KO/TKO");
        fight.setResultRound(2);

        UserPrediction prediction = new UserPrediction();
        prediction.setId(10L);
        prediction.setUserId(100L);
        prediction.setPredictedWinner("Dustin Poirier");
        prediction.setPredictedMethod("DEC");
        prediction.setPredictedRound(3);

        Leaderboard leaderboard = Leaderboard.builder()
                .userId(100L)
                .totalPoints(50)
                .totalPredictions(5)
                .correctPredictions(2)
                .currentStreak(2)
                .bestStreak(2)
                .build();

        given(fightRepository.findById(fightId)).willReturn(Optional.of(fight));
        given(userPredictionRepository.findByFightId(fightId)).willReturn(List.of(prediction));
        given(predictionResultRepository.findByUserPredictionId(10L)).willReturn(Collections.emptyList());
        given(leaderboardRepository.findByUserId(100L)).willReturn(Optional.of(leaderboard));

        // When
        underTest.processFightResult(fightId);

        // Then
        ArgumentCaptor<PredictionResult> resultCaptor = ArgumentCaptor.forClass(PredictionResult.class);
        verify(predictionResultRepository).save(resultCaptor.capture());
        PredictionResult savedResult = resultCaptor.getValue();
        
        assertThat(savedResult.getIsWinnerCorrect()).isFalse();
        assertThat(savedResult.getPointsAwarded()).isEqualTo(0);

        ArgumentCaptor<Leaderboard> lbCaptor = ArgumentCaptor.forClass(Leaderboard.class);
        verify(leaderboardRepository).save(lbCaptor.capture());
        Leaderboard savedLb = lbCaptor.getValue();
        
        assertThat(savedLb.getTotalPoints()).isEqualTo(50);
        assertThat(savedLb.getTotalPredictions()).isEqualTo(6);
        assertThat(savedLb.getCurrentStreak()).isEqualTo(0); // Streak reset
    }

    @Test
    void willThrowWhenFightResultNotSet() {
        // Given
        Fight fight = new Fight();
        fight.setId(1L);
        // Result Winner is null

        given(fightRepository.findById(1L)).willReturn(Optional.of(fight));

        // When / Then
        assertThatThrownBy(() -> underTest.processFightResult(1L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Fight result not set");
    }

    @Test
    void processFightResultSkipsNotificationWhenOptedOut() {
        // Given
        Long fightId = 1L;
        Fight fight = new Fight();
        fight.setId(fightId);
        fight.setResultWinner("Conor McGregor");
        fight.setResultMethod("KO/TKO");
        fight.setResultRound(2);

        UserPrediction prediction = new UserPrediction();
        prediction.setId(10L);
        prediction.setUserId(100L);
        prediction.setPredictedWinner("Conor McGregor");
        prediction.setPredictedMethod("KO/TKO");
        prediction.setPredictedRound(2);
        prediction.setOptOutResultNotification(true);

        Leaderboard leaderboard = Leaderboard.builder()
                .userId(100L)
                .totalPoints(0)
                .build();

        given(fightRepository.findById(fightId)).willReturn(Optional.of(fight));
        given(userPredictionRepository.findByFightId(fightId)).willReturn(List.of(prediction));
        given(predictionResultRepository.findByUserPredictionId(10L)).willReturn(Collections.emptyList());
        given(leaderboardRepository.findByUserId(100L)).willReturn(Optional.of(leaderboard));

        // When
        underTest.processFightResult(fightId);

        // Then
        verify(notificationService, never()).createNotification(any());
    }

    @Test
    void processFightResult_DecisionVariants_MatchDecisionPrediction() {
        // Given
        Long fightId = 1L;
        Fight fight = new Fight();
        fight.setId(fightId);
        fight.setResultWinner("Sean Strickland");
        fight.setResultMethod("Decision - Unanimous");

        UserPrediction prediction = new UserPrediction();
        prediction.setId(10L);
        prediction.setUserId(100L);
        prediction.setPredictedWinner("Sean Strickland");
        prediction.setPredictedMethod("Decision");
        prediction.setPredictedRound(0);

        Leaderboard leaderboard = Leaderboard.builder()
                .userId(100L)
                .totalPoints(0)
                .build();

        given(fightRepository.findById(fightId)).willReturn(Optional.of(fight));
        given(userPredictionRepository.findByFightId(fightId)).willReturn(List.of(prediction));
        given(predictionResultRepository.findByUserPredictionId(10L)).willReturn(Collections.emptyList());
        given(leaderboardRepository.findByUserId(100L)).willReturn(Optional.of(leaderboard));

        // When
        underTest.processFightResult(fightId);

        // Then
        ArgumentCaptor<PredictionResult> resultCaptor = ArgumentCaptor.forClass(PredictionResult.class);
        verify(predictionResultRepository).save(resultCaptor.capture());
        PredictionResult savedResult = resultCaptor.getValue();

        assertThat(savedResult.getIsWinnerCorrect()).isTrue();
        assertThat(savedResult.getIsMethodCorrect()).isTrue();
        assertThat(savedResult.getPointsAwarded()).isEqualTo(14); // 10 base + 4 method
    }

    @Test
    void processFightResult_UnknownResultMethod_AwardsBaseWinnerPointsWithoutPenalty() {
        // Given
        Long fightId = 1L;
        Fight fight = new Fight();
        fight.setId(fightId);
        fight.setResultWinner("Conor McGregor");
        fight.setResultMethod(null); // Unknown / missing method

        UserPrediction prediction = new UserPrediction();
        prediction.setId(10L);
        prediction.setUserId(100L);
        prediction.setPredictedWinner("Conor McGregor");
        prediction.setPredictedMethod("KO/TKO"); // User chose specific method
        prediction.setPredictedRound(0);

        Leaderboard leaderboard = Leaderboard.builder()
                .userId(100L)
                .totalPoints(0)
                .build();

        given(fightRepository.findById(fightId)).willReturn(Optional.of(fight));
        given(userPredictionRepository.findByFightId(fightId)).willReturn(List.of(prediction));
        given(predictionResultRepository.findByUserPredictionId(10L)).willReturn(Collections.emptyList());
        given(leaderboardRepository.findByUserId(100L)).willReturn(Optional.of(leaderboard));

        // When
        underTest.processFightResult(fightId);

        // Then
        ArgumentCaptor<PredictionResult> resultCaptor = ArgumentCaptor.forClass(PredictionResult.class);
        verify(predictionResultRepository).save(resultCaptor.capture());
        PredictionResult savedResult = resultCaptor.getValue();

        assertThat(savedResult.getIsWinnerCorrect()).isTrue();
        assertThat(savedResult.getIsMethodCorrect()).isFalse();
        assertThat(savedResult.getPointsAwarded()).isEqualTo(10); // Base 10 points awarded without 0-penalty
    }

    @Test
    void isMethodMatch_ValidatesAllVariants() {
        // Decision
        assertThat(ResultProcessingService.isMethodMatch("Decision", "Decision - Unanimous")).isTrue();
        assertThat(ResultProcessingService.isMethodMatch("Decision", "Decision - Split")).isTrue();
        assertThat(ResultProcessingService.isMethodMatch("Decision", "Unanimous Decision")).isTrue();
        assertThat(ResultProcessingService.isMethodMatch("Decision", "U-DEC")).isTrue();

        // KO/TKO
        assertThat(ResultProcessingService.isMethodMatch("KO/TKO", "KO/TKO")).isTrue();
        assertThat(ResultProcessingService.isMethodMatch("KO/TKO", "TKO")).isTrue();
        assertThat(ResultProcessingService.isMethodMatch("KO/TKO", "KO")).isTrue();
        assertThat(ResultProcessingService.isMethodMatch("KO/TKO", "Technical Knockout")).isTrue();
        assertThat(ResultProcessingService.isMethodMatch("KO/TKO", "Punches")).isTrue();

        // Submission
        assertThat(ResultProcessingService.isMethodMatch("Submission", "Submission")).isTrue();
        assertThat(ResultProcessingService.isMethodMatch("Submission", "Sub")).isTrue();
        assertThat(ResultProcessingService.isMethodMatch("Submission", "Rear Naked Choke")).isTrue();
        assertThat(ResultProcessingService.isMethodMatch("Submission", "Armbar")).isTrue();

        // Mismatches
        assertThat(ResultProcessingService.isMethodMatch("KO/TKO", "Decision - Unanimous")).isFalse();
        assertThat(ResultProcessingService.isMethodMatch("Decision", "Submission")).isFalse();
    }

    @Test
    void processFightResult_ReprocessingRollsBackAllTimeEventAndSeasonLeaderboards() {
        Long fightId = 50L;
        Long eventId = 500L;
        Long userId = 100L;
        Season season = Season.builder().id(26L).name("SS26").active(true).build();
        Event event = Event.builder().id(eventId).name("UFC 310")
                .eventDate(java.time.OffsetDateTime.parse("2026-06-01T22:00:00Z")).build();

        Fight fight = Fight.builder()
                .id(fightId).eventId(eventId)
                .fighter1Name("Alex Pereira").fighter2Name("Jiri Prochazka")
                .status("COMPLETED").resultWinner("Alex Pereira").resultMethod("KO/TKO").resultRound(2)
                .build();

        UserPrediction prediction = UserPrediction.builder()
                .id(10L).userId(userId).fightId(fightId)
                .predictedWinner("Alex Pereira").predictedMethod("KO/TKO").predictedRound(2)
                .optOutResultNotification(true)
                .build();

        // Previously processed with partial method=null (awarded 10 pts)
        PredictionResult oldResult = PredictionResult.builder()
                .id(99L).userPredictionId(10L).isWinnerCorrect(true).pointsAwarded(10).build();

        Leaderboard lb = Leaderboard.builder()
                .userId(userId).totalPoints(10).correctPredictions(1).totalPredictions(1).currentStreak(1).bestStreak(1).build();
        EventLeaderboard elb = EventLeaderboard.builder()
                .eventId(eventId).userId(userId).totalPoints(10).correctPredictions(1).totalPredictions(1).build();
        SeasonLeaderboard slb = SeasonLeaderboard.builder()
                .seasonId(26L).userId(userId).totalPoints(10).correctPredictions(1).totalPredictions(1).currentStreak(1).bestStreak(1).build();

        given(fightRepository.findById(fightId)).willReturn(Optional.of(fight));
        given(eventRepository.findById(eventId)).willReturn(Optional.of(event));
        given(rewardService.getOrCreateSeasonForDate(event.getEventDate())).willReturn(season);
        given(userPredictionRepository.findByFightId(fightId)).willReturn(List.of(prediction));
        given(predictionResultRepository.findByUserPredictionId(10L)).willReturn(List.of(oldResult));
        given(leaderboardRepository.findByUserId(userId)).willReturn(Optional.of(lb));
        given(eventLeaderboardRepository.findByEventIdAndUserId(eventId, userId)).willReturn(Optional.of(elb));
        given(seasonLeaderboardRepository.findBySeasonIdAndUserId(26L, userId)).willReturn(Optional.of(slb));
        given(fightRepository.findByEventIdOrderByFightOrderAsc(eventId)).willReturn(List.of(fight));

        underTest.processFightResult(fightId);

        // Old 10 pts rolled back, new 31 pts applied -> all three leaderboards strictly equal 31 pts (NOT 41!)
        // and currentStreak stays 1 (NOT inflated to 2!)
        assertThat(lb.getTotalPoints()).isEqualTo(31);
        assertThat(lb.getTotalPredictions()).isEqualTo(1);
        assertThat(lb.getCorrectPredictions()).isEqualTo(1);
        assertThat(lb.getCurrentStreak()).isEqualTo(1);

        assertThat(elb.getTotalPoints()).isEqualTo(31);
        assertThat(elb.getTotalPredictions()).isEqualTo(1);
        assertThat(elb.getCorrectPredictions()).isEqualTo(1);

        assertThat(slb.getTotalPoints()).isEqualTo(31);
        assertThat(slb.getTotalPredictions()).isEqualTo(1);
        assertThat(slb.getCorrectPredictions()).isEqualTo(1);
        assertThat(slb.getCurrentStreak()).isEqualTo(1);
    }

    @Test
    void rollbackEvent_RollsBackAllTimeEventAndSeasonLeaderboards() {
        Long eventId = 600L;
        Long userId = 100L;
        Season season = Season.builder().id(26L).name("SS26").active(true).build();
        Event event = Event.builder().id(eventId).name("UFC 311")
                .eventDate(java.time.OffsetDateTime.parse("2026-07-01T22:00:00Z")).build();
        Fight fight = Fight.builder().id(60L).eventId(eventId).status("COMPLETED").resultWinner("Alex Pereira").build();
        UserPrediction up = UserPrediction.builder().id(61L).userId(userId).fightId(60L).predictedWinner("Alex Pereira").build();
        PredictionResult pr = PredictionResult.builder().id(62L).userPredictionId(61L).isWinnerCorrect(true).pointsAwarded(14).build();

        Leaderboard lb = Leaderboard.builder().userId(userId).totalPoints(50).correctPredictions(4).totalPredictions(5).build();
        EventLeaderboard elb = EventLeaderboard.builder().eventId(eventId).userId(userId).totalPoints(14).correctPredictions(1).totalPredictions(1).build();
        SeasonLeaderboard slb = SeasonLeaderboard.builder().seasonId(26L).userId(userId).totalPoints(30).correctPredictions(2).totalPredictions(3).build();

        given(eventRepository.findById(eventId)).willReturn(Optional.of(event));
        given(rewardService.getOrCreateSeasonForDate(event.getEventDate())).willReturn(season);
        given(fightRepository.findByEventIdOrderByFightOrderAsc(eventId)).willReturn(List.of(fight));
        given(userPredictionRepository.findByFightId(60L)).willReturn(List.of(up));
        given(predictionResultRepository.findByUserPredictionId(61L)).willReturn(List.of(pr));
        given(leaderboardRepository.findByUserId(userId)).willReturn(Optional.of(lb));
        given(eventLeaderboardRepository.findByEventIdAndUserId(eventId, userId)).willReturn(Optional.of(elb));
        given(seasonLeaderboardRepository.findBySeasonIdAndUserId(26L, userId)).willReturn(Optional.of(slb));

        underTest.rollbackEvent(eventId);

        assertThat(lb.getTotalPoints()).isEqualTo(36);
        assertThat(elb.getTotalPoints()).isEqualTo(0);
        assertThat(slb.getTotalPoints()).isEqualTo(16);
        assertThat(lb.getTotalPoints()).isGreaterThanOrEqualTo(slb.getTotalPoints());
    }
}

