/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/1856
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.scrobbling;

import android.media.MediaMetadata;
import android.media.session.PlaybackState;

import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsManager;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

@SuppressWarnings("unused")
public class ScrobblePatch {
    /**
     * Injection point.
     */
    public static void onSetMetadata(MediaMetadata metadata) {
        try {
            ScrobbleManager.getInstance().onSetMetadata(metadata);
            if (Settings.SMART_DOWNLOADS_ENABLED.get()) {
                SmartDownloadsManager.getInstance().onMetadataUpdated(metadata);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onSetMetadata failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onSetPlaybackState(PlaybackState state) {
        try {
            ScrobbleManager.getInstance().onSetPlaybackState(state);
        } catch (Exception ex) {
            Logger.printException(() -> "onSetPlaybackState failure", ex);
        }
    }

    public static void onLikeClicked(final String serviceName, final String videoId) {
        Utils.runOnMainThreadNowOrLater(() -> {
            try {
                ScrobbleManager.getInstance().onLikeClicked(serviceName, videoId);
                if (Settings.SMART_DOWNLOADS_ENABLED.get()) {
                    SmartDownloadsManager.getInstance().onLikeClicked(serviceName, videoId);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onLikeClicked failure", ex);
            }
        });
    }
}
