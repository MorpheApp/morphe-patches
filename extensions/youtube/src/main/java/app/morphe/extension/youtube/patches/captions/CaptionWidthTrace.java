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

import androidx.annotation.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.shared.Logger;

/** Local diagnostic build. Captures geometry and span identity without logging caption text. */
public final class CaptionWidthTrace {
    private static final boolean ENABLED = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && Logger.isDebugEnabled();
    private static final Map<String, Set<String>> samples = ENABLED ? new HashMap<>() : Map.of();

    @Nullable
    private static final ThreadLocal<String> parseRequest = ENABLED ? new ThreadLocal<>() : null;

    private CaptionWidthTrace() {}

    static void parser(@Nullable Object request, String path, @Nullable Object track) {
        if (request == null) {
            parseRequest.remove();
            return;
        }
        String id = id(request);
        parseRequest.set(id);
        log("diag-parser", "request=" + id + " path=" + path + " track=" + id(track));
    }

    static String parserRequest() {
        String request = parseRequest.get();
        return request == null ? "none" : request;
    }

    static void timeline(Object timeline, @Nullable Object state, boolean transferred, boolean policy, boolean captured) {
        log("diag-timeline", "request=" + parserRequest() + " timeline=" + id(timeline)
                + " state=" + id(state) + " transferred=" + transferred + " policy=" + policy + " captured=" + captured);
        parseRequest.remove();
    }

    static synchronized void beginVideo() {
        samples.clear();
    }

    static void route(Object owner, String path, String target, Object track) {
        if (ENABLED) log("diag-route", "owner=" + id(owner) + " path=" + path
                + " target=" + token(target) + " track=" + id(track));
    }

    static String token(@Nullable String value) {
        if (value == null || value.isEmpty() || value.length() > 64) return "?";
        for (int i = 0; i < value.length(); i++) {
            final char ch = value.charAt(i);
            if (!(ch >= 'a' && ch <= 'z' || ch >= 'A' && ch <= 'Z' || ch >= '0' && ch <= '9'
                    || ch == '.' || ch == '_' || ch == '-')) return "?";
        }
        return value;
    }

    static boolean enabled() {
        return ENABLED;
    }

    static String id(@Nullable Object object) {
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

    static String lines(@Nullable StaticLayout layout) {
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
