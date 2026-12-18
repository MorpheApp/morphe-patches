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
import java.util.regex.Pattern;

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
 * and seeks to it when the song starts playing.
 */
@SuppressWarnings("unused")
public final class SaveStartTimePatch {

    private static final String PREFERENCES_NAME = "morphe_music_start_times";

    /**
     * Seconds, m:ss or h:mm:ss. Only the first part can be 60 or more.
     */
    private static final Pattern TIMESTAMP = Pattern.compile("[0-9]{1,6}(?::[0-5]?[0-9]){0,2}");

    /**
     * Start time that is not applied yet to the current song, or 0 if none.
     */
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
                            .setIcon(MenuIcon.newBuilder().setIconType(BOOKMARK_VALUE))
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

            EditText input = CustomDialog.createEditText(activity);
            input.setSingleLine(true);
            input.setKeyListener(DigitsKeyListener.getInstance("0123456789:"));
            input.setHint(str("morphe_music_start_time_dialog_hint"));
            long savedStartTimeMs = preferences().getLong(videoId, 0);
            if (savedStartTimeMs > 0) {
                String formatted = formatTimestamp(savedStartTimeMs);
                input.setText(formatted);
                input.setSelection(formatted.length());
            }

            CustomDialog dialog = new CustomDialog.Builder(activity)
                    .setTitle(str("morphe_music_set_start_time_title"))
                    .setMessage(str("morphe_music_start_time_dialog_message"))
                    .setEditText(input)
                    .setNeutralButton(str("morphe_music_start_time_clear"),
                            () -> saveStartTime(videoId, 0))
                    .setCancelButton()
                    .setOkButton(str("morphe_music_start_time_save"), () -> {
                        Long startTimeMs = parseTimestamp(input.getText());
                        if (startTimeMs != null) saveStartTime(videoId, startTimeMs);
                    })
                    .build();

            Button okButton = dialog.getOkButton();
            CustomDialog.setEnabled(okButton, parseTimestamp(input.getText()) != null);
            input.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence text, int start, int count, int after) {
                }

                @Override
                public void onTextChanged(CharSequence text, int start, int before, int count) {
                }

                @Override
                public void afterTextChanged(Editable text) {
                    CustomDialog.setEnabled(okButton, parseTimestamp(text) != null);
                }
            });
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
                if (!VideoInformation.seekTo(startTimeMs)) return;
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
            Utils.showToastShort(str("morphe_music_start_time_saved", formatTimestamp(timeMs)));
        } else {
            editor.remove(videoId);
            Utils.showToastShort(str("morphe_music_start_time_cleared"));
        }
        editor.apply();
    }

    /**
     * @return The time in milliseconds, or null if the text is not a valid timestamp.
     */
    @Nullable
    private static Long parseTimestamp(CharSequence text) {
        String timestamp = text.toString().trim();
        if (!TIMESTAMP.matcher(timestamp).matches()) return null;

        long seconds = 0;
        for (String part : timestamp.split(":")) {
            seconds = seconds * 60 + Long.parseLong(part);
        }
        return seconds * 1000;
    }

    private static String formatTimestamp(long timeMs) {
        final long totalSeconds = timeMs / 1000;
        final long hours = totalSeconds / 3600;
        final long minutes = (totalSeconds % 3600) / 60;
        final long seconds = totalSeconds % 60;
        if (hours > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(Locale.US, "%d:%02d", minutes, seconds);
    }
}
