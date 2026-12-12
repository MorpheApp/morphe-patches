/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2269
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.model;

import androidx.annotation.Nullable;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.assistant.LyricsEmbeddingBridge;
import app.morphe.extension.assistant.LyricsEmbeddingBridge.Category;
import app.morphe.extension.assistant.LyricsEmbeddingBridge.Scores;
import app.morphe.extension.music.patches.lyrics.requests.LyricsRequests;
import app.morphe.extension.music.patches.lyrics.utils.CharactersConverter;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Normalizes YouTube Music metadata into what a lyrics database expects.
 *
 * <p>All cleanup is driven by the user-configured
 * {@link LyricsFilterDefaults#LYRICS_CUSTOM_REGEX}.
 * When the regex is blank no filtering is applied.
 */
public final class MetadataCleaner {

    private static final int CONNECT_TIMEOUT_MS = 5_000;
    private static final int READ_TIMEOUT_MS = 5_000;

    private static final int MAX_DOWNLOAD_CHARS = 256 * 1024;

    private static final int MAX_CACHED_PATTERNS = 8;

    private static final ConcurrentMap<String, String> resolveCache = new ConcurrentHashMap<>();
    private static final ConcurrentMap<String, ResolveTask> pendingResolves = new ConcurrentHashMap<>();
    private static final ExecutorService resolveExecutor = Executors.newFixedThreadPool(1);
    private static final ConcurrentMap<String, Pattern> compiledPatterns = new ConcurrentHashMap<>();
    private static final String DASH_SEPARATOR = " - ";
    private static final String[] ARTIST_SEPARATORS =
            {" & ", ", ", " x ", " X ", " feat. ", " feat ", " ft. ", " ft ", " с ", " 和 ", "/", "×"};
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    /** A trailing bracketed group such as "(Official Video)" or "【插曲】". */
    private static final Pattern TRAILING_BRACKET =
            Pattern.compile("\\s*[（(\\[【]([^）)\\]】]+)[）)\\]】]\\s*$");
    /** A trailing dash segment such as " - Remastered 2011". */
    private static final Pattern TRAILING_DASH =
            Pattern.compile("\\s+[-–—]\\s+([^-–—]+)$");

    private MetadataCleaner() {
    }

    public static String resolveSetting(@Nullable String value) {
        SettingLookup lookup = classifySetting(value);
        if (!lookup.remote()) {
            return lookup.local();
        }
        if (lookup.local() == null) {
            pendingResolves.computeIfAbsent(lookup.trimmed(), ResolveTask::new).schedule();
            return "";
        }
        return lookup.local();
    }

    /**
     * Like {@link #resolveSetting}, but downloads a URL now when off the main thread (and merely
     * schedules it on it). Returns "" while unresolved, so callers must fail open. Use it for
     * values about to be persisted, where an empty first result would be cached as "no entries".
     */
    public static String resolveSettingForUse(@Nullable String value) {
        if (value == null || value.trim().isEmpty()) {
            return "";
        }
        SettingLookup lookup = classifySetting(value);
        if (!lookup.remote()) {
            return lookup.local();
        }
        if (lookup.local() != null) {
            return lookup.local();
        }
        if (Utils.isCurrentlyOnMainThread()) {
            pendingResolves.computeIfAbsent(lookup.trimmed(), ResolveTask::new).schedule();
            return "";
        }
        resolveSettingBlocking(value);
        String resolved = resolveCache.get(lookup.trimmed());
        return resolved == null ? "" : resolved;
    }

    public static void resolveSettingBlocking(@Nullable String value) {
        SettingLookup lookup = classifySetting(value);
        if (!lookup.remote()) {
            return;
        }
        if (lookup.local() != null) {
            return;
        }

        ResolveTask task = pendingResolves.computeIfAbsent(lookup.trimmed(), ResolveTask::new);
        task.schedule();

        task.await();
        String cached = resolveCache.get(lookup.trimmed());
        if (cached != null) {
            return;
        }

        try {
            cached = download(lookup.trimmed());
            resolveCache.put(lookup.trimmed(), cached);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Failed to download setting: " + lookup.trimmed(), ex);
        }
    }

    private static SettingLookup classifySetting(@Nullable String value) {
        if (value == null || value.trim().isEmpty()) {
            return new SettingLookup("", false, value == null ? "" : value);
        }

        String trimmed = value.trim();
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            return new SettingLookup(trimmed, false, trimmed);
        }

        return new SettingLookup(trimmed, true, resolveCache.get(trimmed));
    }

    static String cleanTitle(@Nullable String title) {
        return stripSemanticDecoration(cleanField(title));
    }

    public static String cleanArtist(@Nullable String artist) {
        if (artist == null) {
            return "";
        }
        String clean = artist;

        // Multi artist strings such as "A, B & C" rarely match a database entry,
        // so only the first credited artist is used for the lookup.
        int separator = indexOfFirstSeparator(clean);
        if (separator > 0) {
            clean = clean.substring(0, separator);
        }
        return stripSemanticDecoration(cleanField(clean));
    }

    public static String cleanAlbum(@Nullable String album) {
        return cleanField(album);
    }

    /** Null safe regex cleanup shared by the title, artist and album fields. */
    private static String cleanField(@Nullable String value) {
        if (value == null) {
            return "";
        }
        return WHITESPACE.matcher(applyRegex(value, resolveSetting(LyricsFilterDefaults.LYRICS_CUSTOM_REGEX.get())))
                .replaceAll(" ").trim();
    }

    /**
     * Removes one trailing title/artist decoration using the user's decoration seeds. The
     * remainder must stay non-empty and a proper-noun segment is never removed. Off-main only.
     */
    private static String stripSemanticDecoration(String value) {
        if (value.isEmpty()
                || !LyricsFilterDefaults.LYRICS_EMBEDDING_FILTER.get()
                || Utils.isCurrentlyOnMainThread()) {
            return value;
        }
        if (!LyricsEmbeddingBridge.hasCategory(Category.TITLE_DECORATION)) {
            LyricsEmbeddingIndex.ensure(Utils.getContext(), Category.TITLE_DECORATION);
            return value;
        }
        try {
            String candidate;
            String remainder;
            Matcher bracket = TRAILING_BRACKET.matcher(value);
            if (bracket.find()) {
                candidate = Objects.requireNonNull(bracket.group(1)).trim();
                remainder = value.substring(0, bracket.start()).trim();
            } else {
                Matcher dash = TRAILING_DASH.matcher(value);
                if (!dash.find()) {
                    return value;
                }
                candidate = Objects.requireNonNull(dash.group(1)).trim();
                remainder = value.substring(0, dash.start()).trim();
            }
            if (candidate.isEmpty() || remainder.isEmpty()
                    || LyricsFilter.isProtectedByProperNoun(candidate)) {
                return value;
            }
            float minOverlapRaw = LyricsFilterDefaults.LYRICS_EMBEDDING_MIN_LEXICAL_OVERLAP.get();
            float minOverlap = Float.isNaN(minOverlapRaw) ? 0f
                    : Math.max(0f, Math.min(1f, minOverlapRaw));
            List<String> decorationSeeds = LyricsEmbeddingBridge.seeds(Category.TITLE_DECORATION);
            LyricsFilter.OverlapMatch match = LyricsFilter.lexicalOverlapMatch(candidate, decorationSeeds);
            float overlap = match.overlap();
            if (decorationSeeds.isEmpty() || overlap < minOverlap || match.matchStart() < 0) {
                return value;
            }
            float threshold = LyricsFilterDefaults.LYRICS_EMBEDDING_DECORATION_THRESHOLD.get();
            if (Float.isNaN(threshold)) {
                return value;
            }
            threshold = Math.max(0f, Math.min(1f, threshold));
            Scores score = LyricsEmbeddingBridge.score(Utils.getContext(), candidate);
            if (score == null || Float.isNaN(score.decoration())
                    || score.decoration() < threshold) {
                return value;
            }
            return remainder;
        } catch (Throwable ex) {
            Logger.printDebug(() -> "Semantic title cleanup failed: " + ex);
            return value;
        }
    }

    static String applyRegex(String input, String regex) {
        if (regex == null || regex.trim().isEmpty()) {
            return input;
        }
        final Pattern pattern = compiled(regex);
        if (pattern == null) {
            return input;
        }
        try {
            return pattern.matcher(CharactersConverter.normalizePreserveCase(input)).replaceAll("");
        } catch (Exception ex) {
            Logger.printDebug(() -> "Failed to apply regex", ex);
            return input;
        }
    }

    /**
     * Like {@link #applyRegex}, but returns the input untouched when the pattern matches nothing.
     * Used on lyrics lines before display: normalizing an untouched line would fold its
     * fullwidth punctuation ({@code ，！？～（）} ...) to ASCII even when the filter never fired.
     */
    public static String applyRegexPreserveOriginal(String input, String regex) {
        if (regex == null || regex.trim().isEmpty()) {
            return input;
        }
        final Pattern pattern = compiled(regex);
        if (pattern == null) {
            return input;
        }
        try {
            final String normalized = CharactersConverter.normalizePreserveCase(input);
            if (!pattern.matcher(normalized).find()) {
                return input;
            }
            return pattern.matcher(normalized).replaceAll("");
        } catch (Exception ex) {
            Logger.printDebug(() -> "Failed to apply regex", ex);
            return input;
        }
    }

    @Nullable
    private static Pattern compiled(String regex) {
        try {
            Pattern pattern = compiledPatterns.get(regex);
            if (pattern == null) {
                pattern = Pattern.compile(regex);
                if (compiledPatterns.size() >= MAX_CACHED_PATTERNS) {
                    compiledPatterns.clear();
                }
                compiledPatterns.put(regex, pattern);
            }
            return pattern;
        } catch (Exception ex) {
            Logger.printDebug(() -> "Failed to apply regex", ex);
            return null;
        }
    }

    @Nullable
    private static String[] splitDashRaw(@Nullable String rawTitle) {
        if (rawTitle == null) {
            return null;
        }
        int idx = rawTitle.indexOf(DASH_SEPARATOR);
        if (idx <= 0 || idx >= rawTitle.length() - DASH_SEPARATOR.length()) {
            return null;
        }
        String left = rawTitle.substring(0, idx).trim();
        String right = rawTitle.substring(idx + DASH_SEPARATOR.length()).trim();
        if (left.isEmpty() || right.isEmpty()) {
            return null;
        }
        return new String[]{left, right};
    }

    public static String[] parseCleanTitleAndArtist(@Nullable String rawTitle, @Nullable String rawArtist) {
        return new String[]{cleanArtist(rawArtist), cleanTitle(rawTitle)};
    }

    @Nullable
    public static TrackInfo trustedDashSplit(@Nullable String rawTitle, @Nullable String rawArtist,
                                             @Nullable String album, int durationSeconds) {
        String[] sides = splitDashRaw(rawTitle);
        if (sides == null || rawArtist == null || rawArtist.trim().isEmpty()) {
            return null;
        }
        String left = sides[0];
        String right = sides[1];
        if (approxArtistEqual(left, rawArtist)) {
            return buildSplit(cleanTitle(right), cleanArtist(left), album, durationSeconds);
        }
        if (approxArtistEqual(right, rawArtist)) {
            return buildSplit(cleanTitle(left), cleanArtist(right), album, durationSeconds);
        }
        return null;
    }

    @Nullable
    public static TrackInfo anyDashSplit(@Nullable String rawTitle, @Nullable String album,
                                         int durationSeconds) {
        String[] sides = splitDashRaw(rawTitle);
        if (sides == null) {
            return null;
        }
        return buildSplit(cleanTitle(sides[1]), cleanArtist(sides[0]), album, durationSeconds);
    }

    @Nullable
    public static TrackInfo anyDashSplitReversed(@Nullable String rawTitle, @Nullable String album,
                                                 int durationSeconds) {
        String[] sides = splitDashRaw(rawTitle);
        if (sides == null) {
            return null;
        }
        return buildSplit(cleanTitle(sides[0]), cleanArtist(sides[1]), album, durationSeconds);
    }

    @Nullable
    private static TrackInfo buildSplit(String title, String artist, String album,
                                        int durationSeconds) {
        if (title.isEmpty() || artist.isEmpty()) {
            return null;
        }
        return new TrackInfo(title, artist, album == null ? "" : album, durationSeconds);
    }

    private static boolean approxArtistEqual(String side, String rawArtist) {
        return LyricsRequests.containsEither(
                LyricsRequests.normalizeForMatch(side),
                LyricsRequests.normalizeForMatch(rawArtist));
    }

    private static int indexOfFirstSeparator(String artist) {
        int result = -1;
        for (String separator : ARTIST_SEPARATORS) {
            int index = artist.indexOf(separator);
            if (index > 0 && (result < 0 || index < result)) {
                result = index;
            }
        }
        return result;
    }

    public static String[] splitArtists(String artist) {
        String[] raw = artist.split("\\s*(?:和|&|feat\\.?|ft\\.?|,|/|×)\\s*");
        List<String> parts = new ArrayList<>();
        for (String part : raw) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                parts.add(trimmed);
            }
        }
        return parts.toArray(new String[0]);
    }

    private static String download(String urlStr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setRequestProperty("User-Agent", "MorpheMusic/1.0");

        try {
            String charset = "UTF-8";
            String contentType = conn.getContentType();
            if (contentType != null) {
                for (String part : contentType.split(";")) {
                    part = part.trim();
                    if (part.regionMatches(true, 0, "charset=", 0, 8)) {
                        charset = part.substring(8).trim();
                        break;
                    }
                }
            }

            return readBody(conn, charset).toString().trim();
        } finally {
            conn.disconnect();
        }
    }

    private static StringBuilder readBody(HttpURLConnection conn, String charset) throws IOException {
        StringBuilder sb = new StringBuilder(4096);
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(conn.getInputStream(), charset))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (Utils.isNotEmpty(sb)) {
                    sb.append('\n');
                }
                sb.append(line);
                if (sb.length() > MAX_DOWNLOAD_CHARS) {
                    break;
                }
            }
        }
        return sb;
    }

    /**
     * Splits a setting value into the value a caller returns as is and whether it is a remote
     * URL that still has to be resolved; {@code local} holds the resolved answer in that case.
     */
    private record SettingLookup(String trimmed, boolean remote, @Nullable String local) {
    }

    private static final class ResolveTask {
        final String url;
        final CountDownLatch latch = new CountDownLatch(1);
        volatile boolean scheduled;

        ResolveTask(String url) {
            this.url = url;
        }

        void schedule() {
            if (scheduled) return;
            scheduled = true;
            resolveExecutor.execute(() -> {
                try {
                    String content = download(url);
                    resolveCache.put(url, content);
                } catch (Exception ex) {
                    Logger.printDebug(() -> "Failed to download URL: " + url, ex);
                } finally {
                    latch.countDown();
                }
            });
        }

        void await() {
            try {
                boolean completed = latch.await(READ_TIMEOUT_MS + 1000, TimeUnit.MILLISECONDS);
                if (!completed) {
                    Logger.printDebug(() -> "Timeout waiting for resolve task: " + url);
                }
            } catch (InterruptedException ex) {
                Logger.printDebug(() -> "Interrupted waiting for resolve task", ex);
                Thread.currentThread().interrupt();
            }
        }
    }
}
