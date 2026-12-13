/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6278
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.shared.innertube.IconOuterClass.YTIconType.SPEED_1X_VALUE;

import android.app.Activity;
import android.widget.ImageView;

import androidx.annotation.Nullable;

import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.MessageLite;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.Menu.MenuIcon;
import app.morphe.extension.shared.innertube.Menu.MenuItem;
import app.morphe.extension.shared.innertube.Menu.MenuNavigationItemRenderer;
import app.morphe.extension.shared.innertube.Menu.MenuText;
import app.morphe.extension.shared.innertube.Menu.MenuTextRun;

/**
 * Adds Playback speed to the player menu, and opens the playback speed sheet
 * in place of the speed dialog of the app.
 */
@SuppressWarnings("unused")
public final class PlaybackSpeedMenuPatch {

    /**
     * The app has no drawable for any speed icon, so the menu item icon is set by the patch.
     */
    private static final int SPEED_ICON = ResourceUtils.getDrawableIdentifier("morphe_ic_sc_speed");

    private PlaybackSpeedMenuPatch() {
    }

    private static boolean isPlaybackSpeedItem(@Nullable Object item) throws InvalidProtocolBufferException {
        return item instanceof MessageLite message
                && MenuItem.parseFrom(message.toByteArray()).getMenuNavigationItemRenderer().getMorphePlaybackSpeed();
    }

    /**
     * Injection point.
     *
     * @param items The items that the app adds to the end of the player menu.
     * @return The menu item renderer of the Playback speed item, or null if the menu gets none.
     */
    @Nullable
    public static byte[] getPlaybackSpeedMenuItem(List<?> items) {
        try {
            if (!Settings.PLAYBACK_SPEED_ENABLED.get()) return null;
            for (Object item : items) {
                if (isPlaybackSpeedItem(item)) return null;
            }

            // No command, so the app only closes the menu when the item is clicked.
            return MenuItem.newBuilder()
                    .setMenuNavigationItemRenderer(MenuNavigationItemRenderer.newBuilder()
                            .setText(MenuText.newBuilder()
                                    .addRuns(MenuTextRun.newBuilder().setText(str("morphe_music_playback_speed_sheet_title"))))
                            .setIcon(MenuIcon.newBuilder().setIconType(SPEED_1X_VALUE))
                            .setMorphePlaybackSpeed(true))
                    .build()
                    .toByteArray();
        } catch (Exception ex) {
            Logger.printException(() -> "getPlaybackSpeedMenuItem failure", ex);
            return null;
        }
    }

    /**
     * Injection point.
     *
     * @param item The item of {@link #getPlaybackSpeedMenuItem(List)}.
     * @return The items with the Playback speed item at the end.
     */
    public static List<?> addPlaybackSpeedMenuItem(List<?> items, Object item) {
        List<Object> newItems = new ArrayList<>(items);
        newItems.add(item);
        return newItems;
    }

    /**
     * Injection point.
     * Called after a native menu item has set its icon.
     */
    public static void setMenuItemIcon(@Nullable Object item, ImageView icon) {
        if (!Settings.PLAYBACK_SPEED_ENABLED.get()) return;

        try {
            if (isPlaybackSpeedItem(item)) {
                icon.setImageResource(SPEED_ICON);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setMenuItemIcon failure", ex);
        }
    }

    /**
     * Injection point.
     * Called on the main thread when an item of a menu is clicked, before the app closes the menu.
     */
    public static void onMenuItemClick(@Nullable Object item) {
        try {
            if (Settings.PLAYBACK_SPEED_ENABLED.get() && isPlaybackSpeedItem(item)) {
                // After the menu is closed.
                Utils.runOnMainThread(PlaybackSpeedMenuPatch::showPlaybackSpeedSheet);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onMenuItemClick failure", ex);
        }
    }

    /**
     * Injection point.
     * Called when the playback speed button of the player is clicked, such as for podcasts.
     *
     * @return If the playback speed sheet is shown in place of the dialog of the app.
     */
    public static boolean showPlaybackSpeedSheet() {
        if (!Settings.PLAYBACK_SPEED_ENABLED.get()) return false;

        try {
            Activity activity = Utils.getActivity();
            if (activity == null) {
                Logger.printException(() -> "No activity to show the playback speed sheet in");
                return false;
            }
            PlaybackSpeedSheet.show(activity);
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "showPlaybackSpeedSheet failure", ex);
            return false;
        }
    }
}
