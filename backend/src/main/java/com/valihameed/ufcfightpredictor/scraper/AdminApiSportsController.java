package com.valihameed.ufcfightpredictor.scraper;

import lombok.AllArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/api-sports")
@AllArgsConstructor
public class AdminApiSportsController {

    private final ApiSportsMmaService apiSportsMmaService;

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
}
