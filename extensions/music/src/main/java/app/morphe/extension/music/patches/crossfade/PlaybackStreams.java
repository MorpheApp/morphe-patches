/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import androidx.annotation.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

import app.morphe.extension.shared.spoof.SpoofVideoStreamsPatch;

/** which tracks play from sabr, the player decides per playback when it builds one for the current or next track */
public final class PlaybackStreams {
    private static final int KEPT = 32;
    private static final Map<String, Boolean> sabr = new LinkedHashMap<>(KEPT, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
            return size() > KEPT;
        }
    };

    private PlaybackStreams() {
    }

    /** Injection point. */
    public static void onPlayback(@Nullable String videoId, boolean fromSabr) {
        if (!Engine.ENABLED || videoId == null) return;
        Boolean was;
        synchronized (sabr) {
            was = sabr.put(videoId, fromSabr);
        }
        if (was == null || was != fromSabr) {
            CrossfadeLog.info(() -> "playback " + videoId + ": " + (fromSabr ? "SABR" : "non-SABR") + " stream");
        }
    }

    // not built yet means the last spoofed client decides
    public static boolean isSabr(@Nullable String videoId) {
        if (videoId != null) {
            Boolean known;
            synchronized (sabr) {
                known = sabr.get(videoId);
            }
            if (known != null) return known;
        }
        return !SpoofVideoStreamsPatch.disableSABR();
    }

    public static boolean playingIsSabr() {
        return isSabr(TrackLibrary.currentId());
    }
}
