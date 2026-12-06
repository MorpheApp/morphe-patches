/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.media.session.MediaSession;
import android.media.session.PlaybackState;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Pauses playback.
 *
 * <p>The player controller the rest of the extension talks to can seek but not pause. The media
 * session YouTube publishes for the notification and the lock screen can, and its callback is the
 * same one a headphone button reaches, so pausing through it is the same pause the user would
 * cause by hand.
 */
@SuppressWarnings("unused")
public final class PlaybackPauser {

    /**
     * Held weakly, since the session outlives nothing and a stale callback belongs to a player
     * that is already gone.
     */
    private static WeakReference<MediaSession.Callback> callbackRef = new WeakReference<>(null);

    /**
     * What the session last said playback was doing.
     *
     * <p>Not held weakly and not a reference to the session: it is one number, and a stale one
     * says what the player was doing when it last spoke, which is what it is still doing.
     */
    private static volatile int sessionState = PlaybackState.STATE_NONE;

    private PlaybackPauser() {
    }

    /**
     * Injection point.
     */
    public static void setMediaSessionPlaybackState(@Nullable PlaybackState state) {
        if (state != null) {
            sessionState = state.getState();
        }
    }

    /**
     * Whether playback is running, asked of the media session because it is told before anything
     * is on screen. The app's own idea of the state is only written down when the play and pause
     * button is built, so until the controls have been shown once there is nothing to read.
     *
     * @return Whether playback is running, or null when the session has not said yet.
     */
    @Nullable
    public static Boolean isPlaying() {
        switch (sessionState) {
            case PlaybackState.STATE_PLAYING:
            case PlaybackState.STATE_BUFFERING:
                return Boolean.TRUE;
            case PlaybackState.STATE_PAUSED:
            case PlaybackState.STATE_STOPPED:
                return Boolean.FALSE;
            default:
                return null;
        }
    }

    /**
     * Injection point.
     */
    public static void setMediaSessionCallback(@Nullable MediaSession.Callback callback) {
        if (callback != null) {
            callbackRef = new WeakReference<>(callback);
        }
    }

    /**
     * Starts playback again, doing nothing if no media session has been created yet.
     *
     * @return Whether playback was asked to start.
     */
    public static boolean play() {
        return dispatch(true);
    }

    /**
     * Pauses playback, doing nothing if no media session has been created yet.
     *
     * @return Whether playback was asked to pause.
     */
    public static boolean pause() {
        return dispatch(false);
    }

    private static boolean dispatch(boolean play) {
        MediaSession.Callback callback = callbackRef.get();
        if (callback == null) {
            Logger.printDebug(() -> "Cannot change playback, no media session callback is known");
            return false;
        }

        // The callback expects to be called the way the framework calls it.
        Utils.runOnMainThreadNowOrLater(() -> {
            try {
                if (play) {
                    callback.onPlay();
                } else {
                    callback.onPause();
                }
            } catch (Exception ex) {
                Logger.printException(() -> "Changing playback failed", ex);
            }
        });
        return true;
    }
}
