package com.valihameed.ufcfightpredictor.fighters;

import lombok.AllArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/fighters")
@AllArgsConstructor
public class FighterController {

    private final FighterService fighterService;

    @GetMapping
    public ResponseEntity<String> getFighters() {
        try {
            Path path = Paths.get("data/fighters.json");
            if (Files.exists(path)) {
                String content = new String(Files.readAllBytes(path));
                return ResponseEntity.ok().header("Content-Type", "application/json").body(content);
            } else {
                return ResponseEntity.ok().header("Content-Type", "application/json").body("{\"Active\": {}, \"Inactive\": {}}");
            }
        } catch (Exception e) {
            return ResponseEntity.status(500).header("Content-Type", "application/json").body("{\"Active\": {}, \"Inactive\": {}}");
        }
    }

    @GetMapping("/directory")
    public ResponseEntity<FighterService.FighterDirectoryPageDto> getFighterDirectory(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) Boolean activeOnly,
            @RequestParam(required = false) Boolean championsOnly,
            @RequestParam(required = false) Boolean rankedOnly,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "24") int size) {
        return ResponseEntity.ok(fighterService.getDirectory(q, category, activeOnly, championsOnly, rankedOnly, page, size));
    }

    @GetMapping("/profile/{slug}")
    public ResponseEntity<?> getFighterProfile(@PathVariable String slug) {
        return fighterService.getProfile(slug)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/photos")
    public ResponseEntity<Map<String, FighterService.FighterQuickDto>> getFighterPhotos() {
        return ResponseEntity.ok(fighterService.getFighterPhotoMap());
    }
}
