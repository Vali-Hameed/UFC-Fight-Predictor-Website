package com.valihameed.ufcfightpredictor.fighters;

import com.valihameed.ufcfightpredictor.models.Event;
import com.valihameed.ufcfightpredictor.models.Fight;
import com.valihameed.ufcfightpredictor.models.Fighter;
import com.valihameed.ufcfightpredictor.repository.EventRepository;
import com.valihameed.ufcfightpredictor.repository.FightRepository;
import com.valihameed.ufcfightpredictor.repository.FighterRepository;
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
class FighterServiceTest {

    @Mock private FighterRepository fighterRepository;
    @Mock private FightRepository fightRepository;
    @Mock private EventRepository eventRepository;

    private FighterService fighterService;

    @BeforeEach
    void setUp() {
        fighterService = new FighterService(fighterRepository, fightRepository, eventRepository);
    }

    @Test
    void toSlug_StripsDiacriticsAndPunctuation() {
        assertEquals("jiri-prochazka", FighterService.toSlug("Jiří Procházka"));
        assertEquals("jan-blachowicz", FighterService.toSlug("Jan Błachowicz"));
        assertEquals("sean-omalley", FighterService.toSlug("Sean O'Malley"));
        assertEquals("benoit-saint-denis", FighterService.toSlug("Benoît Saint-Denis"));
        assertEquals("israel-adesanya", FighterService.toSlug("Israel Adesanya"));
    }

    @Test
    void isStrictNameMatch_PreventsFirstInitialFalsePositivesAcrossCatalog() {
        assertTrue(FighterService.isStrictNameMatch("Sean O'Malley", "Sean OMalley"));
        assertTrue(FighterService.isStrictNameMatch("Zhang Weili", "Weili Zhang"));
        assertTrue(FighterService.isStrictNameMatch("Jan Błachowicz", "Jan Blachowicz"));
        assertFalse(FighterService.isStrictNameMatch("Alex Pereira", "Alberto Pereira"));
        assertFalse(FighterService.isStrictNameMatch("Jean Silva", "Joaquim Silva"));
    }

