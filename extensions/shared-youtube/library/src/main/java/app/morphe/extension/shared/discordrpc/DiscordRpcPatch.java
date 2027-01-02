/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.discordrpc;

import android.os.Handler;
import android.os.Looper;

import android.media.session.PlaybackState;

import androidx.annotation.Nullable;

import java.io.IOException;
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
     * The animated artwork is uploaded to Discord, which needs the login.
     */
    public static final class AnimatedArtworkAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return SharedYouTubeSettings.DISCORD_RPC_ENABLED.get() && DiscordAuth.isLoggedIn();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(SharedYouTubeSettings.DISCORD_RPC_ENABLED,
                    SharedYouTubeSettings.DISCORD_RPC_REFRESH_TOKEN);
        }
    }

    /**
     * Creates the animated artwork of a track, which is shown instead of the preview of the video.
     */
    public interface AnimatedArtworkSource {
        /**
         * Called on a background thread, and only if the artwork is shown.
         * The thread is interrupted if the artwork is no longer needed.
         *
         * @return Animated WebP image.
         */
        byte[] createImage() throws IOException;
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
            ++excludedCheckGeneration;
            if (isExcludedAuthor(track.author)) {
                current.clearPresence();
                return;
            }
            java.util.Set<String> excludedIds = ExcludedAuthors.parseIds(
                    SharedYouTubeSettings.DISCORD_RPC_EXCLUDED_AUTHOR_IDS.get());
            if (excludedIds.isEmpty() || track.videoId == null || track.videoId.isEmpty()) {
                current.onTrackChanged(track);
                return;
            }
            // Clear right away and hold the presence until the author ID check
            // finishes, so an excluded artist never flashes on the profile.
            current.clearPresence();
            final int generation = ++excludedCheckGeneration;
            new Thread(() -> {
                boolean excluded = ExcludedAuthors.matches(excludedIds,
                        ExcludedAuthors.authorForVideo(track.videoId), track.author);
                new Handler(Looper.getMainLooper()).post(() -> {
                    // A newer track superseded this check.
                    if (generation != excludedCheckGeneration) return;
                    DiscordRpcManager manager = getManager();
                    if (manager == null) return;
                    if (excluded) {
                        manager.clearPresence();
                    } else {
                        manager.onTrackChanged(track);
                    }
                });
            }, "discord-rpc-excluded-check").start();
        }
    }

    /**
     * Called by the app specific patch when the animated artwork of the track is found,
     * and when the track no longer has one.
     *
     * @param source Null if there is no animated artwork.
     */
    public static void setAnimatedArtwork(String videoId, @Nullable AnimatedArtworkSource source) {
        Utils.verifyOnMainThread();
        DiscordRpcManager current = getManager();
        if (current != null) {
            current.setAnimatedArtwork(videoId, source);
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

    private static volatile int excludedCheckGeneration;

    private static boolean isExcludedAuthor(String author) {
        if (author == null || author.isBlank()) return false;
        String excluded = SharedYouTubeSettings.DISCORD_RPC_EXCLUDED_AUTHORS.get();
        for (String name : excluded.split("\\R")) {
            if (!name.isBlank() && name.strip().equalsIgnoreCase(author.strip())) return true;
        }
        return false;
    }
}
