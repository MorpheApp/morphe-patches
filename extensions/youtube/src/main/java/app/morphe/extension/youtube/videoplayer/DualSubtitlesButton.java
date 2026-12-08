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
 * Turns dual subtitles on and off without leaving the video.
 */
@SuppressWarnings("unused")
public final class DualSubtitlesButton {

    private static final LanguageLearningToggleButton button =
            new LanguageLearningToggleButton(Settings.LANGUAGE_LEARNING_DUAL_SUBTITLES);

    private DualSubtitlesButton() {
    }

    /**
     * Injection point.
     */
    public static void initializeButton(View controlsView) {
        button.initialize(controlsView, Settings.LANGUAGE_LEARNING_DUAL_SUBTITLES_BUTTON, "yt_outline_subtitles_white_24");
    }

    /**
     * Injection point.
     */
    public static void initializeLegacyButton(View controlsView) {
        button.initializeLegacy(controlsView, Settings.LANGUAGE_LEARNING_DUAL_SUBTITLES_BUTTON,
                "morphe_language_learning_dual_subtitles_button", "yt_outline_subtitles_white_24");
    }
}
