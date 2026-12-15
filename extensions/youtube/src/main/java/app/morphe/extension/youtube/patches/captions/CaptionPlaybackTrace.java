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
import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.shared.PlayerType;

/** Debug-only playback events. Caption text and URLs are excluded. */
@SuppressWarnings("unused") // Called from native patches.
public final class CaptionPlaybackTrace {
    private static final boolean ENABLED = Logger.isDebugEnabled();
    private static final Map<String, Sample> samples = ENABLED ? new HashMap<>() : Map.of();
    private static final int MAX_EVENTS_PER_STAGE = 64;

    private static volatile int generation;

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
        return "generation=" + generation + " type=" + PlayerType.getCurrent();
    }

    static synchronized void beginVideo() {
        samples.clear();
        generation++;
    }

    static void playerState(boolean compact) {
        if (ENABLED) log("player", context() + " compact=" + compact);
    }

    static void miniplayerGate(Enum<?> layout, boolean nativeAllowed, boolean allowed) {
        if (ENABLED) log("mini-gate", context() + " layout=" + layout.name()
                + " nativeAllowed=" + nativeAllowed + " allowed=" + allowed);
    }

    static void viewportLayout(ViewGroup view) {
        log("layout", context() + " viewport=" + CaptionWidthTrace.id(view) + " " + geometry(view)
                + " shown=" + view.isShown() + " visibility=" + view.getVisibility()
                + " windowVisibility=" + view.getWindowVisibility()
                + " children=" + view.getChildCount());
    }

    private static String geometry(View view) {
        return "measured=" + view.getMeasuredWidth() + 'x' + view.getMeasuredHeight()
                + " layout=" + view.getLeft() + ',' + view.getTop() + '+' + view.getWidth() + 'x' + view.getHeight();
    }

    static void ccSelection(Object track, String reason) {
        if (ENABLED) log("cc-track", context() + " track=" + CaptionWidthTrace.id(track) + " reason=" + reason);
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

    static void audioCatalog(int formats, @Nullable String original, Enum<?> evidence) {
        log("audio-catalog", "formats=" + formats + " original=" + CaptionWidthTrace.token(original) + " evidence=" + evidence);
    }

    static void audioFormat(boolean owned, @Nullable String id) {
        if (ENABLED) log("audio-format", "sessionBound=" + owned + " " + context() + " formatPresent=" + (id != null && !id.isEmpty()));
    }

    static void audioAccepted(boolean owned, @Nullable String track, boolean sabr) {
        if (ENABLED) log("audio-accepted", "source=audio-track-write owner=active-media-period sessionBound=" + owned
                + " path=" + (sabr ? "sabr" : "direct")
                + " identity=" + (track == null ? "unresolved" : track.isEmpty() ? "unlabelled" : "labelled")
                + " " + context());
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

}
