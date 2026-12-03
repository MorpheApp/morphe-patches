/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.os.Build;
import android.text.StaticLayout;
import android.text.TextPaint;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.shared.Logger;

/** Local diagnostic build. Captures geometry and span identity without logging caption text. */
public final class CaptionWidthTrace {
    private static final boolean ENABLED = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && Logger.isDebugEnabled();
    private static final Map<String, Set<String>> samples = ENABLED ? new HashMap<>() : Map.of();

    private static final ThreadLocal<String> parseRequest = ENABLED ? new ThreadLocal<>() : null;

    private CaptionWidthTrace() {}

    static void parser(Object request, String path,
                       PreferredCaptionLanguagePatch.CaptionTrackInterface track) {
        if (!(request instanceof TranslatedCaptionPensPatch.CaptionRequestInterface)) {
            parseRequest.remove();
            return;
        }
        parseRequest.set(id(request));
        log("diag-parser", "request=" + id(request) + " path=" + path + " " + track(track));
    }

    static String parserRequest() {
        String request = parseRequest.get();
        return request == null ? "none" : request;
    }

    static void timeline(Object timeline, StableCaptionBlocks.State state, boolean transferred) {
        log("diag-timeline", "request=" + parserRequest() + " timeline=" + id(timeline)
                + " state=" + id(state) + " transferred=" + transferred
                + " policy=" + (state != null && state.policy != null)
                + " captured=" + (state != null && state.captured != null));
        parseRequest.remove();
    }

    static String track(PreferredCaptionLanguagePatch.CaptionTrackInterface track) {
        try {
            return "track=" + CaptionPlaybackTrace.token(track == null ? null : track.patch_getVssId())
                    + " language=" + CaptionPlaybackTrace.token(track == null ? null : track.patch_getLanguageCode());
        } catch (RuntimeException | LinkageError ex) {
            Logger.printDebug(() -> "Could not read caption track: " + ex);
            return "track=?";
        }
    }

    static void route(Object context, String path, String target,
                      PreferredCaptionLanguagePatch.CaptionTrackInterface track) {
        if (ENABLED) log("diag-route", "owner=" + id(context) + " path=" + path
                + " target=" + CaptionPlaybackTrace.token(target) + " " + track(track));
    }


    static boolean enabled() {
        return ENABLED;
    }

    static String id(Object object) {
        return Integer.toHexString(System.identityHashCode(object));
    }

    static synchronized boolean reserve(String stage, String key) {
        if (!ENABLED) return false;
        Set<String> seen = samples.computeIfAbsent(stage, ignored -> new HashSet<>());
        return seen.size() < 32 && seen.add(key);
    }

    static void log(String stage, String details) {
        if (reserve(stage, details)) {
            long time = android.os.SystemClock.uptimeMillis();
            Logger.printDebug(() -> "CW " + stage + " at=" + time + " " + details);
        }
    }

    static String metrics(TextPaint paint) {
        return "font:" + id(paint.getTypeface()) + "/px:" + paint.getTextSize()
                + "/scale:" + paint.getTextScaleX() + "/skew:" + paint.getTextSkewX()
                + "/spacing:" + paint.getLetterSpacing() + "/shift:" + paint.baselineShift;
    }

    static String lines(StaticLayout layout) {
        if (layout == null) return "layout=null";
        StringBuilder result = new StringBuilder("layout=").append(layout.getWidth())
                .append(" lines=").append(layout.getLineCount()).append(" extents=");
        for (int i = 0; i < Math.min(3, layout.getLineCount()); i++) {
            if (i != 0) result.append(',');
            result.append(Math.round(layout.getLineLeft(i))).append(':')
                    .append(Math.round(layout.getLineRight(i))).append('/')
                    .append(Math.round(layout.getLineMax(i)));
        }
        return result.toString();
    }

}
