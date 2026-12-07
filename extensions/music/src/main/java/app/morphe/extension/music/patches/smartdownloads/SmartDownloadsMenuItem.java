/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5782
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.smartdownloads;

import static app.morphe.extension.shared.StringRef.str;

import androidx.annotation.Nullable;

import com.google.protobuf.MessageLite;

import app.morphe.extension.music.patches.downloads.ExportMenuItem;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.Menu.MenuIcon;
import app.morphe.extension.shared.innertube.Menu.MenuItem;
import app.morphe.extension.shared.innertube.Menu.MenuNavigationItemRenderer;
import app.morphe.extension.shared.innertube.Menu.MenuRenderer;
import app.morphe.extension.shared.innertube.Menu.MenuText;
import app.morphe.extension.shared.innertube.Menu.MenuTextRun;

/**
 * Adds an item to the native song menus that pins or unpins the song in Smart downloads.
 */
@SuppressWarnings("unused")
public final class SmartDownloadsMenuItem {

    /**
     * Icon of the Download item of menus.
     */
    private static final int ICON_TYPE_OFFLINE_DOWNLOAD = 147;

    private static final byte[][] NO_ITEMS = new byte[0][];

    private SmartDownloadsMenuItem() {
    }

    /**
     * Injection point.
     * Called on the main thread when the items of a menu are created.
     *
     * @return The menu item renderer of the pin item, or none if the menu is not the menu of a song.
     */
    public static byte[][] getSmartDownloadsMenuItems(@Nullable Object menu) {
        if (!Settings.SMART_DOWNLOADS.get() || !(menu instanceof MessageLite message)) {
            return NO_ITEMS;
        }
        try {
            String videoId = ExportMenuItem.getVideoId(MenuRenderer.parseFrom(message.toByteArray()));
            if (videoId == null) {
                return NO_ITEMS;
            }

            String label = str(SmartDownloadsManager.getInstance().isPinned(videoId)
                    ? "morphe_music_smart_downloads_menu_unpin"
                    : "morphe_music_smart_downloads_menu_pin");

            // The item has no command, so the app only closes the menu when it is clicked.
            byte[] item = MenuItem.newBuilder()
                    .setMenuNavigationItemRenderer(MenuNavigationItemRenderer.newBuilder()
                            .setText(MenuText.newBuilder().addRuns(MenuTextRun.newBuilder().setText(label)))
                            .setIcon(MenuIcon.newBuilder().setIconType(ICON_TYPE_OFFLINE_DOWNLOAD))
                            .setMorpheSmartDownloadsPinVideoId(videoId))
                    .build()
                    .toByteArray();
            return new byte[][]{item};
        } catch (Exception ex) {
            Logger.printException(() -> "getSmartDownloadsMenuItems failure", ex);
            return NO_ITEMS;
        }
    }

    /**
     * Injection point.
     * Called on the main thread when an item of a menu is clicked.
     */
    public static void onMenuItemClick(@Nullable Object item) {
        if (!Settings.SMART_DOWNLOADS.get() || !(item instanceof MessageLite message)) {
            return;
        }
        try {
            MenuNavigationItemRenderer renderer = MenuItem.parseFrom(message.toByteArray())
                    .getMenuNavigationItemRenderer();
            if (!renderer.hasMorpheSmartDownloadsPinVideoId()) {
                return;
            }

            final boolean pinned = SmartDownloadsManager.getInstance()
                    .togglePin(renderer.getMorpheSmartDownloadsPinVideoId(), null, null);
            Utils.showToastShort(str(pinned
                    ? "morphe_music_smart_downloads_toast_pinned"
                    : "morphe_music_smart_downloads_toast_unpinned"));
        } catch (Exception ex) {
            Logger.printException(() -> "onMenuItemClick failure", ex);
        }
    }
}
