/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6213
 * https://github.com/MorpheApp/morphe-patches/pull/7438
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.os.Build;

import androidx.annotation.GuardedBy;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.shared.innertube.utils.RequestLocale;
import app.morphe.extension.shared.requests.PreferIpv4SocketFactory;
import app.morphe.extension.shared.requests.RequestErrors;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.requests.UrlEncoding;
import app.morphe.extension.shared.utils.AtomicFiles;
import app.morphe.extension.shared.utils.JsonUtils;
import app.morphe.extension.shared.utils.StreamUtils;

/**
 * Pure storyboard spec parser, InnerTube anonymous storyboard transport, bounded LRU caches,
 * and gesture math for {@link FeedThumbnailScrubPatch}.
 */
final class FeedThumbnailStoryboard {

    static final long HOLD_TO_ARM_DELAY_MS = 220L;
    static final float HORIZONTAL_DRAG_SLOPE_RATIO = 1.0f;
    static final int CANCEL_ABOVE_THUMBNAIL_DP = 56;
    static final int CANCEL_BELOW_THUMBNAIL_DP = 96;
    static final int CANCEL_MIN_UPWARD_TRAVEL_DP = 64;
    static final int CANCEL_MIN_DOWNWARD_TRAVEL_DP = 88;
    static final int CANCEL_HYSTERESIS_DP = 12;
    static final int SCREEN_EDGE_EXCLUSION_DP = 24;

    static final String PLAYER_STORYBOARD_URL =
            "https://www.youtube.com/youtubei/v1/player?prettyPrint=false" +
                    "&fields=storyboards,videoDetails(videoId,lengthSeconds,title,shortDescription),playabilityStatus(status)";

    private static final String WEB_CLIENT_VERSION = "2.20261119.07.00";
    private static final String WEB_USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Safari/537.36";
    private static final int MIN_SIGNATURE_TIMESTAMP_DAYS = 20_795;
    private static final long MILLIS_PER_DAY = 86_400_000L;
    private static final String FALLBACK_CLIENT_VERSION = "21.30.216";
    private static final int CONNECT_TIMEOUT_MS = 6_000;
    private static final int READ_TIMEOUT_MS = 8_000;
    private static final int MAX_SPEC_RESPONSE_BYTES = 256 * 1024;
    private static final int MAX_SHEET_RESPONSE_BYTES = 2 * 1024 * 1024;

    private static final int MAX_CACHED_SPECS = 16;
    static final long SPEC_TTL_MS = 6 * 60 * 60 * 1000L;
    private static final String SPEC_CACHE_FILE_NAME = "feed_storyboards.json";
    static final int MAX_CACHED_SHEET_BYTES = 2 * 1024 * 1024;
    private static final long NO_STORYBOARD_TTL_MS = 5 * 60 * 1000L;
    static final long SPEC_FAILURE_COOLDOWN_MS = 15_000L;
    static final long SHEET_FAILURE_COOLDOWN_MS = 10_000L;
    private static final int MAX_COOLDOWN_ENTRIES = 64;

    private static final String LOGIN_REQUIRED_STATUS = "LOGIN_REQUIRED";

    /** Every video has three public thumbnails, from about a quarter, half and three quarters of the video. */
    private static final int STILL_COUNT = 3;
    private static final int STILL_WIDTH = 320;
    private static final int STILL_HEIGHT = 180;

    private static final Pattern DURATION_DIGITS_PATTERN =
            Pattern.compile("(\\d{1,2})(?:[:.](\\d{2}))(?:[:.](\\d{2}))?$");
    private static final Pattern CHAPTER_LEADING_TIME_PATTERN = Pattern.compile(
            "^\\s*(?:[-*•・▶▷■◆]|#?\\d{1,2}[.)、]\\s+|#\\d{1,2}\\s*)?" +
                    "(?:[\\[(【「](\\d{1,2}:\\d{2}(?::\\d{2})?)[\\])】」]\\s*(?:[-–—:：|｜/／・]\\s*)?|" +
                    "(\\d{1,2}:\\d{2}(?::\\d{2})?)(?:\\s*[-–—:：|｜/／・]\\s*|\\s+))(.+?)\\s*$"
    );
    private static final Pattern CHAPTER_TRAILING_TIME_PATTERN = Pattern.compile(
            "^\\s*(?:[-*•・▶▷■◆]|#?\\d{1,2}[.)、]\\s+)?(.+?)" +
                    "(?:\\s*[-–—:：|｜/／・]?\\s*[\\[(【「](\\d{1,2}:\\d{2}(?::\\d{2})?)[\\])】」]|" +
                    "(?:\\s+[-–—:：|｜/／・]\\s*|\\s+)(\\d{1,2}:\\d{2}(?::\\d{2})?))\\s*$"
    );

    /**
     * Outcome of evaluating an {@code ACTION_MOVE} event while tracking a potential scrub gesture.
     */
    enum MoveDecision {
        /** Keep waiting in the current pending or armed state. */
        WAIT,
        /** Movement exceeded slop before arming, or moved vertically/diagonally after arming. */
        DISARM_PASS_THROUGH,
        /** Armed hold followed by a horizontal drag (<= 45 degrees): claim gesture and start scrubbing. */
        START_SCRUB
    }

