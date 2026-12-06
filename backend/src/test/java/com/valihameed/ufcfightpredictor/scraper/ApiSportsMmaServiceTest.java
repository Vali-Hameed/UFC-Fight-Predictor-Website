package com.valihameed.ufcfightpredictor.scraper;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.valihameed.ufcfightpredictor.models.Event;
import com.valihameed.ufcfightpredictor.models.Fight;
import com.valihameed.ufcfightpredictor.repository.EventRepository;
import com.valihameed.ufcfightpredictor.repository.FightRepository;
import com.valihameed.ufcfightpredictor.results.ResultProcessingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestTemplate;

import java.time.OffsetDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ApiSportsMmaServiceTest {

    @Mock private EventRepository eventRepository;
    @Mock private FightRepository fightRepository;
    @Mock private RestTemplate apiSportsRestTemplate;
    @Mock private ResultProcessingService resultProcessingService;

    private ApiSportsMmaService service;

    @BeforeEach
    void setUp() {
        service = new ApiSportsMmaService(
                eventRepository,
                fightRepository,
                apiSportsRestTemplate,
                new ObjectMapper(),
                resultProcessingService,
                true,
                "test-key",
                "https://v1.mma.api-sports.io",
                10,
                300_000L
        );
    }

    @Test
    void pollLiveEvents_MatchesReversedFightersAlignsImagesBatchesResultsAndScores() {
        Event liveEvent = Event.builder()
                .id(10L)
                .name("UFC Fight Night: Adesanya vs. Kopylov")
                .eventDate(OffsetDateTime.parse("2026-12-05T15:00:00Z"))
                .status("UPCOMING")
                .build();

        Fight fight1 = Fight.builder()
                .id(100L)
                .eventId(10L)
                .fighter1Name("Israel Adesanya")
                .fighter2Name("Roman Kopylov")
                .status("UPCOMING")
                .build();

        when(fightRepository.findByEventIdOrderByFightOrderAsc(10L)).thenReturn(List.of(fight1));

        // Intentionally reverse fighter order (Kopylov first, Adesanya second) to verify image alignment
        String fightsJson = """
        {
          "get": "fights",
          "errors": [],
          "response": [
            {
              "id": 9001,
              "status": { "short": "FT", "long": "Finished" },
              "fighters": {
                "first": { "id": 2, "name": "Roman Kopylov", "logo": "https://media.api-sports.io/mma/fighters/2.png", "winner": false },
                "second": { "id": 1, "name": "Israel Adesanya", "logo": "https://media.api-sports.io/mma/fighters/1.png", "winner": true }
              }
            }
          ]
        }
        """;

        String resultsJson = """
        {
          "get": "fights/results",
          "errors": [],
          "response": [
            {
              "fight": { "id": 9001 },
              "won_type": "Points",
              "round": 5,
              "minute": "5:00",
              "ko_type": null,
              "sub_type": null,
              "score": ["49-46", "48-47", "49-46"]
            }
          ]
        }
        """;

        HttpHeaders headers = new HttpHeaders();
        headers.add("x-ratelimit-requests-limit", "100");
        headers.add("x-ratelimit-requests-remaining", "88");

        when(apiSportsRestTemplate.getForEntity(contains("/fights?date=2026-12-05"), eq(String.class)))
                .thenReturn(new ResponseEntity<>(fightsJson, headers, HttpStatus.OK));
        when(apiSportsRestTemplate.getForEntity(contains("/fights/results?ids=9001"), eq(String.class)))
                .thenReturn(new ResponseEntity<>(resultsJson, headers, HttpStatus.OK));

        boolean handled = service.pollLiveEvents(List.of(liveEvent));

        assertTrue(handled);
        assertEquals(9001L, fight1.getApiSportsFightId());
        assertEquals("https://media.api-sports.io/mma/fighters/1.png", fight1.getFighter1ImageUrl());
        assertEquals("https://media.api-sports.io/mma/fighters/2.png", fight1.getFighter2ImageUrl());
        assertEquals("COMPLETED", fight1.getStatus());
        assertEquals("Israel Adesanya", fight1.getResultWinner());
        assertEquals("Decision", fight1.getResultMethod());
        assertEquals(5, fight1.getResultRound());
        assertEquals("5:00", fight1.getResultTime());
        assertEquals("49-46, 48-47, 49-46", fight1.getResultScorecard());
        assertEquals("COMPLETED", liveEvent.getStatus());
        verify(resultProcessingService).processFightResult(100L);
    }

    @Test
    void pollLiveEvents_PlanRestriction_SetsPlanBlockedAndReturnsFalse() {
        Event liveEvent = Event.builder()
                .id(10L)
                .name("UFC 335")
                .eventDate(OffsetDateTime.parse("2026-12-12T22:00:00Z"))
                .status("UPCOMING")
                .build();

        String planErrorJson = """
        {
          "get": "fights",
          "errors": { "plan": "Free plans do not have access to this season." },
          "response": []
        }
        """;

        HttpHeaders headers = new HttpHeaders();
        headers.add("x-ratelimit-requests-remaining", "99");

        when(apiSportsRestTemplate.getForEntity(contains("/fights?date=2026-12-12"), eq(String.class)))
                .thenReturn(new ResponseEntity<>(planErrorJson, headers, HttpStatus.OK));

        boolean handled = service.pollLiveEvents(List.of(liveEvent));

        assertFalse(handled);
        assertFalse(service.isAvailableForLivePolling());
    }

    @Test
    void pollLiveEvents_LowQuotaBelowSafetyBuffer_ReturnsFalse() {
        // Seed quota via /status returning 95/100 used (5 remaining < 10 minRemainingQuota)
        String statusJson = """
        {
          "response": {
            "subscription": { "plan": "Free" },
            "requests": { "current": 95, "limit_day": 100 }
          },
          "errors": []
        }
        """;
        when(apiSportsRestTemplate.getForEntity(endsWith("/status"), eq(String.class)))
                .thenReturn(new ResponseEntity<>(statusJson, HttpStatus.OK));

        ApiSportsMmaService.ApiSportsStatusDto status = service.getStatus();
        assertEquals(5, status.getRequestsRemaining());
        assertEquals("Free", status.getPlanName());
        assertFalse(service.isAvailableForLivePolling());

        Event liveEvent = Event.builder().id(10L).name("UFC 335").eventDate(OffsetDateTime.now()).status("UPCOMING").build();
        assertFalse(service.pollLiveEvents(List.of(liveEvent)));
    }

    @Test
    void pollLiveEvents_DateWindowError_DoesNotBlockLivePolling() {
        Event futureEvent = Event.builder()
                .id(10L)
                .name("UFC 335")
                .eventDate(OffsetDateTime.parse("2026-12-12T22:00:00Z"))
                .status("UPCOMING")
                .build();

        String dateWindowError = """
        {
          "get": "fights",
          "errors": { "plan": "Free plans do not have access to this date, try from 2026-12-04 to 2026-12-06." },
          "response": []
        }
        """;

        HttpHeaders headers = new HttpHeaders();
        headers.add("x-ratelimit-requests-remaining", "99");

        when(apiSportsRestTemplate.getForEntity(contains("/fights?date=2026-12-12"), eq(String.class)))
                .thenReturn(new ResponseEntity<>(dateWindowError, headers, HttpStatus.OK));

        boolean handled = service.pollLiveEvents(List.of(futureEvent));

        assertFalse(handled);
        assertTrue(service.isAvailableForLivePolling());
    }

    @Test
    void enrichUpcomingEvents_PopulatesMissingFighterPhotosWithinFreePlanWindowAndSkipsFutureDates() {
        Event todayEvent = Event.builder()
                .id(20L)
                .name("UFC Fight Night: Adesanya vs. Kopylov")
                .eventDate(OffsetDateTime.now(java.time.ZoneOffset.UTC))
                .status("UPCOMING")
                .build();

        Event nextWeekEvent = Event.builder()
                .id(21L)
                .name("UFC 335: Oliveira vs. Lopes")
                .eventDate(OffsetDateTime.now(java.time.ZoneOffset.UTC).plusDays(7))
                .status("UPCOMING")
                .build();

        Fight fight = Fight.builder()
                .id(200L)
                .eventId(20L)
                .fighter1Name("Charles Oliveira")
                .fighter2Name("Diego Lopes")
                .status("UPCOMING")
                .build();

        when(eventRepository.findByStatus("UPCOMING")).thenReturn(new java.util.ArrayList<>(List.of(todayEvent, nextWeekEvent)));
        when(fightRepository.findByEventIdOrderByFightOrderAsc(20L)).thenReturn(List.of(fight));

        String fightsJson = """
        {
          "errors": [],
          "response": [
            {
              "id": 7777,
              "status": { "short": "NS" },
              "fighters": {
                "first": { "id": 10, "name": "Charles Oliveira", "logo": "https://media.api-sports.io/mma/fighters/10.png" },
                "second": { "id": 20, "name": "Diego Lopes", "logo": "https://media.api-sports.io/mma/fighters/20.png" }
              }
            }
          ]
        }
        """;

        HttpHeaders headers = new HttpHeaders();
        headers.add("x-ratelimit-requests-remaining", "98");
        when(apiSportsRestTemplate.getForEntity(contains("/fights?date="), eq(String.class)))
                .thenReturn(new ResponseEntity<>(fightsJson, headers, HttpStatus.OK));

        ApiSportsMmaService.EnrichResultDto res = service.enrichUpcomingEvents();

        assertEquals(1, res.getEventsChecked());
        assertEquals(1, res.getFightsUpdated());
        assertEquals(98, res.getRequestsRemaining());
        assertEquals(7777L, fight.getApiSportsFightId());
        assertEquals("https://media.api-sports.io/mma/fighters/10.png", fight.getFighter1ImageUrl());
        assertEquals("https://media.api-sports.io/mma/fighters/20.png", fight.getFighter2ImageUrl());
        verify(fightRepository).saveAll(anyList());
        verify(fightRepository, never()).findByEventIdOrderByFightOrderAsc(21L);
    }

    @Test
    void enrichUpcomingEvents_QueriesNextUtcDayForMainEventAfterMidnightAndFallsBackByFighterName() {
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneOffset.UTC);
        java.time.LocalDate tomorrow = today.plusDays(1);

        Event todayEvent = Event.builder()
                .id(30L)
                .name("UFC Fight Night: Adesanya vs. Kopylov")
                .eventDate(today.atTime(22, 0).atOffset(java.time.ZoneOffset.UTC))
                .status("UPCOMING")
                .build();

        Fight coMain = Fight.builder().id(301L).eventId(30L).fighter1Name("Ian Machado Garry").fighter2Name("Yaroslav Amosov").status("UPCOMING").build();
        Fight mainEvent = Fight.builder().id(302L).eventId(30L).fighter1Name("Israel Adesanya").fighter2Name("Roman Kopylov").status("UPCOMING").build();

        when(eventRepository.findByStatus("UPCOMING")).thenReturn(new java.util.ArrayList<>(List.of(todayEvent)));
        when(eventRepository.findByStatus("COMPLETED")).thenReturn(List.of());
        when(fightRepository.findByEventIdOrderByFightOrderAsc(30L)).thenReturn(List.of(coMain, mainEvent));

        String todayJson = """
        {
          "errors": [],
          "response": [
            {
              "id": 1001,
              "status": { "short": "FT" },
              "fighters": {
                "first": { "id": 1, "name": "Ian Machado Garry", "logo": "https://media.api-sports.io/mma/fighters/1.png" },
                "second": { "id": 2, "name": "Yaroslav Amosov", "logo": "https://media.api-sports.io/mma/fighters/2.png" }
              }
            }
          ]
        }
        """;

        String tomorrowJson = """
        {
          "errors": [],
          "response": [
            {
              "id": 1002,
              "status": { "short": "NS" },
              "fighters": {
                "first": { "id": 3, "name": "Israel Adesanya", "logo": "https://media.api-sports.io/mma/fighters/3.png" },
                "second": { "id": 4, "name": "Roman Kopylov", "logo": "https://media.api-sports.io/mma/fighters/4.png" }
              }
            }
          ]
        }
        """;

        HttpHeaders headers = new HttpHeaders();
        headers.add("x-ratelimit-requests-remaining", "95");
        when(apiSportsRestTemplate.getForEntity(endsWith("/fights?date=" + today), eq(String.class)))
                .thenReturn(new ResponseEntity<>(todayJson, headers, HttpStatus.OK));
        when(apiSportsRestTemplate.getForEntity(endsWith("/fights?date=" + tomorrow), eq(String.class)))
                .thenReturn(new ResponseEntity<>(tomorrowJson, headers, HttpStatus.OK));

        ApiSportsMmaService.EnrichResultDto res = service.enrichUpcomingEvents();

        assertEquals(2, res.getFightsUpdated());
        assertEquals("https://media.api-sports.io/mma/fighters/3.png", mainEvent.getFighter1ImageUrl());
        assertEquals("https://media.api-sports.io/mma/fighters/4.png", mainEvent.getFighter2ImageUrl());
        assertEquals(1002L, mainEvent.getApiSportsFightId());
    }

    @Test
    void syncUfcFightersCatalog_ImportsOnlyKnownUfcFightersAndBackfillsExistingFights() {
        com.valihameed.ufcfightpredictor.fighters.FighterService mockFighterService =
                mock(com.valihameed.ufcfightpredictor.fighters.FighterService.class);
        ApiSportsMmaService syncService = new ApiSportsMmaService(
                eventRepository, fightRepository, apiSportsRestTemplate, new ObjectMapper(),
                resultProcessingService, mockFighterService,
                true, "test-key", "https://v1.mma.api-sports.io", 10, 300_000L);

        Fight ufcFight = Fight.builder()
                .id(1L).fighter1Name("Alex Pereira").fighter2Name("Zhang Weili").build();
        when(fightRepository.findAll()).thenReturn(List.of(ufcFight));
        when(mockFighterService.countWithPhotoByCategory(anyString())).thenReturn(0L);
        when(mockFighterService.backfillAllFightPhotos()).thenReturn(12);

        String catsJson = """
        { "errors": [], "response": ["Light Heavyweight", "Women's Strawweight", "Atomweight"] }
        """;
        String lhwJson = """
        {
          "errors": [],
          "response": [
            {
              "id": 55,
              "name": "Alex Pereira",
              "nickname": "Poatan",
              "photo": "https://media.api-sports.io/mma/fighters/55.png",
              "height": "6' 4\\"",
              "weight": "205 lbs",
              "reach": "79\\"",
              "stance": "Orthodox",
              "category": "Light Heavyweight",
              "team": { "name": "Teixeira MMA" }
            },
            {
              "id": 9999,
              "name": "Random NonUfc RegionalGuy",
              "photo": "https://media.api-sports.io/mma/fighters/9999.png",
              "category": "Light Heavyweight"
            }
          ]
        }
        """;
        String wswJson = """
        {
          "errors": [],
          "response": [
            {
              "id": 88,
              "name": "Weili Zhang",
              "nickname": "Magnum",
              "photo": "https://media.api-sports.io/mma/fighters/88.png",
              "category": "Women's Strawweight"
            }
          ]
        }
        """;

        HttpHeaders headers = new HttpHeaders();
        headers.add("x-ratelimit-requests-remaining", "87");
        when(apiSportsRestTemplate.getForEntity(endsWith("/categories"), eq(String.class)))
                .thenReturn(new ResponseEntity<>(catsJson, headers, HttpStatus.OK));
        when(apiSportsRestTemplate.getForEntity(
                eq(java.net.URI.create("https://v1.mma.api-sports.io/fighters?category=Light%20Heavyweight")),
                eq(String.class)))
                .thenReturn(new ResponseEntity<>(lhwJson, headers, HttpStatus.OK));
        when(apiSportsRestTemplate.getForEntity(
                eq(java.net.URI.create("https://v1.mma.api-sports.io/fighters?category=Women%27s%20Strawweight")),
                eq(String.class)))
                .thenReturn(new ResponseEntity<>(wswJson, headers, HttpStatus.OK));

        ApiSportsMmaService.SyncFightersResultDto res = syncService.syncUfcFightersCatalog();

        assertEquals(2, res.getCategoriesQueried());
        assertEquals(0, res.getCategoriesRemaining());
        assertEquals(2, res.getUfcFightersSynced());
        assertEquals(12, res.getFightsBackfilled());
        assertEquals(87, res.getRequestsRemaining());
        verify(mockFighterService, times(1)).upsertFighter(
                eq(55L), eq("Alex Pereira"), eq("Poatan"),
                eq("https://media.api-sports.io/mma/fighters/55.png"),
                eq("6' 4\""), eq("205 lbs"), eq("79\""), eq("Orthodox"),
                eq("Light Heavyweight"), eq("Teixeira MMA"), isNull(), any());
        verify(mockFighterService, times(1)).upsertFighter(
                eq(88L), eq("Zhang Weili"), eq("Magnum"),
                eq("https://media.api-sports.io/mma/fighters/88.png"),
                isNull(), isNull(), isNull(), isNull(),
                eq("Women's Strawweight"), isNull(), isNull(), any());
        verify(mockFighterService, never()).upsertFighter(
                eq(9999L), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void syncUfcFightersCatalog_SkipsPopulatedMensDivisionsAndSyncsMissingWomensDivisions() {
        com.valihameed.ufcfightpredictor.fighters.FighterService mockFighterService =
                mock(com.valihameed.ufcfightpredictor.fighters.FighterService.class);
        ApiSportsMmaService syncService = new ApiSportsMmaService(
                eventRepository, fightRepository, apiSportsRestTemplate, new ObjectMapper(),
                resultProcessingService, mockFighterService,
                true, "test-api-key", "https://v1.mma.api-sports.io", 5, 300_000L);

        Fight fight = Fight.builder().id(2L).fighter1Name("Valentina Shevchenko").fighter2Name("Alexa Grasso").build();
        when(fightRepository.findAll()).thenReturn(List.of(fight));
        when(mockFighterService.countWithPhotoByCategory("Heavyweight")).thenReturn(80L);
        when(mockFighterService.countWithPhotoByCategory("Middleweight")).thenReturn(120L);
        when(mockFighterService.countWithPhotoByCategory("Women's Flyweight")).thenReturn(2L);
        when(mockFighterService.countWithPhotoByCategory("Womens Strawweight")).thenReturn(0L);
        when(mockFighterService.backfillAllFightPhotos()).thenReturn(4);

        String catsJson = """
        { "errors": [], "response": ["Heavyweight", "Middleweight", "Women's Flyweight", "Womens Strawweight", "Super Heavyweight"] }
        """;
        String wflyJson = """
        {
          "errors": [],
          "response": [
            { "id": 101, "name": "Valentina Shevchenko", "photo": "https://media.api-sports.io/mma/fighters/101.png", "category": "Women's Flyweight" }
          ]
        }
        """;
        String wswJson = """
        { "errors": [], "response": [] }
        """;

        HttpHeaders headers = new HttpHeaders();
        headers.add("x-ratelimit-requests-remaining", "80");
        when(apiSportsRestTemplate.getForEntity(endsWith("/categories"), eq(String.class)))
                .thenReturn(new ResponseEntity<>(catsJson, headers, HttpStatus.OK));
        when(apiSportsRestTemplate.getForEntity(
                eq(java.net.URI.create("https://v1.mma.api-sports.io/fighters?category=Women%27s%20Flyweight")),
                eq(String.class)))
                .thenReturn(new ResponseEntity<>(wflyJson, headers, HttpStatus.OK));
        when(apiSportsRestTemplate.getForEntity(
                eq(java.net.URI.create("https://v1.mma.api-sports.io/fighters?category=Womens%20Strawweight")),
                eq(String.class)))
                .thenReturn(new ResponseEntity<>(wswJson, headers, HttpStatus.OK));

        ApiSportsMmaService.SyncFightersResultDto res = syncService.syncUfcFightersCatalog();

        assertEquals(2, res.getCategoriesQueried());
        assertEquals(0, res.getCategoriesRemaining());
        assertEquals(1, res.getUfcFightersSynced());
        assertEquals(4, res.getFightsBackfilled());
        verify(apiSportsRestTemplate, never()).getForEntity(
                eq(java.net.URI.create("https://v1.mma.api-sports.io/fighters?category=Heavyweight")),
                eq(String.class));
        verify(mockFighterService, times(1)).upsertFighter(
                eq(101L), eq("Valentina Shevchenko"), isNull(),
                eq("https://media.api-sports.io/mma/fighters/101.png"),
                isNull(), isNull(), isNull(), isNull(),
                eq("Women's Flyweight"), isNull(), isNull(), any());
    }
}
