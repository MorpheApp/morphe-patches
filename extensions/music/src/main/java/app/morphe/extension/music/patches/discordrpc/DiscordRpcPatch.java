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
     * Name of the activity, shown as "Listening to (name)".
     */
    public enum ActivityName {
        YOUTUBE_MUSIC("YouTube Music"),
        YOUTUBE_MUSIC_MORPHE("YouTube Music Morphe"),
        YT_MUSIC("YT Music"),
        YT_MUSIC_MORPHE("YT Music Morphe"),
        ARTIST(null),
        SONG_TITLE(null);

        /**
         * The fixed name, or null if the name is from the track.
         */
        @Nullable
        private final String text;

        ActivityName(@Nullable String text) {
            this.text = text;
        }

        String getText(DiscordRpcManager.Track track) {
            if (text != null) return text;
            return this == ARTIST ? track.artist : track.title;
        }
    }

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
     * Connects with the new account, or disconnects after logging out.
     */
    public static void onLoginChanged() {
        Utils.verifyOnMainThread();
        // Without a manager nothing has played yet, and the next track connects.
        if (manager == null) return;
        if (isEnabled()) {
            manager.refresh();
        } else {
            manager.disconnect();
        }
    }

    /**
     * @return If the Discord app is installed, which shows the presence without a login.
     */
    public static boolean isDiscordAppInstalled() {
        return DiscordAppClient.isDiscordAppInstalled();
    }

    private static boolean isEnabled() {
        return Settings.DISCORD_RPC_ENABLED.get()
                && (DiscordAppClient.isDiscordAppInstalled() || DiscordAuth.isLoggedIn());
    }

    /**
     * @return Null if Discord Rich Presence is off, or has neither the Discord app nor a login.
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
