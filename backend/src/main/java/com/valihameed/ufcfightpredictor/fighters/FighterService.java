package com.valihameed.ufcfightpredictor.fighters;

import com.valihameed.ufcfightpredictor.models.Event;
import com.valihameed.ufcfightpredictor.models.Fighter;
import com.valihameed.ufcfightpredictor.models.Fight;
import com.valihameed.ufcfightpredictor.repository.EventRepository;
import com.valihameed.ufcfightpredictor.repository.FightRepository;
import com.valihameed.ufcfightpredictor.repository.FighterRepository;
import com.valihameed.ufcfightpredictor.scraper.ScraperUtils;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.time.OffsetDateTime;
import java.util.*;

@Slf4j
@Service
@AllArgsConstructor
public class FighterService {

    private final FighterRepository fighterRepository;
    private final FightRepository fightRepository;
    private final EventRepository eventRepository;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class FighterSummaryDto {
        private Long id;
        private String name;
        private String slug;
        private String nickname;
        private String photoUrl;
        private String category;
        private String stance;
        private String teamName;
        private Boolean active;
        private int ufcWins;
        private int ufcLosses;
        private int ufcDraws;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class FighterQuickDto {
        private String name;
        private String slug;
        private String photoUrl;
        private String nickname;
        private String category;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class FighterBoutDto {
        private Long fightId;
        private Long eventId;
        private String eventName;
        private OffsetDateTime eventDate;
        private String opponentName;
        private String opponentSlug;
        private String opponentImageUrl;
        private String weightClass;
        private String status;
        private String result; // WIN, LOSS, DRAW, NC, UPCOMING, CANCELED
        private String method;
        private String methodDetail;
        private Integer round;
        private String time;
        private String scorecard;
        private Boolean isMainEvent;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class FighterProfileDto {
        private Long id;
        private Long apiSportsId;
        private String name;
        private String slug;
        private String nickname;
        private String photoUrl;
        private String height;
        private String weight;
        private String reach;
        private String stance;
        private String category;
        private String teamName;
        private String gender;
        private Boolean active;
        private int ufcWins;
        private int ufcLosses;
        private int ufcDraws;
        private int ufcNoContests;
        private int winsByKo;
        private int winsBySubmission;
        private int winsByDecision;
        private int currentWinStreak;
        private int longestWinStreak;
        private FighterBoutDto upcomingFight;
        private List<FighterBoutDto> fightHistory;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class FighterDirectoryPageDto {
        private List<FighterSummaryDto> content;
        private int page;
        private int size;
        private long totalElements;
        private int totalPages;
        private boolean last;
        private List<String> categories;
    }

    public static String normalizeName(String name) {
        if (name == null) return "";
        // Transliterate special Latin characters that do not decompose under Unicode NFD
        String transliterated = name
                .replace("ł", "l").replace("Ł", "L")
                .replace("ø", "o").replace("Ø", "O")
                .replace("đ", "d").replace("Đ", "D")
                .replace("ð", "d").replace("Ð", "D")
                .replace("þ", "th").replace("Þ", "Th")
                .replace("ß", "ss")
                .replace("æ", "ae").replace("Æ", "Ae")
                .replace("œ", "oe").replace("Œ", "Oe");
        String decomposed = Normalizer.normalize(transliterated, Normalizer.Form.NFD);
        String noAccents = decomposed.replaceAll("\\p{M}", "");
        // Strip apostrophes cleanly so O'Malley matches OMalley / O Malley via compact matching too
        String noApostrophes = noAccents.replace("'", "").replace("\u2019", "").replace("`", "");
        return noApostrophes.replaceAll("[^a-zA-Z0-9\\s]", " ")
                .toLowerCase(Locale.ROOT)
                .trim()
                .replaceAll("\\s+", " ");
    }

    public static String toSlug(String name) {
        String norm = normalizeName(name);
        if (norm.isBlank()) return "unknown-fighter";
        return norm.replace(' ', '-');
    }

    /**
     * Strict fighter name match safe across large global MMA catalogs (no first-initial-only collisions).
     * Matches on exact normalized name, space-less compact name (O'Malley <-> OMalley), or exact multi-word token set (Zhang Weili <-> Weili Zhang).
     */
    public static boolean isStrictNameMatch(String a, String b) {
        String normA = normalizeName(a);
        String normB = normalizeName(b);
        if (normA.isBlank() || normB.isBlank()) return false;
        if (normA.equals(normB)) return true;
        if (normA.replace(" ", "").equals(normB.replace(" ", ""))) return true;
        String[] partsA = normA.split(" ");
        String[] partsB = normB.split(" ");
        if (partsA.length >= 2 && partsA.length == partsB.length) {
            return new HashSet<>(Arrays.asList(partsA)).equals(new HashSet<>(Arrays.asList(partsB)));
        }
        return false;
    }

    /**
     * Upserts a fighter into the permanent fighters table. Preserves existing non-null fields if incoming values are blank.
     */
    @Transactional
    public Fighter upsertFighter(
            Long apiSportsId,
            String name,
            String nickname,
            String photoUrl,
            String height,
            String weight,
            String reach,
            String stance,
            String category,
            String teamName,
            String gender,
            Boolean active) {
        if (name == null || name.isBlank()) {
            return null;
        }
        String trimmedName = name.trim();
        String norm = normalizeName(trimmedName);
        String baseSlug = toSlug(trimmedName);

        Fighter existing = null;
        if (apiSportsId != null && apiSportsId > 0) {
            existing = fighterRepository.findByApiSportsId(apiSportsId).orElse(null);
        }
        if (existing == null) {
            existing = fighterRepository.findByNormalizedName(norm).orElse(null);
        }
        if (existing == null) {
            existing = fighterRepository.findBySlug(baseSlug).orElse(null);
        }

        Fighter fighter = existing != null ? existing : Fighter.builder()
                .name(trimmedName)
                .normalizedName(norm)
                .slug(ensureUniqueSlug(baseSlug, apiSportsId))
                .build();

        if (apiSportsId != null && apiSportsId > 0) fighter.setApiSportsId(apiSportsId);
        if (existing == null || trimmedName.length() >= fighter.getName().length()) {
            fighter.setName(trimmedName);
            fighter.setNormalizedName(norm);
        }
        if (hasText(nickname)) fighter.setNickname(nickname.trim());
        if (hasText(photoUrl)) fighter.setPhotoUrl(photoUrl.trim());
        if (hasText(height)) fighter.setHeight(height.trim());
        if (hasText(weight)) fighter.setWeight(weight.trim());
        if (hasText(reach)) fighter.setReach(reach.trim());
        if (hasText(stance)) fighter.setStance(stance.trim());
        if (hasText(category)) fighter.setCategory(category.trim());
        if (hasText(teamName)) fighter.setTeamName(teamName.trim());
        if (hasText(gender)) fighter.setGender(gender.trim());
        if (active != null) fighter.setActive(active);
        fighter.setUpdatedAt(OffsetDateTime.now());

        return fighterRepository.save(fighter);
    }

    /**
     * Lightweight photo cache upsert when API-Sports returns fighter photos during live polling or 3-day enrichment.
     */
    @Transactional
    public void cacheFighterPhoto(Long apiSportsId, String fighterName, String photoUrl, String weightClass) {
        if (!hasText(fighterName) || !hasText(photoUrl)) return;
        upsertFighter(apiSportsId, fighterName, null, photoUrl, null, null, null, null, weightClass, null, null, null);
    }

    /**
     * Populates missing fighter1ImageUrl / fighter2ImageUrl on a list of fights from the cached fighters table (0 API calls).
     */
    public boolean populateMissingFightPhotos(List<Fight> fights) {
        if (fights == null || fights.isEmpty()) return false;
        boolean needsAny = fights.stream()
                .anyMatch(f -> f.getFighter1ImageUrl() == null || f.getFighter2ImageUrl() == null);
        if (!needsAny) return false;

        List<Fighter> cachedFighters = fighterRepository.findByPhotoUrlIsNotNull();
        if (cachedFighters.isEmpty()) return false;

        Map<String, String> exactPhotoMap = new HashMap<>();
        for (Fighter f : cachedFighters) {
            if (hasText(f.getPhotoUrl())) {
                exactPhotoMap.putIfAbsent(f.getNormalizedName(), f.getPhotoUrl());
            }
        }

        boolean anyChanged = false;
        for (Fight fight : fights) {
            if (fight.getFighter1ImageUrl() == null && hasText(fight.getFighter1Name())) {
                String photo = resolvePhotoUrl(fight.getFighter1Name(), exactPhotoMap, cachedFighters);
                if (photo != null) {
                    fight.setFighter1ImageUrl(photo);
                    anyChanged = true;
                }
            }
            if (fight.getFighter2ImageUrl() == null && hasText(fight.getFighter2Name())) {
                String photo = resolvePhotoUrl(fight.getFighter2Name(), exactPhotoMap, cachedFighters);
                if (photo != null) {
                    fight.setFighter2ImageUrl(photo);
                    anyChanged = true;
                }
            }
        }
        return anyChanged;
    }

    /**
     * Backfills missing fighter headshots AND repairs any previously swapped fight photo URLs
     * across all fights in PostgreSQL using the cached fighters table (0 API calls).
     */
    @Transactional
    public int backfillAllFightPhotos() {
        List<Fight> allFights = fightRepository.findAll();
        if (allFights.isEmpty()) return 0;

        List<Fighter> cachedFighters = fighterRepository.findByPhotoUrlIsNotNull();
        if (cachedFighters.isEmpty()) return 0;

        Map<String, String> exactPhotoMap = new HashMap<>();
        for (Fighter f : cachedFighters) {
            if (hasText(f.getPhotoUrl())) {
                exactPhotoMap.putIfAbsent(f.getNormalizedName(), f.getPhotoUrl());
            }
        }

        List<Fight> modified = new ArrayList<>();
        for (Fight fight : allFights) {
            boolean changed = false;
            String canonicalF1 = hasText(fight.getFighter1Name())
                    ? resolvePhotoUrl(fight.getFighter1Name(), exactPhotoMap, cachedFighters)
                    : null;
            String canonicalF2 = hasText(fight.getFighter2Name())
                    ? resolvePhotoUrl(fight.getFighter2Name(), exactPhotoMap, cachedFighters)
                    : null;

            // Repair swapped photo URLs (e.g. fighter1 holding fighter2's photo after an old corner flip)
            if (canonicalF2 != null && canonicalF2.equals(fight.getFighter1ImageUrl()) && !canonicalF2.equals(canonicalF1)) {
                fight.setFighter1ImageUrl(canonicalF1);
                changed = true;
            }
            if (canonicalF1 != null && canonicalF1.equals(fight.getFighter2ImageUrl()) && !canonicalF1.equals(canonicalF2)) {
                fight.setFighter2ImageUrl(canonicalF2);
                changed = true;
            }

            if (canonicalF1 != null && !canonicalF1.equals(fight.getFighter1ImageUrl())) {
                fight.setFighter1ImageUrl(canonicalF1);
                changed = true;
            }
            if (canonicalF2 != null && !canonicalF2.equals(fight.getFighter2ImageUrl())) {
                fight.setFighter2ImageUrl(canonicalF2);
                changed = true;
            }

            if (changed) {
                modified.add(fight);
            }
        }
        if (!modified.isEmpty()) {
            fightRepository.saveAll(modified);
        }
        return modified.size();
    }

    public FighterDirectoryPageDto getDirectory(String q, String category, Boolean activeOnly, int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(size, 1), 60);
        String rawQ = q != null ? q.trim() : "";
        String normQ = normalizeName(rawQ);
        String compactQ = normQ.replace(" ", "");
        Page<Fighter> result = fighterRepository.searchFighters(
                rawQ, normQ, compactQ, category, activeOnly, PageRequest.of(safePage, safeSize));

        List<FighterSummaryDto> summaries = new ArrayList<>();
        for (Fighter fighter : result.getContent()) {
            int[] record = computeQuickRecord(fighter.getName());
            summaries.add(FighterSummaryDto.builder()
                    .id(fighter.getId())
                    .name(fighter.getName())
                    .slug(fighter.getSlug())
                    .nickname(fighter.getNickname())
                    .photoUrl(fighter.getPhotoUrl())
                    .category(fighter.getCategory())
                    .stance(fighter.getStance())
                    .teamName(fighter.getTeamName())
                    .active(fighter.getActive())
                    .ufcWins(record[0])
                    .ufcLosses(record[1])
                    .ufcDraws(record[2])
                    .build());
        }

        return FighterDirectoryPageDto.builder()
                .content(summaries)
                .page(result.getNumber())
                .size(result.getSize())
                .totalElements(result.getTotalElements())
                .totalPages(result.getTotalPages())
                .last(result.isLast())
                .categories(fighterRepository.findDistinctCategories())
                .build();
    }

    public long countByCategory(String category) {
        if (!hasText(category)) return 0;
        return fighterRepository.countByCategoryIgnoreCase(category.trim());
    }

    public Map<String, FighterQuickDto> getFighterPhotoMap() {
        List<Fighter> all = fighterRepository.findAll();
        Map<String, FighterQuickDto> map = new LinkedHashMap<>();
        for (Fighter f : all) {
            FighterQuickDto dto = FighterQuickDto.builder()
                    .name(f.getName())
                    .slug(f.getSlug())
                    .photoUrl(f.getPhotoUrl())
                    .nickname(f.getNickname())
                    .category(f.getCategory())
                    .build();
            map.put(f.getName(), dto);
            map.putIfAbsent(f.getNormalizedName(), dto);
        }
        return map;
    }

    public Optional<FighterProfileDto> getProfile(String slugOrName) {
        if (!hasText(slugOrName)) return Optional.empty();
        String querySlug = toSlug(slugOrName);
        String queryNorm = normalizeName(slugOrName);

        Optional<Fighter> fighterOpt = fighterRepository.findBySlug(querySlug);
        if (fighterOpt.isEmpty()) {
            fighterOpt = fighterRepository.findByNormalizedName(queryNorm);
        }
        if (fighterOpt.isEmpty()) {
            fighterOpt = fighterRepository.findByNameIgnoreCase(slugOrName.trim());
        }
        if (fighterOpt.isEmpty()) {
            String compactQuery = queryNorm.replace(" ", "");
            for (Fighter f : fighterRepository.findAll()) {
                if (f.getNormalizedName() != null && f.getNormalizedName().replace(" ", "").equals(compactQuery)) {
                    fighterOpt = Optional.of(f);
                    break;
                }
            }
        }

        Fighter fighter = fighterOpt.orElse(null);
        String targetName = fighter != null ? fighter.getName() : slugOrName.replace('-', ' ').trim();

        // Find all fights involving this fighter (exact query first, plus strict normalized fallback if needed)
        List<Fight> matchingFights = new ArrayList<>(
                fightRepository.findByFighter1NameIgnoreCaseOrFighter2NameIgnoreCase(targetName, targetName));

        if (matchingFights.isEmpty()) {
            for (Fight f : fightRepository.findAll()) {
                if (isStrictNameMatch(f.getFighter1Name(), targetName) || isStrictNameMatch(f.getFighter2Name(), targetName)) {
                    matchingFights.add(f);
                }
            }
        }

        if (fighter == null && matchingFights.isEmpty()) {
            return Optional.empty();
        }

        // If fighter wasn't yet synced into `fighters`, recover canonical name & photo from their fight rows
        String displayName = fighter != null ? fighter.getName() : targetName;
        String fallbackPhoto = fighter != null ? fighter.getPhotoUrl() : null;
        String fallbackCategory = fighter != null ? fighter.getCategory() : null;

        if (fighter == null && !matchingFights.isEmpty()) {
            Fight sample = matchingFights.get(0);
            if (ScraperUtils.isMatch(sample.getFighter1Name(), targetName)) {
                displayName = sample.getFighter1Name();
                fallbackPhoto = sample.getFighter1ImageUrl();
            } else {
                displayName = sample.getFighter2Name();
                fallbackPhoto = sample.getFighter2ImageUrl();
            }
            fallbackCategory = sample.getWeightClass();
        }

        // Load events in bulk for all matched fights
        Set<Long> eventIds = new HashSet<>();
        for (Fight f : matchingFights) {
            if (f.getEventId() != null) eventIds.add(f.getEventId());
        }
        Map<Long, Event> eventMap = new HashMap<>();
        if (!eventIds.isEmpty()) {
            for (Event ev : eventRepository.findAllById(eventIds)) {
                eventMap.put(ev.getId(), ev);
            }
        }

        // Sort newest to oldest by event date
        matchingFights.sort((a, b) -> {
            Event ea = eventMap.get(a.getEventId());
            Event eb = eventMap.get(b.getEventId());
            OffsetDateTime da = ea != null ? ea.getEventDate() : null;
            OffsetDateTime db = eb != null ? eb.getEventDate() : null;
            if (da == null && db == null) return Long.compare(b.getId(), a.getId());
            if (da == null) return 1;
            if (db == null) return -1;
            return db.compareTo(da);
        });

        int wins = 0, losses = 0, draws = 0, noContests = 0;
        int winsByKo = 0, winsBySub = 0, winsByDec = 0;
        FighterBoutDto upcomingFight = null;
        List<FighterBoutDto> history = new ArrayList<>();

        // Also compute chronological streaks (oldest -> newest)
        List<String> completedOutcomesNewestFirst = new ArrayList<>();

        for (Fight f : matchingFights) {
            Event ev = eventMap.get(f.getEventId());
            boolean isF1 = ScraperUtils.isMatch(f.getFighter1Name(), displayName);
            String oppName = isF1 ? f.getFighter2Name() : f.getFighter1Name();
            String oppImg = isF1 ? f.getFighter2ImageUrl() : f.getFighter1ImageUrl();
            if (fallbackPhoto == null) {
                fallbackPhoto = isF1 ? f.getFighter1ImageUrl() : f.getFighter2ImageUrl();
            }

            String outcome;
            if ("CANCELED".equalsIgnoreCase(f.getStatus())) {
                outcome = "CANCELED";
            } else if (!"COMPLETED".equalsIgnoreCase(f.getStatus()) || !hasText(f.getResultWinner())) {
                outcome = "UPCOMING";
            } else {
                String winner = f.getResultWinner().trim();
                String winnerLower = winner.toLowerCase(Locale.ROOT);
                if (winnerLower.contains("no contest")) {
                    outcome = "NC";
                    noContests++;
                    completedOutcomesNewestFirst.add("NC");
                } else if (winnerLower.contains("draw")) {
                    outcome = "DRAW";
                    draws++;
                    completedOutcomesNewestFirst.add("DRAW");
                } else if (winnerLower.contains("canceled")) {
                    outcome = "CANCELED";
                } else if (ScraperUtils.isMatch(displayName, winner)) {
                    outcome = "WIN";
                    wins++;
                    completedOutcomesNewestFirst.add("WIN");
                    String m = f.getResultMethod() != null ? f.getResultMethod().toLowerCase(Locale.ROOT) : "";
                    if (m.contains("ko") || m.contains("tko")) winsByKo++;
                    else if (m.contains("sub")) winsBySub++;
                    else if (m.contains("dec")) winsByDec++;
                } else {
                    outcome = "LOSS";
                    losses++;
                    completedOutcomesNewestFirst.add("LOSS");
                }
            }

            FighterBoutDto bout = FighterBoutDto.builder()
                    .fightId(f.getId())
                    .eventId(f.getEventId())
                    .eventName(ev != null ? ev.getName() : "UFC Event")
                    .eventDate(ev != null ? ev.getEventDate() : null)
                    .opponentName(oppName)
                    .opponentSlug(toSlug(oppName))
                    .opponentImageUrl(oppImg)
                    .weightClass(f.getWeightClass())
                    .status(f.getStatus())
                    .result(outcome)
                    .method(f.getResultMethod())
                    .methodDetail(f.getResultMethodDetail())
                    .round(f.getResultRound())
                    .time(f.getResultTime())
                    .scorecard(f.getResultScorecard())
                    .isMainEvent(f.getIsMainEvent())
                    .build();

            if ("UPCOMING".equals(outcome)) {
                if (upcomingFight == null) {
                    upcomingFight = bout;
                }
            } else if (!"CANCELED".equals(outcome)) {
                history.add(bout);
            }
        }

        int currentStreak = 0;
        for (String out : completedOutcomesNewestFirst) {
            if ("WIN".equals(out)) currentStreak++;
            else break;
        }
        int longestStreak = 0;
        int running = 0;
        for (int i = completedOutcomesNewestFirst.size() - 1; i >= 0; i--) {
            if ("WIN".equals(completedOutcomesNewestFirst.get(i))) {
                running++;
                if (running > longestStreak) longestStreak = running;
            } else {
                running = 0;
            }
        }

        return Optional.of(FighterProfileDto.builder()
                .id(fighter != null ? fighter.getId() : null)
                .apiSportsId(fighter != null ? fighter.getApiSportsId() : null)
                .name(displayName)
                .slug(fighter != null ? fighter.getSlug() : toSlug(displayName))
                .nickname(fighter != null ? fighter.getNickname() : null)
                .photoUrl(fallbackPhoto)
                .height(fighter != null ? fighter.getHeight() : null)
                .weight(fighter != null ? fighter.getWeight() : null)
                .reach(fighter != null ? fighter.getReach() : null)
                .stance(fighter != null ? fighter.getStance() : null)
                .category(fallbackCategory)
                .teamName(fighter != null ? fighter.getTeamName() : null)
                .gender(fighter != null ? fighter.getGender() : null)
                .active(fighter != null ? fighter.getActive() : null)
                .ufcWins(wins)
                .ufcLosses(losses)
                .ufcDraws(draws)
                .ufcNoContests(noContests)
                .winsByKo(winsByKo)
                .winsBySubmission(winsBySub)
                .winsByDecision(winsByDec)
                .currentWinStreak(currentStreak)
                .longestWinStreak(longestStreak)
                .upcomingFight(upcomingFight)
                .fightHistory(history)
                .build());
    }

    private int[] computeQuickRecord(String fighterName) {
        List<Fight> bouts = fightRepository.findByFighter1NameIgnoreCaseOrFighter2NameIgnoreCase(fighterName, fighterName);
        int wins = 0, losses = 0, draws = 0;
        for (Fight f : bouts) {
            if (!"COMPLETED".equalsIgnoreCase(f.getStatus()) || !hasText(f.getResultWinner())) continue;
            String w = f.getResultWinner().trim().toLowerCase(Locale.ROOT);
            if (w.contains("draw")) draws++;
            else if (w.contains("no contest") || w.contains("canceled")) continue;
            else if (ScraperUtils.isMatch(fighterName, f.getResultWinner())) wins++;
            else losses++;
        }
        return new int[]{wins, losses, draws};
    }

    private String resolvePhotoUrl(String fighterName, Map<String, String> exactPhotoMap, List<Fighter> cachedFighters) {
        String norm = normalizeName(fighterName);
        String exact = exactPhotoMap.get(norm);
        if (exact != null) return exact;
        for (Fighter f : cachedFighters) {
            if (hasText(f.getPhotoUrl()) && isStrictNameMatch(fighterName, f.getName())) {
                return f.getPhotoUrl();
            }
        }
        return null;
    }

    private String ensureUniqueSlug(String baseSlug, Long apiSportsId) {
        if (fighterRepository.findBySlug(baseSlug).isEmpty()) {
            return baseSlug;
        }
        if (apiSportsId != null && apiSportsId > 0) {
            String candidate = baseSlug + "-" + apiSportsId;
            if (fighterRepository.findBySlug(candidate).isEmpty()) {
                return candidate;
            }
        }
        return baseSlug + "-" + UUID.randomUUID().toString().substring(0, 6);
    }

    private static boolean hasText(String s) {
        return s != null && !s.isBlank() && !"null".equalsIgnoreCase(s.trim());
    }
}
