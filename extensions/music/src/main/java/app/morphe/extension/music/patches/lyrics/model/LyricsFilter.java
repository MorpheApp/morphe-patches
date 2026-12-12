/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.model;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.assistant.LyricsEmbeddingBridge;
import app.morphe.extension.assistant.LyricsEmbeddingBridge.Category;
import app.morphe.extension.assistant.LyricsEmbeddingBridge.Scores;
import app.morphe.extension.music.patches.lyrics.derive.WordCloudStopwords;
import app.morphe.extension.music.patches.lyrics.requests.LyricsRequests;
import app.morphe.extension.music.patches.lyrics.romanizers.ProperNounStore;
import app.morphe.extension.music.patches.lyrics.utils.CharactersConverter;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Drops provider credit blocks and lines matching {@link LyricsFilterDefaults#LYRICS_TEXT_FILTER}.
 * All methods are static and stateless beyond a variant cache; {@link MetadataCleaner} handles metadata.
 */
public final class LyricsFilter {

    private static final int MAX_ARTIST_SONG_LINE_LENGTH = 80;
    private static final Pattern ARTIST_SONG_PATTERN =
            Pattern.compile("^[^\\-]+\\s*-\\s*[^\\-]+$");
    private static final int CREDIT_LINE_GAP_TOLERANCE = 3;
    /** Bound the semantic body scan so a long lyric never spends minutes on the model. */
    private static final int MAX_SCORED_LINES = 240;
    /** Credit blocks live at the top and bottom; only scan this many lines at each end. */
    private static final int CREDIT_SCAN_LINES = 15;
    private static final Pattern TOKEN_PATTERN = Pattern.compile("[\\p{L}\\p{N}']+");

    record OverlapMatch(float overlap, String seed, int matchStart, int matchEnd,
                        boolean matchAtStart) {
    }

    @Nullable
    private static volatile String cachedCreditMarkers;
    @Nullable
    private static volatile List<String> cachedCreditVariants;

    private LyricsFilter() {
    }

    public static Lyrics filterCreditLines(Lyrics lyrics, TrackInfo track) {
        return filterCreditLines(lyrics, track, false);
    }

    /**
     * @param allowEmbedding when true and the caller is off the main thread, lines near the top
     *                       or bottom that are semantically close to a user credit label are
     *                       also treated as credits. The deterministic labels always run.
     */
    public static Lyrics filterCreditLines(Lyrics lyrics, TrackInfo track, boolean allowEmbedding) {
        if (lyrics == null || lyrics == Lyrics.NOT_FOUND || lyrics.isEmpty()) {
            return lyrics;
        }

        List<LyricsLine> original = lyrics.lines();
        int size = original.size();

        boolean[] isCredit = new boolean[size];
        for (int i = 0; i < size; i++) {
            String text = original.get(i).text().trim();
            isCredit[i] = isCreditLine(text, track);
        }
        if (allowEmbedding) {
            markEmbeddingCredits(original, isCredit);
        }

        int startBlockEnd = -1;
        int consecutiveNonCredit = 0;
        for (int i = 0; i < size; i++) {
            if (isCredit[i]) {
                startBlockEnd = i;
                consecutiveNonCredit = 0;
            } else {
                if (++consecutiveNonCredit > CREDIT_LINE_GAP_TOLERANCE) {
                    break;
                }
            }
        }

        int endBlockStart = size;
        consecutiveNonCredit = 0;
        for (int i = size - 1; i >= 0; i--) {
            if (isCredit[i]) {
                endBlockStart = i;
                consecutiveNonCredit = 0;
            } else {
                if (++consecutiveNonCredit > CREDIT_LINE_GAP_TOLERANCE) {
                    break;
                }
            }
        }

        boolean filterFirstLine = false;
        if (startBlockEnd >= 1 && !isCredit[0]) {
            filterFirstLine = true;
            for (int i = 1; i <= startBlockEnd; i++) {
                if (!isCredit[i]) {
                    filterFirstLine = false;
                    break;
                }
            }
        }

        boolean[] kept = new boolean[size];
        List<String> creditLines = new ArrayList<>();
        List<LyricsLine> filteredLines = new ArrayList<>(size);

        for (int i = 0; i < size; i++) {
            LyricsLine line = original.get(i);
            String text = line.text().trim();
            final boolean inStartBlock = i <= startBlockEnd;
            final boolean inEndBlock = i >= endBlockStart;
            final boolean shouldFilter = (inStartBlock || inEndBlock) && isCredit[i]
                    || (inStartBlock && i == 0 && filterFirstLine);

            if (shouldFilter) {
                if (!text.isEmpty()) {
                    creditLines.add(text);
                }
            } else {
                kept[i] = true;
                filteredLines.add(line);
            }
        }

        if (filteredLines.size() == size) {
            return lyrics;
        }

        List<LyricsLine> romanization = filterAlignedList(lyrics.romanization(), kept);
        Map<String, List<LyricsLine>> translations = filterAlignedMap(lyrics.translations(), kept);
        Map<String, List<LyricsLine>> romanizations = filterAlignedMap(lyrics.romanizations(), kept);

        List<String> credits = new ArrayList<>();
        for (String cl : creditLines) {
            if (!credits.contains(cl)) {
                credits.add(cl);
            }
        }
        List<String> existingCredits = lyrics.credits();
        if (existingCredits != null) {
            for (String c : existingCredits) {
                if (!credits.contains(c)) {
                    credits.add(c);
                }
            }
        }

        return new Lyrics(filteredLines, lyrics.providerName(), lyrics.synced(),
                romanization, translations, romanizations,
                lyrics.songwriters(), credits.isEmpty() ? null : credits,
                lyrics.rawFormat(), lyrics.formatType(), lyrics.sourceUrl(),
                lyrics.about(), lyrics.agentNames());
    }

    /**
     * Optional on-device similarity filter. Removes whole lines much closer to a user junk seed
     * than to any protection seed, without rewriting text, timings or aligned translations.
     *
     * <p>Exact protection (custom and downloaded proper nouns, stopword-only lines) runs first.
     * A removal cap and an optional dry-run keep a bad threshold from wiping a song.
     */
    public static Lyrics filterLyricsEmbedding(Lyrics lyrics) {
        if (lyrics == null || lyrics == Lyrics.NOT_FOUND || lyrics.isEmpty()
                || !LyricsFilterDefaults.LYRICS_EMBEDDING_FILTER.get()) {
            return lyrics;
        }
        if (Utils.isCurrentlyOnMainThread()) {
            // Scoring blocks on the model thread. The caller schedules it off the main thread.
            return lyrics;
        }
        if (!LyricsEmbeddingBridge.hasCategory(Category.LYRIC_JUNK)) {
            LyricsEmbeddingIndex.ensure(Utils.getContext(),
                    Category.LYRIC_JUNK, Category.PROPER_NOUN, Category.STOPWORD);
            return lyrics;
        }
        if (!LyricsEmbeddingBridge.hasCategory(Category.STOPWORD)) {
            LyricsEmbeddingIndex.ensure(Utils.getContext(), Category.STOPWORD);
        }

        List<LyricsLine> original = lyrics.lines();
        int size = original.size();
        boolean[] kept = new boolean[size];
        Arrays.fill(kept, true);
        try {
            float removeThreshold = clamp(
                    LyricsFilterDefaults.LYRICS_EMBEDDING_REMOVE_THRESHOLD.get(), 0f, 1f);
            float margin = clamp(
                    LyricsFilterDefaults.LYRICS_EMBEDDING_MARGIN.get(), 0f, 2f);
            float maxRatio = clamp(
                    LyricsFilterDefaults.LYRICS_EMBEDDING_MAX_REMOVE_RATIO.get(), 0f, 1f);
            float baselineSigmasRaw = LyricsFilterDefaults.LYRICS_EMBEDDING_BASELINE_SIGMAS.get();
            float baselineSigmas = Float.isNaN(baselineSigmasRaw)
                    ? 0f : clamp(baselineSigmasRaw, 0f, 10f);
            float minSamplesRaw = LyricsFilterDefaults.LYRICS_EMBEDDING_BASELINE_MIN_SAMPLES.get();
            int minSamples = Float.isNaN(minSamplesRaw)
                    ? 8 : (int) clamp(minSamplesRaw, 2f, 64f);
            float minOverlapRaw = LyricsFilterDefaults.LYRICS_EMBEDDING_MIN_LEXICAL_OVERLAP.get();
            float minOverlap = Float.isNaN(minOverlapRaw) ? 0f : clamp(minOverlapRaw, 0f, 1f);
            float middleBonusRaw = LyricsFilterDefaults.LYRICS_EMBEDDING_MIDDLE_LEXICAL_BONUS.get();
            float middleBonus = Float.isNaN(middleBonusRaw) ? 0f : clamp(middleBonusRaw, 0f, 0.5f);
            if (Float.isNaN(removeThreshold) || Float.isNaN(margin) || Float.isNaN(maxRatio)) {
                return lyrics;
            }

            Set<String> properNouns = customProperNouns();
            Set<String> stopwords = WordCloudStopwords.parse(MetadataCleaner.resolveSetting(
                    Settings.LYRICS_WORD_CLOUD_STOPWORDS.get()));

            // Bound model work while keeping lyric order intact.
            List<Integer> candidates = new ArrayList<>();
            for (int i = 0; i < size; i++) {
                String text = original.get(i).text().trim();
                if (isCandidateLine(text, properNouns, stopwords)) {
                    candidates.add(i);
                }
            }
            if (candidates.size() > MAX_SCORED_LINES) {
                candidates = new ArrayList<>(candidates.subList(0, MAX_SCORED_LINES));
            }
            if (candidates.isEmpty()) {
                return lyrics;
            }

            List<String> texts = new ArrayList<>(candidates.size());
            for (int index : candidates) {
                texts.add(original.get(index).text().trim());
            }
            List<Scores> scores = LyricsEmbeddingBridge.scoreBatch(Utils.getContext(), texts);
            if (scores.size() != texts.size()) {
                return lyrics;
            }

            List<Float> junkScores = new ArrayList<>(scores.size());
            for (Scores score : scores) {
                float junk = score.junk();
                if (!Float.isNaN(junk)) {
                    junkScores.add(junk);
                }
            }
            float effectiveThreshold = adaptiveThreshold(
                    junkScores, removeThreshold, baselineSigmas, minSamples);
            List<String> junkSeeds = LyricsEmbeddingBridge.seeds(Category.LYRIC_JUNK);
            if (junkSeeds.isEmpty()) {
                return lyrics;
            }

            // {line index, junk score as int bits}, so the removal cap can sort by score.
            List<int[]> removals = new ArrayList<>();
            for (int k = 0; k < candidates.size(); k++) {
                Scores score = scores.get(k);
                float junk = score.junk();
                int lineIndex = candidates.get(k);
                String text = original.get(lineIndex).text().trim();
                float protection = maxProtection(score);
                OverlapMatch match = lexicalOverlapMatch(text, junkSeeds);
                boolean edgeLine = lineIndex < CREDIT_SCAN_LINES
                        || lineIndex >= size - CREDIT_SCAN_LINES;
                float requiredOverlap = Math.min(1f,
                        minOverlap + (edgeLine ? 0f : middleBonus));
                String reason = lyricJunkReason(junk, effectiveThreshold, protection, margin,
                        match.overlap(), requiredOverlap, match.matchStart() >= 0);
                if (!"ACCEPTED".equals(reason)) {
                    continue;
                }
                removals.add(new int[]{lineIndex, Float.floatToIntBits(junk)});
            }
            if (removals.isEmpty()) {
                return lyrics;
            }

            // Safety valve: keep the least junk-like lines when too many candidates appear.
            int maxRemove = Math.max(1, (int) Math.floor(maxRatio * size));
            if (removals.size() > maxRemove) {
                removals.sort((a, b) -> Float.compare(
                        Float.intBitsToFloat(b[1]), Float.intBitsToFloat(a[1])));
                removals = new ArrayList<>(removals.subList(0, maxRemove));
            }
            // Never empty the lyrics.
            int removeCount = Math.min(removals.size(), Math.max(0, size - 1));
            if (removeCount == 0) {
                return lyrics;
            }

            boolean dryRun = LyricsFilterDefaults.LYRICS_EMBEDDING_DRY_RUN.get();
            for (int i = 0; i < removeCount; i++) {
                int[] removal = removals.get(i);
                int lineIndex = removal[0];
                float junkScore = Float.intBitsToFloat(removal[1]);
                String text = original.get(lineIndex).text().trim();
                Logger.printDebug(() -> (dryRun ? "Lyrics embedding would remove ("
                        : "Lyrics embedding removes (") + junkScore + "): " + text);
                if (!dryRun) {
                    kept[lineIndex] = false;
                }
            }
            if (dryRun) {
                return lyrics;
            }
            Logger.printDebug(() -> "Lyrics embedding removed " + removeCount
                    + "/" + size + " lines");

            List<LyricsLine> filteredLines = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                if (kept[i]) {
                    filteredLines.add(original.get(i));
                }
            }
            if (filteredLines.isEmpty()) {
                return lyrics;
            }
            return new Lyrics(filteredLines, lyrics.providerName(), lyrics.synced(),
                    filterAlignedList(lyrics.romanization(), kept),
                    filterAlignedMap(lyrics.translations(), kept),
                    filterAlignedMap(lyrics.romanizations(), kept),
                    lyrics.songwriters(), lyrics.credits(), lyrics.rawFormat(),
                    lyrics.formatType(), lyrics.sourceUrl(), lyrics.about(),
                    lyrics.agentNames());
        } catch (Throwable ex) {
            // A missing extension or model must never break the deterministic filters.
            Logger.printDebug(() -> "Lyrics embedding filter unavailable: " + ex);
            return lyrics;
        }
    }

    /**
     * Marks lines near the start/end of the lyric as credits when they are semantically close to
     * a user credit label. Only runs off the main thread; {@code isCredit} is updated in place.
     */
    private static void markEmbeddingCredits(List<LyricsLine> lines, boolean[] isCredit) {
        if (!LyricsFilterDefaults.LYRICS_EMBEDDING_FILTER.get()
                || Utils.isCurrentlyOnMainThread()) {
            return;
        }
        if (!LyricsEmbeddingBridge.hasCategory(Category.CREDIT)) {
            LyricsEmbeddingIndex.ensure(Utils.getContext(), Category.CREDIT);
            return;
        }
        float threshold = clamp(
                LyricsFilterDefaults.LYRICS_EMBEDDING_CREDIT_THRESHOLD.get(), 0f, 1f);
        if (Float.isNaN(threshold)) {
            return;
        }
        float baselineSigmasRaw = LyricsFilterDefaults.LYRICS_EMBEDDING_BASELINE_SIGMAS.get();
        float baselineSigmas = Float.isNaN(baselineSigmasRaw)
                ? 0f : clamp(baselineSigmasRaw, 0f, 10f);
        float minSamplesRaw = LyricsFilterDefaults.LYRICS_EMBEDDING_BASELINE_MIN_SAMPLES.get();
        int minSamples = Float.isNaN(minSamplesRaw) ? 8 : (int) clamp(minSamplesRaw, 2f, 64f);
        float minOverlapRaw = LyricsFilterDefaults.LYRICS_EMBEDDING_MIN_LEXICAL_OVERLAP.get();
        float minOverlap = Float.isNaN(minOverlapRaw) ? 0f : clamp(minOverlapRaw, 0f, 1f);
        Set<String> properNouns = customProperNouns();
        Set<String> stopwords = WordCloudStopwords.parse(MetadataCleaner.resolveSetting(
                Settings.LYRICS_WORD_CLOUD_STOPWORDS.get()));

        int size = lines.size();
        List<Integer> candidates = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            if (isCredit[i] || i >= CREDIT_SCAN_LINES && i < size - CREDIT_SCAN_LINES) {
                continue;
            }
            String text = lines.get(i).text().trim();
            if (isCandidateLine(text, properNouns, stopwords)) {
                candidates.add(i);
            }
        }
        if (candidates.isEmpty()) {
            return;
        }
        List<String> texts = new ArrayList<>(candidates.size());
        for (int index : candidates) {
            texts.add(lines.get(index).text().trim());
        }
        List<Scores> scores;
        try {
            scores = LyricsEmbeddingBridge.scoreBatch(Utils.getContext(), texts);
        } catch (Throwable ex) {
            Logger.printDebug(() -> "markEmbeddingCredits failure: " + ex);
            return;
        }
        if (scores.size() != texts.size()) {
            return;
        }
        List<Float> creditScores = new ArrayList<>(scores.size());
        for (Scores score : scores) {
            float credit = score.credit();
            if (!Float.isNaN(credit)) {
                creditScores.add(credit);
            }
        }
        float effectiveThreshold = adaptiveThreshold(
                creditScores, threshold, baselineSigmas, minSamples);
        List<String> creditSeeds = LyricsEmbeddingBridge.seeds(Category.CREDIT);
        if (creditSeeds.isEmpty()) {
            return;
        }
        for (int k = 0; k < candidates.size(); k++) {
            float credit = scores.get(k).credit();
            int lineIndex = candidates.get(k);
            String text = lines.get(lineIndex).text().trim();
            OverlapMatch match = lexicalOverlapMatch(text, creditSeeds);
            if (shouldMarkCreditEmbedding(credit, effectiveThreshold,
                    match.overlap(), minOverlap, match.matchAtStart())) {
                isCredit[lineIndex] = true;
            }
        }
    }

    static boolean shouldMarkCreditEmbedding(float credit, float effectiveThreshold,
                                             float overlap, float minOverlap,
                                             boolean matchAtStart) {
        return !Float.isNaN(credit) && credit >= effectiveThreshold
                && overlap >= minOverlap && matchAtStart;
    }

    static String lyricJunkReason(float junk, float effectiveThreshold, float protection,
                                  float margin, float overlap, float requiredOverlap,
                                  boolean contiguousSeed) {
        if (Float.isNaN(junk)) {
            return "SCORE_NAN";
        }
        if (junk < effectiveThreshold) {
            return "SCORE_LOW";
        }
        if (!Float.isNaN(protection) && junk - protection < margin) {
            return "MARGIN";
        }
        if (overlap < requiredOverlap) {
            return "OVERLAP_LOW";
        }
        return contiguousSeed ? "ACCEPTED" : "SEED_NOT_CONTIGUOUS";
    }

    private static float clamp(float value, float min, float max) {
        if (Float.isNaN(value)) {
            return Float.NaN;
        }
        return Math.max(min, Math.min(max, value));
    }

    static float adaptiveThreshold(List<Float> scores, float absolute, float sigmas, int minSamples) {
        if (scores.size() < minSamples || Float.isNaN(sigmas) || sigmas <= 0f) {
            return absolute;
        }
        List<Float> sorted = new ArrayList<>(scores);
        sorted.sort(Float::compare);
        float median = median(sorted);
        List<Float> deviations = new ArrayList<>(sorted.size());
        for (float score : sorted) {
            deviations.add(Math.abs(score - median));
        }
        deviations.sort(Float::compare);
        float mad = median(deviations);
        float adaptive = median + sigmas * (1.4826f * mad);
        if (Float.isNaN(adaptive)) {
            return absolute;
        }
        return clamp(Math.max(absolute, adaptive), 0f, 1f);
    }

    private static float median(List<Float> sorted) {
        int size = sorted.size();
        if (size == 0) {
            return Float.NaN;
        }
        int middle = size / 2;
        return size % 2 == 1 ? sorted.get(middle)
                : (sorted.get(middle - 1) + sorted.get(middle)) / 2f;
    }

    public static float lexicalOverlap(String text, List<String> seeds) {
        return lexicalOverlapMatch(text, seeds).overlap();
    }

    static OverlapMatch lexicalOverlapMatch(String text, List<String> seeds) {
        Set<String> lineGrams = grams(text);
        if (lineGrams.isEmpty()) {
            return new OverlapMatch(0f, null, -1, -1, false);
        }
        float best = 0f;
        String bestSeed = null;
        for (String seed : seeds) {
            Set<String> seedGrams = grams(seed);
            if (seedGrams.isEmpty()) {
                continue;
            }
            int common = 0;
            for (String gram : seedGrams) {
                if (lineGrams.contains(gram)) {
                    common++;
                }
            }
            float overlap = (float) common / Math.min(seedGrams.size(), lineGrams.size());
            if (overlap > best) {
                best = overlap;
                bestSeed = seed;
            }
        }
        if (bestSeed == null) {
            return new OverlapMatch(0f, null, -1, -1, false);
        }
        int[] location = normalizedLocation(text, bestSeed);
        return new OverlapMatch(best, bestSeed, location[0], location[1], location[0] == 0);
    }

    private static int[] normalizedLocation(String text, String seed) {
        String normalizedText = alnumLower(text);
        String normalizedSeed = alnumLower(seed);
        if (normalizedSeed.isEmpty()) {
            return new int[]{-1, -1};
        }
        int start = normalizedText.indexOf(normalizedSeed);
        return start < 0 ? new int[]{-1, -1}
                : new int[]{start, start + normalizedSeed.length()};
    }

    private static String alnumLower(String value) {
        int[] points = value.toLowerCase(Locale.ROOT).codePoints()
                .filter(Character::isLetterOrDigit).toArray();
        return new String(points, 0, points.length);
    }

    private static Set<String> grams(String text) {
        int[] points = text.toLowerCase(Locale.ROOT).codePoints()
                .filter(Character::isLetterOrDigit).toArray();
        Set<String> out = new LinkedHashSet<>();
        if (points.length == 1) {
            out.add(new String(points, 0, 1));
            return out;
        }
        for (int i = 0; i + 1 < points.length; i++) {
            out.add(new String(points, i, 2));
        }
        return out;
    }

    private static float maxProtection(Scores score) {
        float best = Float.NaN;
        float[] values = {score.properNoun(), score.stopword(), score.credit(), score.decoration()};
        for (float value : values) {
            if (!Float.isNaN(value) && (Float.isNaN(best) || value > best)) {
                best = value;
            }
        }
        return best;
    }

    private static Set<String> customProperNouns() {
        Set<String> out = new LinkedHashSet<>();
        String value = MetadataCleaner.resolveSetting(
                Settings.LYRICS_WORD_CLOUD_PROPER_NOUNS.get());
        if (value == null || value.trim().isEmpty()) {
            return out;
        }
        for (String part : value.split("[\\s,，、;；]+")) {
            String token = part.trim().toLowerCase(Locale.ROOT);
            if (!token.isEmpty()) {
                out.add(token);
            }
        }
        return out;
    }

    /** @return true when any token is a user or downloaded proper noun. */
    static boolean isProtectedByProperNoun(String text) {
        Set<String> properNouns = customProperNouns();
        Matcher matcher = TOKEN_PATTERN.matcher(text);
        while (matcher.find()) {
            if (isProperNoun(matcher.group().toLowerCase(Locale.ROOT), properNouns)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return true when the line is non-empty, contains no proper noun, and has at least one
     *         non-stopword token so it is eligible for semantic scoring.
     */
    private static boolean isCandidateLine(String text, Set<String> properNouns,
                                           Set<String> stopwords) {
        if (text.isEmpty()) {
            return false;
        }
        boolean hasContent = false;
        Matcher matcher = TOKEN_PATTERN.matcher(text);
        while (matcher.find()) {
            String token = matcher.group().toLowerCase(Locale.ROOT);
            if (isProperNoun(token, properNouns)) {
                return false;
            }
            if (!WordCloudStopwords.isStopword(token, stopwords)) {
                hasContent = true;
            }
        }
        return hasContent;
    }

    private static boolean isProperNoun(String token, Set<String> custom) {
        if (token.isEmpty()) {
            return false;
        }
        if (custom.contains(token) || ProperNounStore.mightContain(token)) {
            return true;
        }
        for (String noun : custom) {
            if (token.contains(noun)) {
                return true;
            }
        }
        // CJK has no spaces, so check short substrings against the gazetteer.
        if (containsCjk(token)) {
            int[] codePoints = token.codePoints().toArray();
            int max = Math.min(4, codePoints.length);
            for (int length = 2; length <= max; length++) {
                for (int start = 0; start + length <= codePoints.length; start++) {
                    if (ProperNounStore.mightContain(
                            new String(codePoints, start, length))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean containsCjk(String value) {
        for (int i = 0; i < value.length(); ) {
            int codePoint = value.codePointAt(i);
            if (isCjkCodePoint(codePoint)) {
                return true;
            }
            i += Character.charCount(codePoint);
        }
        return false;
    }

    private static boolean isCjkCodePoint(int codePoint) {
        // 0x2E80..0x9FFF spans CJK Radicals through Unified Ideographs (including Hiragana/Katakana).
        return (codePoint >= 0x2E80 && codePoint <= 0x9FFF)
                || (codePoint >= 0xAC00 && codePoint <= 0xD7AF)
                || (codePoint >= 0xF900 && codePoint <= 0xFAFF);
    }

    private static List<LyricsLine> filterAlignedList(List<LyricsLine> aligned, boolean[] kept) {
        if (aligned == null || aligned.isEmpty()) {
            return aligned;
        }
        List<LyricsLine> result = new ArrayList<>(aligned.size());
        for (int i = 0; i < aligned.size() && i < kept.length; i++) {
            if (kept[i]) {
                result.add(aligned.get(i));
            }
        }
        return result;
    }

    private static Map<String, List<LyricsLine>> filterAlignedMap(
            Map<String, List<LyricsLine>> map, boolean[] kept) {
        if (map == null || map.isEmpty()) {
            return map;
        }
        Map<String, List<LyricsLine>> result = new HashMap<>(2 * map.size());
        for (Map.Entry<String, List<LyricsLine>> entry : map.entrySet()) {
            result.put(entry.getKey(), filterAlignedList(entry.getValue(), kept));
        }
        return result;
    }

    private static int countSlashes(String text) {
        int count = 0;
        for (int i = 0, length = text.length(); i < length; i++) {
            if (text.charAt(i) == '/') {
                count++;
            }
        }
        return count;
    }

    private static boolean isCreditLine(String text, TrackInfo track) {
        if (text == null || text.isEmpty()) {
            return true;
        }
        text = text.replaceAll("\\s{2,}", " ");
        if (text.length() <= MAX_ARTIST_SONG_LINE_LENGTH
                && ARTIST_SONG_PATTERN.matcher(text.trim()).matches()
                && isArtistSongLine(text, track)) {
            return true;
        }
        if (countSlashes(text) > 5) {
            return true;
        }
        String setting = MetadataCleaner.resolveSetting(LyricsFilterDefaults.LYRICS_CREDIT_LINE_REGEX.get());
        if (setting.trim().isEmpty()) {
            return false;
        }

        String normalized = CharactersConverter.normalize(text);

        String[] markers = setting.split(",");
        List<String> allVariants = getCachedCreditVariants(markers);

        for (String variant : allVariants) {
            if (variant.length() >= 2 && normalized.startsWith(variant)) {
                int end = variant.length();
                if (end >= normalized.length()
                        || isCreditLabelBoundary(normalized, end, allVariants, variant)) {
                    return true;
                }
            }
        }

        String normalizedWithSpaces = normalized;

        normalized = normalized
                .replace('|', ':')
                .replace('｜', ':')
                .replace('—', ':')
                .replace('－', ':')
                .replace(';', ':')
                .replace('；', ':')
                .replace(',', ':')
                .replace('，', ':')
                .replace('~', ':')
                .replace('～', ':')
                .replace(' ', ':')
                .replace('：', ':')
                .replace('·', ':')
                .replace('@', ':')
                .replace('/', ':')
                .replace('\\', ':')
                .replace('&', ':')
                .replaceAll("\\s+:", ":");

        int sepIdx = normalized.indexOf(':');
        if (sepIdx >= 0) {
            if (normalized.substring(sepIdx + 1).trim().isEmpty()) {
                return false;
            }
        }
        String beforeSep = sepIdx >= 0 ? normalized.substring(0, sepIdx) : normalized;

        boolean hasRealSeparator = hasRealSeparator(sepIdx, normalizedWithSpaces);

        for (String variant : allVariants) {
            if (variant.isEmpty()) {
                continue;
            }
            if (hasRealSeparator && beforeSep.equals(variant)) {
                return true;
            }
            if (sepIdx >= 0 && beforeSep.endsWith(variant)) {
                int startIdx = beforeSep.length() - variant.length();
                if (startIdx > 0) {
                    char prev = beforeSep.charAt(startIdx - 1);
                    if (!Character.isLetterOrDigit(prev) && prev != '\'') {
                        return true;
                    }
                }
            }
            if (variant.length() >= 2 && LyricsRequests.isCjk(variant.charAt(0))
                    && beforeSep.startsWith(variant)) {
                int end = variant.length();
                if (end >= beforeSep.length() || isCreditLabelBoundary(beforeSep, end, allVariants, variant)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasRealSeparator(int sepIdx, String normalizedWithSpaces) {
        if (sepIdx < 0) return false;
        int realSepIdx = -1;
        int spaceSepIdx = normalizedWithSpaces.indexOf(' ');
        int colonSepIdx = normalizedWithSpaces.indexOf(':');
        if (colonSepIdx >= 0) {
            realSepIdx = colonSepIdx;
        }
        for (char c : new char[]{'|', '｜', '—', '－', '-', ';', '；', ',', '，', '~', '～',
                '：', '·', '@', '/', '\\', '&'}) {
            int idx = normalizedWithSpaces.indexOf(c);
            if (idx >= 0 && (realSepIdx < 0 || idx < realSepIdx)) {
                realSepIdx = idx;
            }
        }
        return realSepIdx >= 0 && (spaceSepIdx < 0 || realSepIdx < spaceSepIdx);
    }

    private static List<String> getCachedCreditVariants(String[] markers) {
        String markerKey = String.join(",", markers);
        List<String> cached = cachedCreditVariants;
        if (cached != null && markerKey.equals(cachedCreditMarkers)) {
            return cached;
        }
        Set<String> allVariantsSet = new LinkedHashSet<>();
        for (String marker : markers) {
            marker = marker.trim();
            if (!marker.isEmpty()) {
                allVariantsSet.addAll(CharactersConverter.variants(marker));
            }
        }
        List<String> result = new ArrayList<>(allVariantsSet);
        cachedCreditMarkers = markerKey;
        cachedCreditVariants = result;
        return result;
    }

    private static boolean isCreditLabelBoundary(String text, int pos, List<String> allVariants, String currentVariant) {
        if (pos >= text.length()) {
            return true;
        }
        char c = text.charAt(pos);
        if (c == '/' || c == '&' || c == '|'
                || c == '·' || c == '~' || c == '@' || c == '\\'
                || c == '－' || c == '—' || c == '-' || c == ':'
                || c == '、' || c == '；' || c == '，' || c == ','
                || c == ';' || c == '＋' || c == '+') {
            if (c == '-' || c == '－' || c == '—') {
                char before = pos > 0 ? text.charAt(pos - 1) : 0;
                char after = pos + 1 < text.length() ? text.charAt(pos + 1) : 0;
                if (isLatinLetterOrDigit(before) && isLatinLetterOrDigit(after)) {
                    return false;
                }
                return !text.regionMatches(true, pos + 1, currentVariant, 0, currentVariant.length());
            }
            return true;
        }
        if (Character.isWhitespace(c)) {
            if (pos > 0 && (LyricsRequests.isCjk(text.charAt(pos - 1))
                    || currentVariant.indexOf(' ') >= 0)) {
                return true;
            }
        }
        if (c == '和' || c == '与' || c == '及') {
            return true;
        }
        if (pos > 0) {
            char prev = text.charAt(pos - 1);
            if (LyricsRequests.isCjk(prev) != LyricsRequests.isCjk(c) && Character.isLetterOrDigit(c)) {
                return true;
            }
        }
        String remainder = text.substring(pos);
        for (String v : allVariants) {
            if (v.equals(currentVariant)) {
                continue;
            }
            if (v.length() >= 2 && remainder.startsWith(v)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isLatinLetterOrDigit(char c) {
        return Character.isLetterOrDigit(c) && !LyricsRequests.isCjk(c);
    }

    private static boolean isArtistSongLine(String text, TrackInfo track) {
        if (track == null) {
            return false;
        }
        String artist = track.artist();
        String title = track.title();
        if (artist == null || artist.trim().isEmpty() || title == null || title.trim().isEmpty()) {
            return false;
        }
        int dashIdx = text.indexOf('-');
        if (dashIdx <= 0 || dashIdx >= text.length() - 1) {
            return false;
        }
        List<String> artistVariants = CharactersConverter.variants(artist.trim());
        if (artistVariants.isEmpty()) {
            return false;
        }
        List<String> titleVariants = CharactersConverter.variants(title.trim());
        if (titleVariants.isEmpty()) {
            return false;
        }
        List<String> leftVariants = CharactersConverter.variants(text.substring(0, dashIdx).trim());
        List<String> rightVariants = CharactersConverter.variants(text.substring(dashIdx + 1).trim());
        return (containsAnyVariant(leftVariants, artistVariants) && containsAnyVariant(rightVariants, titleVariants))
                || (containsAnyVariant(leftVariants, titleVariants) && containsAnyVariant(rightVariants, artistVariants));
    }

    private static boolean containsAnyVariant(List<String> haystacks, List<String> needles) {
        for (String haystack : haystacks) {
            for (String needle : needles) {
                if (haystack.contains(needle) || needle.contains(haystack)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Applies {@link LyricsFilterDefaults#LYRICS_TEXT_FILTER} to the original lyrics text only.
     * Translations and romanizations are not filtered themselves, but drop with a filtered line so
     * a translation stays under the line it belongs to. Unfiltered lines keep their provider text,
     * so fullwidth punctuation is not folded to ASCII.
     */
    public static Lyrics filterLyricsText(Lyrics lyrics) {
        if (lyrics == null || lyrics == Lyrics.NOT_FOUND) {
            return lyrics;
        }
        String filter = MetadataCleaner.resolveSetting(LyricsFilterDefaults.LYRICS_TEXT_FILTER.get());
        if (filter.trim().isEmpty()) {
            return lyrics;
        }

        List<LyricsLine> original = lyrics.lines();
        List<LyricsLine> filtered = new ArrayList<>(original.size());
        boolean[] kept = new boolean[original.size()];
        boolean anyDropped = false;
        for (int i = 0; i < original.size(); i++) {
            LyricsLine line = original.get(i);
            String text = MetadataCleaner.applyRegexPreserveOriginal(line.text(), filter)
                    .trim().replaceAll("\\s+", " ");
            if (text.isEmpty()) {
                anyDropped = true;
                continue;
            }
            kept[i] = true;
            if (text.equals(line.text().trim().replaceAll("\\s+", " "))) {
                filtered.add(line);
                continue;
            }
            if (line.hasWords()) {
                List<Word> words = new ArrayList<>(line.words().size());
                for (Word w : line.words()) {
                    String wt = MetadataCleaner.applyRegexPreserveOriginal(w.text(), filter)
                            .trim().replaceAll("\\s+", " ");
                    if (!wt.isEmpty()) {
                        words.add(new Word(w.startMs(), w.endMs(), wt,
                                w.romaji(), w.endsWithSpace(), w.ruby()));
                    }
                }
                // Only the section label is carried over. The shorter constructors this replaces also reset
                // the end time and the agent/duet/background flags, and keeping that behavior means
                // a text filter cannot change what an export reports for the line.
                filtered.add(new LyricsLine(line.startTimeMs(), LyricsLine.NO_TIME, text,
                        words, null, false, false, line.songPart()));
            } else {
                filtered.add(new LyricsLine(line.startTimeMs(), LyricsLine.NO_TIME, text,
                        List.of(), null, false, false, line.songPart()));
            }
        }

        if (!anyDropped) {
            return lyrics;
        }

        // The aligned lists drop with the lyrics so a translation stays under the line it
        // belongs to, rather than being shifted up onto the next one.
        return new Lyrics(filtered, lyrics.providerName(), lyrics.synced(),
                filterAlignedList(lyrics.romanization(), kept),
                filterAlignedMap(lyrics.translations(), kept),
                filterAlignedMap(lyrics.romanizations(), kept),
                lyrics.songwriters(), lyrics.credits(), lyrics.rawFormat(),
                lyrics.formatType(), lyrics.sourceUrl(), lyrics.about(),
                lyrics.agentNames());
    }
}
