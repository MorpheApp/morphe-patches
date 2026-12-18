/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.discordrpc;

import android.media.session.PlaybackState;

import androidx.annotation.Nullable;

import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;

/**
 * Shows the playing track or video on the Discord profile.
 * The app specific patch turns the media session metadata into a {@link Track}.
 */
@SuppressWarnings("unused")
public final class DiscordRpcPatch {

    /**
     * Name of the activity, shown as "Listening to (name)" or "Watching (name)".
     */
    public enum ActivityName {
        YOUTUBE("YouTube"),
        YOUTUBE_MORPHE("YouTube Morphe"),
        YOUTUBE_MUSIC("YouTube Music"),
        YOUTUBE_MUSIC_MORPHE("YouTube Music Morphe"),
        YT_MUSIC("YT Music"),
        YT_MUSIC_MORPHE("YT Music Morphe"),
        /**
         * Artist of the song, or channel of the video.
         */
        AUTHOR(null),
        /**
         * Title of the song or video.
         */
        TITLE(null),
        /**
         * Custom text with the same placeholders as the templates.
         */
        CUSTOM(null);

        /**
         * The fixed name, or null if the name is from the track.
         */
        @Nullable
        private final String text;

        ActivityName(@Nullable String text) {
            this.text = text;
        }

        String getText(Track track) {
            if (text != null) return text;
            return switch (this) {
                case AUTHOR -> track.author;
                case CUSTOM -> DiscordPresence.renderTemplate(
                        SharedYouTubeSettings.DISCORD_RPC_CUSTOM_ACTIVITY_NAME, track);
                default -> track.title;
            };
        }
    }

    /**
     * The custom activity name is only used if it is the chosen activity name.
     */
    public static final class CustomActivityNameAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return SharedYouTubeSettings.DISCORD_RPC_ENABLED.get()
                    && SharedYouTubeSettings.DISCORD_RPC_ACTIVITY_NAME.get() == ActivityName.CUSTOM;
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(SharedYouTubeSettings.DISCORD_RPC_ENABLED,
                    SharedYouTubeSettings.DISCORD_RPC_ACTIVITY_NAME);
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
     * @return If Discord Rich Presence is on, and has the Discord app or a login.
     */
    public static boolean isEnabled() {
        return SharedYouTubeSettings.DISCORD_RPC_ENABLED.get()
                && (DiscordAppClient.isDiscordAppInstalled() || DiscordAuth.isLoggedIn());
    }

    /**
     * Called by the app specific patch with the track of the media session metadata.
     * Does nothing if Discord Rich Presence is off.
     */
    public static void onTrackChanged(Track track) {
        Utils.verifyOnMainThread();
        DiscordRpcManager current = getManager();
        if (current != null) {
            current.onTrackChanged(track);
        }
    }

    /**
     * Removes the shown presence without disconnecting, for example while the current
     * track is hidden by the app specific patch. A later track change shows the presence again.
     */
    public static void clearPresence() {
        Utils.verifyOnMainThread();
        DiscordRpcManager current = getManager();
        if (current != null) {
            current.clearPresence();
        }
    }

    /**
     * Injection point.
     */
    public static void onSetPlaybackState(@Nullable PlaybackState state) {
        // YouTube also sets the playback state from its player threads.
        Utils.runOnMainThreadNowOrLater(() -> {
            try {
                DiscordRpcManager current = getManager();
                if (current != null && state != null) {
                    current.onSetPlaybackState(state);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onSetPlaybackState failure", ex);
            }
        });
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