    @Test
    void getDirectory_NormalizesSpecialCharactersInSearchQuery() {
        when(fighterRepository.searchFighters(
                eq("Błachowicz"), eq("blachowicz"), eq("blachowicz"), isNull(), eq(true), any()))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of()));
        when(fighterRepository.findDistinctCategories()).thenReturn(List.of("Light Heavyweight"));

        FighterService.FighterDirectoryPageDto page = fighterService.getDirectory("Błachowicz", null, true, 0, 24);

        assertEquals(List.of("Light Heavyweight"), page.getCategories());
        verify(fighterRepository).searchFighters(
                eq("Błachowicz"), eq("blachowicz"), eq("blachowicz"), isNull(), eq(true), any());
    }

    @Test
    void populateMissingFightPhotos_FillsCachedHeadshotsWithoutApiCalls() {
        Fighter adesanya = Fighter.builder()
                .id(1L)
                .name("Israel Adesanya")
                .normalizedName("israel adesanya")
                .slug("israel-adesanya")
                .photoUrl("https://media.api-sports.io/mma/fighters/1.png")
                .build();
        Fighter kopylov = Fighter.builder()
                .id(2L)
                .name("Roman Kopylov")
                .normalizedName("roman kopylov")
                .slug("roman-kopylov")
                .photoUrl("https://media.api-sports.io/mma/fighters/2.png")
                .build();

        Fight futureFight = Fight.builder()
                .id(10L)
                .fighter1Name("Israel Adesanya")
                .fighter2Name("Roman Kopylov")
                .status("UPCOMING")
                .build();

        when(fighterRepository.findByPhotoUrlIsNotNull()).thenReturn(List.of(adesanya, kopylov));

        boolean changed = fighterService.populateMissingFightPhotos(List.of(futureFight));

        assertTrue(changed);
        assertEquals("https://media.api-sports.io/mma/fighters/1.png", futureFight.getFighter1ImageUrl());
        assertEquals("https://media.api-sports.io/mma/fighters/2.png", futureFight.getFighter2ImageUrl());
    }

    @Test
    void backfillAllFightPhotos_RepairsPreviouslySwappedFighterPhotoUrls() {
        Fighter adesanya = Fighter.builder()
                .id(1L)
                .name("Israel Adesanya")
                .normalizedName("israel adesanya")
                .slug("israel-adesanya")
                .photoUrl("https://media.api-sports.io/mma/fighters/70.png")
                .build();

        // Previously swapped fight: Kopylov accidentally holds Adesanya's photo, Adesanya has null
        Fight swappedFight = Fight.builder()
                .id(55L)
                .fighter1Name("Roman Kopylov")
                .fighter2Name("Israel Adesanya")
                .fighter1ImageUrl("https://media.api-sports.io/mma/fighters/70.png")
                .fighter2ImageUrl(null)
                .build();

        when(fightRepository.findAll()).thenReturn(List.of(swappedFight));
        when(fighterRepository.findByPhotoUrlIsNotNull()).thenReturn(List.of(adesanya));

        int updated = fighterService.backfillAllFightPhotos();

        assertEquals(1, updated);
        assertNull(swappedFight.getFighter1ImageUrl());
        assertEquals("https://media.api-sports.io/mma/fighters/70.png", swappedFight.getFighter2ImageUrl());
        verify(fightRepository).saveAll(List.of(swappedFight));
    }

    @Test
    void getProfile_ComputesUfcRecordFinishBreakdownStreaksAndUpcomingFight() {
        Fighter adesanya = Fighter.builder()
                .id(1L)
                .apiSportsId(501L)
                .name("Israel Adesanya")
                .normalizedName("israel adesanya")
                .slug("israel-adesanya")
                .nickname("The Last Stylebender")
                .photoUrl("https://media.api-sports.io/mma/fighters/501.png")
                .height("6' 4\"")
                .reach("80\"")
                .stance("Switch")
                .category("Middleweight")
                .teamName("City Kickboxing")
                .active(true)
                .build();

        Event pastEvent1 = Event.builder().id(10L).name("UFC 287").eventDate(OffsetDateTime.parse("2023-04-08T22:00:00Z")).build();
        Event pastEvent2 = Event.builder().id(11L).name("UFC 293").eventDate(OffsetDateTime.parse("2023-09-09T22:00:00Z")).build();
        Event upcomingEvent = Event.builder().id(12L).name("UFC Fight Night: Adesanya vs. Kopylov").eventDate(OffsetDateTime.parse("2026-12-05T15:00:00Z")).build();

        Fight winKo = Fight.builder()
                .id(100L).eventId(10L).fighter1Name("Israel Adesanya").fighter2Name("Alex Pereira")
                .status("COMPLETED").resultWinner("Israel Adesanya").resultMethod("KO/TKO").resultRound(2).resultTime("4:21").build();
        Fight lossDec = Fight.builder()
                .id(101L).eventId(11L).fighter1Name("Israel Adesanya").fighter2Name("Sean Strickland")
                .status("COMPLETED").resultWinner("Sean Strickland").resultMethod("Decision").resultRound(5).resultTime("5:00").build();
        Fight upcomingBout = Fight.builder()
                .id(102L).eventId(12L).fighter1Name("Israel Adesanya").fighter2Name("Roman Kopylov")
                .status("UPCOMING").build();

        when(fighterRepository.findBySlug("israel-adesanya")).thenReturn(Optional.of(adesanya));
        when(fightRepository.findByFighter1NameIgnoreCaseOrFighter2NameIgnoreCase("Israel Adesanya", "Israel Adesanya"))
                .thenReturn(List.of(winKo, lossDec, upcomingBout));
        when(eventRepository.findAllById(any())).thenReturn(List.of(pastEvent1, pastEvent2, upcomingEvent));

        Optional<FighterService.FighterProfileDto> opt = fighterService.getProfile("israel-adesanya");

        assertTrue(opt.isPresent());
        FighterService.FighterProfileDto profile = opt.get();
        assertEquals("Israel Adesanya", profile.getName());
        assertEquals("The Last Stylebender", profile.getNickname());
        assertEquals("City Kickboxing", profile.getTeamName());
        assertEquals(1, profile.getUfcWins());
        assertEquals(1, profile.getUfcLosses());
        assertEquals(1, profile.getWinsByKo());
        assertEquals(0, profile.getCurrentWinStreak());
        assertEquals(1, profile.getLongestWinStreak());
        assertNotNull(profile.getUpcomingFight());
        assertEquals("Roman Kopylov", profile.getUpcomingFight().getOpponentName());
        assertEquals(2, profile.getFightHistory().size());
        assertEquals("LOSS", profile.getFightHistory().get(0).getResult());
        assertEquals("WIN", profile.getFightHistory().get(1).getResult());
    }
}
