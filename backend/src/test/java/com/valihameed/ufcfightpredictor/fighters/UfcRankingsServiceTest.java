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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UfcRankingsServiceTest {

    @Mock private FighterRepository fighterRepository;
    @Mock private FighterService fighterService;
    @Mock private FightRepository fightRepository;
    @Mock private EventRepository eventRepository;

    private UfcRankingsService service;

    @BeforeEach
    void setUp() {
        service = new UfcRankingsService(
                fighterRepository, fighterService, fightRepository, eventRepository,
                true, "https://www.ufc.com/rankings");
    }

    @Test
    void parseRankingsHtml_ExtractsChampionsInterimContendersAndP4pWithoutDuplicates() {
        String html = """
                <html><body>
                  <div class="view-grouping">
                    <div class="view-grouping-header">Men's Pound-for-Pound Top Rank</div>
                    <div class="rankings--athlete--champion"><h5><a href="#">Islam Makhachev</a></h5></div>
                    <table><tbody>
                      <tr><td class="views-field-weight-class-rank">1</td><td class="views-field-title"><a href="#">Islam Makhachev</a></td></tr>
                      <tr><td class="views-field-weight-class-rank">2</td><td class="views-field-title"><a href="#">Alex Pereira</a></td></tr>
                    </tbody></table>
                  </div>
                  <div class="view-grouping">
                    <div class="view-grouping-header">Light Heavyweight</div>
                    <div class="rankings--athlete--champion">
                      <span>Champion</span>
                      <h5><a href="#">Carlos Ulberg</a></h5>
                    </div>
                    <table><tbody>
                      <tr><td class="views-field-weight-class-rank">1</td><td class="views-field-title"><a href="#">Jiri Prochazka</a></td></tr>
                      <tr><td class="views-field-weight-class-rank">2</td><td class="views-field-title"><a href="#">Magomed Ankalaev</a></td></tr>
                    </tbody></table>
                  </div>
                  <div class="view-grouping">
                    <div class="view-grouping-header">Heavyweight</div>
                    <div class="rankings--athlete--champion">
                      <span>Champion</span>
                      <h5><a href="#">Ciryl Gane</a></h5>
                    </div>
                    <table><tbody>
                      <tr><td class="views-field-weight-class-rank">1</td><td class="views-field-title"><a href="#">Tom Aspinall</a> Interim</td></tr>
                    </tbody></table>
                  </div>
                  <!-- Duplicate mobile block for Light Heavyweight must be ignored -->
                  <div class="view-grouping">
                    <div class="view-grouping-header">Light Heavyweight</div>
                    <div class="rankings--athlete--champion"><h5><a href="#">Carlos Ulberg</a></h5></div>
                    <table><tbody>
                      <tr><td class="views-field-weight-class-rank">1</td><td class="views-field-title"><a href="#">Jiri Prochazka</a></td></tr>
                    </tbody></table>
                  </div>
                </body></html>
                """;

        UfcRankingsService.ParsedRankings parsed = UfcRankingsService.parseRankingsHtml(html);

        assertEquals(2, parsed.p4pEntries().size());
        assertEquals("Islam Makhachev", parsed.p4pEntries().get(0).fighterName());
        assertEquals(1, parsed.p4pEntries().get(0).rank());

        assertEquals(5, parsed.divisionEntries().size());
        assertTrue(parsed.divisionEntries().stream().anyMatch(
                e -> e.fighterName().equals("Carlos Ulberg") && e.champion() && e.division().equals("Light Heavyweight")));
        assertTrue(parsed.divisionEntries().stream().anyMatch(
                e -> e.fighterName().equals("Jiri Prochazka") && !e.champion() && Integer.valueOf(1).equals(e.rank())));
        assertTrue(parsed.divisionEntries().stream().anyMatch(
                e -> e.fighterName().equals("Tom Aspinall") && e.interimChampion() && e.division().equals("Heavyweight")));
    }

    @Test
    void applyRankingsFromHtml_ClearsOldChampionsAndAppliesNewOnes() {
        StringBuilder html = new StringBuilder("<html><body>");
        String[] divisions = {"Flyweight", "Bantamweight", "Featherweight", "Lightweight", "Welterweight", "Middleweight"};
        for (int d = 0; d < divisions.length; d++) {
            html.append("<div class='view-grouping'><div class='view-grouping-header'>")
                    .append(divisions[d])
                    .append("</div><div class='rankings--athlete--champion'><h5><a href='#'>Champ ")
                    .append(d)
                    .append("</a></h5></div><table><tbody>");
            for (int r = 1; r <= 6; r++) {
                html.append("<tr><td class='views-field-weight-class-rank'>")
                        .append(r)
                        .append("</td><td class='views-field-title'><a href='#'>Contender ")
                        .append(d).append("_").append(r)
                        .append("</a></td></tr>");
            }
            html.append("</tbody></table></div>");
        }
        html.append("<div class='view-grouping'><div class='view-grouping-header'>Men's Pound-for-Pound Top Rank</div>")
                .append("<table><tbody><tr><td class='views-field-weight-class-rank'>1</td><td class='views-field-title'><a href='#'>Champ 0</a></td></tr></tbody></table></div>");
        html.append("</body></html>");

        Fighter formerChamp = Fighter.builder()
                .id(99L).name("Former Champ").normalizedName("former champ").slug("former-champ")
                .isChampion(true).championDivision("Flyweight").p4pRank(1).build();
        Fighter champ0 = Fighter.builder()
                .id(1L).name("Champ 0").normalizedName("champ 0").slug("champ-0").build();

        when(fighterRepository.findAllRankedOrChampion()).thenReturn(List.of(formerChamp));
        when(fighterRepository.findAll()).thenReturn(List.of(formerChamp, champ0));
        when(fighterService.upsertFighter(isNull(), anyString(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), anyString(), isNull(), isNull(), eq(true)))
                .thenAnswer(inv -> {
                    String name = inv.getArgument(1);
                    return Fighter.builder().name(name).normalizedName(FighterService.normalizeName(name)).slug(FighterService.toSlug(name)).build();
                });

        UfcRankingsService.RankingsSyncResultDto res = service.applyRankingsFromHtml(html.toString());

        assertNull(res.getLastError());
        assertEquals(6, res.getChampionsSynced());
        assertEquals(36, res.getRankedFightersSynced());
        assertEquals(1, res.getP4pSynced());
        assertEquals(Boolean.FALSE, formerChamp.getIsChampion());
        assertNull(formerChamp.getChampionDivision());
        assertNull(formerChamp.getP4pRank());
        assertEquals(Boolean.TRUE, champ0.getIsChampion());
        assertEquals("Flyweight", champ0.getChampionDivision());
        assertEquals(1, champ0.getP4pRank());
    }

    @Test
    void applyRankingsFromHtml_RejectsIncompleteHtmlWithoutWipingExistingRankings() {
        UfcRankingsService.RankingsSyncResultDto res = service.applyRankingsFromHtml("<html><body>Empty</body></html>");

        assertNotNull(res.getLastError());
        assertEquals(0, res.getChampionsSynced());
        verify(fighterRepository, never()).findAllRankedOrChampion();
        verify(fighterRepository, never()).saveAll(any());
    }

    @Test
    void parseRankingsHtml_BreaksOfficialDivisionAndP4pTiesSequentiallyByRowOrder() {
        String html = """
                <html><body>
                  <div class="view-grouping">
                    <div class="view-grouping-header">Men's Pound-for-Pound Top Rank</div>
                    <table><tbody>
                      <tr><td class="views-field-weight-class-rank">1</td><td class="views-field-title"><a href="#">Islam Makhachev</a></td></tr>
                      <tr><td class="views-field-weight-class-rank">1</td><td class="views-field-title"><a href="#">Alexander Volkanovski</a></td></tr>
                      <tr><td class="views-field-weight-class-rank">3</td><td class="views-field-title"><a href="#">Petr Yan</a></td></tr>
                    </tbody></table>
                  </div>
                  <div class="view-grouping">
                    <div class="view-grouping-header">Flyweight</div>
                    <div class="rankings--athlete--champion"><h5><a href="#">Joshua Van</a></h5></div>
                    <table><tbody>
                      <tr><td class="views-field-weight-class-rank">1</td><td class="views-field-title"><a href="#">Manel Kape</a></td></tr>
                      <tr><td class="views-field-weight-class-rank">1</td><td class="views-field-title"><a href="#">Alexandre Pantoja</a></td></tr>
                      <tr><td class="views-field-weight-class-rank">3</td><td class="views-field-title"><a href="#">Brandon Royval</a></td></tr>
                    </tbody></table>
                  </div>
                </body></html>
                """;

        UfcRankingsService.ParsedRankings parsed = UfcRankingsService.parseRankingsHtml(html);

        assertEquals(1, parsed.p4pEntries().get(0).rank());
        assertEquals(2, parsed.p4pEntries().get(1).rank());
        assertEquals(3, parsed.p4pEntries().get(2).rank());

        assertTrue(parsed.divisionEntries().stream().anyMatch(
                e -> e.fighterName().equals("Manel Kape") && Integer.valueOf(1).equals(e.rank()) && !e.tied()));
        assertTrue(parsed.divisionEntries().stream().anyMatch(
                e -> e.fighterName().equals("Alexandre Pantoja") && Integer.valueOf(2).equals(e.rank()) && !e.tied()));
        assertTrue(parsed.divisionEntries().stream().anyMatch(
                e -> e.fighterName().equals("Brandon Royval") && Integer.valueOf(3).equals(e.rank()) && !e.tied()));
    }

    @Test
    void applyRankingsFromHtml_OverwritesStaleApiSportsCategoryAndReconcilesCrossDivisionMoveFromFights() {
        StringBuilder html = new StringBuilder("<html><body>");
        String[] divisions = {"Flyweight", "Bantamweight", "Featherweight", "Lightweight", "Welterweight", "Light Heavyweight"};
        for (int d = 0; d < divisions.length; d++) {
            String champName = d == 4 ? "Islam Makhachev" : ("Champ " + d);
            html.append("<div class='view-grouping'><div class='view-grouping-header'>")
                    .append(divisions[d])
                    .append("</div><div class='rankings--athlete--champion'><h5><a href='#'>")
                    .append(champName)
                    .append("</a></h5></div><table><tbody>");
            for (int r = 1; r <= 6; r++) {
                String contender = (d == 3 && r == 1) ? "Ilia Topuria"
                        : (d == 5 && r == 4) ? "Alex Pereira"
                        : ("Contender " + d + "_" + r);
                html.append("<tr><td class='views-field-weight-class-rank'>")
                        .append(r)
                        .append("</td><td class='views-field-title'><a href='#'>")
                        .append(contender)
                        .append("</a></td></tr>");
            }
            html.append("</tbody></table></div>");
        }
        html.append("</body></html>");

        Fighter topuria = Fighter.builder()
                .id(1L).name("Ilia Topuria").normalizedName("ilia topuria").slug("ilia-topuria")
                .category("Featherweight") // stale API-Sports category!
                .build();
        Fighter pereira = Fighter.builder()
                .id(2L).name("Alex Pereira").normalizedName("alex pereira").slug("alex-pereira")
                .category("Light Heavyweight")
                .build();
        Fighter unrankedMover = Fighter.builder()
                .id(3L).name("Unranked Mover").normalizedName("unranked mover").slug("unranked-mover")
                .category("Welterweight")
                .build();

        Event upcomingHwEvent = Event.builder().id(90L).name("UFC 330").eventDate(OffsetDateTime.now().plusDays(20)).build();
        Fight pereiraHwFight = Fight.builder()
                .id(901L).eventId(90L).fighter1Name("Alex Pereira").fighter2Name("Tom Aspinall")
                .weightClass("UFC Heavyweight Title Bout").status("UPCOMING").build();
        Fight unrankedMwFight = Fight.builder()
                .id(902L).eventId(90L).fighter1Name("Unranked Mover").fighter2Name("Someone Else")
                .weightClass("Middleweight Bout").status("UPCOMING").build();
        Fight catchweightFight = Fight.builder()
                .id(903L).eventId(90L).fighter1Name("Ilia Topuria").fighter2Name("Catch Opponent")
                .weightClass("Catch Weight Bout").status("UPCOMING").build();

        when(fighterRepository.findAllRankedOrChampion()).thenReturn(List.of());
        when(fighterRepository.findAll()).thenReturn(List.of(topuria, pereira, unrankedMover));
        when(fightRepository.findAll()).thenReturn(List.of(pereiraHwFight, unrankedMwFight, catchweightFight));
        when(eventRepository.findAll()).thenReturn(List.of(upcomingHwEvent));
        when(fighterService.upsertFighter(isNull(), anyString(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), anyString(), isNull(), isNull(), eq(true)))
                .thenAnswer(inv -> {
                    String name = inv.getArgument(1);
                    String div = inv.getArgument(8);
                    return Fighter.builder().name(name).normalizedName(FighterService.normalizeName(name)).slug(FighterService.toSlug(name)).category(div).build();
                });

        service.applyRankingsFromHtml(html.toString());

        // Topuria's stale Featherweight overwritten by Lightweight (and Catch Weight bout ignored!)
        assertEquals("Lightweight", topuria.getCategory());
        assertEquals("Lightweight", topuria.getRankedDivision());
        assertEquals(1, topuria.getDivisionRank());

        // Pereira moved to Heavyweight via upcoming fight while retaining official #4 LHW ranking
        assertEquals("Heavyweight", pereira.getCategory());
        assertEquals("Light Heavyweight", pereira.getRankedDivision());
        assertEquals(4, pereira.getDivisionRank());

        // Unranked mover updated from stale Welterweight to Middleweight
        assertEquals("Middleweight", unrankedMover.getCategory());
    }

    @Test
    void extractCanonicalDivision_ParsesUfcWeightClassesAndIgnoresCatchweight() {
        assertEquals("Light Heavyweight", UfcRankingsService.extractCanonicalDivision("UFC Light Heavyweight Title Bout"));
        assertEquals("Heavyweight", UfcRankingsService.extractCanonicalDivision("Heavyweight Bout"));
        assertEquals("Women's Strawweight", UfcRankingsService.extractCanonicalDivision("Women's Strawweight Title Bout"));
        assertEquals("Women's Flyweight", UfcRankingsService.extractCanonicalDivision("Womens Flyweight"));
        assertNull(UfcRankingsService.extractCanonicalDivision("Catch Weight Bout"));
        assertNull(UfcRankingsService.extractCanonicalDivision("Open Weight"));
    }

    @Test
    void parseRankingsHtml_PrefersMetaRankingsOverLegacyMediaRankingsWhileKeepingP4p() {
        String html = """
                <html><body>
                  <div class="view-display-id-block_1">
                    <div class="view-grouping">
                      <div class="view-grouping-header">Men's Pound-for-Pound Top Rank</div>
                      <table><tbody>
                        <tr><td class="views-field-weight-class-rank">1</td><td class="views-field-title"><a href="#">Islam Makhachev</a></td></tr>
                      </tbody></table>
                    </div>
                    <div class="view-grouping">
                      <div class="view-grouping-header">Welterweight</div>
                      <div class="rankings--athlete--champion"><h5><a href="#">Islam Makhachev</a></h5></div>
                      <table><tbody>
                        <tr><td class="views-field-weight-class-rank">1</td><td class="views-field-title"><a href="#">Ian Machado Garry</a></td></tr>
                      </tbody></table>
                    </div>
                  </div>
                  <div class="view-display-id-meta_rankings">
                    <div class="view-grouping">
                      <div class="view-grouping-header">Welterweight</div>
                      <div class="rankings--athlete--champion"><h5><a href="#">Islam Makhachev</a></h5></div>
                      <table><tbody>
                        <tr><td class="views-field-meta-weight-class-rank">1</td><td class="views-field-title"><a href="#">Carlos Prates</a></td></tr>
                        <tr><td class="views-field-meta-weight-class-rank">2</td><td class="views-field-title"><a href="#">Ian Machado Garry</a></td></tr>
                      </tbody></table>
                    </div>
                    <div class="view-grouping">
                      <div class="view-grouping-header">Heavyweight</div>
                      <div class="rankings--athlete--champion"><h5><a href="#">Ciryl Gane</a></h5></div>
                      <table><tbody>
                        <tr><td class="views-field-meta-weight-class-rank">3</td><td class="views-field-title"><a href="#">Alex Pereira</a></td></tr>
                      </tbody></table>
                    </div>
                  </div>
                </body></html>
                """;

        UfcRankingsService.ParsedRankings parsed = UfcRankingsService.parseRankingsHtml(html);

        assertEquals(1, parsed.p4pEntries().size());
        assertEquals("Islam Makhachev", parsed.p4pEntries().get(0).fighterName());
        assertTrue(parsed.divisionEntries().stream().anyMatch(
                e -> e.fighterName().equals("Carlos Prates") && e.division().equals("Welterweight") && Integer.valueOf(1).equals(e.rank())));
        assertTrue(parsed.divisionEntries().stream().anyMatch(
                e -> e.fighterName().equals("Ian Machado Garry") && e.division().equals("Welterweight") && Integer.valueOf(2).equals(e.rank())));
        assertTrue(parsed.divisionEntries().stream().anyMatch(
                e -> e.fighterName().equals("Alex Pereira") && e.division().equals("Heavyweight") && Integer.valueOf(3).equals(e.rank())));
    }

    @Test
    void extractChampionPhotoAndAthleteHeadshot_PrefersMatchingSurnameHeadshotOverOpponent() {
        String rankingsHtml = """
                <html><body>
                  <div class="view-display-id-meta_rankings">
                    <div class="view-grouping">
                      <div class="view-grouping-header">Middleweight</div>
                      <div class="rankings--athlete--champion">
                        <img src="https://ufc.com/images/styles/athlete_profile_listing_medium_1x/s3/STRICKLAND_SEAN_BELT.png" />
                        <h5><a href="/athlete/sean-strickland">Sean Strickland</a></h5>
                      </div>
                      <table><tbody>
                        <tr><td class="views-field-meta-weight-class-rank">1</td><td class="views-field-title"><a href="/athlete/khamzat-chimaev">Khamzat Chimaev</a></td></tr>
                      </tbody></table>
                    </div>
                  </div>
                </body></html>
                """;

        UfcRankingsService.ParsedRankings parsed = UfcRankingsService.parseRankingsHtml(rankingsHtml);
        UfcRankingsService.ParsedDivisionEntry strickland = parsed.divisionEntries().stream()
                .filter(e -> e.fighterName().equals("Sean Strickland")).findFirst().orElseThrow();
        assertEquals("https://ufc.com/images/styles/athlete_profile_listing_medium_1x/s3/STRICKLAND_SEAN_BELT.png", strickland.photoUrl());

        UfcRankingsService.ParsedDivisionEntry chimaev = parsed.divisionEntries().stream()
                .filter(e -> e.fighterName().equals("Khamzat Chimaev")).findFirst().orElseThrow();
        assertEquals("/athlete/khamzat-chimaev", chimaev.athletePath());

        String jiriAthleteHtml = """
                <html><body>
                  <img class="hero-profile__image" src="https://ufc.com/images/styles/athlete_bio_full_body/s3/PROCHAZKA_JIRI_L.png" />
                  <img src="https://ufc.com/images/styles/event_results_athlete_headshot/s3/STIRLING_NAVAJO_11-21.png" />
                  <img src="https://ufc.com/images/styles/event_results_athlete_headshot/s3/PROCHAZKA_JIRI_11-21.png" />
                </body></html>
                """;
        String jiriHeadshot = UfcRankingsService.extractAthleteHeadshotFromDoc(
                org.jsoup.Jsoup.parse(jiriAthleteHtml), "Jiří Procházka");
        assertEquals("https://ufc.com/images/styles/event_results_athlete_headshot/s3/PROCHAZKA_JIRI_11-21.png", jiriHeadshot);

        // Generic ufc.com placeholder silhouette must be rejected
        String placeholderHtml = "<html><body><img class='hero-profile__image' src='/themes/custom/ufc/assets/img/no-profile-image.png' /></body></html>";
        assertNull(UfcRankingsService.extractAthleteHeadshotFromDoc(org.jsoup.Jsoup.parse(placeholderHtml), "Tank Abbott"));
    }

    @Test
    void runMissingPhotoBackfill_UpdatesMissingFightersInPriorityOrderAndBackfillsFights() {
        Fighter activeNoPhoto = Fighter.builder().id(1L).name("Sean Strickland").slug("sean-strickland").active(true).build();
        Fighter inactiveNoPhoto = Fighter.builder().id(2L).name("Old Fighter").slug("old-fighter").active(false).build();
        Fighter alreadyHasPhoto = Fighter.builder().id(3L).name("Alex Pereira").slug("alex-pereira").photoUrl("https://existing.png").active(true).build();

        when(fighterRepository.findAll()).thenReturn(List.of(inactiveNoPhoto, alreadyHasPhoto, activeNoPhoto));

        UfcRankingsService stubbedService = new UfcRankingsService(
                fighterRepository, fighterService, fightRepository, eventRepository, true, "https://www.ufc.com/rankings") {
            @Override
            protected String fetchAthleteHeadshotSafely(String fighterName, String athletePath) {
                return "/athlete/sean-strickland".equals(athletePath)
                        ? "https://ufc.com/images/STRICKLAND_SEAN.png"
                        : null;
            }
        };

        List<Fighter> prioritized = stubbedService.findFightersMissingPhotoPrioritized();
        assertEquals(2, prioritized.size());
        assertEquals("Sean Strickland", prioritized.get(0).getName());

        int updated = stubbedService.runMissingPhotoBackfill(prioritized, 0L);

        assertEquals(1, updated);
        assertEquals("https://ufc.com/images/STRICKLAND_SEAN.png", activeNoPhoto.getPhotoUrl());
        assertNull(inactiveNoPhoto.getPhotoUrl());
        verify(fighterRepository).saveAll(List.of(activeNoPhoto));
        verify(fighterService).backfillAllFightPhotos();
    }
}
