/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5782
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.smartdownloads;

import static app.morphe.extension.shared.StringRef.str;

import android.widget.Toast;

import androidx.annotation.Nullable;

import com.google.protobuf.MessageLite;

import app.morphe.extension.music.patches.components.SongMenuFilter;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.Menu.MenuCommand;
import app.morphe.extension.shared.innertube.Menu.MenuIcon;
import app.morphe.extension.shared.innertube.Menu.MenuItem;
import app.morphe.extension.shared.innertube.Menu.MenuNavigationItemRenderer;
import app.morphe.extension.shared.innertube.Menu.MenuRenderer;
import app.morphe.extension.shared.innertube.Menu.MenuText;
import app.morphe.extension.shared.innertube.Menu.MenuTextRun;

/**
 * Adds a Smart Cache pin/unpin toggle to song bottom-sheet menus.
 */
@SuppressWarnings("unused")
public final class SmartCacheMenuItem {

    private static final int ICON_TYPE_OFFLINE_DOWNLOAD = 147;
    private static final byte[][] NO_ITEMS = new byte[0][];

    private static volatile String lastMenuVideoId = "";

    private SmartCacheMenuItem() {
    }

    /** Injection point. */
    public static byte[][] getSmartMenuItems(@Nullable Object menu) {
        if (!Settings.SMART_DOWNLOADS_ENABLED.get()) {
            return NO_ITEMS;
        }
        try {
            if (!(menu instanceof MessageLite message)) {
                return NO_ITEMS;
            }
            MenuRenderer renderer = MenuRenderer.parseFrom(message.toByteArray());
            String videoId = extractVideoId(renderer);
            if (videoId == null || videoId.isEmpty()) {
                videoId = SongMenuFilter.getMenuVideoId();
            }
            if (videoId == null || videoId.isEmpty()) {
                return NO_ITEMS;
            }
            lastMenuVideoId = videoId;

            final boolean pinned = SmartDownloadsManager.getInstance().isPinned(videoId);
            String label = str(pinned
                    ? "morphe_smart_downloads_menu_unpin"
                    : "morphe_smart_downloads_menu_pin");

            byte[] item = MenuItem.newBuilder()
                    .setMenuNavigationItemRenderer(
                            MenuNavigationItemRenderer.newBuilder()
                                    .setText(MenuText.newBuilder()
                                            .addRuns(MenuTextRun.newBuilder().setText(label)))
                                    .setIcon(MenuIcon.newBuilder().setIconType(ICON_TYPE_OFFLINE_DOWNLOAD)))
                    .build()
                    .toByteArray();
            return new byte[][]{item};
        } catch (Exception ex) {
            Logger.printException(() -> "getSmartMenuItems failure", ex);
            return NO_ITEMS;
        }
    }

    /** Injection point. */
    public static void onMenuItemClick(@Nullable Object item) {
        if (!Settings.SMART_DOWNLOADS_ENABLED.get()) return;
        try {
            if (!(item instanceof MessageLite message)) return;
            MenuNavigationItemRenderer renderer = MenuItem.parseFrom(message.toByteArray())
                    .getMenuNavigationItemRenderer();
            if (renderer.getText().getRunsCount() == 0) return;

            String text = renderer.getText().getRuns(0).getText();
            String pinLabel = str("morphe_smart_downloads_menu_pin");
            String unpinLabel = str("morphe_smart_downloads_menu_unpin");
            if (!pinLabel.equals(text) && !unpinLabel.equals(text)) return;

            String videoId = lastMenuVideoId;
            if (videoId == null || videoId.isEmpty()) return;

            final boolean nowPinned = SmartDownloadsManager.getInstance().togglePin(videoId, null, null);
            String toastMsg = str(nowPinned
                    ? "morphe_smart_downloads_toast_pinned"
                    : "morphe_smart_downloads_toast_unpinned");
            if (Utils.getContext() != null) {
                Toast.makeText(Utils.getContext(), toastMsg, Toast.LENGTH_SHORT).show();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onMenuItemClick failure", ex);
        }
    }

    @Nullable
    private static String extractVideoId(MenuRenderer menu) {
        String queueVideoId = null;
        for (MenuItem item : menu.getItemsList()) {
            MenuCommand command = item.getMenuNavigationItemRenderer().getNavigationEndpoint();
            if (command.hasOfflineVideoEndpoint()) {
                String id = command.getOfflineVideoEndpoint().getVideoId();
                if (!id.isEmpty()) return id;
            }
            if (queueVideoId == null && command.hasQueueAddEndpoint()) {
                String id = command.getQueueAddEndpoint().getQueueTarget().getVideoId();
                if (!id.isEmpty()) queueVideoId = id;
            }
        }
        return queueVideoId;
    }
}
