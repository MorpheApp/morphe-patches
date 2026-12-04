/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.patches.VideoFormat;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy.Bounds;
import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy.CompactFit;
import app.morphe.extension.youtube.shared.PlayerType;

/** Debug-only playback events. Caption text and URLs are excluded. */
@SuppressWarnings("unused") // Called from native patches.
public final class CaptionPlaybackTrace {
    private static final boolean ENABLED = Logger.isDebugEnabled();
    private static final Map<String, Sample> samples = ENABLED ? new HashMap<>() : Map.of();
    private static final int MAX_EVENTS_PER_STAGE = 64;

    private record Sample(String details, int count) {}

    private CaptionPlaybackTrace() {}

    public static boolean enabled() {
        return ENABLED;
    }

    private static synchronized void log(String stage, String details) {
        Sample previous = samples.get(stage);
        int count = previous == null ? 0 : previous.count;
        if (count >= MAX_EVENTS_PER_STAGE || previous != null && previous.details.equals(details)) return;
        samples.put(stage, new Sample(details, count + 1));
        Logger.printDebug(() -> "CP " + stage + " at=" + SystemClock.uptimeMillis() + " " + details);
    }

    private static String context() {
        return "video=" + VideoInformation.getVideoId() + " type=" + PlayerType.getCurrent();
    }

    static void playerState() {
        if (ENABLED) log("player", context() + " compact=" + CaptionViewportPatch.isCompactCaptionViewport());
    }

    static void legacyGate(Enum<?> type, boolean pipOverride) {
        if (ENABLED) log("gate-legacy", context() + " overlayType=" + type + " pipOverride=" + pipOverride);
    }

    private static boolean traceMiniplayer() {
        if (!ENABLED) return false;
        PlayerType player = PlayerType.getCurrent();
        return player == PlayerType.WATCH_WHILE_MINIMIZED
                || player == PlayerType.WATCH_WHILE_SLIDING_MINIMIZED_MAXIMIZED;
    }

    static void miniplayerGate(View overlay, boolean nativeAllowed, boolean allowed) {
        if (traceMiniplayer()) log("mini-gate", context() + " nativeAllowed=" + nativeAllowed
                + " allowed=" + allowed + " " + overlayState(overlay));
    }

    private static String overlayState(View overlay) {
        var parent = overlay.getParent();
        return "overlay=" + CaptionWidthTrace.id(overlay) + " " + geometry(overlay)
                + " attached=" + overlay.isAttachedToWindow() + " shown=" + overlay.isShown()
                + " visibility=" + overlay.getVisibility()
                + " parent=" + (parent instanceof View view ? view.getClass().getSimpleName() + "/"
                    + view.getWidth() + "x" + view.getHeight() + "/visibility=" + view.getVisibility() : "none");
    }

    static void viewportLayout(ViewGroup view) {
        int visibleWindows = 0;
        for (int i = 0; i < view.getChildCount(); i++) {
            View child = view.getChildAt(i);
            if (child instanceof StableCaptionBlocks.Window && child.getVisibility() == View.VISIBLE) visibleWindows++;
        }
        log("layout", context() + " viewport=" + CaptionWidthTrace.id(view) + " " + geometry(view)
                + " shown=" + view.isShown() + " visibility=" + view.getVisibility()
                + " windowVisibility=" + view.getWindowVisibility()
                + " activeWindows=" + visibleWindows + '/' + view.getChildCount());
    }

    static void draw(View view, String path) {
        if (!ENABLED) return;
        log("draw-" + path, context() + " " + geometry(view)
                + " shown=" + view.isShown() + " alpha=" + view.getAlpha());
    }

    static void compactFit(ViewGroup view, Bounds group, Bounds area, CompactFit fit) {
        log("fit", context() + " viewport=" + CaptionWidthTrace.id(view) + " group=" + group
                + " area=" + area + " scale=" + fit.scale());
    }

    private static String geometry(View view) {
        return "measured=" + view.getMeasuredWidth() + 'x' + view.getMeasuredHeight()
                + " layout=" + view.getLeft() + ',' + view.getTop() + '+' + view.getWidth() + 'x' + view.getHeight();
    }

    static void ccSelection(PreferredCaptionLanguagePatch.CaptionTrackInterface track, String reason) {
        if (!ENABLED) return;
        log("cc-track", context() + " language=" + token(track == null ? null : track.patch_getLanguageCode())
                + " track=" + token(track == null ? null : track.patch_getVssId()) + " reason=" + reason);
    }

    static void ccMemory(String source, String state, boolean shorts) {
        if (ENABLED) log("cc-memory", context() + " source=" + source
                + " scope=" + (shorts ? "shorts" : "video") + " value=" + state);
    }

    static void ccDecision(String stage, String mode, boolean nativeValue, boolean value) {
        log(stage, context() + " mode=" + mode + " native=" + nativeValue + " decision=" + value);
    }

    static void ccDubLookup(Object manager, String result) {
        if (ENABLED) log("cc-dub-lookup", context() + " manager=" + CaptionWidthTrace.id(manager)
                + " result=" + result);
    }

    static void ccNativeSelection(Object manager, int reason, boolean bound, boolean hasTrack) {
        if (ENABLED) log("cc-native-selection", context() + " manager=" + CaptionWidthTrace.id(manager)
                + " reason=" + reason + " sessionBound=" + bound + " trackPresent=" + hasTrack);
    }

    static void ccNativeClear(Object manager) {
        if (ENABLED) log("cc-native-clear", context() + " manager=" + CaptionWidthTrace.id(manager)
                + " discardedAutomaticSelection=true");
    }

    static void audioCatalog(List<VideoFormat.FormatInterface> formats,
                             CaptionOriginalLanguage.Resolution original) {
        TreeSet<String> ids = new TreeSet<>();
        for (Object item : formats) {
            if (!(item instanceof CaptionOriginalLanguage.Format format)) continue;
            String id = token(format.patch_getCaptionAudioTrackId());
            if (!id.equals("?")) ids.add(id);
            if (ids.size() >= 16) break;
        }
        log("audio-catalog", "original=" + original.language()
                + " evidence=" + original.evidence() + " tracks=" + ids);
    }

    static void audioFormat(boolean owned, String id) {
        if (ENABLED) log("audio-format", "sessionBound=" + owned + " " + context() + " track=" + token(id));
    }

    static void audioAccepted(boolean owned, @Nullable String track, boolean sabr) {
        if (ENABLED) log("audio-accepted", "source=audio-track-write owner=active-media-period sessionBound=" + owned
                + " path=" + (sabr ? "sabr" : "direct")
                + " identity=" + (track == null ? "unresolved" : track.isEmpty() ? "unlabelled" : "labelled")
                + " " + context() + " track=" + token(track));
    }

    public static void audioOwnerUnavailable(int reason) {
        if (!ENABLED) return;
        String stage = switch (reason) {
            case 0 -> "timeline-absent";
            case 1 -> "period-absent";
            case 2 -> "period-outside-timeline";
            case 3 -> "window-owner-absent";
            case 4 -> "playback-nonce-absent";
            default -> "timeline-lookup-failed";
        };
        log("audio-owner", "status=" + stage + " " + context());
    }

    static String token(String value) {
        if (value == null || value.isEmpty() || value.length() > 64) return "?";
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (!(ch >= 'a' && ch <= 'z' || ch >= 'A' && ch <= 'Z' || ch >= '0' && ch <= '9'
                    || ch == '.' || ch == '_' || ch == '-')) return "?";
        }
        return value;
    }
}
