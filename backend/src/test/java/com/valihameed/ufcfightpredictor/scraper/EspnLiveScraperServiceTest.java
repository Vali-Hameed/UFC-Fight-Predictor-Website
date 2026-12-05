package com.valihameed.ufcfightpredictor.scraper;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.valihameed.ufcfightpredictor.models.Event;
import com.valihameed.ufcfightpredictor.models.Fight;
import com.valihameed.ufcfightpredictor.repository.EventRepository;
import com.valihameed.ufcfightpredictor.repository.FightRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.client.RestClientException;

import java.time.OffsetDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EspnLiveScraperServiceTest {

    @Mock
    private EventRepository eventRepository;

    @Mock
    private FightRepository fightRepository;

    @Mock
    private RestTemplate espnRestTemplate;

    @Mock
    private RestTemplate fallbackRestTemplate;

    @Mock
    private com.valihameed.ufcfightpredictor.results.ResultProcessingService resultProcessingService;

    private EspnLiveScraperService espnLiveScraperService;

    @BeforeEach
    void setUp() {
        espnLiveScraperService = new EspnLiveScraperService(
                eventRepository, fightRepository, espnRestTemplate, fallbackRestTemplate,
                new ObjectMapper(), resultProcessingService, "http://scraper-test:8001");
    }

    @Test
    void pollLiveEvents_NoUpcomingEvents_DoesNothing() {
        when(eventRepository.findByStatus("UPCOMING")).thenReturn(List.of());

        espnLiveScraperService.pollLiveEvents();

        verify(espnRestTemplate, never()).getForObject(anyString(), eq(String.class));
    }

    @Test
    void pollLiveEvents_EventNotStarted_DoesNothing() {
        Event futureEvent = new Event();
        futureEvent.setName("UFC 300");
        futureEvent.setEventDate(OffsetDateTime.now().plusDays(1)); // Future

        when(eventRepository.findByStatus("UPCOMING")).thenReturn(List.of(futureEvent));

        espnLiveScraperService.pollLiveEvents();

        verify(espnRestTemplate, never()).getForObject(anyString(), eq(String.class));
    }

    @Test
    void pollLiveEvents_EventStarted_UpdatesFights() {
        Event liveEvent = new Event();
        liveEvent.setId(1L);
        liveEvent.setName("UFC 300");
        liveEvent.setEventDate(OffsetDateTime.now().minusHours(1)); // Past but within 10h window

        Fight fight = new Fight();
        fight.setId(10L);
        fight.setFighter1Name("Steve Garcia");
        fight.setFighter2Name("Diego Lopes");
        fight.setEventId(1L);
        fight.setStatus("UPCOMING");

        when(eventRepository.findByStatus("UPCOMING")).thenReturn(List.of(liveEvent));
        when(fightRepository.findByEventIdOrderByFightOrderAsc(1L)).thenReturn(List.of(fight));

        String mockEspnJson = """
        {
          "events": [
            {
              "competitions": [
                {
                  "competitors": [
                    { "athlete": { "fullName": "Steven Garcia" }, "winner": false },
                    { "athlete": { "fullName": "Diego Lopes" }, "winner": false }
                  ],
                  "status": {
                    "clock": 135.0,
                    "displayClock": "2:15",
                    "period": 2,
                    "type": {
                      "completed": false,
                      "state": "in",
                      "name": "STATUS_IN_PROGRESS"
                    }
                  }
                }
              ]
            }
          ]
        }
        """;

        when(espnRestTemplate.getForObject(anyString(), eq(String.class))).thenReturn(mockEspnJson);

        espnLiveScraperService.pollLiveEvents();

        ArgumentCaptor<List<Fight>> fightCaptor = ArgumentCaptor.forClass(List.class);
        verify(fightRepository).saveAll(fightCaptor.capture());

        List<Fight> savedFights = fightCaptor.getValue();
        assertEquals(1, savedFights.size());
        Fight savedFight = savedFights.get(0);
        assertEquals(2, savedFight.getCurrentRound());
        assertEquals("2:15", savedFight.getCurrentClock());
        assertEquals("STATUS_IN_PROGRESS", savedFight.getLiveStatus());
        assertNull(savedFight.getResultWinner()); // Not completed
    }

    @Test
    void pollLiveEvents_FightCompleted_UpdatesOfficialResults() {
        Event liveEvent = new Event();
        liveEvent.setId(1L);
        liveEvent.setName("UFC 300");
        liveEvent.setEventDate(OffsetDateTime.now().minusHours(2));

        Fight fight = new Fight();
        fight.setId(10L);
        fight.setFighter1Name("Alex Pereira");
        fight.setFighter2Name("Jamahal Hill");
        fight.setEventId(1L);
        fight.setStatus("UPCOMING");

        when(eventRepository.findByStatus("UPCOMING")).thenReturn(List.of(liveEvent));
        when(fightRepository.findByEventIdOrderByFightOrderAsc(1L)).thenReturn(List.of(fight));

        String mockEspnJson = """
        {
          "events": [
            {
              "competitions": [
                {
                  "competitors": [
                    { "athlete": { "fullName": "Alex Pereira" }, "winner": true },
                    { "athlete": { "fullName": "Jamahal Hill" }, "winner": false }
                  ],
                  "status": {
                    "clock": 0.0,
                    "displayClock": "0:00",
                    "period": 1,
                    "type": {
                      "completed": true,
                      "state": "post",
                      "name": "STATUS_FINAL",
                      "detail": "KO/TKO"
                    }
                  }
                }
              ]
            }
          ]
        }
        """;

        when(espnRestTemplate.getForObject(anyString(), eq(String.class))).thenReturn(mockEspnJson);

        espnLiveScraperService.pollLiveEvents();

        ArgumentCaptor<List<Fight>> fightCaptor = ArgumentCaptor.forClass(List.class);
        verify(fightRepository).saveAll(fightCaptor.capture());

        List<Fight> savedFights = fightCaptor.getValue();
        assertEquals(1, savedFights.size());
        Fight savedFight = savedFights.get(0);
        
        assertEquals(1, savedFight.getCurrentRound());
        assertEquals("0:00", savedFight.getCurrentClock());
        assertEquals("STATUS_FINAL", savedFight.getLiveStatus());
        
        // Check official results
        assertEquals("Alex Pereira", savedFight.getResultWinner());
        assertEquals(1, savedFight.getResultRound());
        assertEquals("0:00", savedFight.getResultTime());
        assertEquals("KO/TKO", savedFight.getResultMethod());
    }

    @Test
    void pollLiveEvents_NullResponse_TriggersBackoff() {
        Event liveEvent = new Event();
        liveEvent.setId(1L);
        liveEvent.setName("UFC 300");
        liveEvent.setEventDate(OffsetDateTime.now().minusHours(1));

        Fight fight = new Fight();
        fight.setId(10L);
        fight.setFighter1Name("Fighter A");
        fight.setFighter2Name("Fighter B");
        fight.setEventId(1L);
        fight.setStatus("UPCOMING");

        when(eventRepository.findByStatus("UPCOMING")).thenReturn(List.of(liveEvent));
        when(fightRepository.findByEventIdOrderByFightOrderAsc(1L)).thenReturn(List.of(fight));
        when(espnRestTemplate.getForObject(anyString(), eq(String.class))).thenReturn(null);

        espnLiveScraperService.pollLiveEvents();

        // No fights should be saved since the response was null
        verify(fightRepository, never()).saveAll(any());
    }

    @Test
    void pollLiveEvents_HtmlErrorResponse_TriggersBackoff() {
        Event liveEvent = new Event();
        liveEvent.setId(1L);
        liveEvent.setName("UFC 300");
        liveEvent.setEventDate(OffsetDateTime.now().minusHours(1));

        Fight fight = new Fight();
        fight.setId(10L);
        fight.setFighter1Name("Fighter A");
        fight.setFighter2Name("Fighter B");
        fight.setEventId(1L);
        fight.setStatus("UPCOMING");

        when(eventRepository.findByStatus("UPCOMING")).thenReturn(List.of(liveEvent));
        when(fightRepository.findByEventIdOrderByFightOrderAsc(1L)).thenReturn(List.of(fight));
        // Return an HTML error page (like Akamai's 403 response)
        when(espnRestTemplate.getForObject(anyString(), eq(String.class)))
                .thenReturn("<HTML><TITLE>Access Denied</TITLE></HTML>");

        espnLiveScraperService.pollLiveEvents();

        // No fights should be saved since the response was HTML, not JSON
        verify(fightRepository, never()).saveAll(any());
    }

    @Test
    void pollLiveEvents_RestClientException_TriggersBackoff() {
        Event liveEvent = new Event();
        liveEvent.setId(1L);
        liveEvent.setName("UFC 300");
        liveEvent.setEventDate(OffsetDateTime.now().minusHours(1));

        Fight fight = new Fight();
        fight.setId(10L);
        fight.setFighter1Name("Fighter A");
        fight.setFighter2Name("Fighter B");
        fight.setEventId(1L);
        fight.setStatus("UPCOMING");

        when(eventRepository.findByStatus("UPCOMING")).thenReturn(List.of(liveEvent));
        when(fightRepository.findByEventIdOrderByFightOrderAsc(1L)).thenReturn(List.of(fight));
        when(espnRestTemplate.getForObject(anyString(), eq(String.class)))
                .thenThrow(new RestClientException("403 Forbidden"));

        espnLiveScraperService.pollLiveEvents();

        verify(fightRepository, never()).saveAll(any());
    }

    @Test
    void pollLiveEvents_EventOutsideWindow_DoesNotPollEspn() {
        // Event started 11 hours ago — outside the 10-hour window
        Event oldEvent = new Event();
        oldEvent.setId(1L);
        oldEvent.setName("UFC 299");
        oldEvent.setEventDate(OffsetDateTime.now().minusHours(11));

        when(eventRepository.findByStatus("UPCOMING")).thenReturn(List.of(oldEvent));

        espnLiveScraperService.pollLiveEvents();

        verify(espnRestTemplate, never()).getForObject(anyString(), eq(String.class));
    }

    @Test
    void pollLiveEvents_AllFightsCompleted_DoesNotPollEspn() {
        Event liveEvent = new Event();
        liveEvent.setId(1L);
        liveEvent.setName("UFC 300");
        liveEvent.setEventDate(OffsetDateTime.now().minusHours(3));

        Fight completedFight = new Fight();
        completedFight.setId(10L);
        completedFight.setStatus("COMPLETED");
        completedFight.setEventId(1L);

        when(eventRepository.findByStatus("UPCOMING")).thenReturn(List.of(liveEvent));
        when(fightRepository.findByEventIdOrderByFightOrderAsc(1L)).thenReturn(List.of(completedFight));

        espnLiveScraperService.pollLiveEvents();

        verify(espnRestTemplate, never()).getForObject(anyString(), eq(String.class));
    }

    @Test
    void pollLiveEvents_Espn403_TriggersScraperLiveFallbackWithThrottle() {
        Event liveEvent = new Event();
        liveEvent.setId(1L);
        liveEvent.setName("UFC Fight Night: Adesanya vs. Kopylov");
        liveEvent.setEventDate(OffsetDateTime.now().minusHours(2));

        Fight fight = new Fight();
        fight.setId(10L);
        fight.setFighter1Name("Israel Adesanya");
        fight.setFighter2Name("Roman Kopylov");
        fight.setEventId(1L);
        fight.setStatus("UPCOMING");

        when(eventRepository.findByStatus("UPCOMING")).thenReturn(List.of(liveEvent));
        when(fightRepository.findByEventIdOrderByFightOrderAsc(1L)).thenReturn(List.of(fight));
        when(espnRestTemplate.getForObject(anyString(), eq(String.class)))
                .thenThrow(new RestClientException("403 Forbidden"));

        // First poll fails ESPN and immediately triggers fallback
        espnLiveScraperService.pollLiveEvents();
        verify(fallbackRestTemplate, times(1))
                .postForEntity(argThat((java.net.URI u) -> u != null && u.toString().contains("/trigger/live")), isNull(), eq(String.class));

        // Second poll immediately after is in ESPN backoff AND within 2-min fallback throttle -> no duplicate trigger
        espnLiveScraperService.pollLiveEvents();
        verify(fallbackRestTemplate, times(1))
                .postForEntity(argThat((java.net.URI u) -> u != null && u.toString().contains("/trigger/live")), isNull(), eq(String.class));
    }

    @Test
    void pollLiveEvents_MidnightFallbackDate_StillPollsWithin30HourWindow() {
        OffsetDateTime todayMidnightUtc = OffsetDateTime.now(java.time.ZoneOffset.UTC)
                .truncatedTo(java.time.temporal.ChronoUnit.DAYS);
        // Ensure event is at least 1 hour in the past at 00:00Z
        if (OffsetDateTime.now(java.time.ZoneOffset.UTC).isBefore(todayMidnightUtc.plusHours(1))) {
            todayMidnightUtc = todayMidnightUtc.minusDays(1);
        }

        Event midnightEvent = new Event();
        midnightEvent.setId(2L);
        midnightEvent.setName("UFC Fight Night: Adesanya vs. Kopylov");
        midnightEvent.setEventDate(todayMidnightUtc);

        Fight fight = new Fight();
        fight.setId(20L);
        fight.setFighter1Name("Israel Adesanya");
        fight.setFighter2Name("Roman Kopylov");
        fight.setEventId(2L);
        fight.setStatus("UPCOMING");

        when(eventRepository.findByStatus("UPCOMING")).thenReturn(List.of(midnightEvent));
        when(fightRepository.findByEventIdOrderByFightOrderAsc(2L)).thenReturn(List.of(fight));
        when(espnRestTemplate.getForObject(anyString(), eq(String.class)))
                .thenThrow(new RestClientException("403 Forbidden"));

        espnLiveScraperService.pollLiveEvents();

        verify(espnRestTemplate, times(1)).getForObject(anyString(), eq(String.class));
        verify(fallbackRestTemplate, times(1))
                .postForEntity(argThat((java.net.URI u) -> u != null && u.toString().contains("/trigger/live")), isNull(), eq(String.class));
    }

    @Test
    void pollLiveEvents_Espn403_UsesTier2ApiSportsWhenAvailableAndSkipsTier3Scraper() {
        ApiSportsMmaService mockApiSports = mock(ApiSportsMmaService.class);
        EspnLiveScraperService serviceWithTier2 = new EspnLiveScraperService(
                eventRepository, fightRepository, espnRestTemplate, fallbackRestTemplate,
                new ObjectMapper(), resultProcessingService, mockApiSports, "http://scraper-test:8001");

        Event liveEvent = Event.builder()
                .id(1L)
                .name("UFC 335")
                .eventDate(OffsetDateTime.now().minusHours(1))
                .status("UPCOMING")
                .build();
        Fight fight = Fight.builder().id(10L).eventId(1L).fighter1Name("A").fighter2Name("B").status("UPCOMING").build();

        when(eventRepository.findByStatus("UPCOMING")).thenReturn(List.of(liveEvent));
        when(fightRepository.findByEventIdOrderByFightOrderAsc(1L)).thenReturn(List.of(fight));
        when(espnRestTemplate.getForObject(anyString(), eq(String.class)))
                .thenThrow(new RestClientException("403 Forbidden"));
        when(mockApiSports.isAvailableForLivePolling()).thenReturn(true);
        when(mockApiSports.pollLiveEvents(anyList())).thenReturn(true);

        serviceWithTier2.pollLiveEvents();

        verify(mockApiSports, times(1)).pollLiveEvents(anyList());
        verify(fallbackRestTemplate, never()).postForEntity(any(java.net.URI.class), any(), eq(String.class));
    }

    @Test
    void pollLiveEvents_Espn403_DropsToTier3ScraperWhenApiSportsReturnsFalse() {
        ApiSportsMmaService mockApiSports = mock(ApiSportsMmaService.class);
        EspnLiveScraperService serviceWithTier2 = new EspnLiveScraperService(
                eventRepository, fightRepository, espnRestTemplate, fallbackRestTemplate,
                new ObjectMapper(), resultProcessingService, mockApiSports, "http://scraper-test:8001");

        Event liveEvent = Event.builder()
                .id(1L)
                .name("UFC 335")
                .eventDate(OffsetDateTime.now().minusHours(1))
                .status("UPCOMING")
                .build();
        Fight fight = Fight.builder().id(10L).eventId(1L).fighter1Name("A").fighter2Name("B").status("UPCOMING").build();

        when(eventRepository.findByStatus("UPCOMING")).thenReturn(List.of(liveEvent));
        when(fightRepository.findByEventIdOrderByFightOrderAsc(1L)).thenReturn(List.of(fight));
        when(espnRestTemplate.getForObject(anyString(), eq(String.class)))
                .thenThrow(new RestClientException("403 Forbidden"));
        when(mockApiSports.isAvailableForLivePolling()).thenReturn(true);
        when(mockApiSports.pollLiveEvents(anyList())).thenReturn(false); // e.g., plan restricted or quota exhausted

        serviceWithTier2.pollLiveEvents();

        verify(mockApiSports, times(1)).pollLiveEvents(anyList());
        verify(fallbackRestTemplate, times(1))
                .postForEntity(argThat((java.net.URI u) -> u != null && u.toString().contains("/trigger/live")), isNull(), eq(String.class));
    }
}
