package com.valihameed.ufcfightpredictor.fighters;

import com.valihameed.ufcfightpredictor.models.Event;
import com.valihameed.ufcfightpredictor.models.Fight;
import com.valihameed.ufcfightpredictor.models.Fighter;
import com.valihameed.ufcfightpredictor.repository.EventRepository;
import com.valihameed.ufcfightpredictor.repository.FightRepository;
import com.valihameed.ufcfightpredictor.repository.FighterRepository;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

@Slf4j
@Service
public class UfcRankingsService {

    private static final String DEFAULT_RANKINGS_URL = "https://www.ufc.com/rankings";
    private static final String UFC_BASE_URL = "https://www.ufc.com";
    private static final int MIN_VALID_CHAMPIONS = 5;
    private static final int MIN_VALID_RANKED = 30;
    private static final int MAX_ATHLETE_PHOTO_FETCHES_PER_SYNC = 30;
    private static final long BACKFILL_REQUEST_DELAY_MS = 120L;

    private final FighterRepository fighterRepository;
    private final FighterService fighterService;
    private final FightRepository fightRepository;
    private final EventRepository eventRepository;
    private final boolean enabled;
    private final String rankingsUrl;

    private final AtomicBoolean photoBackfillRunning = new AtomicBoolean(false);
    private final AtomicInteger photoBackfillTotal = new AtomicInteger(0);
    private final AtomicInteger photoBackfillChecked = new AtomicInteger(0);
    private final AtomicInteger photoBackfillUpdated = new AtomicInteger(0);
    private volatile String photoBackfillLastError = null;

    @Autowired
    public UfcRankingsService(
            FighterRepository fighterRepository,
            FighterService fighterService,
            FightRepository fightRepository,
            EventRepository eventRepository,
            @Value("${ufc.rankings.enabled:true}") boolean enabled,
            @Value("${ufc.rankings.url:" + DEFAULT_RANKINGS_URL + "}") String rankingsUrl) {
        this.fighterRepository = fighterRepository;
        this.fighterService = fighterService;
        this.fightRepository = fightRepository;
        this.eventRepository = eventRepository;
        this.enabled = enabled;
        this.rankingsUrl = rankingsUrl;
    }

