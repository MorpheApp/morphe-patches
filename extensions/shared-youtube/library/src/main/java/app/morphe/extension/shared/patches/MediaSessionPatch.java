/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7132
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;

/**
 * Controls playback through the app's own media session. A media key goes to whichever app
 * played audio last, which can be another one.
 */
@SuppressWarnings("unused")
public final class MediaSessionPatch {

    private static volatile WeakReference<MediaSession> sessionRef = new WeakReference<>(null);

    private MediaSessionPatch() {
    }

    /**
     * Injection point. Called right before the app runs {@code MediaSession.setMetadata}.
     */
    public static void onSetMetadata(MediaSession session, @Nullable MediaMetadata metadata) {
        if (sessionRef.get() != session) {
            sessionRef = new WeakReference<>(session);
        }
        // The media notification shows no time and no seekbar without a duration.
        Logger.printDebug(() -> "Media session metadata duration: "
                + (metadata == null ? null : metadata.getLong(MediaMetadata.METADATA_KEY_DURATION)));
    }

    /**
     * Injection point. Called right before the app runs {@code MediaSession.setPlaybackState}.
     */
    public static void onSetPlaybackState(@Nullable PlaybackState state) {
        Logger.printDebug(() -> "Media session playback state: " + state);
    }

    /**
     * @return The media session, or null if nothing was played yet.
     */
    @Nullable
    public static MediaSession getSession() {
        return sessionRef.get();
    }

    /**
     * @return Controls of the player, or null if nothing was played yet.
     */
    @Nullable
    public static MediaController getController() {
        MediaSession session = sessionRef.get();
        return session == null ? null : session.getController();
    }

    /**
     * @return If the command was sent.
     */
    public static boolean skipToNext() {
        return control(controller -> controller.getTransportControls().skipToNext());
    }

    public static void skipToPrevious() {
        control(controller -> controller.getTransportControls().skipToPrevious());
    }

    public static void play() {
        control(controller -> controller.getTransportControls().play());
    }

    public static void pause() {
        control(controller -> controller.getTransportControls().pause());
    }

    public static void togglePlayPause() {
        MediaController controller = getController();
        if (controller != null && isPlaying(controller.getPlaybackState())) {
            pause();
        } else {
            play();
        }
    }

    /**
     * @return If the playback runs, or continues once it has buffered.
     */
    public static boolean isPlaying(@Nullable PlaybackState state) {
        return state != null && (state.getState() == PlaybackState.STATE_PLAYING
                || state.getState() == PlaybackState.STATE_BUFFERING);
    }

    private static boolean control(Consumer<MediaController> action) {
        try {
            MediaController controller = getController();
            if (controller == null) {
                Logger.printDebug(() -> "No media session to control");
                return false;
            }
            action.accept(controller);
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "control failure", ex);
            return false;
        }
    }
}