    record FrameLocation(
            int frameIndex,
            int sheetIndex,
            int column,
            int row,
            int specFrameWidth,
            int specFrameHeight,
            String sheetUrl
    ) {
    }

    record StoryboardLevel(
            String baseUrl,
            int levelIndex,
            int frameWidth,
            int frameHeight,
            int frameCount,
            int columns,
            int rows,
            int intervalMs,
            String fileNamePattern,
            @Nullable String sigh
    ) {
        /**
         * The public thumbnails of a video. Each is an image of its own, and none needs a signature.
         */
        static StoryboardLevel ofStills(String videoId) {
            return new StoryboardLevel("https://i.ytimg.com/vi/" + videoId + "/mq", 0,
                    STILL_WIDTH, STILL_HEIGHT, STILL_COUNT, 1, 1, 0, "", null);
        }

        boolean isStills() {
            return sigh == null;
        }

        boolean hasMoreFramesThanStills() {
            return frameCount > STILL_COUNT;
        }

        /**
         * @param fraction        Position in the video from 0 to 1.
         * @param durationSeconds Length of the video, or 0 if not known.
         */
        FrameLocation frameAtFraction(float fraction, int durationSeconds) {
            // Without a duration the frames are spread evenly over the video.
            final long totalDurationMs = durationSeconds > 0
                    ? durationSeconds * 1000L
                    : frameCount * (intervalMs > 0 ? intervalMs : 1000L);
            return frameAt(Math.round((double) fraction * totalDurationMs), totalDurationMs);
        }

        FrameLocation frameAt(long timeMs, long totalDurationMs) {
            final long clampedTimeMs = Math.max(0L, timeMs);
            final long rawIndex;
            if (intervalMs > 0) {
                rawIndex = clampedTimeMs / intervalMs;
            } else if (totalDurationMs > 0) {
                rawIndex = (clampedTimeMs * frameCount) / totalDurationMs;
            } else {
                rawIndex = 0L;
            }
            final int frameIndex = (int) Math.max(0L, Math.min(frameCount - 1L, rawIndex));
            final int framesPerSheet = columns * rows;
            final int sheetIndex = frameIndex / framesPerSheet;
            final int indexInSheet = frameIndex % framesPerSheet;
            final int row = indexInSheet / columns;
            final int column = indexInSheet % columns;
            return new FrameLocation(
                    frameIndex,
                    sheetIndex,
                    column,
                    row,
                    frameWidth,
                    frameHeight,
                    buildSheetUrl(sheetIndex)
            );
        }

        String buildSheetUrl(int sheetIndex) {
            if (isStills()) {
                return baseUrl + (sheetIndex + 1) + ".jpg";
            }
            String resolved = baseUrl
                    .replace("$L", Integer.toString(levelIndex))
                    .replace("$N", fileNamePattern)
                    .replace("$M", Integer.toString(sheetIndex));
            String encodedSigh;
            try {
                encodedSigh = UrlEncoding.encode(sigh);
            } catch (Exception ex) {
                Logger.printException(() -> "buildSheetUrl failure", ex);
                encodedSigh = sigh;
            }
            final char separator = resolved.indexOf('?') >= 0 ? '&' : '?';
            return resolved + separator + "sigh=" + encodedSigh;
        }

        int totalSheetCount() {
            final int framesPerSheet = columns * rows;
            return (frameCount + framesPerSheet - 1) / framesPerSheet;
        }

        int adjacentPrefetchSheetIndex(int frameIndex) {
            final int totalSheets = totalSheetCount();
            if (isStills() || totalSheets <= 1) {
                return -1;
            }
            final int framesPerSheet = columns * rows;
            final int clampedIndex = Math.max(0, Math.min(frameCount - 1, frameIndex));
            final int sheetIndex = clampedIndex / framesPerSheet;
            final int indexInSheet = clampedIndex % framesPerSheet;
            if (indexInSheet >= framesPerSheet / 2) {
                return sheetIndex + 1 < totalSheets ? sheetIndex + 1 : -1;
            }
            return sheetIndex > 0 ? sheetIndex - 1 : -1;
        }
    }

    record Chapter(int startSeconds, String title) {
    }

    record SpecResult(
            @Nullable StoryboardLevel level,
            int durationSeconds,
            List<Chapter> chapters,
            long fetchedAtMs
    ) {
        boolean hasStoryboard() {
            return level != null;
        }

        boolean hasOnlyStills() {
            return level != null && level.isStills();
        }
    }

    private static final Object cacheLock = new Object();

    @GuardedBy("cacheLock")
    private static final Map<String, SpecResult> specCache = Utils.createSizeRestrictedMap(MAX_CACHED_SPECS, true);

    @GuardedBy("cacheLock")
    private static final Map<String, byte[]> sheetCache = new LinkedHashMap<>(16, 0.75f, true);

