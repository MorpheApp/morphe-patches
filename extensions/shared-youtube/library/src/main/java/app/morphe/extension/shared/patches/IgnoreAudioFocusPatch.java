/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7298
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import android.media.AudioManager;

import app.morphe.extension.shared.settings.SharedYouTubeSettings;

@SuppressWarnings("unused")
public final class IgnoreAudioFocusPatch {

    /**
     * Injection point.
     *
     * @param casting If playback is casting, where the app does not request audio focus.
     */
    public static boolean skipAudioFocusRequest(boolean casting) {
        return casting || SharedYouTubeSettings.IGNORE_AUDIO_FOCUS.get();
    }

    /**
     * Injection point.
     *
     * The app can still hold audio focus from before the setting was turned on.
     * A gain is never ignored, as it restores the volume lowered by an earlier loss.
     *
     * @param casting If playback is casting, where the app gives up audio focus and ignores the change.
     */
    public static boolean ignoreAudioFocusChange(boolean casting, int focusChange) {
        return casting || (focusChange <= AudioManager.AUDIOFOCUS_LOSS && SharedYouTubeSettings.IGNORE_AUDIO_FOCUS.get());
    }
}
