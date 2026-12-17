/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.method.DigitsKeyListener;
import android.widget.Button;
import android.widget.EditText;

import androidx.annotation.Nullable;

import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.MessageLite;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.Menu.MenuIcon;
import app.morphe.extension.shared.innertube.Menu.MenuItem;
import app.morphe.extension.shared.innertube.Menu.MenuNavigationItemRenderer;
import app.morphe.extension.shared.innertube.Menu.MenuText;
import app.morphe.extension.shared.innertube.Menu.MenuTextRun;
import app.morphe.extension.shared.ui.CustomDialog;

/**
 * Adds Set start time to the player menu, saves the start time of each song,
 * and seeks to it when the song starts playing again.
 */
@SuppressWarnings("unused")
public final class SaveStartTimePatch {

    /**
     * Icon of a gear.
     */
    private static final int ICON_TYPE_SETTINGS_MATERIAL = 189;

    private static final String PREFERENCES_NAME = "morphe_music_start_times";

    private static volatile String pendingVideoId = "";
    private static volatile long pendingStartTimeMs;

    private SaveStartTimePatch() {
    }

    private static boolean isStartTimeItem(@Nullable Object item) throws InvalidProtocolBufferException {
        return item instanceof MessageLite message
                && MenuItem.parseFrom(message.toByteArray()).getMenuNavigationItemRenderer().getMorpheStartTime();
    }

    /**
     * Injection point.
     *
     * @param items The items that the app adds to the end of the player menu.
     * @return The menu item renderer of the Set start time item, or null if the menu gets none.
     */
    @Nullable
    public static byte[] getStartTimeMenuItem(List<?> items) {
        try {
            if (!Settings.SAVE_START_TIME.get()) return null;
            for (Object item : items) {
                if (isStartTimeItem(item)) return null;
            }

            // No command, so the app only closes the menu when the item is clicked.
            return MenuItem.newBuilder()
                    .setMenuNavigationItemRenderer(MenuNavigationItemRenderer.newBuilder()
                            .setText(MenuText.newBuilder()
                                    .addRuns(MenuTextRun.newBuilder().setText(str("morphe_music_set_start_time_title"))))
                            .setIcon(MenuIcon.newBuilder().setIconType(ICON_TYPE_SETTINGS_MATERIAL))
                            .setMorpheStartTime(true))
                    .build()
                    .toByteArray();
        } catch (Exception ex) {
            Logger.printException(() -> "getStartTimeMenuItem failure", ex);
            return null;
        }
    }

    /**
     * Injection point.
     *
     * @param item The item of {@link #getStartTimeMenuItem(List)}.
     * @return The items with the Set start time item at the end.
     */
    public static List<?> addStartTimeMenuItem(List<?> items, Object item) {
        List<Object> newItems = new ArrayList<>(items);
        newItems.add(item);
        return newItems;
    }