    @GuardedBy("cacheLock")
    private static int sheetCacheTotalBytes;

    @GuardedBy("cacheLock")
    private static final Map<String, Long> specFailureUntilMs = new LinkedHashMap<>();

    @GuardedBy("cacheLock")
    private static final Map<String, Long> sheetFailureUntilMs = new LinkedHashMap<>();

    @GuardedBy("cacheLock")
    private static final Set<String> inFlightSpecs = new HashSet<>();

    @GuardedBy("cacheLock")
    private static final Set<String> inFlightSheets = new HashSet<>();

    private FeedThumbnailStoryboard() {
    }

    static MoveDecision evaluateMove(
            boolean armed,
            float dx,
            float dy,
            float rawDx,
            float rawDy,
            float touchSlop,
            boolean hostMoved
    ) {
        if (hostMoved) {
            return MoveDecision.DISARM_PASS_THROUGH;
        }
        final float absDx = Math.abs(dx);
        final float absDy = Math.abs(dy);
        if (!armed) {
            if (absDx >= touchSlop || absDy >= touchSlop
                    || Math.abs(rawDx) >= touchSlop || Math.abs(rawDy) >= touchSlop) {
                return MoveDecision.DISARM_PASS_THROUGH;
            }
            return MoveDecision.WAIT;
        }
        if (absDx < touchSlop && absDy < touchSlop) {
            return MoveDecision.WAIT;
        }
        if (absDx >= touchSlop && absDx >= HORIZONTAL_DRAG_SLOPE_RATIO * absDy) {
            return MoveDecision.START_SCRUB;
        }
        return MoveDecision.DISARM_PASS_THROUGH;
    }

    static float computeScrubFraction(float x, float trackLeft, float trackRight) {
        final float span = trackRight - trackLeft;
        if (span <= 0f) {
            return 0f;
        }
        // Video seekbars always run left to right even in RTL interfaces.
        final float raw = (x - trackLeft) / span;
        return Math.max(0f, Math.min(1f, raw));
    }

    static boolean isInVerticalCancelZone(
            float touchY,
            float downY,
            int thumbnailTop,
            int thumbnailBottom,
            int cancelAbovePx,
            int cancelBelowPx,
            int minUpwardTravelPx,
            int minDownwardTravelPx,
            boolean currentlyInCancelZone,
            int hysteresisPx
    ) {
        if (currentlyInCancelZone) {
            final int exitAbovePx = Math.max(0, cancelAbovePx - hysteresisPx);
            final int exitBelowPx = Math.max(0, cancelBelowPx - hysteresisPx);
            return touchY < thumbnailTop - exitAbovePx || touchY > thumbnailBottom + exitBelowPx;
        }
        if (touchY < thumbnailTop - cancelAbovePx && downY - touchY >= minUpwardTravelPx) {
            return true;
        }
        return touchY > thumbnailBottom + cancelBelowPx && touchY - downY >= minDownwardTravelPx;
    }

    static int computeOpenStartSeconds(int selectedSeconds, int durationSeconds) {
        if (selectedSeconds <= 0) {
            return 0;
        }
        if (durationSeconds > 2) {
            return Math.min(selectedSeconds, durationSeconds - 1);
        }
        return selectedSeconds;
    }

    static int parseDurationSeconds(@Nullable CharSequence badgeText) {
        if (badgeText == null) {
            return 0;
        }
        String trimmed = badgeText.toString().trim();
        if (trimmed.isEmpty()) {
            return 0;
        }
        Matcher matcher = DURATION_DIGITS_PATTERN.matcher(trimmed);
        if (!matcher.find()) {
            return 0;
        }
        try {
            final int first = Integer.parseInt(matcher.group(1));
            final int second = Integer.parseInt(matcher.group(2));
            String thirdGroup = matcher.group(3);
            if (thirdGroup != null) {
                final int third = Integer.parseInt(thirdGroup);
                if (second >= 60 || third >= 60) {
                    return 0;
                }
                return first * 3600 + second * 60 + third;
            }
            if (second >= 60) {
                return 0;
            }
            return first * 60 + second;
        } catch (NumberFormatException ex) {
            Logger.printDebug(() -> "Unparseable duration badge: " + trimmed);
            return 0;
        }
    }

    /**
     * @return The selected time, marked as approximate if the level has only the public thumbnails.
     */
    static String formatScrubPosition(@Nullable StoryboardLevel level, int seconds, int duration) {
        if (duration <= 0) {
            return "--:--";
        }
        String time = formatTimestamp(seconds);
        return level != null && level.isStills() ? "≈ " + time : time;
    }

    static String formatTimestamp(int totalSeconds) {
        final int clamped = Math.max(0, totalSeconds);
        final int hours = clamped / 3600;
        final int minutes = (clamped % 3600) / 60;
        final int seconds = clamped % 60;
        return hours > 0
                ? String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
                : String.format(Locale.ROOT, "%d:%02d", minutes, seconds);
    }

