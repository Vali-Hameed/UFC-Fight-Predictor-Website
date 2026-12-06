package com.valihameed.ufcfightpredictor.scraper;

import com.valihameed.ufcfightpredictor.fighters.FighterService;
import com.valihameed.ufcfightpredictor.fighters.UfcRankingsService;
import lombok.AllArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/admin/api-sports")
@AllArgsConstructor
public class AdminApiSportsController {

    private final ApiSportsMmaService apiSportsMmaService;
    private final FighterService fighterService;
    private final UfcRankingsService ufcRankingsService;

    @GetMapping("/status")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiSportsMmaService.ApiSportsStatusDto> getStatus() {
        return ResponseEntity.ok(apiSportsMmaService.getStatus());
    }

    @PostMapping("/enrich")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiSportsMmaService.EnrichResultDto> enrichUpcomingEvents() {
        return ResponseEntity.ok(apiSportsMmaService.enrichUpcomingEvents());
    }

    @PostMapping("/sync-fighters")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiSportsMmaService.SyncFightersResultDto> syncUfcFighters() {
        return ResponseEntity.ok(apiSportsMmaService.syncUfcFightersCatalog());
    }

    @PostMapping("/backfill-fight-photos")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Map<String, Integer>> backfillFightPhotos() {
        int updated = fighterService.backfillAllFightPhotos();
        return ResponseEntity.ok(Map.of("fightsBackfilled", updated));
    }

    @PostMapping("/sync-rankings")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<UfcRankingsService.RankingsSyncResultDto> syncRankings() {
        return ResponseEntity.ok(ufcRankingsService.syncRankings());
    }

    @PostMapping("/sync-ufc-photos")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<UfcRankingsService.PhotoBackfillStatusDto> syncAllMissingUfcPhotos() {
        return ResponseEntity.ok(ufcRankingsService.startBackfillAllMissingPhotosFromUfcCom());
    }
}
