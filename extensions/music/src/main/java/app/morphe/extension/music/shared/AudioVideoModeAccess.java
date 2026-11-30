/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared;

/**
 * Added during patching to the class that switches between the song (audio)
 * and the music video (video) of the current track.
 */
public interface AudioVideoModeAccess {
    boolean patch_isAudioMode();

    /**
     * Changes the mode without notifying subscribers.
     */
    void patch_forceAudioModeSilent();

    /**
     * Changes the mode without notifying subscribers.
     */
    void patch_restoreVideoModeSilent();

    /**
     * Notifies subscribers, so ones left stale by the silent variants resync.
     */
    void patch_restoreVideoMode();

    /**
     * Notifies subscribers.
     */
    void patch_setAudioMode();

    /**
     * Only called by the methods the patch adds to the audio/video mode state provider.
     */
    interface PlaybackModeStateAccess {
        /**
         * Sets the state without notifying subscribers.
         */
        void patch_silentSetState(Object state);
    }

    /**
     * Only called by {@link PlaybackModeStateAccess#patch_silentSetState(Object)}.
     */
    interface StateBroadcastAccess {
        /**
         * Sets the broadcast value without notifying subscribers.
         */
        void patch_silentSet(Object state);
    }
}