    @Nullable
    static StoryboardLevel parseSpec(@Nullable String spec) {
        if (spec == null || spec.isEmpty()) {
            return null;
        }
        String[] parts = spec.split("\\|");
        if (parts.length < 2) {
            return null;
        }
        String baseUrl = parts[0].trim();
        if (baseUrl.isEmpty()) {
            return null;
        }
        try {
            verifyStoryboardImageUri(baseUrl.replace("$L", "0").replace("$N", "M0").replace("$M", "0"));
        } catch (IOException ex) {
            Logger.printDebug(() -> "Rejected storyboard base URL: " + ex.getMessage());
            return null;
        }

        StoryboardLevel best = null;
        for (int i = 1; i < parts.length; i++) {
            String[] fields = parts[i].split("#", -1);
            if (fields.length < 8) {
                continue;
            }
            final int width = parsePositiveInt(fields[0]);
            final int height = parsePositiveInt(fields[1]);
            final int count = parsePositiveInt(fields[2]);
            final int columns = parsePositiveInt(fields[3]);
            final int rows = parsePositiveInt(fields[4]);
            final int intervalMs = parseNonNegativeInt(fields[5]);
            String fileNamePattern = fields[6].trim();
            String sigh = fields[7].trim();
            if (width <= 0 || height <= 0 || count <= 0 || columns <= 0 || rows <= 0
                    || intervalMs < 0 || fileNamePattern.isEmpty() || sigh.isEmpty()) {
                continue;
            }
            StoryboardLevel candidate = new StoryboardLevel(
                    baseUrl, i - 1, width, height, count, columns, rows, intervalMs, fileNamePattern, sigh);
            if (best == null || isBetterLevel(candidate, best)) {
                best = candidate;
            }
        }
        return best;
    }

    private static boolean isBetterLevel(StoryboardLevel candidate, StoryboardLevel current) {
        final boolean candidateMulti = candidate.frameCount > 1;
        final boolean currentMulti = current.frameCount > 1;
        if (candidateMulti != currentMulti) {
            return candidateMulti;
        }
        final long candidateArea = (long) candidate.frameWidth * candidate.frameHeight;
        final long currentArea = (long) current.frameWidth * current.frameHeight;
        if (candidateArea != currentArea) {
            return candidateArea > currentArea;
        }
        return candidate.frameCount >= current.frameCount;
    }

    private static int parsePositiveInt(String value) {
        try {
            final int parsed = Integer.parseInt(value.trim());
            return parsed > 0 ? parsed : -1;
        } catch (NumberFormatException ex) {
            Logger.printDebug(() -> "Invalid positive storyboard integer: " + value);
            return -1;
        }
    }

    private static int parseNonNegativeInt(String value) {
        try {
            final int parsed = Integer.parseInt(value.trim());
            return parsed >= 0 ? parsed : -1;
        } catch (NumberFormatException ex) {
            Logger.printDebug(() -> "Invalid non-negative storyboard integer: " + value);
            return -1;
        }
    }

