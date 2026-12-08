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

/**
 * Stopping playback for the toolkit, rather than because the viewer asked for it.
 *
 * <p>Pausing shows the player controls, which cover the lower part of the picture and the
 * subtitles with it. That is wanted when a person presses pause and wants the buttons, and unwanted
 * when playback stopped so that a line could be read.
 */
final class LanguageLearningPlayback {

    /**
     * How long a change in playback is treated as this patch's rather than the viewer's.
     *
     * <p>Long enough to cover the showing that answers the change, and no longer: past it the
     * controls are the viewer's again, so tapping the picture while still paused brings them up.
     */
    private static final long HIDE_WINDOW_MS = 1_500;

    private static final Handler handler = new Handler(Looper.getMainLooper());

    /**
     * Starting playback again, held back so that it can still be called off.
     */
    private static final Runnable release = LanguageLearningPlayback::resume;

    private LanguageLearningPlayback() {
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
     *
     * <p>A bubble is closed by the touch that reaches the word under it, so closing one and
     * opening the next are the same movement. Starting playback the moment the first card goes
     * away therefore played a fraction of a second of the video between two words - the picture
     * jumping forward as an answer to tapping a word, which is the opposite of what tapping one
     * is for.
     *
     * <p>Held back for as long as a touch could still turn into a tap on a word, so the card that
     * follows calls it off rather than having to undo it. Nothing is left waiting: whatever
     * happens to the touch, either a card takes the pause over or playback carries on.
     */
    static void resumeAfterTap() {
        handler.removeCallbacks(release);
        handler.postDelayed(release, ViewConfiguration.getLongPressTimeout());
    }

    /**
     * Calls off a resume that is waiting, leaving playback stopped.
     */
    static void cancelResume() {
        handler.removeCallbacks(release);
    }

    /**
     * Starts playback again, and gives the controls back to the viewer.
     */
    static void resume() {
        handler.removeCallbacks(release);

        if (Settings.LANGUAGE_LEARNING_HIDE_CONTROLS_ON_PAUSE.get()) {
            // Starting playback shows the controls in the same way stopping it does.
            PlayerControlsHider.hideFor(HIDE_WINDOW_MS);
        }

        PlaybackPauser.play();
    }
}
