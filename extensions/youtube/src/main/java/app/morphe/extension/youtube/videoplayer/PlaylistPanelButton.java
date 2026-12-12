/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4662
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.videoplayer;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.view.View;

import java.util.HashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.youtube.innertube.queue.fullscreen.QueueFullscreenRenderer;
import app.morphe.extension.youtube.patches.CommandRouterPatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.queue.QueueFullscreenActions;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Opens the playlist panel with the same command as the playlist quick action under the seekbar.
 */
@SuppressWarnings("unused")
public class PlaylistPanelButton {

    private static final byte[] SHOW_PLAYLIST_PANEL_COMMAND = QueueFullscreenRenderer.Endpoint.newBuilder()
            .setShowEngagementPanel(QueueFullscreenRenderer.ShowPanel.newBuilder()
                    .setPanelId(QueueFullscreenActions.PLAYLIST_PANEL_ID))
            .build()
            .toByteArray();

    /**
     * Injection point.
     */
    public static void initializeTopButton(View controlsView) {
        try {
            // The icon is the app's own playlist icon, which has the color of the theme.
            PlayerTopButtons.add(
                    controlsView,
                    PlayerTopButtons.Position.PLAYLIST_PANEL,
                    ResourceUtils.getIdentifierOrThrow(
                            ResourceType.DRAWABLE, "yt_outline_experimental_playlist_vd_theme_24"),
                    () -> Settings.PLAYLIST_PANEL_BUTTON.get() && !VideoInformation.getPlaylistId().isEmpty(),
                    view -> openPlaylistPanel(),
                    null
            ).setImageTintList(ColorStateList.valueOf(Color.WHITE));
        } catch (Exception ex) {
            Logger.printException(() -> "initializeTopButton failure", ex);
        }
    }

    private static void openPlaylistPanel() {
        try {
            if (!CommandRouterPatch.executeCommand(SHOW_PLAYLIST_PANEL_COMMAND, new HashMap<>())) {
                Logger.printDebug(() -> "No command router of a shown activity");
            }
        } catch (Exception ex) {
            Logger.printException(() -> "openPlaylistPanel failure", ex);
        }
    }
}
