/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.languagelearning;

import android.os.Handler;
import android.os.Looper;
import android.view.ViewConfiguration;

import app.morphe.extension.youtube.patches.PlaybackPauser;
import app.morphe.extension.youtube.patches.PlayerControlsHider;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.VideoState;

/**
 * Stopping playback for the toolkit, rather than because the viewer asked for it.
 */
final class LanguageLearningPlayback {

    /**
     * How long a change in playback is treated as this patch's rather than the viewer's.
     */
    private static final long HIDE_WINDOW_MS = 1_500;

    private static final Handler handler = new Handler(Looper.getMainLooper());

    /**
     * Starting playback again, held back so that it can still be called off.
     */
    private static final Runnable release = LanguageLearningPlayback::resume;

    /**
     * Whether playback is about to start again. Only used on the main thread.
     */
    private static boolean resumePending;

    private LanguageLearningPlayback() {
    }

    /**
     * @return Whether the video is playing, or is only stopped until a closed card starts it again.
     */
    static boolean isPlayingOrResuming() {
        if (resumePending) {
            return true;
        }
        Boolean playing = PlaybackPauser.isPlaying();
        return playing != null ? playing : VideoState.getCurrent() == VideoState.PLAYING;
    }

    /**
     * Stops playback, hiding the controls it brings up when the viewer asked for that.
     *
     * @return Whether playback was asked to stop.
     */
    static boolean pause() {
        // Asking for playback to stop settles anything that was about to start it.
        cancelResume();

        if (!PlaybackPauser.pause()) {
            return false;
        }

        if (Settings.LANGUAGE_LEARNING_HIDE_CONTROLS_ON_PAUSE.get()) {
            PlayerControlsHider.hideFor(HIDE_WINDOW_MS);
        }

        return true;
    }

    /**
     * Starts playback again once it is clear that the touch which closed a card is not opening
     * another one.
     */
    static void resumeAfterTap() {
        handler.removeCallbacks(release);
        resumePending = true;
        // The touch also reaches the player, which answers a tap by showing the controls. That is
        // before playback starts, so hiding them only then would let them flash up.
        PlayerControlsHider.hideFor(HIDE_WINDOW_MS);
        handler.postDelayed(release, ViewConfiguration.getLongPressTimeout());
    }

    /**
     * Calls off a resume that is waiting, leaving playback stopped.
     */
    static void cancelResume() {
        resumePending = false;
        handler.removeCallbacks(release);
    }

    /**
     * Starts playback again, without the controls the player would show for it.
     */
    static void resume() {
        cancelResume();

        // Starting playback shows the controls for a moment. The setting is only about stopping,
        // where the controls can be wanted. Nobody reached for them here.
        PlayerControlsHider.hideFor(HIDE_WINDOW_MS);

        PlaybackPauser.play();
    }
}
