/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.discordrpc;

import android.media.MediaMetadata;
import android.media.session.PlaybackState;

import androidx.annotation.Nullable;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

@SuppressWarnings("unused")
public final class DiscordRpcPatch {

    /**
     * Created the first time it is needed, so nothing runs while the patch is off. Main thread only.
     */
    @Nullable
    private static DiscordRpcManager manager;

    private DiscordRpcPatch() {
    }

    /**
     * Injection point.
     */
    public static void onSetMetadata(@Nullable MediaMetadata metadata) {
        try {
            DiscordRpcManager current = getManager();
            if (current != null && metadata != null) {
                current.onSetMetadata(metadata);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onSetMetadata failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onSetPlaybackState(@Nullable PlaybackState state) {
        try {
            DiscordRpcManager current = getManager();
            if (current != null && state != null) {
                current.onSetPlaybackState(state);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onSetPlaybackState failure", ex);
        }
    }

    /**
     * Connects with the new token, or disconnects if the token was removed.
     */
    public static void onTokenChanged() {
        Utils.verifyOnMainThread();
        // Without a manager nothing has played yet, and the next track connects.
        if (manager == null) return;
        if (isEnabled()) {
            manager.refresh();
        } else {
            manager.disconnect();
        }
    }

    private static boolean isEnabled() {
        return Settings.DISCORD_RPC_ENABLED.get() && !Settings.DISCORD_RPC_TOKEN.get().isBlank();
    }

    /**
     * @return Null if Discord Rich Presence is off or has no token.
     */
    @Nullable
    private static DiscordRpcManager getManager() {
        if (isEnabled()) {
            if (manager == null) {
                manager = new DiscordRpcManager();
            }
            return manager;
        }

        if (manager != null) {
            manager.disconnect();
        }
        return null;
    }
}
