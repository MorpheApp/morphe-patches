/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.shared.innertube.IconOuterClass.YTIconType.OFFLINE_ADD_VALUE;
import static app.morphe.extension.shared.innertube.IconOuterClass.YTIconType.OFFLINE_DOWNLOAD_CAIRO_VALUE;
import static app.morphe.extension.shared.innertube.IconOuterClass.YTIconType.OFFLINE_DOWNLOAD_COMPLETE_FILL_VALUE;
import static app.morphe.extension.shared.innertube.IconOuterClass.YTIconType.OFFLINE_DOWNLOAD_VALUE;
import static app.morphe.extension.shared.innertube.IconOuterClass.YTIconType.OFFLINE_REMOVE_VALUE;
import static app.morphe.extension.shared.innertube.IconOuterClass.YTIconType.SPEED_1X_VALUE;
import static app.morphe.extension.shared.innertube.IconOuterClass.YTIconType.YT_FILL_DOWNLOAD_24_VALUE;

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
import app.morphe.extension.shared.innertube.Menu.MenuCommand;
import app.morphe.extension.shared.innertube.Menu.MenuElementCommand;
import app.morphe.extension.shared.innertube.Menu.MenuIcon;
import app.morphe.extension.shared.innertube.Menu.MenuItem;
import app.morphe.extension.shared.innertube.Menu.MenuNavigationItemRenderer;
import app.morphe.extension.shared.innertube.Menu.MenuText;
import app.morphe.extension.shared.innertube.Menu.MenuTextRun;
import app.morphe.extension.shared.patches.components.ByteArrayFilterGroup;

/**
 * Routes playback speed controls in the player to the same sheet.
 */
@SuppressWarnings("unused")
public final class PlaybackSpeedMenuPatch {
    private static final ByteArrayFilterGroup LITHO_DOWNLOAD_ICONS = new ByteArrayFilterGroup(
            null, "yt_outline_download", "yt_outline_experimental_download", "yt_fill_download");

    private static final ByteArrayFilterGroup LITHO_DOWNLOADED_ICONS =
            new ByteArrayFilterGroup(null, "yt_fill_downloaded", "yt_outline_downloaded");

    private PlaybackSpeedMenuPatch() {
    }

    /** Injection point. Creates the local row for the player menu. */
    @Nullable
    public static byte[] getPlaybackSpeedMenuItem(List<?> items) {
        if (!Settings.PLAYBACK_SPEED_ACTIVE) return null;

        try {
            int anchor = -1;
            for (int i = 0; i < items.size(); i++) {
                MenuItem item = readItem(items.get(i));
                if (item == null) continue;
                if (item.getMenuNavigationItemRenderer().getMorphePlaybackSpeed()) return null;
                if (anchor < 0 && downloadKind(item) != null) anchor = i;
            }
            if (anchor < 0) {
                return null;
            }
            return MenuItem.newBuilder()
                    .setMenuNavigationItemRenderer(MenuNavigationItemRenderer.newBuilder()
                            .setText(MenuText.newBuilder().addRuns(MenuTextRun.newBuilder()
                                    .setText(str("morphe_music_playback_speed_sheet_title"))))
                            .setIcon(MenuIcon.newBuilder().setIconType(SPEED_1X_VALUE))
                            .setMorphePlaybackSpeed(true))
                    .build()
                    .toByteArray();
        } catch (RuntimeException ex) {
            Logger.printException(() -> "Could not prepare playback speed menu item", ex);
            return null;
        }
    }

    /** Injection point. Adds our row only when a native download row is present. */
    public static List<?> addPlaybackSpeedMenuItem(List<?> items, Object item) {
        return Settings.PLAYBACK_SPEED_ACTIVE ? placeSpeedItem(items, item) : items;
    }

    /** Injection point. Checks the final renderer list before the app starts binding rows. */
    public static List<?> positionPlaybackSpeedItem(List<?> items) {
        if (!Settings.PLAYBACK_SPEED_ACTIVE) return items;
        return placeSpeedItem(items, null);
    }

    static List<?> placeSpeedItem(List<?> items, @Nullable Object candidate) {
        int speedCount = 0;
        int oldSpeed = -1;
        int anchor = -1;
        Object speed = candidate;
        for (int i = 0; i < items.size(); i++) {
            Object row = items.get(i);
            MenuItem item = readItem(row);
            if (item == null) continue;
            if (item.getMenuNavigationItemRenderer().getMorphePlaybackSpeed()) {
                if (speedCount++ == 0) {
                    oldSpeed = i;
                    speed = row;
                }
            } else if (anchor < 0 && downloadKind(item) != null) {
                anchor = i;
            }
        }
        if (speed == null || (anchor < 0 && speedCount == 0)
                || (anchor >= 0 && speedCount == 1 && oldSpeed == anchor + 1)) return items;

        ArrayList<Object> updated = new ArrayList<>(items.size() + 1 - speedCount);
        for (int i = 0; i < items.size(); i++) {
            Object row = items.get(i);
            // Singleton removal uses its known index. Parse again only for anomalous duplicates.
            MenuItem item = speedCount > 1 ? readItem(row) : null;
            if (i != oldSpeed && (item == null || !item.getMenuNavigationItemRenderer().getMorphePlaybackSpeed())) {
                updated.add(row);
            }
            if (i == anchor) updated.add(speed);
        }
        return updated;
    }

    @Nullable
    private static MenuItem readItem(Object item) {
        try {
            return item instanceof MessageLite message ? MenuItem.parseFrom(message.toByteArray()) : null;
        } catch (InvalidProtocolBufferException ex) {
            Logger.printDebug(() -> "Playback speed menu: unreadable row", ex);
            return null;
        }
    }

