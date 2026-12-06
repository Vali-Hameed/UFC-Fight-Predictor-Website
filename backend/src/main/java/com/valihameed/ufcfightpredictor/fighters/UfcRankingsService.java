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

@Slf4j
@Service
public class UfcRankingsService {

    private static final String DEFAULT_RANKINGS_URL = "https://www.ufc.com/rankings";
    private static final int MIN_VALID_CHAMPIONS = 5;
    private static final int MIN_VALID_RANKED = 30;

    private final FighterRepository fighterRepository;
    private final FighterService fighterService;
    private final FightRepository fightRepository;
    private final EventRepository eventRepository;
    private final boolean enabled;
    private final String rankingsUrl;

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

    public record ParsedDivisionEntry(
            String fighterName,
            String division,
            boolean champion,
            boolean interimChampion,
            Integer rank,
            boolean tied) {}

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

        // 3. Apply division champions, interim champions, and #1-#15 contenders
        // Always overwrite stale API-Sports category with the authoritative ufc.com/rankings division
        for (ParsedDivisionEntry entry : parsed.divisionEntries()) {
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
                    fighter.setActive(true);
                    fighter.setUpdatedAt(OffsetDateTime.now());
                    modified.add(fighter);
                    interimSynced++;
                }
            } else if (entry.rank() != null) {
                // Don't overwrite a champion's belt if they also appear ranked in another division
                if (!Boolean.TRUE.equals(fighter.getIsChampion()) && !Boolean.TRUE.equals(fighter.getIsInterimChampion())) {
                    if (fighter.getDivisionRank() == null || entry.rank() < fighter.getDivisionRank()) {
                        fighter.setDivisionRank(entry.rank());
                        fighter.setDivisionRankTied(entry.tied());
                        fighter.setRankedDivision(entry.division());
                        fighter.setCategory(entry.division());
                    }
                    fighter.setActive(true);
                    fighter.setUpdatedAt(OffsetDateTime.now());
                    modified.add(fighter);
                    rankedSynced++;
                }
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
        reconcileDivisionsFromFights(allFighters, byNormalized, modified);

        if (!modified.isEmpty()) {
            fighterRepository.saveAll(modified);
        }

        log.info("UFC rankings sync complete: champions={}, interim={}, ranked={}, p4p={}",
                championsSynced, interimSynced, rankedSynced, p4pSynced);

        return RankingsSyncResultDto.builder()
                .championsSynced(championsSynced)
                .interimChampionsSynced(interimSynced)
                .rankedFightersSynced(rankedSynced)
                .p4pSynced(p4pSynced)
                .build();
    }

    /**
     * Updates fighter.category from their latest/upcoming non-catchweight UFC bout in PostgreSQL.
     * For ranked fighters who moved up/down (e.g. booked or recently fought in Heavyweight while still
     * officially ranked #4 at Light Heavyweight), updates category to the new division while keeping
     * rankedDivision & divisionRank intact so the UI displays e.g. "#4 LHW".
     */
    private void reconcileDivisionsFromFights(
            List<Fighter> allFighters,
            Map<String, Fighter> byNormalized,
            Set<Fighter> modified) {
        if (fightRepository == null || eventRepository == null) {
            return;
        }
        List<Fight> allFights = fightRepository.findAll();
        if (allFights.isEmpty()) {
            return;
        }
        Map<Long, Event> eventMap = new HashMap<>();
        for (Event e : eventRepository.findAll()) {
            eventMap.put(e.getId(), e);
        }

        record LatestBoutInfo(String division, boolean upcomingOrLive, OffsetDateTime eventDate) {}

        Map<String, LatestBoutInfo> latestByNormName = new HashMap<>();
        OffsetDateTime recentCutoff = OffsetDateTime.now().minusMonths(6);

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
        Elements groupings = doc.select(".view-grouping");

        Set<String> seenSections = new HashSet<>();
        List<ParsedDivisionEntry> divisionEntries = new ArrayList<>();
        List<ParsedP4pEntry> p4pEntries = new ArrayList<>();

        for (Element group : groupings) {
            Element headerEl = group.selectFirst(".view-grouping-header");
            if (headerEl == null) continue;
            String header = cleanWhitespace(headerEl.text());
            if (header.isBlank()) continue;

            // ufc.com/rankings renders duplicate desktop/mobile blocks; process each section once
            String sectionKey = header.toLowerCase(Locale.ROOT);
            if (!seenSections.add(sectionKey)) {
                continue;
            }

            boolean isP4p = sectionKey.contains("pound-for-pound") || sectionKey.contains("pound for pound");
            if (isP4p) {
                for (Element row : group.select("tbody tr")) {
                    Integer rank = parseRankInt(textOf(row.selectFirst("td.views-field-weight-class-rank")));
                    String name = cleanFighterName(textOfFirst(row, "td.views-field-title a", "td.views-field-title"));
                    if (rank != null && rank >= 1 && rank <= 15 && !name.isBlank()) {
                        p4pEntries.add(new ParsedP4pEntry(name, rank));
                    }
                }
                continue;
            }

            String canonicalDivision = extractCanonicalDivision(header);
            String divisionName = canonicalDivision != null ? canonicalDivision : header;

            // Division section: Champion block
            Element champBlock = group.selectFirst(".rankings--athlete--champion");
            if (champBlock != null) {
                String champName = cleanFighterName(textOfFirst(champBlock, "h5 a", "h5"));
                String blockTextLower = champBlock.text().toLowerCase(Locale.ROOT);
                boolean isInterim = blockTextLower.contains("interim");
                if (!champName.isBlank()) {
                    divisionEntries.add(new ParsedDivisionEntry(
                            champName, divisionName, !isInterim, isInterim, isInterim ? 1 : null, false));
                }
            }

            // Division section: #1 - #15 contender rows (two-pass to detect official ties accurately)
            record RawContender(String name, boolean interim, Integer rank) {}
            List<RawContender> rawContenders = new ArrayList<>();
            Map<Integer, Integer> rankCounts = new HashMap<>();

            for (Element row : group.select("tbody tr")) {
                Integer rank = parseRankInt(textOf(row.selectFirst("td.views-field-weight-class-rank")));
                String rawName = textOfFirst(row, "td.views-field-title a", "td.views-field-title");
                String rowLower = row.text().toLowerCase(Locale.ROOT);
                boolean isInterim = rowLower.contains("interim") || rowLower.matches(".*\\(ic\\).*");
                String name = cleanFighterName(rawName);
                if (!name.isBlank() && (isInterim || (rank != null && rank >= 1 && rank <= 15))) {
                    rawContenders.add(new RawContender(name, isInterim, rank));
                    if (!isInterim && rank != null) {
                        rankCounts.merge(rank, 1, Integer::sum);
                    }
                }
            }

            for (RawContender rc : rawContenders) {
                boolean isTied = !rc.interim() && rc.rank() != null && rankCounts.getOrDefault(rc.rank(), 0) > 1;
                divisionEntries.add(new ParsedDivisionEntry(
                        rc.name(), divisionName, false, rc.interim(), rc.rank(), isTied));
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
