/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.videoplayer;

import android.view.View;

import app.morphe.extension.youtube.settings.Settings;

/**
 * Turns stopping at the end of each subtitle line on and off without leaving the video.
 */
@SuppressWarnings("unused")
public final class PauseAfterSubtitleButton {

    private static final LanguageLearningToggleButton button =
            new LanguageLearningToggleButton(Settings.LANGUAGE_LEARNING_PAUSE_AFTER_SEGMENT);

    private PauseAfterSubtitleButton() {
    }

    /**
     * Injection point.
     */
    public static void initializeButton(View controlsView) {
        button.initialize(controlsView, Settings.LANGUAGE_LEARNING_PAUSE_AFTER_SEGMENT_BUTTON, "yt_fill_pause_white_24");
    }

    /**
     * Injection point.
     */
    public static void initializeLegacyButton(View controlsView) {
        button.initializeLegacy(controlsView, Settings.LANGUAGE_LEARNING_PAUSE_AFTER_SEGMENT_BUTTON,
                "morphe_language_learning_pause_after_segment_button", "yt_fill_pause_white_24");
    }
}