    public UfcRankingsService(
            FighterRepository fighterRepository,
            FighterService fighterService,
            boolean enabled,
            String rankingsUrl) {
        this(fighterRepository, fighterService, null, null, enabled, rankingsUrl);
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RankingsSyncResultDto {
        private int championsSynced;
        private int interimChampionsSynced;
        private int rankedFightersSynced;
        private int p4pSynced;
        private String lastError;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PhotoBackfillStatusDto {
        private boolean started;
        private boolean running;
        private int totalMissing;
        private int checked;
        private int updated;
        private String lastError;
    }

    public record ParsedDivisionEntry(
            String fighterName,
            String division,
            boolean champion,
            boolean interimChampion,
            Integer rank,
            boolean tied,
            String photoUrl,
            String athletePath) {}

    public record ParsedP4pEntry(String fighterName, int rank) {}

    public record ParsedRankings(
            List<ParsedDivisionEntry> divisionEntries,
            List<ParsedP4pEntry> p4pEntries) {}

    public boolean isEnabled() {
        return enabled;
    }

    /**
     * Daily automatic sync of official UFC champions and Top 15 / P4P rankings from ufc.com/rankings (0 API quota).
     */
    @Scheduled(cron = "0 0 6 * * *")
    public void scheduledSyncRankings() {
        if (!enabled) {
            return;
        }
        syncRankings();
    }

    @Transactional
    public RankingsSyncResultDto syncRankings() {
        try {
            String html = fetchRankingsHtml();
            return applyRankingsFromHtml(html);
        } catch (Exception e) {
            log.warn("Failed to sync UFC rankings from {}: {}", rankingsUrl, e.getMessage());
            return RankingsSyncResultDto.builder()
                    .lastError("Failed to fetch UFC rankings: " + e.getMessage())
                    .build();
        }
    }

    protected String fetchRankingsHtml() throws Exception {
        return Jsoup.connect(rankingsUrl)
                .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36")
                .timeout(15_000)
                .get()
                .outerHtml();
    }

    @Transactional
    public RankingsSyncResultDto applyRankingsFromHtml(String html) {
        ParsedRankings parsed = parseRankingsHtml(html);

        long champCount = parsed.divisionEntries().stream().filter(ParsedDivisionEntry::champion).count();
        long rankedCount = parsed.divisionEntries().stream().filter(e -> e.rank() != null).count();

        if (champCount < MIN_VALID_CHAMPIONS || rankedCount < MIN_VALID_RANKED) {
            String err = "Parsed UFC rankings looked incomplete (champions=" + champCount + ", ranked=" + rankedCount
                    + "); keeping existing rankings intact.";
            log.warn(err);
            return RankingsSyncResultDto.builder().lastError(err).build();
        }

        // 1. Clear stale champion/ranking flags from previously ranked fighters
        List<Fighter> previouslyRanked = fighterRepository.findAllRankedOrChampion();
        for (Fighter f : previouslyRanked) {
            f.setIsChampion(false);
            f.setIsInterimChampion(false);
            f.setChampionDivision(null);
            f.setRankedDivision(null);
            f.setDivisionRank(null);
            f.setDivisionRankTied(false);
            f.setP4pRank(null);
        }
        if (!previouslyRanked.isEmpty()) {
            fighterRepository.saveAll(previouslyRanked);
        }

        // 2. Load current fighters for matching (avoid N+1 queries)
        List<Fighter> allFighters = new ArrayList<>(fighterRepository.findAll());
        Map<String, Fighter> byNormalized = new HashMap<>();
        for (Fighter f : allFighters) {
            if (f.getNormalizedName() != null) {
                byNormalized.putIfAbsent(f.getNormalizedName(), f);
            }
        }

        Set<Fighter> modified = new LinkedHashSet<>();
        int championsSynced = 0;
        int interimSynced = 0;
        int rankedSynced = 0;
        int p4pSynced = 0;

        // Pre-compute each fighter's latest/upcoming non-catchweight UFC fight division from Postgres
        // so multi-division ranked fighters (e.g. Alex Pereira #1 LHW & #3 HW) map to their active division!
        Map<String, LatestBoutInfo> latestBoutsByNorm = buildLatestBoutDivisions();

        // Group non-champion contender entries by normalized fighter name to handle multi-division rankings cleanly
        Map<String, List<ParsedDivisionEntry>> contenderEntriesByNorm = new LinkedHashMap<>();

        // 3a. Apply division champions & interim champions first (always authoritative)
        for (ParsedDivisionEntry entry : parsed.divisionEntries()) {
            if (!entry.champion() && !entry.interimChampion()) {
                contenderEntriesByNorm
                        .computeIfAbsent(FighterService.normalizeName(entry.fighterName()), k -> new ArrayList<>())
                        .add(entry);
                continue;
            }
            Fighter fighter = findOrCreateFighter(entry.fighterName(), entry.division(), byNormalized, allFighters);
            if (fighter == null) continue;

            if (entry.champion()) {
                fighter.setIsChampion(true);
                fighter.setIsInterimChampion(false);
                fighter.setChampionDivision(entry.division());
                fighter.setRankedDivision(entry.division());
                fighter.setDivisionRank(null);
                fighter.setDivisionRankTied(false);
                fighter.setCategory(entry.division());
                if ((fighter.getPhotoUrl() == null || fighter.getPhotoUrl().isBlank()) && entry.photoUrl() != null) {
                    fighter.setPhotoUrl(entry.photoUrl());
                }
                fighter.setActive(true);
                fighter.setUpdatedAt(OffsetDateTime.now());
                modified.add(fighter);
                championsSynced++;
            } else if (entry.interimChampion()) {
                if (!Boolean.TRUE.equals(fighter.getIsChampion())) {
                    fighter.setIsInterimChampion(true);
                    fighter.setChampionDivision(entry.division());
                    fighter.setRankedDivision(entry.division());
                    fighter.setDivisionRank(entry.rank());
                    fighter.setDivisionRankTied(false);
                    fighter.setCategory(entry.division());
                    if ((fighter.getPhotoUrl() == null || fighter.getPhotoUrl().isBlank()) && entry.photoUrl() != null) {
                        fighter.setPhotoUrl(entry.photoUrl());
                    }
                    fighter.setActive(true);
                    fighter.setUpdatedAt(OffsetDateTime.now());
                    modified.add(fighter);
                    interimSynced++;
                }
            }
        }

        // 3b. Apply #1-#15 contenders, resolving multi-division ranked fighters using their latest/upcoming UFC bout
        Map<Fighter, String> missingPhotoAthletePaths = new LinkedHashMap<>();
        for (Map.Entry<String, List<ParsedDivisionEntry>> groupEntry : contenderEntriesByNorm.entrySet()) {
            List<ParsedDivisionEntry> entries = groupEntry.getValue();
            if (entries.isEmpty()) continue;

            LatestBoutInfo latestBout = latestBoutsByNorm.get(groupEntry.getKey());
            ParsedDivisionEntry chosen = pickBestDivisionEntry(entries, latestBout);
            if (chosen == null || chosen.rank() == null) continue;

            Fighter fighter = findOrCreateFighter(chosen.fighterName(), chosen.division(), byNormalized, allFighters);
            if (fighter == null) continue;

            // Don't overwrite a champion's belt if they also appear ranked in another division
            if (!Boolean.TRUE.equals(fighter.getIsChampion()) && !Boolean.TRUE.equals(fighter.getIsInterimChampion())) {
                fighter.setDivisionRank(chosen.rank());
                fighter.setDivisionRankTied(chosen.tied());
                fighter.setRankedDivision(chosen.division());
                fighter.setCategory(chosen.division());
                fighter.setActive(true);
                fighter.setUpdatedAt(OffsetDateTime.now());
                modified.add(fighter);
                rankedSynced++;
            }
            if ((fighter.getPhotoUrl() == null || fighter.getPhotoUrl().isBlank())
                    && chosen.athletePath() != null && !chosen.athletePath().isBlank()) {
                missingPhotoAthletePaths.putIfAbsent(fighter, chosen.athletePath());
            }
        }

        // 3c. Fetch official ufc.com headshots (0 API-Sports quota) for any ranked contenders still missing a photo
        int photosFetchedFromUfc = 0;
        for (Map.Entry<Fighter, String> entry : missingPhotoAthletePaths.entrySet()) {
            if (photosFetchedFromUfc >= MAX_ATHLETE_PHOTO_FETCHES_PER_SYNC) break;
            Fighter fighter = entry.getKey();
            String fetchedUrl = fetchAthleteHeadshotSafely(fighter.getName(), entry.getValue());
            if (fetchedUrl != null) {
                fighter.setPhotoUrl(fetchedUrl);
                fighter.setUpdatedAt(OffsetDateTime.now());
                modified.add(fighter);
                photosFetchedFromUfc++;
            }
        }

        // 4. Apply Men's & Women's Pound-for-Pound rankings
        for (ParsedP4pEntry entry : parsed.p4pEntries()) {
            Fighter fighter = findExistingFighter(entry.fighterName(), byNormalized, allFighters);
            if (fighter == null) continue;
            if (fighter.getP4pRank() == null || entry.rank() < fighter.getP4pRank()) {
                fighter.setP4pRank(entry.rank());
                fighter.setUpdatedAt(OffsetDateTime.now());
                modified.add(fighter);
                p4pSynced++;
            }
        }

        // 5. Reconcile current divisions from upcoming & recent UFC fights in Postgres
        // Fixes unranked fighters with stale API-Sports categories AND detects ranked fighters who moved divisions
        reconcileDivisionsFromFights(allFighters, latestBoutsByNorm, modified);

        if (!modified.isEmpty()) {
            fighterRepository.saveAll(modified);
            if (fighterService != null) {
                fighterService.backfillAllFightPhotos();
            }
        }

        log.info("UFC rankings sync complete: champions={}, interim={}, ranked={}, p4p={}, ufcPhotosFetched={}",
                championsSynced, interimSynced, rankedSynced, p4pSynced, photosFetchedFromUfc);

        return RankingsSyncResultDto.builder()
                .championsSynced(championsSynced)
                .interimChampionsSynced(interimSynced)
                .rankedFightersSynced(rankedSynced)
                .p4pSynced(p4pSynced)
                .build();
    }

    private record LatestBoutInfo(String division, boolean upcomingOrLive, OffsetDateTime eventDate) {}

    private static ParsedDivisionEntry pickBestDivisionEntry(
            List<ParsedDivisionEntry> entries,
            LatestBoutInfo latestBout) {
        if (entries.size() == 1) {
            return entries.get(0);
        }
        // If ranked in multiple divisions (e.g. Alex Pereira #1 LHW & #3 HW), prefer their latest/upcoming UFC fight division
        if (latestBout != null && latestBout.division() != null) {
            for (ParsedDivisionEntry e : entries) {
                if (latestBout.division().equalsIgnoreCase(e.division())) {
                    return e;
                }
            }
        }
        return entries.stream()
                .min(Comparator.comparingInt(e -> e.rank() != null ? e.rank() : 999))
                .orElse(entries.get(0));
    }

    private Map<String, LatestBoutInfo> buildLatestBoutDivisions() {
        Map<String, LatestBoutInfo> latestByNormName = new HashMap<>();
        if (fightRepository == null || eventRepository == null) {
            return latestByNormName;
        }
        List<Fight> allFights = fightRepository.findAll();
        if (allFights.isEmpty()) {
            return latestByNormName;
        }
        Map<Long, Event> eventMap = new HashMap<>();
        for (Event e : eventRepository.findAll()) {
            eventMap.put(e.getId(), e);
        }

        for (Fight f : allFights) {
            if ("CANCELED".equalsIgnoreCase(f.getStatus())) continue;
            String canonicalDiv = extractCanonicalDivision(f.getWeightClass());
            if (canonicalDiv == null) continue; // Ignore Catch Weight / Open Weight / unknown

            Event ev = f.getEventId() != null ? eventMap.get(f.getEventId()) : null;
            OffsetDateTime evDate = ev != null && ev.getEventDate() != null ? ev.getEventDate() : OffsetDateTime.MIN;
            boolean isUpcomingOrLive = "UPCOMING".equalsIgnoreCase(f.getStatus()) || "LIVE".equalsIgnoreCase(f.getStatus());

            for (String fname : List.of(
                    f.getFighter1Name() != null ? f.getFighter1Name() : "",
                    f.getFighter2Name() != null ? f.getFighter2Name() : "")) {
                String norm = FighterService.normalizeName(fname);
                if (norm.isBlank()) continue;
                LatestBoutInfo candidate = new LatestBoutInfo(canonicalDiv, isUpcomingOrLive, evDate);
                LatestBoutInfo current = latestByNormName.get(norm);
                if (current == null || isMoreCurrentBout(
                        candidate.upcomingOrLive(), candidate.eventDate(),
                        current.upcomingOrLive(), current.eventDate())) {
                    latestByNormName.put(norm, candidate);
                }
            }
        }
        return latestByNormName;
    }

    /**
     * Updates fighter.category from their latest/upcoming non-catchweight UFC bout in PostgreSQL.
     * For ranked fighters who moved up/down (e.g. booked or recently fought in Heavyweight while still
     * officially ranked #4 at Light Heavyweight), updates category to the new division while keeping
     * rankedDivision & divisionRank intact so the UI displays e.g. "#4 LHW".
     */
    private void reconcileDivisionsFromFights(
            List<Fighter> allFighters,
            Map<String, LatestBoutInfo> latestByNormName,
            Set<Fighter> modified) {
        if (latestByNormName.isEmpty()) {
            return;
        }
        OffsetDateTime recentCutoff = OffsetDateTime.now().minusMonths(6);

        for (Fighter fighter : allFighters) {
            String norm = fighter.getNormalizedName();
            if (norm == null || norm.isBlank()) continue;
            LatestBoutInfo latest = latestByNormName.get(norm);
            if (latest == null) continue;

            boolean isRankedOrChamp = Boolean.TRUE.equals(fighter.getIsChampion())
                    || Boolean.TRUE.equals(fighter.getIsInterimChampion())
                    || fighter.getDivisionRank() != null;

            if (!isRankedOrChamp) {
                // Unranked fighter: always use latest/upcoming UFC fight division over stale API-Sports category
                if (!latest.division().equalsIgnoreCase(fighter.getCategory())) {
                    fighter.setCategory(latest.division());
                    fighter.setUpdatedAt(OffsetDateTime.now());
                    modified.add(fighter);
                }
            } else {
                // Ranked/champion fighter: update current division if booked/fighting or recently fought in a new division
                boolean movedRecently = latest.upcomingOrLive() || latest.eventDate().isAfter(recentCutoff);
                if (movedRecently && !latest.division().equalsIgnoreCase(fighter.getCategory())) {
                    fighter.setCategory(latest.division());
                    fighter.setUpdatedAt(OffsetDateTime.now());
                    modified.add(fighter);
                }
            }
        }
    }

    private static boolean isMoreCurrentBout(
            boolean candUpcoming, OffsetDateTime candDate,
            boolean currUpcoming, OffsetDateTime currDate) {
        if (candUpcoming != currUpcoming) {
            return candUpcoming;
        }
        return candDate.isAfter(currDate);
    }

    public static ParsedRankings parseRankingsHtml(String html) {
        if (html == null || html.isBlank()) {
            return new ParsedRankings(List.of(), List.of());
        }
        Document doc = Jsoup.parse(html);

        // 1. Prefer official Meta UFC Rankings (.view-display-id-meta_rankings) for division rankings
        //    when present; fall back to all .view-grouping blocks otherwise.
        Element metaContainer = doc.selectFirst(".view-display-id-meta_rankings");
        Elements divisionGroupings = metaContainer != null
                ? metaContainer.select(".view-grouping")
                : doc.select(".view-grouping");

        Set<String> seenDivisions = new HashSet<>();
        List<ParsedDivisionEntry> divisionEntries = new ArrayList<>();

        for (Element group : divisionGroupings) {
            Element headerEl = group.selectFirst(".view-grouping-header");
            if (headerEl == null) continue;
            String header = cleanWhitespace(headerEl.text());
            if (header.isBlank()) continue;

            String sectionKey = header.toLowerCase(Locale.ROOT);
            if (sectionKey.contains("pound-for-pound") || sectionKey.contains("pound for pound")) {
                continue;
            }
            if (!seenDivisions.add(sectionKey)) {
                continue;
            }

            String canonicalDivision = extractCanonicalDivision(header);
            String divisionName = canonicalDivision != null ? canonicalDivision : header;

            // Division section: Champion block (includes official UFC champion headshot right on the page)
            Element champBlock = group.selectFirst(".rankings--athlete--champion");
            if (champBlock != null) {
                String champName = cleanFighterName(textOfFirst(champBlock, "h5 a", "h5"));
                String blockTextLower = champBlock.text().toLowerCase(Locale.ROOT);
                boolean isInterim = blockTextLower.contains("interim");
                String champImgUrl = extractImageUrl(champBlock.selectFirst("img"));
                Element champLink = champBlock.selectFirst("h5 a");
                String champHref = champLink != null ? cleanAthletePath(champLink.attr("href")) : null;
                if (!champName.isBlank()) {
                    divisionEntries.add(new ParsedDivisionEntry(
                            champName, divisionName, !isInterim, isInterim, isInterim ? 1 : null, false, champImgUrl, champHref));
                }
            }

            // Division section: #1 - #15 contender rows (supports both Meta and Media rank cell classes)
            int seqRank = 0;
            for (Element row : group.select("tbody tr")) {
                Integer parsedRank = parseRankInt(textOfFirst(
                        row, "td.views-field-meta-weight-class-rank", "td.views-field-weight-class-rank"));
                String rawName = textOfFirst(row, "td.views-field-title a", "td.views-field-title");
                Element titleLink = row.selectFirst("td.views-field-title a");
                String athletePath = titleLink != null ? cleanAthletePath(titleLink.attr("href")) : null;
                String rowLower = row.text().toLowerCase(Locale.ROOT);
                boolean isInterim = rowLower.contains("interim") || rowLower.matches(".*\\(ic\\).*");
                String name = cleanFighterName(rawName);
                if (name.isBlank()) continue;

                if (isInterim) {
                    divisionEntries.add(new ParsedDivisionEntry(
                            name, divisionName, false, true, parsedRank != null ? parsedRank : 1, false, null, athletePath));
                } else if (parsedRank != null && parsedRank >= 1 && parsedRank <= 15) {
                    seqRank = Math.max(seqRank + 1, parsedRank);
                    if (seqRank <= 15) {
                        divisionEntries.add(new ParsedDivisionEntry(
                                name, divisionName, false, false, seqRank, false, null, athletePath));
                    }
                }
            }
        }

        // 2. Always parse Men's & Women's Pound-for-Pound rankings from the full document
        Set<String> seenP4p = new HashSet<>();
        List<ParsedP4pEntry> p4pEntries = new ArrayList<>();
        for (Element group : doc.select(".view-grouping")) {
            Element headerEl = group.selectFirst(".view-grouping-header");
            if (headerEl == null) continue;
            String header = cleanWhitespace(headerEl.text());
            String sectionKey = header.toLowerCase(Locale.ROOT);
            if (!sectionKey.contains("pound-for-pound") && !sectionKey.contains("pound for pound")) {
                continue;
            }
            if (!seenP4p.add(sectionKey)) {
                continue;
            }
            int p4pSeq = 0;
            for (Element row : group.select("tbody tr")) {
                Integer parsedRank = parseRankInt(textOfFirst(
                        row, "td.views-field-meta-weight-class-rank", "td.views-field-weight-class-rank"));
                String name = cleanFighterName(textOfFirst(row, "td.views-field-title a", "td.views-field-title"));
                if (parsedRank != null && parsedRank >= 1 && parsedRank <= 15 && !name.isBlank()) {
                    p4pSeq = Math.max(p4pSeq + 1, parsedRank);
                    if (p4pSeq <= 15) {
                        p4pEntries.add(new ParsedP4pEntry(name, p4pSeq));
                    }
                }
            }
        }

        return new ParsedRankings(divisionEntries, p4pEntries);
    }

    /**
     * Maps raw UFC weight-class labels (e.g. "UFC Light Heavyweight Title Bout", "Women's Strawweight Bout")
     * to one of the 12 canonical UFC division names, or null for Catch Weight / Open Weight / unrecognized labels.
     */
    public static String extractCanonicalDivision(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String lower = raw.trim()
                .replace("'", "")
                .replace("\u2019", "")
                .replace("`", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ");
        if (lower.contains("catch weight") || lower.contains("catchweight") || lower.contains("open weight") || lower.contains("superfight")) {
            return null;
        }
        // Check Women's divisions first so they don't match men's divisions
        if (lower.contains("women") || lower.contains("strawweight")) {
            if (lower.contains("strawweight")) return "Women's Strawweight";
            if (lower.contains("flyweight")) return "Women's Flyweight";
            if (lower.contains("bantamweight")) return "Women's Bantamweight";
            if (lower.contains("featherweight")) return "Women's Featherweight";
        }
        // Check Light Heavyweight before Heavyweight and Lightweight
        if (lower.contains("light heavyweight")) return "Light Heavyweight";
        if (lower.contains("heavyweight")) return "Heavyweight";
        if (lower.contains("middleweight")) return "Middleweight";
        if (lower.contains("welterweight")) return "Welterweight";
        if (lower.contains("lightweight")) return "Lightweight";
        if (lower.contains("featherweight")) return "Featherweight";
        if (lower.contains("bantamweight")) return "Bantamweight";
        if (lower.contains("flyweight")) return "Flyweight";
        return null;
    }

    private Fighter findOrCreateFighter(
            String name,
            String division,
            Map<String, Fighter> byNormalized,
            List<Fighter> allFighters) {
        Fighter existing = findExistingFighter(name, byNormalized, allFighters);
        if (existing != null) {
            return existing;
        }
        Fighter created = fighterService.upsertFighter(
                null, name, null, null, null, null, null, null, division, null, null, true);
        if (created != null) {
            byNormalized.put(created.getNormalizedName(), created);
            allFighters.add(created);
        }
        return created;
    }

    private Fighter findExistingFighter(
            String name,
            Map<String, Fighter> byNormalized,
            List<Fighter> allFighters) {
        if (name == null || name.isBlank()) return null;
        String norm = FighterService.normalizeName(name);
        Fighter exact = byNormalized.get(norm);
        if (exact != null) return exact;
        for (Fighter f : allFighters) {
            if (FighterService.isStrictNameMatch(f.getName(), name)) {
                return f;
            }
        }
        return null;
    }

    protected String fetchAthleteHeadshotSafely(String fighterName, String athletePath) {
        if (!enabled || athletePath == null || athletePath.isBlank()) {
            return null;
        }
        try {
            String url = athletePath.startsWith("http") ? athletePath : (UFC_BASE_URL + athletePath);
            Document doc = Jsoup.connect(url)
                    .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36")
                    .timeout(8_000)
                    .get();
            return extractAthleteHeadshotFromDoc(doc, fighterName);
        } catch (Exception e) {
            log.debug("Could not fetch ufc.com headshot for {} ({}): {}", fighterName, athletePath, e.getMessage());
            return null;
        }
    }

    static String extractAthleteHeadshotFromDoc(Document doc, String fighterName) {
        if (doc == null) return null;
        String norm = FighterService.normalizeName(fighterName);
        String[] parts = norm.split(" ");
        String lastNameUpper = parts.length > 0 ? parts[parts.length - 1].toUpperCase(Locale.ROOT) : "";

        // 1. Prefer cropped event headshot matching the fighter's surname (sharpest avatar framing)
        if (lastNameUpper.length() >= 3) {
            for (Element img : doc.select("img[src*=event_results_athlete_headshot]")) {
                String src = extractImageUrl(img);
                if (src != null && src.toUpperCase(Locale.ROOT).contains(lastNameUpper)) {
                    return src;
                }
            }
        }
        // 2. Fallback to the athlete's own hero profile portrait
        String hero = extractImageUrl(doc.selectFirst("img.hero-profile__image, .hero-profile__image-wrap img"));
        if (hero != null) return hero;
        for (Element img : doc.select("img[src*=athlete_bio_full_body]")) {
            String src = extractImageUrl(img);
            if (src != null) return src;
        }
        return null;
    }

    /**
     * Launches a non-blocking background backfill fetching official ufc.com/athlete/{slug} headshots
     * (0 API-Sports quota) for EVERY fighter in Postgres missing a photoUrl (Champions/Ranked -> Active -> Inactive).
     */
    public PhotoBackfillStatusDto startBackfillAllMissingPhotosFromUfcCom() {
        if (!photoBackfillRunning.compareAndSet(false, true)) {
            return PhotoBackfillStatusDto.builder()
                    .started(false)
                    .running(true)
                    .totalMissing(photoBackfillTotal.get())
                    .checked(photoBackfillChecked.get())
                    .updated(photoBackfillUpdated.get())
                    .lastError(photoBackfillLastError)
                    .build();
        }

        List<Fighter> missing = findFightersMissingPhotoPrioritized();
        photoBackfillTotal.set(missing.size());
        photoBackfillChecked.set(0);
        photoBackfillUpdated.set(0);
        photoBackfillLastError = null;

        if (missing.isEmpty()) {
            photoBackfillRunning.set(false);
            return PhotoBackfillStatusDto.builder()
                    .started(false)
                    .running(false)
                    .totalMissing(0)
                    .checked(0)
                    .updated(0)
                    .build();
        }

        Thread worker = new Thread(() -> {
            try {
                runMissingPhotoBackfill(missing, BACKFILL_REQUEST_DELAY_MS);
            } catch (Exception e) {
                photoBackfillLastError = e.getMessage();
                log.warn("Background ufc.com photo backfill failed: {}", e.getMessage());
            } finally {
                photoBackfillRunning.set(false);
            }
        }, "ufc-photo-backfill");
        worker.setDaemon(true);
        worker.start();

        return PhotoBackfillStatusDto.builder()
                .started(true)
                .running(true)
                .totalMissing(missing.size())
                .checked(0)
                .updated(0)
                .build();
    }

    List<Fighter> findFightersMissingPhotoPrioritized() {
        List<Fighter> missing = new ArrayList<>();
        for (Fighter f : fighterRepository.findAll()) {
            if (f.getPhotoUrl() == null || f.getPhotoUrl().isBlank()) {
                missing.add(f);
            }
        }
        missing.sort((a, b) -> {
            int pa = photoPriority(a);
            int pb = photoPriority(b);
            if (pa != pb) return Integer.compare(pa, pb);
            String na = a.getName() != null ? a.getName() : "";
            String nb = b.getName() != null ? b.getName() : "";
            return na.compareToIgnoreCase(nb);
        });
        return missing;
    }

    private static int photoPriority(Fighter f) {
        if (Boolean.TRUE.equals(f.getIsChampion()) || Boolean.TRUE.equals(f.getIsInterimChampion())) return 0;
        if (f.getDivisionRank() != null) return 1;
        if (Boolean.TRUE.equals(f.getActive())) return 2;
        return 3;
    }

    int runMissingPhotoBackfill(List<Fighter> missingFighters, long delayMs) {
        List<Fighter> batch = new ArrayList<>();
        int totalUpdated = 0;

        for (Fighter fighter : missingFighters) {
            String slug = fighter.getSlug() != null && !fighter.getSlug().isBlank()
                    ? fighter.getSlug()
                    : FighterService.toSlug(fighter.getName());
            String photoUrl = fetchAthleteHeadshotSafely(fighter.getName(), "/athlete/" + slug);
            photoBackfillChecked.incrementAndGet();

            if (photoUrl != null) {
                fighter.setPhotoUrl(photoUrl);
                fighter.setUpdatedAt(OffsetDateTime.now());
                batch.add(fighter);
                totalUpdated++;
                photoBackfillUpdated.incrementAndGet();
            }

            if (batch.size() >= 20) {
                fighterRepository.saveAll(batch);
                batch.clear();
            }

            if (delayMs > 0) {
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }

        if (!batch.isEmpty()) {
            fighterRepository.saveAll(batch);
        }
        if (totalUpdated > 0 && fighterService != null) {
            int fightsBackfilled = fighterService.backfillAllFightPhotos();
            log.info("ufc.com photo backfill complete: checked={}, photosFound={}, fightsBackfilled={}",
                    photoBackfillChecked.get(), totalUpdated, fightsBackfilled);
        } else {
            log.info("ufc.com photo backfill complete: checked={}, photosFound={}",
                    photoBackfillChecked.get(), totalUpdated);
        }
        return totalUpdated;
    }

    private static String extractImageUrl(Element img) {
        if (img == null) return null;
        String src = img.attr("src").trim();
        if (src.isBlank() || src.toLowerCase(Locale.ROOT).contains("no-profile-image")) return null;
        if (src.startsWith("//")) return "https:" + src;
        if (src.startsWith("/")) return UFC_BASE_URL + src;
        return (src.startsWith("http://") || src.startsWith("https://")) ? src : null;
    }

    private static String cleanAthletePath(String href) {
        if (href == null) return null;
        String t = href.trim();
        if (t.isBlank() || t.equals("#")) return null;
        if (t.startsWith("/athlete/") || t.startsWith("https://www.ufc.com/athlete/") || t.startsWith("https://ufc.com/athlete/")) {
            return t;
        }
        return null;
    }

    private static String textOf(Element el) {
        return el != null ? cleanWhitespace(el.text()) : "";
    }

    private static String textOfFirst(Element parent, String primaryCss, String fallbackCss) {
        Element el = parent.selectFirst(primaryCss);
        if (el == null) {
            el = parent.selectFirst(fallbackCss);
        }
        return textOf(el);
    }

    private static String cleanWhitespace(String s) {
        return s == null ? "" : s.replace('\u00A0', ' ').trim().replaceAll("\\s+", " ");
    }

    private static String cleanFighterName(String raw) {
        if (raw == null) return "";
        return cleanWhitespace(raw
                .replaceAll("(?i)\\binterim\\s*champion\\b", "")
                .replaceAll("(?i)\\(ic\\)", "")
                .replaceAll("(?i)\\binterim\\b", ""));
    }

    private static Integer parseRankInt(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String digits = raw.replaceAll("[^0-9]", "");
        if (digits.isBlank()) return null;
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