    static URI verifyStoryboardImageUri(String url) throws IOException {
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException ex) {
            throw new IOException("Invalid storyboard image URI", ex);
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())
                || uri.getRawUserInfo() != null
                || uri.getRawFragment() != null) {
            throw new IOException("Unverified storyboard image destination");
        }
        String host = uri.getHost();
        if (host == null) {
            throw new IOException("Missing storyboard image host");
        }
        String lowerHost = host.toLowerCase(Locale.ROOT);
        if (!isAllowedImageHost(lowerHost)) {
            throw new IOException("Unverified storyboard image host: " + lowerHost);
        }
        return uri;
    }

    private static boolean isAllowedImageHost(String host) {
        return host.equals("ytimg.com") || host.endsWith(".ytimg.com")
                || host.equals("ggpht.com") || host.endsWith(".ggpht.com")
                || host.equals("googleusercontent.com") || host.endsWith(".googleusercontent.com")
                || host.equals("youtube.com") || host.endsWith(".youtube.com");
    }

    private static boolean isExpired(long fetchedAtMs, long ttlMs, long nowMs) {
        final long ageMs = nowMs - fetchedAtMs;
        // The age is negative if the clock was set back.
        return ageMs < 0 || ageMs >= ttlMs;
    }

    @Nullable
    static SpecResult getCachedSpec(String videoId, long nowMs) {
        synchronized (cacheLock) {
            SpecResult cached = specCache.get(videoId);
            if (cached == null) {
                return null;
            }
            final long ttlMs;
            if (!cached.hasStoryboard()) {
                ttlMs = NO_STORYBOARD_TTL_MS;
            } else if (cached.hasOnlyStills()) {
                ttlMs = SPEC_FAILURE_COOLDOWN_MS;
            } else {
                ttlMs = SPEC_TTL_MS;
            }
            if (isExpired(cached.fetchedAtMs, ttlMs, nowMs)) {
                specCache.remove(videoId);
                return null;
            }
            return cached;
        }
    }

    static boolean beginSpecFetch(String videoId, long nowMs) {
        synchronized (cacheLock) {
            Long cooldownUntil = specFailureUntilMs.get(videoId);
            if (cooldownUntil != null) {
                if (nowMs < cooldownUntil) {
                    return false;
                }
                specFailureUntilMs.remove(videoId);
            }
            return inFlightSpecs.add(videoId);
        }
    }

    static boolean isSpecFetchInFlight(String videoId) {
        synchronized (cacheLock) {
            return inFlightSpecs.contains(videoId);
        }
    }

    static void finishSpecFetch(String videoId, @Nullable SpecResult result, long nowMs) {
        synchronized (cacheLock) {
            inFlightSpecs.remove(videoId);
            if (result != null) {
                specFailureUntilMs.remove(videoId);
                specCache.put(videoId, result);
            } else {
                putBoundedCooldown(specFailureUntilMs, videoId, nowMs + SPEC_FAILURE_COOLDOWN_MS);
            }
        }
    }

    @Nullable
    static byte[] getCachedSheet(String sheetUrl) {
        synchronized (cacheLock) {
            return sheetCache.get(sheetUrl);
        }
    }

    static boolean beginSheetFetch(String sheetUrl, long nowMs) {
        synchronized (cacheLock) {
            if (sheetCache.containsKey(sheetUrl)) {
                return false;
            }
            Long cooldownUntil = sheetFailureUntilMs.get(sheetUrl);
            if (cooldownUntil != null) {
                if (nowMs < cooldownUntil) {
                    return false;
                }
                sheetFailureUntilMs.remove(sheetUrl);
            }
            return inFlightSheets.add(sheetUrl);
        }
    }

    static boolean isSheetFetchInFlight(String sheetUrl) {
        synchronized (cacheLock) {
            return inFlightSheets.contains(sheetUrl);
        }
    }

    static void finishSheetFetch(String sheetUrl, @Nullable byte[] bytes, long nowMs) {
        synchronized (cacheLock) {
            inFlightSheets.remove(sheetUrl);
            if (bytes != null && bytes.length > 0 && bytes.length <= MAX_CACHED_SHEET_BYTES) {
                sheetFailureUntilMs.remove(sheetUrl);
                byte[] previous = sheetCache.put(sheetUrl, bytes);
                if (previous != null) {
                    sheetCacheTotalBytes -= previous.length;
                }
                sheetCacheTotalBytes += bytes.length;
                Iterator<Map.Entry<String, byte[]>> iterator = sheetCache.entrySet().iterator();
                while (sheetCacheTotalBytes > MAX_CACHED_SHEET_BYTES && iterator.hasNext()) {
                    Map.Entry<String, byte[]> eldest = iterator.next();
                    sheetCacheTotalBytes -= eldest.getValue().length;
                    iterator.remove();
                }
            } else {
                putBoundedCooldown(sheetFailureUntilMs, sheetUrl, nowMs + SHEET_FAILURE_COOLDOWN_MS);
            }
        }
    }

    @GuardedBy("cacheLock")
    private static void putBoundedCooldown(Map<String, Long> map, String key, long untilMs) {
        map.put(key, untilMs);
        if (map.size() > MAX_COOLDOWN_ENTRIES) {
            Iterator<String> iterator = map.keySet().iterator();
            if (iterator.hasNext()) {
                iterator.next();
                iterator.remove();
            }
        }
    }

    static void clearCachesForTesting() {
        synchronized (cacheLock) {
            specCache.clear();
            sheetCache.clear();
            sheetCacheTotalBytes = 0;
            specFailureUntilMs.clear();
            sheetFailureUntilMs.clear();
            inFlightSpecs.clear();
            inFlightSheets.clear();
        }
    }

    static int getCachedSheetBytesForTesting() {
        synchronized (cacheLock) {
            return sheetCacheTotalBytes;
        }
    }

    /**
     * @return The file with the storyboards of the last videos, or null while incognito.
     */
    @Nullable
    static File getSpecCacheFile() {
        return AuthUtils.isIncognito()
                ? null
                : new File(Utils.getContext().getCacheDir(), SPEC_CACHE_FILE_NAME);
    }

    private static JSONArray readSpecs(File cacheFile) {
        try {
            if (cacheFile.exists()) {
                return new JSONArray(StreamUtils.readText(cacheFile));
            }
        } catch (IOException | JSONException ex) {
            Logger.printException(() -> "readSpecs failure", ex);
        }
        return new JSONArray();
    }

    /**
     * Saves only the storyboard and the duration, and nothing else of the video or the account.
     */
    private static synchronized void saveSpec(@Nullable File cacheFile, String videoId,
                                              JSONObject response, SpecResult result) {
        // Incognito mode can be turned on while the request runs.
        if (cacheFile == null || AuthUtils.isIncognito()
                || result.level == null || !result.level.hasMoreFramesThanStills() || result.durationSeconds <= 0
                || !"OK".equals(getPlayabilityStatus(response))
                || !videoId.equals(JsonUtils.findString(response, "videoDetails", "videoId"))) {
            return;
        }
        try {
            JSONArray saved = new JSONArray().put(new JSONObject()
                    .put("id", videoId)
                    .put("spec", findSpec(response))
                    .put("duration", result.durationSeconds)
                    .put("time", result.fetchedAtMs));
            for (JSONObject entry : JsonUtils.objects(readSpecs(cacheFile))) {
                if (saved.length() == MAX_CACHED_SPECS) {
                    break;
                }
                // Requests can end in another order than they started, so an entry can be newer than this result.
                if (!videoId.equals(entry.optString("id"))
                        && result.fetchedAtMs - entry.optLong("time") < SPEC_TTL_MS) {
                    saved.put(entry);
                }
            }
            AtomicFiles.writeText(cacheFile, saved.toString());
        } catch (IOException | JSONException ex) {
            Logger.printException(() -> "saveSpec failure", ex);
        }
    }

    /**
     * @return The saved storyboard, or null if there is none or if its images are no longer available.
     */
    @Nullable
    private static SpecResult loadSavedSpec(@Nullable File cacheFile, String videoId, long nowMs, float fraction) {
        if (cacheFile == null || AuthUtils.isIncognito()) {
            return null;
        }
        for (JSONObject entry : JsonUtils.objects(readSpecs(cacheFile))) {
            if (!videoId.equals(entry.optString("id"))) {
                continue;
            }
            final long fetchedAtMs = entry.optLong("time");
            final int durationSeconds = entry.optInt("duration");
            StoryboardLevel level = parseSpec(entry.optString("spec"));
            if (level == null || isExpired(fetchedAtMs, SPEC_TTL_MS, nowMs)) {
                return null;
            }

            // The signature of the images can expire earlier, so get the selected image first.
            // It is then also ready to be shown.
            String sheetUrl = level.frameAtFraction(fraction, durationSeconds).sheetUrl();
            if (beginSheetFetch(sheetUrl, nowMs)) {
                byte[] bytes = null;
                try {
                    bytes = fetchSheetNetwork(sheetUrl);
                } catch (IOException ex) {
                    RequestErrors.log("Saved storyboard sheet request", ex);
                } finally {
                    finishSheetFetch(sheetUrl, bytes, System.currentTimeMillis());
                }
            }
            return getCachedSheet(sheetUrl) == null
                    ? null
                    : new SpecResult(level, durationSeconds, List.of(), fetchedAtMs);
        }
        return null;
    }

    /**
     * Fetches storyboard metadata for {@code videoId} using an anonymous InnerTube request.
     * Requests the WEB spec first to unlock L3 (320x180) storyboards, falling back to ANDROID
     * if WEB has no storyboard. If both require a sign in then this uses a storyboard saved earlier,
     * or else the public thumbnails. Must be called off the main thread.
     *
     * @param fraction Selected position in the video from 0 to 1.
     */
    static SpecResult fetchSpecNetwork(String videoId, long nowMs, float fraction) throws IOException, JSONException {
        File cacheFile = getSpecCacheFile();
        Locale locale = safeAppLocale();
        Exception webFailure = null;
        boolean webRequiresLogin = false;
        // Used only if ANDROID has no storyboard either.
        SpecResult webDetails = null;
        try {
            JSONObject response = requestWebPlayer(videoId, locale, nowMs);
            SpecResult result = parsePlayerStoryboardResponse(response, nowMs);
            if (result.hasStoryboard()) {
                saveSpec(cacheFile, videoId, response, result);
                return result;
            }
            String status = getPlayabilityStatus(response);
            webRequiresLogin = LOGIN_REQUIRED_STATUS.equals(status);
            if ("OK".equals(status) && result.durationSeconds() > 0) {
                webDetails = result;
            }
        } catch (IOException | JSONException ex) {
            webFailure = ex;
            Logger.printDebug(() -> "WEB storyboard request fell back to ANDROID: " + ex.getMessage());
        }

        SpecResult androidResult;
        try {
            String androidVersion = safeAppVersion();
            JSONObject response = executePlayerRequest(
                    buildAndroidPayload(videoId, locale, androidVersion),
                    "3",
                    androidVersion,
                    buildUserAgent(androidVersion)
            );
            androidResult = parsePlayerStoryboardResponse(response, nowMs);
            if (androidResult.hasStoryboard()) {
                saveSpec(cacheFile, videoId, response, androidResult);
                return androidResult;
            }
            if (webDetails != null) {
                return webDetails;
            }
            if (!webRequiresLogin || !LOGIN_REQUIRED_STATUS.equals(getPlayabilityStatus(response))) {
                return androidResult;
            }
        } catch (IOException | JSONException ex) {
            if (webDetails != null) {
                RequestErrors.log("ANDROID storyboard request for " + videoId, ex);
                return webDetails;
            }
            if (webFailure != null) {
                ex.addSuppressed(webFailure);
            }
            throw ex;
        }

        // YouTube can require a sign in for public videos too.
        SpecResult saved = loadSavedSpec(cacheFile, videoId, nowMs, fraction);
        return saved != null
                ? saved
                : new SpecResult(StoryboardLevel.ofStills(videoId), androidResult.durationSeconds(),
                        androidResult.chapters(), nowMs);
    }

    /**
     * Asks WEB once more for the storyboard of a video that has only the public thumbnails.
     * Must be called off the main thread.
     *
     * @return The storyboard, or {@code stills} if there still is none.
     */
    static SpecResult refreshStills(String videoId, long nowMs, SpecResult stills) throws IOException, JSONException {
        File cacheFile = getSpecCacheFile();
        JSONObject response = requestWebPlayer(videoId, safeAppLocale(), nowMs);
        SpecResult result = parsePlayerStoryboardResponse(response, nowMs);
        if (result.level == null || !result.level.hasMoreFramesThanStills()) {
            return stills;
        }
        saveSpec(cacheFile, videoId, response, result);
        return result;
    }

    private static JSONObject requestWebPlayer(String videoId, Locale locale, long nowMs)
            throws IOException, JSONException {
        return executePlayerRequest(
                buildWebPayload(videoId, locale, nowMs),
                "1",
                WEB_CLIENT_VERSION,
                WEB_USER_AGENT
        );
    }

    static int computeSignatureTimestamp(long nowMs) {
        final int epochDayMinusOne = (int) (nowMs / MILLIS_PER_DAY) - 1;
        return Math.max(MIN_SIGNATURE_TIMESTAMP_DAYS, epochDayMinusOne);
    }

    private static byte[] buildWebPayload(String videoId, Locale locale, long nowMs) throws JSONException {
        JSONObject client = new JSONObject()
                .put("clientName", "WEB")
                .put("clientVersion", WEB_CLIENT_VERSION);
        RequestLocale.put(client, locale);
        JSONObject contentPlaybackContext = new JSONObject()
                .put("signatureTimestamp", computeSignatureTimestamp(nowMs));
        return new JSONObject()
                .put("context", new JSONObject().put("client", client))
                .put("playbackContext", new JSONObject().put("contentPlaybackContext", contentPlaybackContext))
                .put("videoId", videoId)
                .toString()
                .getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] buildAndroidPayload(String videoId, Locale locale, String clientVersion) throws JSONException {
        final int sdkInt = Build.VERSION.SDK_INT > 0 ? Build.VERSION.SDK_INT : 34;
        JSONObject client = new JSONObject()
                .put("clientName", "ANDROID")
                .put("clientVersion", clientVersion)
                .put("androidSdkVersion", sdkInt);
        RequestLocale.put(client, locale);
        return new JSONObject()
                .put("context", new JSONObject().put("client", client))
                .put("videoId", videoId)
                .toString()
                .getBytes(StandardCharsets.UTF_8);
    }

    private static JSONObject executePlayerRequest(
            byte[] payload,
            String clientNameId,
            String clientVersion,
            String userAgent
    ) throws IOException, JSONException {
        HttpURLConnection connection = Requester.openConnection(PLAYER_STORYBOARD_URL);
        // For the same public video YouTube can require a sign in over IPv6, but not over IPv4.
        PreferIpv4SocketFactory.apply(connection);
        connection.setRequestMethod("POST");
        connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
        connection.setReadTimeout(READ_TIMEOUT_MS);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setRequestProperty("User-Agent", userAgent);
        connection.setRequestProperty("X-YouTube-Client-Name", clientNameId);
        connection.setRequestProperty("X-YouTube-Client-Version", clientVersion);
        connection.setDoOutput(true);

        try {
            Requester.writeBody(connection, payload);
            final int status = connection.getResponseCode();
            if (status != Requester.HTTP_STATUS_CODE_SUCCESS) {
                closeQuietly(connection.getErrorStream());
                throw new IOException("Storyboard player response code: " + status);
            }
            byte[] responseBytes = readBoundedBytes(connection.getInputStream(), MAX_SPEC_RESPONSE_BYTES);
            return new JSONObject(new String(responseBytes, StandardCharsets.UTF_8));
        } finally {
            connection.disconnect();
        }
    }

    @Nullable
    private static String getPlayabilityStatus(JSONObject response) {
        return JsonUtils.findString(response, "playabilityStatus", "status");
    }

    @Nullable
    private static String findSpec(JSONObject response) {
        return JsonUtils.findString(response, "storyboards", "playerStoryboardSpecRenderer", "spec");
    }

    static SpecResult parsePlayerStoryboardResponse(JSONObject response, long nowMs) {
        int durationSeconds = 0;
        String shortDescription = null;
        JSONObject videoDetails = response.optJSONObject("videoDetails");
        if (videoDetails != null) {
            durationSeconds = Math.max(0, parseNonNegativeInt(videoDetails.optString("lengthSeconds", "0")));
            shortDescription = videoDetails.optString("shortDescription", null);
        }
        List<Chapter> chapters = parseChapters(shortDescription, durationSeconds);
        return new SpecResult(parseSpec(findSpec(response)), durationSeconds, chapters, nowMs);
    }

    static List<Chapter> parseChapters(@Nullable String shortDescription, int durationSeconds) {
        if (shortDescription == null || shortDescription.isEmpty()) {
            return List.of();
        }
        List<Chapter> chapters = new ArrayList<>();
        int lastStartSeconds = -1;
        String[] lines = shortDescription.split("\\r?\\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.indexOf(':') < 0) {
                continue;
            }
            String timeToken = null;
            String rawTitle = null;
            Matcher leading = CHAPTER_LEADING_TIME_PATTERN.matcher(trimmed);
            if (leading.matches()) {
                timeToken = leading.group(1) != null ? leading.group(1) : leading.group(2);
                rawTitle = leading.group(3);
            } else {
                Matcher trailing = CHAPTER_TRAILING_TIME_PATTERN.matcher(trimmed);
                if (trailing.matches()) {
                    rawTitle = trailing.group(1);
                    timeToken = trailing.group(2) != null ? trailing.group(2) : trailing.group(3);
                }
            }
            if (timeToken == null || rawTitle == null) {
                continue;
            }
            final boolean zeroTime = isZeroTimestamp(timeToken);
            final int startSeconds = zeroTime ? 0 : parseDurationSeconds(timeToken);
            if (startSeconds == 0 && !zeroTime) {
                continue;
            }
            if (chapters.isEmpty()) {
                if (startSeconds != 0) {
                    continue;
                }
            } else if (startSeconds <= lastStartSeconds) {
                continue;
            }
            if (durationSeconds > 0 && startSeconds >= durationSeconds) {
                continue;
            }
            String cleanedTitle = cleanChapterTitle(rawTitle);
            if (cleanedTitle.isEmpty()) {
                continue;
            }
            chapters.add(new Chapter(startSeconds, cleanedTitle));
            lastStartSeconds = startSeconds;
        }
        return chapters.size() >= 2 ? List.copyOf(chapters) : List.of();
    }

    private static boolean isZeroTimestamp(String token) {
        return "0:00".equals(token)
                || "00:00".equals(token)
                || "0:00:00".equals(token)
                || "00:00:00".equals(token);
    }

    private static String cleanChapterTitle(String rawTitle) {
        String title = rawTitle.trim()
                .replaceAll("^[-–—:：|｜/／・\\s]+", "")
                .replaceAll("[-–—:：|｜/／・\\s]+$", "")
                .replaceAll("\\s+", " ")
                .trim();
        if (title.isEmpty()) {
            return "";
        }
        String lower = title.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return "";
        }
        if (DURATION_DIGITS_PATTERN.matcher(title).matches()) {
            return "";
        }
        return title;
    }

    static int findChapterIndex(List<Chapter> chapters, int selectedSeconds) {
        if (chapters.isEmpty()) {
            return -1;
        }
        final int clamped = Math.max(0, selectedSeconds);
        for (int i = chapters.size() - 1; i >= 0; i--) {
            if (clamped >= chapters.get(i).startSeconds()) {
                return i;
            }
        }
        return 0;
    }

    /**
     * Fetches a storyboard mosaic sheet over HTTPS from a verified YouTube image host.
     * Must be called off the main thread.
     */
    static byte[] fetchSheetNetwork(String sheetUrl) throws IOException {
        verifyStoryboardImageUri(sheetUrl);
        HttpURLConnection connection = Requester.openConnection(sheetUrl);
        connection.setRequestMethod("GET");
        connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
        connection.setReadTimeout(READ_TIMEOUT_MS);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("User-Agent", buildUserAgent(safeAppVersion()));
        try {
            final int status = connection.getResponseCode();
            if (status != Requester.HTTP_STATUS_CODE_SUCCESS) {
                closeQuietly(connection.getErrorStream());
                throw new IOException("Storyboard sheet response code: " + status);
            }
            return readBoundedBytes(connection.getInputStream(), MAX_SHEET_RESPONSE_BYTES);
        } finally {
            connection.disconnect();
        }
    }

    private static byte[] readBoundedBytes(InputStream inputStream, int maxBytes) throws IOException {
        try (InputStream input = inputStream) {
            return StreamUtils.readBytes(input, maxBytes);
        }
    }

    private static void closeQuietly(@Nullable InputStream stream) {
        if (stream != null) {
            try {
                stream.close();
            } catch (IOException ex) {
                Logger.printDebug(() -> "Failed to close storyboard error stream: " + ex.getMessage());
            }
        }
    }

    private static String safeAppVersion() {
        try {
            String version = Utils.getAppVersionName();
            if (version != null && !version.isEmpty()) {
                return version;
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "Falling back to default client version: " + ex);
        }
        return FALLBACK_CLIENT_VERSION;
    }

    private static Locale safeAppLocale() {
        try {
            return Requester.getAppLocale();
        } catch (Exception ex) {
            Logger.printDebug(() -> "Falling back to default locale: " + ex);
            return Locale.getDefault();
        }
    }

    private static String buildUserAgent(String clientVersion) {
        String release = Build.VERSION.RELEASE;
        if (release == null || release.isEmpty()) {
            release = "14";
        }
        return "com.google.android.youtube/" + clientVersion + " (Linux; U; Android " + release + ") gzip";
    }
}
