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
    void getDirectory_FuzzyMatchesTyposSpecialCharsWordOrderAndCompoundNames() {
        Fighter jiri = Fighter.builder().id(1L).name("Jiri Prochazka").normalizedName("jiri prochazka").slug("jiri-prochazka").nickname("BJP").category("Light Heavyweight").active(true).build();
        Fighter jan = Fighter.builder().id(2L).name("Jan Błachowicz").normalizedName("jan blachowicz").slug("jan-blachowicz").category("Light Heavyweight").active(true).build();
        Fighter dricus = Fighter.builder().id(3L).name("Dricus Du Plessis").normalizedName("dricus du plessis").slug("dricus-du-plessis").nickname("Stillknocks").category("Middleweight").active(true).build();
        Fighter alex = Fighter.builder().id(4L).name("Alex Pereira").normalizedName("alex pereira").slug("alex-pereira").nickname("Poatan").category("Light Heavyweight").active(true).build();
        Fighter khamzat = Fighter.builder().id(5L).name("Khamzat Chimaev").normalizedName("khamzat chimaev").slug("khamzat-chimaev").category("Middleweight").active(true).build();
        Fighter shavkat = Fighter.builder().id(6L).name("Shavkat Rakhmonov").normalizedName("shavkat rakhmonov").slug("shavkat-rakhmonov").category("Welterweight").active(true).build();

        when(fighterRepository.findByDirectoryFilters(isNull(), eq(true), isNull(), isNull()))
                .thenReturn(List.of(jiri, jan, dricus, alex, khamzat, shavkat));
        when(fighterRepository.findDistinctCategories()).thenReturn(List.of("Light Heavyweight", "Middleweight", "Welterweight"));
        when(fightRepository.findByFighter1NameIgnoreCaseOrFighter2NameIgnoreCase(anyString(), anyString())).thenReturn(List.of());

        assertEquals(List.of("Jiri Prochazka"),
                fighterService.getDirectory("jiri prohazka", null, true, 0, 24).getContent().stream().map(FighterService.FighterSummaryDto::getName).toList());
        assertEquals(List.of("Jiri Prochazka"),
                fighterService.getDirectory("Jiří Procházka", null, true, 0, 24).getContent().stream().map(FighterService.FighterSummaryDto::getName).toList());
        assertEquals(List.of("Jiri Prochazka"),
                fighterService.getDirectory("prochazka jiri", null, true, 0, 24).getContent().stream().map(FighterService.FighterSummaryDto::getName).toList());
        assertEquals(List.of("Jiri Prochazka"),
                fighterService.getDirectory("jiri prohaz", null, true, 0, 24).getContent().stream().map(FighterService.FighterSummaryDto::getName).toList());
        assertEquals(List.of("Jan Błachowicz"),
                fighterService.getDirectory("jan blakowicz", null, true, 0, 24).getContent().stream().map(FighterService.FighterSummaryDto::getName).toList());
        assertEquals(List.of("Jan Błachowicz"),
                fighterService.getDirectory("Błachowicz", null, true, 0, 24).getContent().stream().map(FighterService.FighterSummaryDto::getName).toList());
        assertEquals(List.of("Dricus Du Plessis"),
                fighterService.getDirectory("dricus duplesis", null, true, 0, 24).getContent().stream().map(FighterService.FighterSummaryDto::getName).toList());
        assertEquals(List.of("Alex Pereira"),
                fighterService.getDirectory("alex periera", null, true, 0, 24).getContent().stream().map(FighterService.FighterSummaryDto::getName).toList());
        assertEquals(List.of("Khamzat Chimaev"),
                fighterService.getDirectory("khamzat chimayev", null, true, 0, 24).getContent().stream().map(FighterService.FighterSummaryDto::getName).toList());
        assertEquals(List.of("Shavkat Rakhmonov"),
                fighterService.getDirectory("shavkat rachmonov", null, true, 0, 24).getContent().stream().map(FighterService.FighterSummaryDto::getName).toList());
    }

    @Test
    void getDirectory_UsesSqlPaginationWhenQueryIsBlank() {
        when(fighterRepository.searchFighters(eq(""), eq(""), eq(""), isNull(), eq(false), isNull(), isNull(), any()))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of()));
        when(fighterRepository.findDistinctCategories()).thenReturn(List.of("Light Heavyweight"));

        FighterService.FighterDirectoryPageDto page = fighterService.getDirectory("   ", null, false, 0, 24);

        assertEquals(List.of("Light Heavyweight"), page.getCategories());
        verify(fighterRepository).searchFighters(eq(""), eq(""), eq(""), isNull(), eq(false), isNull(), isNull(), any());
        verify(fighterRepository, never()).findByDirectoryFilters(any(), any(), any(), any());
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

    @Test
    void upsertFighter_PreservesOfficialRankedDivisionAgainstStaleApiSportsOverwrite() {
        Fighter rankedTopuria = Fighter.builder()
                .id(1L)
                .apiSportsId(555L)
                .name("Ilia Topuria")
                .normalizedName("ilia topuria")
                .slug("ilia-topuria")
                .category("Lightweight")
                .rankedDivision("Lightweight")
                .divisionRank(1)
                .build();

        when(fighterRepository.findByApiSportsId(555L)).thenReturn(Optional.of(rankedTopuria));
        when(fighterRepository.save(any(Fighter.class))).thenAnswer(inv -> inv.getArgument(0));

        Fighter updated = fighterService.upsertFighter(
                555L, "Ilia Topuria", "El Matador", "https://media.api-sports.io/mma/fighters/555.png",
                null, null, null, null, "Featherweight", null, null, true);

        assertEquals("Lightweight", updated.getCategory());
        assertEquals("El Matador", updated.getNickname());
    }

    @Test
    void getProfile_CombinesMixedSpellingAndAccentedFightsAndCountsWinsAccurately() {
        Fighter jan = Fighter.builder()
                .id(7L)
                .name("Jan Błachowicz")
                .normalizedName("jan blachowicz")
                .slug("jan-blachowicz")
                .category("Light Heavyweight")
                .active(true)
                .build();

        Event ev1 = Event.builder().id(10L).name("UFC 253").eventDate(OffsetDateTime.parse("2020-09-27T02:00:00Z")).build();
        Event ev2 = Event.builder().id(11L).name("UFC 259").eventDate(OffsetDateTime.parse("2021-03-07T02:00:00Z")).build();

        // Mixed spelling across events: one accented, one ASCII
        Fight f1 = Fight.builder()
                .id(101L).eventId(10L).fighter1Name("Jan Błachowicz").fighter2Name("Dominick Reyes")
                .status("COMPLETED").resultWinner("Jan Blachowicz").resultMethod("KO/TKO").build();
        Fight f2 = Fight.builder()
                .id(102L).eventId(11L).fighter1Name("Jan Blachowicz").fighter2Name("Israel Adesanya")
                .status("COMPLETED").resultWinner("Jan Blachowicz").resultMethod("U-DEC").build();

        when(fighterRepository.findBySlug("jan-blachowicz")).thenReturn(Optional.of(jan));
        when(fightRepository.findAll()).thenReturn(List.of(f1, f2));
        when(eventRepository.findAllById(any())).thenReturn(List.of(ev1, ev2));

        FighterService.FighterProfileDto profile = fighterService.getProfile("jan-blachowicz").orElseThrow();
        // Second call should be served from Caffeine cache without re-querying Supabase
        FighterService.FighterProfileDto cachedProfile = fighterService.getProfile("jan-blachowicz").orElseThrow();

        assertEquals(2, profile.getUfcWins());
        assertEquals(0, profile.getUfcLosses());
        assertEquals(2, profile.getFightHistory().size());
        assertEquals(1, profile.getWinsByKo());
        assertEquals(1, profile.getWinsByDecision());
        assertEquals(profile, cachedProfile);
        verify(fightRepository, times(1)).findAll();
        verify(fighterRepository, times(1)).findBySlug("jan-blachowicz");
    }
}
