/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6642
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.shared.innertube.IconOuterClass.YTIconType.BOOKMARK_VALUE;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.widget.Button;
import android.widget.EditText;

import androidx.annotation.Nullable;

import java.util.List;
import java.util.Objects;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.Menu.MenuNavigationItemRenderer;
import app.morphe.extension.shared.misc.MediaTime;
import app.morphe.extension.shared.ui.AfterTextChanged;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.TimestampInput;

/**
 * Adds Set start time to the player menu, saves the start time of each song,
 * and seeks to it when the song starts playing.
 */
@SuppressWarnings("unused")
public final class SaveStartTimePatch {

    private static final String PREFERENCES_NAME = "morphe_music_start_times";

    /**
     * Start time that is not applied yet to the current song, or 0 if none.
     */
    private static volatile long pendingStartTimeMs;

    private static final PlayerMenuItem MENU_ITEM = new PlayerMenuItem(
            Settings.SAVE_START_TIME::get,
            "morphe_music_set_start_time_title",
            BOOKMARK_VALUE,
            item -> item.setMorpheStartTime(true),
            MenuNavigationItemRenderer::getMorpheStartTime,
            SaveStartTimePatch::showDialog
    );

    private SaveStartTimePatch() {
    }

    /**
     * Injection point.
     *
     * @param items The items that the app adds to the end of the player menu.
     * @return The menu item renderer of the Set start time item, or null if the menu gets none.
     */
    @Nullable
    public static byte[] getStartTimeMenuItem(List<?> items) {
        return MENU_ITEM.create(items);
    }

    /**
     * Injection point.
     * Called on the main thread when an item of a menu is clicked, before the app closes the menu.
     */
    public static void onMenuItemClick(@Nullable Object item) {
        MENU_ITEM.handleClick(item);
    }

    private static void showDialog() {
        try {
            Activity activity = Utils.getActivity();
            if (activity == null) {
                Logger.printException(() -> "No activity to show the start time dialog in");
                return;
            }
            String videoId = VideoInformation.getVideoId();
            if (videoId.isEmpty()) return;

            final long savedStartTimeMs = preferences().getLong(videoId, 0);
            EditText input = TimestampInput.create(activity,
                    str("morphe_music_start_time_dialog_hint"),
                    savedStartTimeMs > 0 ? MediaTime.format(savedStartTimeMs) : "");

            CustomDialog dialog = new CustomDialog.Builder(activity)
                    .setTitle(str("morphe_music_set_start_time_title"))
                    .setMessage(str("morphe_music_start_time_dialog_message"))
                    .setEditText(input)
                    .setNeutralButton(str("morphe_music_start_time_clear"),
                            () -> saveStartTime(videoId, 0))
                    .setCancelButton()
                    .setOkButton(str("morphe_music_start_time_save"), () -> {
                        final long startTimeMs = MediaTime.parse(input.getText());
                        if (startTimeMs >= 0) saveStartTime(videoId, startTimeMs);
                    })
                    .build();

            Button okButton = Objects.requireNonNull(dialog.getOkButton());
            CustomDialog.setEnabled(okButton, MediaTime.parse(input.getText()) >= 0);
            input.addTextChangedListener((AfterTextChanged) text ->
                    CustomDialog.setEnabled(okButton, MediaTime.parse(text) >= 0));
            dialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "showDialog failure", ex);
        }
    }

    /**
     * Injection point.
     * Called when the player loads a song, also when the same song plays again.
     */
    public static void onVideoIdChanged(@Nullable String videoId) {
        try {
            if (!Settings.SAVE_START_TIME.get()) return;

            pendingStartTimeMs = videoId == null ? 0 : preferences().getLong(videoId, 0);
            if (pendingStartTimeMs > 0) {
                Logger.printDebug(() -> "Start time of " + videoId + ": " + pendingStartTimeMs + "ms");
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onVideoIdChanged failure", ex);
        }
    }

    /**
     * Injection point.
     * Called on the main thread about once a second with the playback position.
     */
    public static void onVideoTimeChanged(long timeMs) {
        try {
            if (!Settings.SAVE_START_TIME.get()) return;

            final long startTimeMs = pendingStartTimeMs;
            if (startTimeMs <= 0 || timeMs < 0) return;

            final long videoLengthMs = VideoInformation.getVideoLength();
            if (videoLengthMs <= 0) return;

            // Seek only if playback starts before the start time, such as not when the
            // song is resumed after it, and not if the start time is past the end of the song.
            if (timeMs < startTimeMs && startTimeMs < videoLengthMs) {
                if (!VideoInformation.seekAutomatically(startTimeMs)) return;
                Logger.printDebug(() -> "Seeked to start time: " + startTimeMs + "ms");
            }
            pendingStartTimeMs = 0;
        } catch (Exception ex) {
            Logger.printException(() -> "onVideoTimeChanged failure", ex);
        }
    }

    private static SharedPreferences preferences() {
        return Utils.getContext().getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE);
    }

    private static void saveStartTime(String videoId, long timeMs) {
        SharedPreferences.Editor editor = preferences().edit();
        if (timeMs > 0) {
            editor.putLong(videoId, timeMs);
            Utils.showToastShort(str("morphe_music_start_time_saved", MediaTime.format(timeMs)));
        } else {
            editor.remove(videoId);
            Utils.showToastShort(str("morphe_music_start_time_cleared"));
        }
        editor.apply();
    }
}