    @Nullable
    private static String downloadKind(MenuItem item) {
        if (item.hasLithoMenuItemRenderer()) {
            byte[] element = item.getLithoMenuItemRenderer().toByteArray();
            if (LITHO_DOWNLOADED_ICONS.check(element).isFiltered()) return "litho-downloaded-icon";
            if (LITHO_DOWNLOAD_ICONS.check(element).isFiltered()) return "litho-icon";
            return null;
        }

        var nav = item.getMenuNavigationItemRenderer();
        if (nav.getMorpheExportAll() || nav.hasMorpheExportVideoId()
                || nav.hasMorpheExportPlaylistId() || nav.getMorpheSmartLoudness()
                || nav.getMorphePlaybackSpeed()) return null;
        var service = item.getMenuServiceItemRenderer();
        var toggle = item.getToggleMenuServiceItemRenderer();
        var conditionalNav = item.getConditionalNavigationItemRenderer();
        var conditionalService = item.getConditionalServiceItemRenderer();
        var actionRow = item.getActionRowRenderer();
        var statefulRow = item.getStatefulRowRenderer();
        if (isDownloadCommand(nav.getNavigationEndpoint(), 2)
                || isDownloadCommand(service.getServiceEndpoint(), 2)
                || isDownloadCommand(toggle.getDefaultServiceEndpoint(), 2)
                || isDownloadCommand(toggle.getToggledServiceEndpoint(), 2)
                || isDownloadCommand(conditionalNav.getNavigationEndpoint(), 2)
                || isDownloadCommand(conditionalService.getServiceEndpoint(), 2)
                || isDownloadCommand(actionRow.getCommand(), 2)
                || isDownloadCommand(statefulRow.getCommand(), 2)) return "native-command";

        if (isDownloadIcon(nav.getIcon().getIconType())
                || isDownloadIcon(service.getIcon().getIconType())
                || isDownloadIcon(toggle.getDefaultIcon().getIconType())
                || isDownloadIcon(toggle.getToggledIcon().getIconType())
                || isDownloadIcon(conditionalNav.getIcon().getIconType())
                || isDownloadIcon(conditionalService.getIcon().getIconType())
                || isDownloadIcon(actionRow.getIcon().getIconType())
                || isDownloadIcon(statefulRow.getDefaultIcon().getIconType())
                || isDownloadIcon(statefulRow.getToggledIcon().getIconType())) return "native-icon";

        return null;
    }

    private static boolean isDownloadCommand(MenuCommand command, int remaining) {
        if (command.hasOfflineVideoEndpoint() || command.hasOfflineUpsellEndpoint()
                || command.hasOfflineDownloadAction()) return true;
        return remaining > 0 && command.hasElementCommand()
                && isDownloadElementCommand(command.getElementCommand(), remaining - 1);
    }

    private static boolean isDownloadElementCommand(MenuElementCommand command, int remaining) {
        if (command.hasInnertubeCommand() && isDownloadCommand(command.getInnertubeCommand(), remaining)) return true;
        if (remaining > 0) {
            for (MenuElementCommand child : command.getCommandSequence().getCommandsList()) {
                if (isDownloadElementCommand(child, remaining - 1)) return true;
            }
            for (MenuElementCommand child : command.getCommandBatch().getCommandsList()) {
                if (isDownloadElementCommand(child, remaining - 1)) return true;
            }
        }
        return false;
    }

    private static boolean isDownloadIcon(int icon) {
        return switch (icon) {
            case OFFLINE_DOWNLOAD_VALUE, OFFLINE_DOWNLOAD_CAIRO_VALUE, OFFLINE_ADD_VALUE,
                    OFFLINE_DOWNLOAD_COMPLETE_FILL_VALUE, OFFLINE_REMOVE_VALUE, YT_FILL_DOWNLOAD_24_VALUE -> true;
            default -> false;
        };
    }

    private static boolean isPlaybackSpeedItem(@Nullable Object item) throws InvalidProtocolBufferException {
        return item instanceof MessageLite message && MenuItem.parseFrom(message.toByteArray())
                .getMenuNavigationItemRenderer().getMorphePlaybackSpeed();
    }

    /** Injection point. Supplies the speed icon even if the native menu mapper returned no drawable. */
    public static void applyPlaybackSpeedIcon(Object item, ImageView view) {
        if (!Settings.PLAYBACK_SPEED_ACTIVE) return;
        try {
            if (isPlaybackSpeedItem(item)) {
                int speedIcon = ResourceUtils.getDrawableIdentifier("morphe_ic_sc_speed");
                if (speedIcon != 0) view.setImageResource(speedIcon);
            }
        } catch (InvalidProtocolBufferException ex) {
            Logger.printException(() -> "Could not read the playback speed icon marker", ex);
        }
    }

    /** Injection point. Open after the native overflow begins closing. */
    public static void onMenuItemClick(@Nullable Object item) {
        if (!Settings.PLAYBACK_SPEED_ACTIVE) return;
        try {
            if (isPlaybackSpeedItem(item)) Utils.runOnMainThread(PlaybackSpeedMenuPatch::openPlaybackSpeed);
        } catch (InvalidProtocolBufferException ex) {
            Logger.printException(() -> "Could not read the clicked playback speed item", ex);
        }
    }

    /** Injection point. Returns false to keep the stock action when unavailable or disabled. */
    public static boolean openPlaybackSpeed() {
        if (!Settings.PLAYBACK_SPEED_ACTIVE) return false;

        Activity activity = Utils.getActivity();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return false;
        try {
            PlaybackSpeedSheet.show(activity);
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "Could not open the playback speed sheet", ex);
            return false;
        }
    }
}
