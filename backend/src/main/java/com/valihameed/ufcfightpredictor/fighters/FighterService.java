package com.valihameed.ufcfightpredictor.fighters;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class FighterService {

    private final FighterRepository fighterRepository;
    private final FightRepository fightRepository;
    private final EventRepository eventRepository;

    private final Cache<String, Map<String, FighterQuickDto>> photoMapCache = Caffeine.newBuilder()
            .expireAfterWrite(30, TimeUnit.MINUTES)
            .maximumSize(1)
            .build();

    private final Cache<String, FightIndex> fightIndexCache = Caffeine.newBuilder()
            .expireAfterWrite(15, TimeUnit.MINUTES)
            .maximumSize(1)
            .build();

    private final Cache<String, Optional<FighterProfileDto>> profileCache = Caffeine.newBuilder()
            .expireAfterWrite(15, TimeUnit.MINUTES)
            .maximumSize(3000)
            .build();

    private final Cache<String, List<String>> categoriesCache = Caffeine.newBuilder()
            .expireAfterWrite(30, TimeUnit.MINUTES)
            .maximumSize(1)
            .build();

    private record FightIndex(Map<String, List<Fight>> fightsByToken) {
        boolean isEmpty() {
            return fightsByToken.isEmpty();
        }
    }

    public void invalidateCaches() {
        photoMapCache.invalidateAll();
        fightIndexCache.invalidateAll();
        profileCache.invalidateAll();
        categoriesCache.invalidateAll();
    }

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
        private Boolean isChampion;
        private Boolean isInterimChampion;
        private String championDivision;
        private String rankedDivision;
        private Integer divisionRank;
        private Boolean divisionRankTied;
        private Integer p4pRank;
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
        private Boolean isChampion;
        private Boolean isInterimChampion;
        private String championDivision;
        private String rankedDivision;
        private Integer divisionRank;
        private Boolean divisionRankTied;
        private Integer p4pRank;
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
        private Boolean isChampion;
        private Boolean isInterimChampion;
        private String championDivision;
        private String rankedDivision;
        private Integer divisionRank;
        private Boolean divisionRankTied;
        private Integer p4pRank;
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
                .replace("œ", "oe").replace("Œ", "Oe")
                .replace("ı", "i").replace("İ", "I");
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
        if (hasText(category)) {
            String canonicalCat = UfcRankingsService.extractCanonicalDivision(category);
            String cleanedCat = canonicalCat != null ? canonicalCat : category.trim();
            boolean hasAuthoritativeRanking = existing != null && (
                    Boolean.TRUE.equals(existing.getIsChampion())
                            || Boolean.TRUE.equals(existing.getIsInterimChampion())
                            || hasText(existing.getRankedDivision()));
            // Never let stale API-Sports categories overwrite an official ranked/champion division
            if (!hasAuthoritativeRanking || !hasText(fighter.getCategory())) {
                fighter.setCategory(cleanedCat);
            }
        }
        if (hasText(teamName)) fighter.setTeamName(teamName.trim());
        if (hasText(gender)) fighter.setGender(gender.trim());
        if (active != null) fighter.setActive(active);
        fighter.setUpdatedAt(OffsetDateTime.now());

        Fighter saved = fighterRepository.save(fighter);
        invalidateCaches();
        return saved;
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
        invalidateCaches();
        return modified.size();
    }

    public FighterDirectoryPageDto getDirectory(String q, String category, Boolean activeOnly, int page, int size) {
        return getDirectory(q, category, activeOnly, null, null, page, size);
    }

    public FighterDirectoryPageDto getDirectory(
            String q,
            String category,
            Boolean activeOnly,
            Boolean championsOnly,
            Boolean rankedOnly,
            int page,
            int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(size, 1), 60);
        String rawQ = q != null ? q.trim() : "";
        String normQ = normalizeName(rawQ);
        String compactQ = normQ.replace(" ", "");

        List<Fighter> pageFighters;
        long totalElements;
        int totalPages;
        boolean last;

        if (normQ.isBlank()) {
            Page<Fighter> result = fighterRepository.searchFighters(
                    "", "", "", category, activeOnly, championsOnly, rankedOnly, PageRequest.of(safePage, safeSize));
            pageFighters = result.getContent();
            totalElements = result.getTotalElements();
            totalPages = result.getTotalPages();
            last = result.isLast();
        } else {
            List<Fighter> candidates = fighterRepository.findByDirectoryFilters(category, activeOnly, championsOnly, rankedOnly);
            String[] queryTokens = normQ.split(" ");
            List<ScoredFighter> scored = new ArrayList<>();
            for (Fighter f : candidates) {
                int score = scoreSearchMatch(f, normQ, compactQ, queryTokens);
                if (score > 0) {
                    scored.add(new ScoredFighter(f, score));
                }
            }
            scored.sort((a, b) -> {
                int cmp = Integer.compare(b.score(), a.score());
                if (cmp != 0) return cmp;
                int aRankPriority = rankSortBucket(a.fighter(), category);
                int bRankPriority = rankSortBucket(b.fighter(), category);
                if (aRankPriority != bRankPriority) return Integer.compare(aRankPriority, bRankPriority);
                boolean aPhoto = hasText(a.fighter().getPhotoUrl());
                boolean bPhoto = hasText(b.fighter().getPhotoUrl());
                if (aPhoto != bPhoto) return aPhoto ? -1 : 1;
                boolean aActive = Boolean.TRUE.equals(a.fighter().getActive());
                boolean bActive = Boolean.TRUE.equals(b.fighter().getActive());
                if (aActive != bActive) return aActive ? -1 : 1;
                String aName = a.fighter().getName() != null ? a.fighter().getName() : "";
                String bName = b.fighter().getName() != null ? b.fighter().getName() : "";
                return aName.compareToIgnoreCase(bName);
            });

            totalElements = scored.size();
            totalPages = totalElements == 0 ? 0 : (int) Math.ceil((double) totalElements / safeSize);
            int fromIdx = Math.min(safePage * safeSize, scored.size());
            int toIdx = Math.min(fromIdx + safeSize, scored.size());
            pageFighters = new ArrayList<>(toIdx - fromIdx);
            for (int i = fromIdx; i < toIdx; i++) {
                pageFighters.add(scored.get(i).fighter());
            }
            last = toIdx >= scored.size();
        }

        // Build a single normalized record index across all completed fights so accented/alternate-spelled
        // fighter names (e.g. "Jiří Procházka" vs "Jiri Prochazka", "Benoît Saint Denis" vs "Benoit Saint-Denis")
        // get accurate UFC records without N+1 queries.
        Map<String, int[]> recordsByNormName = buildQuickRecordIndex(pageFighters);

        List<FighterSummaryDto> summaries = new ArrayList<>();
        for (Fighter fighter : pageFighters) {
            int[] record = recordsByNormName.getOrDefault(
                    normalizeName(fighter.getName()), new int[]{0, 0, 0});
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
                    .isChampion(fighter.getIsChampion())
                    .isInterimChampion(fighter.getIsInterimChampion())
                    .championDivision(fighter.getChampionDivision())
                    .rankedDivision(fighter.getRankedDivision())
                    .divisionRank(fighter.getDivisionRank())
                    .divisionRankTied(fighter.getDivisionRankTied())
                    .p4pRank(fighter.getP4pRank())
                    .ufcWins(record[0])
                    .ufcLosses(record[1])
                    .ufcDraws(record[2])
                    .build());
        }

        List<String> categories = categoriesCache.get("ALL", k -> fighterRepository.findDistinctCategories());
        return FighterDirectoryPageDto.builder()
                .content(summaries)
                .page(safePage)
                .size(safeSize)
                .totalElements(totalElements)
                .totalPages(totalPages)
                .last(last)
                .categories(categories != null ? categories : List.of())
                .build();
    }

    private static int rankSortBucket(Fighter f, String selectedCategory) {
        boolean filterMatchesRankDiv = !hasText(selectedCategory)
                || (hasText(f.getRankedDivision()) && selectedCategory.trim().equalsIgnoreCase(f.getRankedDivision().trim()))
                || (!hasText(f.getRankedDivision()) && hasText(f.getCategory()) && selectedCategory.trim().equalsIgnoreCase(f.getCategory().trim()));
        if (Boolean.TRUE.equals(f.getIsChampion())) return filterMatchesRankDiv ? 0 : 40;
        if (Boolean.TRUE.equals(f.getIsInterimChampion())) return filterMatchesRankDiv ? 1 : 41;
        if (f.getDivisionRank() != null) return filterMatchesRankDiv ? (2 + f.getDivisionRank()) : (50 + f.getDivisionRank());
        return 100;
    }

    private record ScoredFighter(Fighter fighter, int score) {}

    static int scoreSearchMatch(Fighter fighter, String normQ, String compactQ, String[] queryTokens) {
        if (fighter == null || normQ == null || normQ.isBlank()) return 0;
        String normName = normalizeName(fighter.getName());
        if (normName.isBlank()) return 0;
        String compactName = normName.replace(" ", "");
        String normNickname = hasText(fighter.getNickname()) ? normalizeName(fighter.getNickname()) : "";
        String compactNickname = normNickname.replace(" ", "");
        String normTeam = hasText(fighter.getTeamName()) ? normalizeName(fighter.getTeamName()) : "";

        int bestScore = 0;
        if (normName.equals(normQ) || compactName.equals(compactQ)) {
            bestScore = 1000;
        } else if (!normNickname.isEmpty() && (normNickname.equals(normQ) || compactNickname.equals(compactQ))) {
            bestScore = 950;
        } else if (normName.startsWith(normQ) || compactName.startsWith(compactQ)) {
            bestScore = 900;
        } else if (normName.contains(normQ) || compactName.contains(compactQ)) {
            bestScore = 840;
        } else if (!normNickname.isEmpty() && (normNickname.contains(normQ) || compactNickname.contains(compactQ))) {
            bestScore = 780;
        } else if (!normTeam.isEmpty() && normTeam.contains(normQ)) {
            bestScore = 700;
        }

        if (bestScore >= 840) {
            return bestScore;
        }

        // Token-based matching (order-independent, compound-surname aware, and typo-tolerant)
        List<String> nameTokens = buildSearchTokens(normName);
        List<String> allTokens = new ArrayList<>(nameTokens);
        if (!normNickname.isEmpty()) {
            allTokens.addAll(buildSearchTokens(normNickname));
        }

        int totalTokenScore = 0;
        boolean allMatched = true;
        boolean allInName = true;
        for (String qt : queryTokens) {
            if (qt.isBlank()) continue;
            int nameTokenScore = bestTokenMatchScore(qt, nameTokens);
            int tokenScore = nameTokenScore;
            if (tokenScore == 0 && !normNickname.isEmpty()) {
                tokenScore = bestTokenMatchScore(qt, allTokens);
                if (tokenScore > 0) {
                    allInName = false;
                }
            }
            if (tokenScore == 0) {
                allMatched = false;
                break;
            }
            totalTokenScore += tokenScore;
        }

        if (allMatched && queryTokens.length > 0) {
            int combined = 500 + (totalTokenScore / queryTokens.length) + (allInName ? 20 : 0);
            bestScore = Math.max(bestScore, combined);
        }

        // Compact full-name fuzzy match (handles spacing differences + typos, e.g. "dricus duplesis")
        if (bestScore < 600 && compactQ.length() >= 5) {
            int maxEdits = maxAllowedEdits(compactQ.length());
            int dist = damerauLevenshtein(compactQ, compactName, maxEdits);
            if (dist > maxEdits && compactName.length() > compactQ.length()) {
                int prefixMax = Math.min(2, maxEdits);
                int prefixDist = damerauLevenshtein(compactQ, compactName.substring(0, compactQ.length()), prefixMax);
                if (compactName.length() > compactQ.length() + 1) {
                    int prefixDistPlus = damerauLevenshtein(compactQ, compactName.substring(0, compactQ.length() + 1), prefixMax);
                    prefixDist = Math.min(prefixDist, prefixDistPlus);
                }
                if (prefixDist <= prefixMax) {
                    dist = prefixDist;
                }
            }
            if (dist <= maxEdits) {
                bestScore = Math.max(bestScore, 580 - dist * 50);
            }
        }

        return bestScore;
    }

    private static List<String> buildSearchTokens(String normText) {
        String[] parts = normText.split(" ");
        List<String> tokens = new ArrayList<>(parts.length * 2);
        for (String p : parts) {
            if (!p.isBlank()) {
                tokens.add(p);
            }
        }
        // Include adjacent compound pairs so "duplesis" -> "duplessis", "stpierre" -> "stpierre"
        for (int i = 0; i + 1 < parts.length; i++) {
            if (!parts[i].isBlank() && !parts[i + 1].isBlank()) {
                tokens.add(parts[i] + parts[i + 1]);
            }
        }
        return tokens;
    }

    private static int bestTokenMatchScore(String queryToken, List<String> targetTokens) {
        int best = 0;
        int maxEdits = maxAllowedEdits(queryToken.length());
        for (String tt : targetTokens) {
            if (tt.equals(queryToken)) {
                return 120;
            }
            if (tt.startsWith(queryToken)) {
                best = Math.max(best, 100);
                continue;
            }
            if (queryToken.length() >= 3 && tt.contains(queryToken)) {
                best = Math.max(best, 80);
                continue;
            }
            if (maxEdits > 0) {
                int dist = damerauLevenshtein(queryToken, tt, maxEdits);
                if (dist > maxEdits && tt.length() > queryToken.length()
                        && (queryToken.length() >= 5 || (queryToken.length() == 4 && queryToken.charAt(0) == tt.charAt(0)))) {
                    int prefixMax = queryToken.length() >= 6 ? 2 : 1;
                    int prefixDist = damerauLevenshtein(queryToken, tt.substring(0, queryToken.length()), prefixMax);
                    if (tt.length() > queryToken.length() + 1) {
                        int prefixDistPlus = damerauLevenshtein(queryToken, tt.substring(0, queryToken.length() + 1), prefixMax);
                        prefixDist = Math.min(prefixDist, prefixDistPlus);
                    }
                    if (prefixDist <= prefixMax) {
                        dist = prefixDist;
                    }
                }
                if (dist <= maxEdits) {
                    int fuzzyScore = dist == 1 ? 70 : (dist == 2 ? 45 : 25);
                    best = Math.max(best, fuzzyScore);
                }
            }
        }
        return best;
    }

    private static int maxAllowedEdits(int len) {
        if (len <= 3) return 0;
        if (len <= 5) return 1;
        if (len <= 9) return 2;
        return 3;
    }

    static int damerauLevenshtein(String a, String b, int maxDist) {
        int lenA = a.length();
        int lenB = b.length();
        if (Math.abs(lenA - lenB) > maxDist) return maxDist + 1;
        if (lenA == 0) return lenB;
        if (lenB == 0) return lenA;

        int[][] dp = new int[lenA + 1][lenB + 1];
        for (int i = 0; i <= lenA; i++) dp[i][0] = i;
        for (int j = 0; j <= lenB; j++) dp[0][j] = j;

        for (int i = 1; i <= lenA; i++) {
            int rowMin = dp[i][0];
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= lenB; j++) {
                char cb = b.charAt(j - 1);
                int cost = (ca == cb) ? 0 : 1;
                int val = Math.min(
                        Math.min(dp[i - 1][j] + 1, dp[i][j - 1] + 1),
                        dp[i - 1][j - 1] + cost
                );
                if (i > 1 && j > 1 && ca == b.charAt(j - 2) && a.charAt(i - 2) == cb) {
                    val = Math.min(val, dp[i - 2][j - 2] + 1);
                }
                dp[i][j] = val;
                if (val < rowMin) rowMin = val;
            }
            if (rowMin > maxDist) return maxDist + 1;
        }
        return dp[lenA][lenB];
    }

    public long countByCategory(String category) {
        if (!hasText(category)) return 0;
        return fighterRepository.countByCategoryIgnoreCase(category.trim());
    }

    public long countWithPhotoByCategory(String category) {
        if (!hasText(category)) return 0;
        return fighterRepository.countByCategoryIgnoreCaseAndPhotoUrlIsNotNull(category.trim());
    }

    public Map<String, FighterQuickDto> getFighterPhotoMap() {
        Map<String, FighterQuickDto> cached = photoMapCache.getIfPresent("ALL");
        if (cached != null) {
            return cached;
        }
        List<Fighter> all = fighterRepository.findAll();
        Map<String, FighterQuickDto> map = new LinkedHashMap<>();
        for (Fighter f : all) {
            FighterQuickDto dto = FighterQuickDto.builder()
                    .name(f.getName())
                    .slug(f.getSlug())
                    .photoUrl(f.getPhotoUrl())
                    .nickname(f.getNickname())
                    .category(f.getCategory())
                    .isChampion(f.getIsChampion())
                    .isInterimChampion(f.getIsInterimChampion())
                    .championDivision(f.getChampionDivision())
                    .rankedDivision(f.getRankedDivision())
                    .divisionRank(f.getDivisionRank())
                    .divisionRankTied(f.getDivisionRankTied())
                    .p4pRank(f.getP4pRank())
                    .build();
            map.put(f.getName(), dto);
            map.putIfAbsent(f.getNormalizedName(), dto);
        }
        Map<String, FighterQuickDto> unmodifiable = Collections.unmodifiableMap(map);
        if (!unmodifiable.isEmpty()) {
            photoMapCache.put("ALL", unmodifiable);
        }
        return unmodifiable;
    }

    private FightIndex getOrBuildFightIndex() {
        FightIndex cached = fightIndexCache.getIfPresent("ALL");
        if (cached != null) {
            return cached;
        }
        List<Fight> allFights = fightRepository.findAll();
        if (allFights == null || allFights.isEmpty()) {
            return new FightIndex(Map.of());
        }
        Map<String, Set<Fight>> tokenBuckets = new HashMap<>();
        for (Fight f : allFights) {
            indexFightName(f.getFighter1Name(), f, tokenBuckets);
            indexFightName(f.getFighter2Name(), f, tokenBuckets);
        }
        Map<String, List<Fight>> frozen = new HashMap<>(tokenBuckets.size());
        for (Map.Entry<String, Set<Fight>> entry : tokenBuckets.entrySet()) {
            frozen.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        FightIndex index = new FightIndex(Collections.unmodifiableMap(frozen));
        fightIndexCache.put("ALL", index);
        return index;
    }

    private static void indexFightName(String rawName, Fight fight, Map<String, Set<Fight>> tokenBuckets) {
        String norm = normalizeName(rawName);
        if (norm.isBlank()) return;
        for (String token : norm.split(" ")) {
            if (!token.isBlank()) {
                tokenBuckets.computeIfAbsent(token, k -> new LinkedHashSet<>()).add(fight);
            }
        }
        String compact = norm.replace(" ", "");
        if (!compact.isBlank()) {
            tokenBuckets.computeIfAbsent(compact, k -> new LinkedHashSet<>()).add(fight);
        }
    }

    private static List<Fight> findCandidateFightsFromIndex(FightIndex index, String targetName) {
        String norm = normalizeName(targetName);
        if (norm.isBlank()) return List.of();
        Map<Long, Fight> candidates = new LinkedHashMap<>();
        String compact = norm.replace(" ", "");
        for (Fight f : index.fightsByToken().getOrDefault(compact, List.of())) {
            if (f.getId() != null) candidates.putIfAbsent(f.getId(), f);
        }
        for (String token : norm.split(" ")) {
            if (token.length() < 2) continue;
            for (Fight f : index.fightsByToken().getOrDefault(token, List.of())) {
                if (f.getId() != null) candidates.putIfAbsent(f.getId(), f);
            }
        }
        List<Fight> matched = new ArrayList<>();
        for (Fight f : candidates.values()) {
            if (isStrictNameMatch(f.getFighter1Name(), targetName) || isStrictNameMatch(f.getFighter2Name(), targetName)) {
                matched.add(f);
            }
        }
        return matched;
    }

    public Optional<FighterProfileDto> getProfile(String slugOrName) {
        if (!hasText(slugOrName)) return Optional.empty();
        String querySlug = toSlug(slugOrName);
        Optional<FighterProfileDto> cachedProfile = profileCache.getIfPresent(querySlug);
        if (cachedProfile != null) {
            return cachedProfile;
        }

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
            for (FighterQuickDto quick : getFighterPhotoMap().values()) {
                if (quick.getName() != null && normalizeName(quick.getName()).replace(" ", "").equals(compactQuery)) {
                    fighterOpt = fighterRepository.findBySlug(quick.getSlug());
                    break;
                }
            }
        }

        Fighter fighter = fighterOpt.orElse(null);
        String targetName = fighter != null ? fighter.getName() : slugOrName.replace('-', ' ').trim();

        // Find ALL fights involving this fighter across spelling/accent/order variations using the cached in-memory FightIndex
        // (avoids full-table scans on Supabase Postgres for every profile request!)
        List<Fight> matchingFights;
        FightIndex index = getOrBuildFightIndex();
        if (!index.isEmpty()) {
            matchingFights = findCandidateFightsFromIndex(index, targetName);
        } else {
            // Fallback for unit tests that stub per-fighter queries rather than findAll()
            matchingFights = new ArrayList<>(
                    fightRepository.findByFighter1NameIgnoreCaseOrFighter2NameIgnoreCase(targetName, targetName));
        }

        if (fighter == null && matchingFights.isEmpty()) {
            profileCache.put(querySlug, Optional.empty());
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
        // Deduplicate identical bouts if an unmerged duplicate event exists within ±3 days
        Set<String> seenBoutKeys = new HashSet<>();

        for (Fight f : matchingFights) {
            Event ev = eventMap.get(f.getEventId());
            boolean isF1 = isStrictNameMatch(f.getFighter1Name(), displayName)
                    || ScraperUtils.isMatch(f.getFighter1Name(), displayName);
            String oppName = isF1 ? f.getFighter2Name() : f.getFighter1Name();
            String oppImg = isF1 ? f.getFighter2ImageUrl() : f.getFighter1ImageUrl();
            if (fallbackPhoto == null) {
                fallbackPhoto = isF1 ? f.getFighter1ImageUrl() : f.getFighter2ImageUrl();
            }

            // Skip duplicate row of the exact same bout from a duplicate event on the same weekend
            if (ev != null && ev.getEventDate() != null && hasText(oppName)) {
                long weekBucket = ev.getEventDate().toEpochSecond() / (3L * 24 * 3600);
                String boutKey = normalizeName(oppName) + ":" + weekBucket;
                if (!seenBoutKeys.add(boutKey)) {
                    continue;
                }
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
                } else if (isStrictNameMatch(displayName, winner) || ScraperUtils.isMatch(displayName, winner)) {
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

        Optional<FighterProfileDto> result = Optional.of(FighterProfileDto.builder()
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
                .isChampion(fighter != null ? fighter.getIsChampion() : null)
                .isInterimChampion(fighter != null ? fighter.getIsInterimChampion() : null)
                .championDivision(fighter != null ? fighter.getChampionDivision() : null)
                .rankedDivision(fighter != null ? fighter.getRankedDivision() : null)
                .divisionRank(fighter != null ? fighter.getDivisionRank() : null)
                .divisionRankTied(fighter != null ? fighter.getDivisionRankTied() : null)
                .p4pRank(fighter != null ? fighter.getP4pRank() : null)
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
        profileCache.put(querySlug, result);
        return result;
    }

    private Map<String, int[]> buildQuickRecordIndex(List<Fighter> pageFighters) {
        Map<String, int[]> records = new HashMap<>();
        if (pageFighters == null || pageFighters.isEmpty()) return records;

        FightIndex index = getOrBuildFightIndex();
        if (index.isEmpty()) {
            // Fallback for unit tests that stub per-fighter queries rather than findAll()
            for (Fighter f : pageFighters) {
                String norm = normalizeName(f.getName());
                if (!norm.isBlank()) {
                    records.put(norm, computeQuickRecord(f.getName()));
                }
            }
            return records;
        }

        for (Fighter fighter : pageFighters) {
            String norm = normalizeName(fighter.getName());
            if (norm.isBlank()) continue;
            int wins = 0, losses = 0, draws = 0;
            for (Fight f : findCandidateFightsFromIndex(index, fighter.getName())) {
                if (!"COMPLETED".equalsIgnoreCase(f.getStatus()) || !hasText(f.getResultWinner())) continue;
                String wLower = f.getResultWinner().trim().toLowerCase(Locale.ROOT);
                if (wLower.contains("no contest") || wLower.contains("canceled")) continue;
                if (wLower.contains("draw")) {
                    draws++;
                } else if (isStrictNameMatch(fighter.getName(), f.getResultWinner())
                        || ScraperUtils.isMatch(fighter.getName(), f.getResultWinner())) {
                    wins++;
                } else {
                    losses++;
                }
            }
            records.put(norm, new int[]{wins, losses, draws});
        }
        return records;
    }

    private int[] computeQuickRecord(String fighterName) {
        List<Fight> bouts = fightRepository.findByFighter1NameIgnoreCaseOrFighter2NameIgnoreCase(fighterName, fighterName);
        int wins = 0, losses = 0, draws = 0;
        for (Fight f : bouts) {
            if (!"COMPLETED".equalsIgnoreCase(f.getStatus()) || !hasText(f.getResultWinner())) continue;
            String w = f.getResultWinner().trim().toLowerCase(Locale.ROOT);
            if (w.contains("draw")) draws++;
            else if (w.contains("no contest") || w.contains("canceled")) continue;
            else if (isStrictNameMatch(fighterName, f.getResultWinner()) || ScraperUtils.isMatch(fighterName, f.getResultWinner())) wins++;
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
