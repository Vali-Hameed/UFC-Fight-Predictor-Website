package com.valihameed.ufcfightpredictor.events;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/events")
@AllArgsConstructor
public class AdminEventController {

    private final AdminEventService adminEventService;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MergeEventsRequest {
        private Long sourceEventId;
        private Long targetEventId;
    }

    @PostMapping("/merge")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<?> mergeEvents(@RequestBody MergeEventsRequest request) {
        try {
            AdminEventService.MergeEventsResponse result =
                    adminEventService.mergeEvents(request.getSourceEventId(), request.getTargetEventId());
            return ResponseEntity.ok(result);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body("Failed to merge events: " + e.getMessage());
        }
    }
}
