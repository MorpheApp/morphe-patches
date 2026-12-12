/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3114
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.series;

import static app.morphe.extension.shared.StringRef.str;

import android.view.View;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.videoplayer.PlayerButton;
import app.morphe.extension.youtube.videoplayer.PlayerIcons;
import app.morphe.extension.youtube.videoplayer.PlayerTopButtons;

@SuppressWarnings("unused")
public final class SeriesPlayerButton {
    // The shared top-control hook supports both modern and legacy player styles.
    public static void initializeTopButton(View view) {
        if (!SeriesTrackerPatch.ENABLED) return;
        try {
            PlayerTopButtons.add(
                    view,
                    PlayerButton.SERIES_TRACKER,
                    PlayerIcons.id("morphe_series_tracker_button"),
                    Settings.SERIES_TRACKER_BUTTON::get,
                    v -> PlayerSeriesAction.open(v.getContext()),
                    null
            ).setContentDescription(str("morphe_series_tracker_screen_title"));
        } catch (Exception e) {
            Logger.printException(() -> "Series top button", e);
        }
    }

    private SeriesPlayerButton() {}
}