    /**
     * Injection point.
     * Called on the main thread when an item of a menu is clicked, before the app closes the menu.
     */
    public static void onMenuItemClick(@Nullable Object item) {
        try {
            if (Settings.SAVE_START_TIME.get() && isStartTimeItem(item)) {
                // After the menu is closed.
                Utils.runOnMainThread(SaveStartTimePatch::showDialog);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onMenuItemClick failure", ex);
        }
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

            long savedStartTimeMs = getSavedStartTime(videoId);

            EditText input = CustomDialog.createEditText(activity);
            input.setSingleLine(true);
            input.setKeyListener(DigitsKeyListener.getInstance("0123456789:"));
            input.setHint(str("morphe_music_start_time_dialog_hint"));
            if (savedStartTimeMs > 0) {
                String formatted = formatTimestamp(savedStartTimeMs);
                input.setText(formatted);
                input.setSelection(formatted.length());
            }

            CustomDialog dialog = new CustomDialog.Builder(activity)
                    .setTitle(str("morphe_music_set_start_time_title"))
                    .setMessage(str("morphe_music_start_time_dialog_message"))
                    .setEditText(input)
                    .setNeutralButton(str("morphe_music_start_time_clear"), () -> {
                        saveStartTime(videoId, 0);
                        Utils.showToastShort(str("morphe_music_start_time_cleared"));
                    })
                    .setCancelButton()
                    .setOkButton(str("morphe_music_start_time_save"), () -> {
                        Long startTimeMs = parseTimestamp(input.getText().toString());
                        if (startTimeMs == null) return;
                        saveStartTime(videoId, startTimeMs);
                        if (startTimeMs > 0) {
                            Utils.showToastShort(str("morphe_music_start_time_saved",
                                    formatTimestamp(startTimeMs)));
                        } else {
                            Utils.showToastShort(str("morphe_music_start_time_cleared"));
                        }
                    })
                    .build();

            Button okButton = dialog.getOkButton();
            if (okButton != null) {
                okButton.setEnabled(parseTimestamp(input.getText().toString()) != null);
                input.addTextChangedListener(new TextWatcher() {
                    @Override
                    public void beforeTextChanged(CharSequence text, int start, int count, int after) {
                    }

                    @Override
                    public void onTextChanged(CharSequence text, int start, int before, int count) {
                        okButton.setEnabled(parseTimestamp(text.toString()) != null);
                    }

                    @Override
                    public void afterTextChanged(Editable text) {
                    }
                });
            }
            dialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "showDialog failure", ex);
        }
    }

    /**
     * Injection point.
     * Called when the video ID of the player changes.
     */
    public static void onVideoIdChanged(@Nullable String videoId) {
        try {
            if (!Settings.SAVE_START_TIME.get() || videoId == null || videoId.isEmpty()) {
                clearPendingStartTime();
                return;
            }
            pendingVideoId = videoId;
            pendingStartTimeMs = getSavedStartTime(videoId);
            if (pendingStartTimeMs > 0) {
                Logger.printDebug(() -> "Start time of " + videoId + ": " + pendingStartTimeMs + "ms");
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onVideoIdChanged failure", ex);
        }
    }

    /**
     * Injection point. Called about once a second with the playback position.
     */
    public static void onVideoTimeChanged(long timeMs) {
        try {
            if (!Settings.SAVE_START_TIME.get()) {
                clearPendingStartTime();
                return;
            }
            final long startTimeMs = pendingStartTimeMs;
            if (startTimeMs <= 0) return;

            final String videoId = pendingVideoId;
            if (videoId.isEmpty() || !videoId.equals(VideoInformation.getVideoId())) {
                clearPendingStartTime();
                return;
            }
            if (timeMs < 0) return;

            // The start time is reached or already passed, so it does not need to be applied.
            if (timeMs >= startTimeMs) {
                clearPendingStartTime();
                return;
            }

            final long videoLength = VideoInformation.getVideoLength();
            if (videoLength > 0 && startTimeMs >= videoLength) {
                clearPendingStartTime();
                return;
            }

            if (VideoInformation.seekTo(startTimeMs)) {
                clearPendingStartTime();
                Logger.printDebug(() -> "Applied start time: " + startTimeMs + "ms");
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onVideoTimeChanged failure", ex);
        }
    }

    private static void clearPendingStartTime() {
        pendingVideoId = "";
        pendingStartTimeMs = 0;
    }

    private static long getSavedStartTime(String videoId) {
        try {
            Context context = Utils.getContext();
            if (context == null) return 0;
            SharedPreferences preferences = context.getSharedPreferences(
                    PREFERENCES_NAME, Context.MODE_PRIVATE);
            return preferences.getLong(videoId, 0);
        } catch (Exception ex) {
            Logger.printException(() -> "getSavedStartTime failure", ex);
            return 0;
        }
    }

    private static void saveStartTime(String videoId, long timeMs) {
        try {
            Context context = Utils.getContext();
            if (context == null) return;
            SharedPreferences.Editor editor = context.getSharedPreferences(
                    PREFERENCES_NAME, Context.MODE_PRIVATE).edit();
            if (timeMs <= 0) {
                editor.remove(videoId);
            } else {
                editor.putLong(videoId, timeMs);
            }
            editor.apply();
        } catch (Exception ex) {
            Logger.printException(() -> "saveStartTime failure", ex);
        }
    }

    @Nullable
    private static Long parseTimestamp(@Nullable String text) {
        if (text == null) return null;
        String trimmed = text.trim();
        if (trimmed.isEmpty()) return null;

        String[] parts = trimmed.split(":", -1);
        if (parts.length > 3) return null;

        long totalSeconds = 0;
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i].trim();
            if (part.isEmpty()) return null;
            for (int j = 0; j < part.length(); j++) {
                if (!Character.isDigit(part.charAt(j))) return null;
            }
            long value;
            try {
                value = Long.parseLong(part);
            } catch (NumberFormatException ex) {
                return null;
            }
            if (i > 0 && value >= 60) return null;
            totalSeconds = totalSeconds * 60 + value;
        }
        return totalSeconds * 1000L;
    }

    private static String formatTimestamp(long timeMs) {
        long totalSeconds = timeMs / 1000;
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;
        if (hours > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(Locale.US, "%d:%02d", minutes, seconds);
    }
}
