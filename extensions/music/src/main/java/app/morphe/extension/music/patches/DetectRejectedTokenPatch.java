/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2618
 * https://github.com/MorpheApp/morphe-patches/pull/7017
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.media.session.PlaybackState;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.nio.ByteBuffer;

import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.patches.MediaHttpRequest;
import app.morphe.extension.shared.spoof.MicroGStreamSpoofingPatch;
import app.morphe.extension.shared.spoof.SabrStallDetector;

/**
 * YouTube Music shows no error if YouTube rejects the token. It keeps loading after the first minute of a song.
 */
@SuppressWarnings("unused")
public final class DetectRejectedTokenPatch {

    /**
     * How long playback must be stopped, so a song that only loads for a moment is ignored.
     */
    private static final long MIN_BUFFERING_MILLISECONDS = 3_000;

    /**
     * Without a token that works the app still gets the first minute. If playback stops before this time
     * it has another reason, such as YouTube waiting for the time of an ad.
     */
    private static final long MIN_VIDEO_TIME_MILLISECONDS = 30_000;

    private static final SabrStallDetector stallDetector = new SabrStallDetector();

    /**
     * Uptime when the player ran out of media, or zero if it is playing or paused.
     */
    private static volatile long bufferingSince;

    /**
     * Injection point.
     */
    public static void onSetPlaybackState(@Nullable PlaybackState state) {
        try {
            if (state == null || state.getState() != PlaybackState.STATE_BUFFERING) {
                bufferingSince = 0;
            } else if (bufferingSince == 0) {
                bufferingSince = SystemClock.uptimeMillis();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onSetPlaybackState failure", ex);
        }
    }

    /**
     * Injection point.
     * Called off the main thread.
     */
    public static void onMediaRequest(MediaHttpRequest request, Object callbacks) {
        try {
            if (MicroGStreamSpoofingPatch.useMicroGSpoofing()) {
                stallDetector.onRequest(callbacks);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onMediaRequest failure", ex);
        }
    }

    /**
     * Injection point.
     * Called off the main thread with each chunk of a media response, before native code reads it.
     */
    public static void onMediaResponseChunk(Object callbacks, @Nullable ByteBuffer chunk) {
        try {
            if (chunk == null || !stallDetector.isStalled(callbacks, chunk)) {
                return;
            }
            final long since = bufferingSince;
            if (since != 0 && SystemClock.uptimeMillis() - since >= MIN_BUFFERING_MILLISECONDS
                    && VideoInformation.getVideoTime() >= MIN_VIDEO_TIME_MILLISECONDS) {
                MicroGStreamSpoofingPatch.onTokenRejected();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onMediaResponseChunk failure", ex);
        }
    }
}
