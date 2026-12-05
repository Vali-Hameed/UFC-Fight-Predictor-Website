package com.valihameed.ufcfightpredictor.fighters;

import com.valihameed.ufcfightpredictor.models.Fighter;
import com.valihameed.ufcfightpredictor.repository.FighterRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UfcRankingsServiceTest {

    @Mock private FighterRepository fighterRepository;
    @Mock private FighterService fighterService;

    private UfcRankingsService service;

    @BeforeEach
    void setUp() {
        service = new UfcRankingsService(fighterRepository, fighterService, true, "https://www.ufc.com/rankings");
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
}
