/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.discordrpc;

import android.media.MediaMetadata;
import android.media.session.PlaybackState;

import app.morphe.extension.shared.Logger;

/**
 * Injection points for the Discord Rich Presence patch.
 */
@SuppressWarnings("unused")
public final class DiscordRpcPatch {
    private DiscordRpcPatch() {
    }

    /**
     * Injection point.
     */
    public static void onSetMetadata(MediaMetadata metadata) {
        try {
            DiscordRpcManager.getInstance().onSetMetadata(metadata);
        } catch (Exception ex) {
            Logger.printException(() -> "DiscordRpcPatch.onSetMetadata failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onSetPlaybackState(PlaybackState state) {
        try {
            DiscordRpcManager.getInstance().onSetPlaybackState(state);
        } catch (Exception ex) {
            Logger.printException(() -> "DiscordRpcPatch.onSetPlaybackState failure", ex);
        }
    }
}
