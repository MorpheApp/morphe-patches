/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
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

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.Socket;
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

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocketFactory;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.shared.innertube.utils.RequestLocale;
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
    static final int MAX_CACHED_SHEET_BYTES = 2 * 1024 * 1024;
    private static final long NO_STORYBOARD_TTL_MS = 5 * 60 * 1000L;
    static final long SPEC_FAILURE_COOLDOWN_MS = 15_000L;
    static final long SHEET_FAILURE_COOLDOWN_MS = 10_000L;
    private static final int MAX_COOLDOWN_ENTRIES = 64;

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
        // Public stills are separate, unsigned thumbnails, not time-accurate storyboard frames.
        boolean isSampled() {
            return sigh == null;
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
            if (isSampled()) {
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
            if (isSampled() || totalSheets <= 1) {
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

        boolean shouldRefresh(@Nullable SpecResult previous) {
            return previous == null && level != null && level.isSampled();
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

    static String formatScrubPosition(@Nullable StoryboardLevel level, int seconds, int duration) {
        if (duration <= 0) {
            return "--:--";
        }
        String time = formatTimestamp(seconds);
        return level != null && level.isSampled() ? "≈ " + time : time;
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

    @Nullable
    static SpecResult getCachedSpec(String videoId, long nowMs) {
        synchronized (cacheLock) {
            SpecResult cached = specCache.get(videoId);
            if (cached == null) {
                return null;
            }
            long age = nowMs - cached.fetchedAtMs;
            if (age < 0 || age >= SPEC_TTL_MS || (cached.level == null ? age > NO_STORYBOARD_TTL_MS
                    : cached.level.isSampled() && age >= SPEC_FAILURE_COOLDOWN_MS)) {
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
            } else if (bytes == null) {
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

    // Store only public storyboard specs, never titles, descriptions or account data.
    // This runs on the spec worker, outside the lock used by touch events.
    private static JSONArray readSpecs(File file) {
        if (file.isFile() && file.length() <= MAX_SPEC_RESPONSE_BYTES) {
            try {
                return new JSONArray(StreamUtils.readText(file));
            } catch (IOException | JSONException ex) {
                Logger.printDebug(() -> "Unreadable storyboard cache: " + ex);
            }
        }
        return new JSONArray();
    }

    private static synchronized void rememberSpec(File file, String videoId, JSONObject response, SpecResult result) {
        if (!videoId.equals(JsonUtils.findString(response, "videoDetails", "videoId")) || result.durationSeconds <= 0
                || result.level == null || result.level.frameCount <= 3 || AuthUtils.isIncognito()) return;
        try {
            String spec = JsonUtils.findString(response, "storyboards", "playerStoryboardSpecRenderer", "spec");
            JSONArray saved = new JSONArray().put(new JSONObject().put("id", videoId).put("spec", spec)
                    .put("duration", result.durationSeconds).put("time", result.fetchedAtMs));
            for (JSONObject entry : JsonUtils.objects(readSpecs(file))) {
                if (saved.length() == MAX_CACHED_SPECS) break;
                if (videoId.equals(entry.optString("id"))) continue;
                // Requests are timestamped at start and may finish out of order.
                if (result.fetchedAtMs - entry.optLong("time") < SPEC_TTL_MS) saved.put(entry);
            }
            AtomicFiles.writeText(file, saved.toString());
        } catch (IOException | JSONException ex) {
            Logger.printDebug(() -> "Could not cache storyboard: " + ex);
        }
    }

    @Nullable
    private static SpecResult recoverSpec(File file, String videoId, long nowMs, float fraction) {
        for (JSONObject entry : JsonUtils.objects(readSpecs(file))) {
            if (!videoId.equals(entry.optString("id"))) continue;
            long time = entry.optLong("time");
            int duration = entry.optInt("duration");
            if (time > nowMs || nowMs - time >= SPEC_TTL_MS || duration <= 0) return null;
            StoryboardLevel level = parseSpec(entry.optString("spec"));
            if (level == null || level.frameCount <= 3) return null;

            // A saved URL can expire independently. Check the selected sheet before
            // replacing the three stills and reuse its bytes for the first draw.
            long total = duration * 1000L;
            String url = level.frameAt(Math.round(fraction * total), total).sheetUrl();
            if (beginSheetFetch(url, nowMs)) {
                byte[] bytes = null;
                try {
                    bytes = fetchSheetNetwork(url);
                } catch (IOException ex) {
                    Logger.printDebug(() -> "Saved storyboard unavailable: " + ex.getMessage());
                } finally {
                    finishSheetFetch(url, bytes, nowMs);
                }
            }
            return getCachedSheet(url) == null ? null : new SpecResult(level, duration, List.of(), time);
        }
        return null;
    }

    /**
     * Fetches storyboard metadata for {@code videoId} using an anonymous InnerTube request.
     * Requests the WEB spec first to unlock L3 (320x180) storyboards, falling back to ANDROID
     * if WEB has no frames. Must be called off the main thread.
     */
    static SpecResult fetchSpecNetwork(String videoId, long nowMs) throws IOException, JSONException {
        return fetchSpecNetwork(videoId, nowMs, null, 0);
    }

    static SpecResult fetchSpecNetwork(String videoId, long nowMs, @Nullable File cacheDir, float fraction)
            throws IOException, JSONException {
        return fetchSpecNetwork(videoId, nowMs, cacheDir, fraction, null);
    }

    // During a continuing hold, make just one more WEB request. A failed
    // refresh must leave the visible stills and their original expiry intact.
    static SpecResult fetchSpecNetwork(String videoId, long nowMs, @Nullable File cacheDir, float fraction,
                                       @Nullable SpecResult stillsToRefresh) throws IOException, JSONException {
        File cache = cacheDir == null || AuthUtils.isIncognito() || !VideoInformation.isVideoId(videoId)
                ? null : new File(cacheDir, "feed_storyboards.json");
        Locale locale = safeAppLocale();
        Exception webFailure = null;
        boolean webLoginRequired = false;
        SpecResult webDetails = null;
        try {
            JSONObject webResponse = executePlayerRequest(
                    buildWebPayload(videoId, locale, nowMs),
                    "1",
                    WEB_CLIENT_VERSION,
                    WEB_USER_AGENT
            );
            SpecResult webResult = parsePlayerStoryboardResponse(webResponse, nowMs);
            String status = playabilityStatus(webResponse);
            webLoginRequired = "LOGIN_REQUIRED".equals(status);
            if (stillsToRefresh != null && (!"OK".equals(status) || webResult.level == null
                    || webResult.level.frameCount <= 3)) return stillsToRefresh;
            if (webResult.hasStoryboard()) {
                if (cache != null && "OK".equals(status)) rememberSpec(cache, videoId, webResponse, webResult);
                return webResult;
            }
            if ("OK".equals(status) && webResult.durationSeconds > 0) webDetails = webResult;
        } catch (IOException | JSONException ex) {
            if (stillsToRefresh != null) return stillsToRefresh;
            webFailure = ex;
            Logger.printDebug(() -> "WEB storyboard request fell back to ANDROID: " + ex.getMessage());
        }

        try {
            String androidVersion = safeAppVersion();
            JSONObject androidResponse = executePlayerRequest(
                    buildAndroidPayload(videoId, locale, androidVersion),
                    "3",
                    androidVersion,
                    buildUserAgent(androidVersion)
            );
            SpecResult result = parsePlayerStoryboardResponse(androidResponse, nowMs);
            if (webDetails != null && !result.hasStoryboard()) return webDetails;
            if (cache != null && "OK".equals(playabilityStatus(androidResponse))) {
                rememberSpec(cache, videoId, androidResponse, result);
            }
            if (webLoginRequired && !result.hasStoryboard()
                    && "LOGIN_REQUIRED".equals(playabilityStatus(androidResponse))
                    && VideoInformation.isVideoId(videoId)) {
                if (cache != null && !AuthUtils.isIncognito()) {
                    SpecResult recovered = recoverSpec(cache, videoId, nowMs, fraction);
                    if (recovered != null) return recovered;
                }
                // Both anonymous clients can be asked to sign in even for public videos.
                // Use only the three public stills until the next metadata retry.
                StoryboardLevel stills = new StoryboardLevel("https://i.ytimg.com/vi/" + videoId + "/mq",
                        0, 320, 180, 3, 1, 1, 0, "", null);
                return new SpecResult(stills, result.durationSeconds(), result.chapters(), nowMs);
            }
            return result;
        } catch (IOException | JSONException ex) {
            if (webDetails != null) return webDetails;
            if (webFailure != null) {
                ex.addSuppressed(webFailure);
            }
            throw ex;
        }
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
        // Both anonymous metadata clients can lose storyboards on IPv6.
        // Leave image downloads and all proxy transports on their original route.
        if (connection instanceof HttpsURLConnection https
                && !https.usingProxy() && isDirect(ProxySelector.getDefault())) {
            https.setSSLSocketFactory(new StoryboardSocketFactory(https.getSSLSocketFactory()));
        }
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

    static boolean isDirect(@Nullable ProxySelector selector) {
        return selector == null || List.of(Proxy.NO_PROXY).equals(selector.select(URI.create(PLAYER_STORYBOARD_URL)));
    }

    // Some dual-stack networks only return the full storyboard on IPv4.
    // Android connects TCP before wrapping it in TLS. Keep that connection available
    // until IPv4 connects, and leave TLS and hostname verification to the platform.
    static class StoryboardSocketFactory extends SSLSocketFactory {
        private final SSLSocketFactory delegate;

        StoryboardSocketFactory(SSLSocketFactory delegate) {
            this.delegate = delegate;
        }

        // Android keys pooled HTTPS connections by the TLS factory. Keep this
        // route separate from normal requests, but reuse it across thumbnails.
        @Override public boolean equals(Object obj) {
            return obj instanceof StoryboardSocketFactory other && getClass() == other.getClass()
                    && delegate == other.delegate;
        }

        @Override public int hashCode() {
            return System.identityHashCode(delegate);
        }

        InetAddress[] resolve(String host) throws IOException {
            return InetAddress.getAllByName(host);
        }

        @Nullable
        static Inet4Address alternate(InetAddress peer, InetAddress[] addresses) {
            Inet4Address ipv4 = null;
            boolean direct = false;
            for (InetAddress address : addresses) {
                if (address.equals(peer)) direct = true;
                if (ipv4 == null && address instanceof Inet4Address v4) ipv4 = v4;
            }
            return direct ? ipv4 : null;
        }

        @Override
        public Socket createSocket(Socket socket, String host, int port, boolean autoClose) throws IOException {
            if (autoClose && socket.getInetAddress() instanceof Inet6Address peer && socket.getPort() == port) {
                Socket other = new Socket();
                try {
                    Inet4Address ipv4 = alternate(peer, resolve(host));
                    if (ipv4 != null) {
                        other.connect(new InetSocketAddress(ipv4, port), 1500);
                        other.setSoTimeout(socket.getSoTimeout());
                        Socket tls = delegate.createSocket(other, host, port, true);
                        closeQuietly(socket);
                        return tls;
                    }
                } catch (IOException ex) {
                    Logger.printDebug(() -> "Storyboard IPv4 unavailable: " + ex.getMessage());
                }
                closeQuietly(other);
            }
            return delegate.createSocket(socket, host, port, autoClose);
        }

        @Override public String[] getDefaultCipherSuites() { return delegate.getDefaultCipherSuites(); }
        @Override public String[] getSupportedCipherSuites() { return delegate.getSupportedCipherSuites(); }
        @Override public Socket createSocket() throws IOException { return delegate.createSocket(); }
        @Override public Socket createSocket(String host, int port) throws IOException {
            return delegate.createSocket(host, port);
        }
        @Override public Socket createSocket(String host, int port, InetAddress local, int localPort) throws IOException {
            return delegate.createSocket(host, port, local, localPort);
        }
        @Override public Socket createSocket(InetAddress host, int port) throws IOException {
            return delegate.createSocket(host, port);
        }
        @Override public Socket createSocket(InetAddress host, int port, InetAddress local, int localPort) throws IOException {
            return delegate.createSocket(host, port, local, localPort);
        }
    }

    private static String playabilityStatus(JSONObject response) {
        JSONObject playability = response.optJSONObject("playabilityStatus");
        return playability == null ? "" : playability.optString("status");
    }

    static SpecResult parsePlayerStoryboardResponse(JSONObject response, long nowMs) {
        int durationSeconds = 0;
        String shortDescription = null;
        JSONObject videoDetails = response.optJSONObject("videoDetails");
        if (videoDetails != null) {
            durationSeconds = Math.max(0, parseNonNegativeInt(videoDetails.optString("lengthSeconds", "0")));
            shortDescription = videoDetails.optString("shortDescription", null);
        }
        String spec = JsonUtils.findString(response, "storyboards", "playerStoryboardSpecRenderer", "spec");
        List<Chapter> chapters = parseChapters(shortDescription, durationSeconds);
        return new SpecResult(parseSpec(spec), durationSeconds, chapters, nowMs);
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

    private static void closeQuietly(@Nullable Closeable stream) {
        if (stream != null) {
            try {
                stream.close();
            } catch (IOException ex) {
                Logger.printDebug(() -> "Failed to close storyboard resource: " + ex.getMessage());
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
