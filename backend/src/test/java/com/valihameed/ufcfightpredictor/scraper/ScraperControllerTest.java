package com.valihameed.ufcfightpredictor.scraper;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.valihameed.ufcfightpredictor.models.Event;
import com.valihameed.ufcfightpredictor.models.Fight;
import com.valihameed.ufcfightpredictor.repository.*;
import com.valihameed.ufcfightpredictor.results.ResultProcessingService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ScraperController.class)
@AutoConfigureMockMvc(addFilters = false)
@org.springframework.test.context.ActiveProfiles("test")
public class ScraperControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean private EventRepository eventRepository;
    @MockBean private FightRepository fightRepository;
    @MockBean private ForumThreadRepository forumThreadRepository;
    @MockBean private UserPredictionRepository userPredictionRepository;
    @MockBean private NotificationRepository notificationRepository;
    @MockBean private com.valihameed.ufcfightpredictor.notifications.NotificationService notificationService;
    @MockBean private userRepository userRepository;
    @MockBean private ResultProcessingService resultProcessingService;
    @MockBean private com.valihameed.ufcfightpredictor.fighters.FighterService fighterService;
    @MockBean private com.valihameed.ufcfightpredictor.fighters.UfcRankingsService ufcRankingsService;
    @MockBean private com.valihameed.ufcfightpredictor.security.JwtService jwtService;
    @MockBean private org.springframework.security.core.userdetails.UserDetailsService userDetailsService;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void canUpsertEvents() throws Exception {
        // Given
        Event event = new Event();
        event.setName("UFC 300");

        Event savedEvent = new Event();
        savedEvent.setId(100L);
        savedEvent.setName("UFC 300");

        given(eventRepository.findByName("UFC 300")).willReturn(Optional.empty());
        given(eventRepository.save(any(Event.class))).willReturn(savedEvent);

        // When / Then
        mockMvc.perform(post("/api/v1/internal/scraper/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(List.of(event))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("UFC 300"));
    }

    @Test
    void canUpsertFightsAndProcessResults() throws Exception {
        // Given
        Fight fight = new Fight();
        fight.setEventId(100L);
        fight.setFighter1Name("Conor");
        fight.setFighter2Name("Dustin");
        fight.setStatus("COMPLETED");
        fight.setResultWinner("Conor");

        Fight savedFight = new Fight();
        savedFight.setId(10L);
        savedFight.setEventId(100L);
        savedFight.setFighter1Name("Conor");
        savedFight.setFighter2Name("Dustin");
        savedFight.setStatus("COMPLETED");
        savedFight.setResultWinner("Conor");

        given(fightRepository.findByEventIdAndFighter1NameAndFighter2Name(100L, "Conor", "Dustin")).willReturn(Optional.empty());
        given(fightRepository.findByEventIdAndFighter1NameAndFighter2Name(100L, "Dustin", "Conor")).willReturn(Optional.empty());
        given(fightRepository.save(any(Fight.class))).willReturn(savedFight);

        // When / Then
        mockMvc.perform(post("/api/v1/internal/scraper/fights")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(List.of(fight))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].resultWinner").value("Conor"));

        verify(fighterService).populateMissingFightPhotos(any());
    }

    @Test
    void upsertEvents_PreservesExistingExactTimeWhenIncomingIsMidnightFallback() throws Exception {
        java.time.OffsetDateTime exactTime = java.time.OffsetDateTime.parse("2026-12-12T22:00:00Z");
        java.time.OffsetDateTime midnightFallback = java.time.OffsetDateTime.parse("2026-12-12T00:00:00Z");

        Event existing = Event.builder()
                .id(50L)
                .name("UFC 335: Oliveira vs. Lopes")
                .eventDate(exactTime)
                .location("Las Vegas, Nevada, USA")
                .status("UPCOMING")
                .build();

        Event incoming = Event.builder()
                .name("UFC 335: Oliveira vs. Lopes")
                .eventDate(midnightFallback)
                .location("Las Vegas, Nevada, USA")
                .status("UPCOMING")
                .build();

        given(eventRepository.findByStatus("UPCOMING")).willReturn(List.of(existing));
        given(eventRepository.save(any(Event.class))).willAnswer(inv -> inv.getArgument(0));
        given(forumThreadRepository.findByEventId(50L)).willReturn(List.of());
        given(forumThreadRepository.existsByEventIdAndFightIdIsNull(50L)).willReturn(true);

        mockMvc.perform(post("/api/v1/internal/scraper/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(List.of(incoming))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(50))
                .andExpect(jsonPath("$[0].eventDate").value("2026-12-12T22:00:00Z"));
    }

    @Test
    void upsertEvents_MatchesRenamedPulloutEventInsteadOfCreatingDuplicate() throws Exception {
        java.time.OffsetDateTime exactTime = java.time.OffsetDateTime.parse("2026-12-05T15:00:00Z");
        java.time.OffsetDateTime midnightFallback = java.time.OffsetDateTime.parse("2026-12-05T00:00:00Z");

        Event existing = Event.builder()
                .id(60L)
                .name("UFC Fight Night: Adesanya vs. Magomedov")
                .eventDate(exactTime)
                .location("Riyadh, Riyadh, Saudi Arabia")
                .status("UPCOMING")
                .build();

        Event incoming = Event.builder()
                .name("UFC Fight Night: Adesanya vs. Kopylov")
                .eventDate(midnightFallback)
                .location("Riyadh, Riyadh, Saudi Arabia")
                .status("UPCOMING")
                .build();

        given(eventRepository.findByStatus("UPCOMING")).willReturn(List.of(existing));
        given(eventRepository.save(any(Event.class))).willAnswer(inv -> inv.getArgument(0));
        given(forumThreadRepository.findByEventId(60L)).willReturn(List.of());
        given(forumThreadRepository.existsByEventIdAndFightIdIsNull(60L)).willReturn(true);

        mockMvc.perform(post("/api/v1/internal/scraper/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(List.of(incoming))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(60))
                .andExpect(jsonPath("$[0].name").value("UFC Fight Night: Adesanya vs. Kopylov"))
                .andExpect(jsonPath("$[0].eventDate").value("2026-12-05T15:00:00Z"));
    }

    @Test
    void upsertFights_PreservesCornerOrderWhenUfcStatsFlipsWinnerToSlotOne() throws Exception {
        Fight existing = Fight.builder()
                .id(77L)
                .eventId(100L)
                .fighter1Name("Israel Adesanya")
                .fighter2Name("Roman Kopylov")
                .fighter1ImageUrl("https://media.api-sports.io/mma/fighters/70.png")
                .fighter2ImageUrl(null)
                .status("UPCOMING")
                .build();

        // ufcstats.com puts the winner (Kopylov) first after the fight completes
        Fight incomingFlipped = Fight.builder()
                .eventId(100L)
                .fighter1Name("Roman Kopylov")
                .fighter2Name("Israel Adesanya")
                .status("COMPLETED")
                .resultWinner("Roman Kopylov")
                .resultMethod("KO/TKO")
                .build();

        given(fightRepository.findByEventIdOrderByFightOrderAsc(100L)).willReturn(List.of(existing));
        given(fightRepository.save(any(Fight.class))).willAnswer(inv -> inv.getArgument(0));
        given(forumThreadRepository.existsByFightId(77L)).willReturn(true);

        mockMvc.perform(post("/api/v1/internal/scraper/fights")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(List.of(incomingFlipped))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].fighter1Name").value("Israel Adesanya"))
                .andExpect(jsonPath("$[0].fighter2Name").value("Roman Kopylov"))
                .andExpect(jsonPath("$[0].fighter1ImageUrl").value("https://media.api-sports.io/mma/fighters/70.png"))
                .andExpect(jsonPath("$[0].fighter2ImageUrl").doesNotExist())
                .andExpect(jsonPath("$[0].resultWinner").value("Roman Kopylov"));
    }

    @Test
    void upsertRoster_TriggersRankingsSyncWithoutFailingOnError() throws Exception {
        java.nio.file.Path rosterPath = java.nio.file.Paths.get("data/fighters.json");
        byte[] originalBytes = java.nio.file.Files.exists(rosterPath)
                ? java.nio.file.Files.readAllBytes(rosterPath)
                : null;
        try {
            given(ufcRankingsService.isEnabled()).willReturn(true);
            given(ufcRankingsService.syncRankings()).willThrow(new RuntimeException("ufc.com timeout"));

            mockMvc.perform(post("/api/v1/internal/scraper/roster")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"Active\":{},\"Inactive\":{}}"))
                    .andExpect(status().isOk());

            verify(ufcRankingsService, times(1)).syncRankings();
        } finally {
            if (originalBytes != null) {
                java.nio.file.Files.write(rosterPath, originalBytes);
            }
        }
    }
}
