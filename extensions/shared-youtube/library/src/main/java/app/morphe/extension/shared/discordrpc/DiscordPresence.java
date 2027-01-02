/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.discordrpc;

import static app.morphe.extension.shared.patches.AppCheckPatch.IS_YOUTUBE_MUSIC;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.settings.StringSetting;

/**
 * Builds the activity of the presence, and the gateway presence update payloads.
 * The local Discord app takes the same activity, with a few fields in another form.
 */
final class DiscordPresence {

    private static final int OPCODE_PRESENCE_UPDATE = 3;
    private static final int ACTIVITY_TYPE_LISTENING = 2;
    private static final int ACTIVITY_TYPE_WATCHING = 3;
    /**
     * "Listening to" a song on YouTube Music, "Watching" a video on YouTube.
     */
    private static final int ACTIVITY_TYPE = IS_YOUTUBE_MUSIC
            ? ACTIVITY_TYPE_LISTENING
            : ACTIVITY_TYPE_WATCHING;
    private static final String TRACK_URL = IS_YOUTUBE_MUSIC
            ? "https://music.youtube.com/watch?v="
            : "https://www.youtube.com/watch?v=";

    // Field limits of Discord activities.
    private static final int MAX_TEXT_LENGTH = 128;
    private static final int MAX_BUTTON_LABEL_LENGTH = 32;

    private DiscordPresence() {
    }

    /**
     * @param image Artwork, or null to show no image: an asset key for the gateway,
     *              or the image URL for the local Discord app.
     * @param local If the activity is for the local Discord app.
     */
    static JSONObject activity(Track track, boolean playing, long startTimeMs,
                                @Nullable String image, boolean local) throws JSONException {
        // A track without a video, such as a local file, has no link.
        String trackUrl = track.videoId.isEmpty() ? null : TRACK_URL + track.videoId;
        String name = SharedYouTubeSettings.DISCORD_RPC_ACTIVITY_NAME.get().getText(track).trim();
        if (name.isEmpty()) {
            // Discord does not show an activity without a name.
            name = SharedYouTubeSettings.DISCORD_RPC_ACTIVITY_NAME.defaultValue.getText(track);
        }
        JSONObject activity = new JSONObject()
                .put("name", truncate(name, MAX_TEXT_LENGTH))
                .put("type", ACTIVITY_TYPE);
        activity.put("status_display_type", switch (SharedYouTubeSettings.DISCORD_RPC_DISPLAY_TEXT.get()) {
            case PLAYER_NAME -> 0;
            case ARTIST_LINE -> 1;
            case TITLE_LINE -> 2;
        });
        if (trackUrl != null && SharedYouTubeSettings.DISCORD_RPC_LINK_TITLE.get()) {
            activity.put("details_url", trackUrl);
        }
        if (SharedYouTubeSettings.DISCORD_RPC_LINK_ARTIST.get() && !track.author.isBlank()) {
            activity.put("state_url", (IS_YOUTUBE_MUSIC
                    ? "https://music.youtube.com/search?q=" : "https://www.youtube.com/results?search_query=")
                    + java.net.URLEncoder.encode(track.author, java.nio.charset.StandardCharsets.UTF_8));
        }
        if (!local) {
            // The local Discord app knows the application from the connection.
            activity.put("application_id", DiscordApi.APPLICATION_ID);
        }

        putIfNotBlank(activity, "details", renderTemplate(
                SharedYouTubeSettings.DISCORD_RPC_DETAILS_TEMPLATE, track));
        putIfNotBlank(activity, "state", renderTemplate(
                SharedYouTubeSettings.DISCORD_RPC_STATE_TEMPLATE, track));

        if ((playing || (SharedYouTubeSettings.DISCORD_RPC_FREEZE_WHEN_PAUSED.get() && track.durationMs > 0))
                && SharedYouTubeSettings.DISCORD_RPC_SHOW_TIMESTAMPS.get()) {
            JSONObject timestamps = new JSONObject().put("start", startTimeMs);
            if (track.durationMs > 0) {
                timestamps.put("end", startTimeMs + track.durationMs);
            }
            activity.put("timestamps", timestamps);
        }

        if (image != null) {
            JSONObject assets = new JSONObject().put("large_image", image);
            if (SharedYouTubeSettings.DISCORD_RPC_SHOW_ALBUM.get()) {
                putIfNotBlank(assets, "large_text", track.album);
            }
            activity.put("assets", assets);
        }

        if (trackUrl != null && SharedYouTubeSettings.DISCORD_RPC_SHOW_BUTTONS.get()) {
            String label = SharedYouTubeSettings.DISCORD_RPC_BUTTON_LABEL.get();
            if (label.isBlank()) {
                label = SharedYouTubeSettings.DISCORD_RPC_BUTTON_LABEL.defaultValue;
            }
            label = truncate(label, MAX_BUTTON_LABEL_LENGTH);
            if (local) {
                activity.put("buttons", new JSONArray().put(new JSONObject()
                        .put("label", label)
                        .put("url", trackUrl)));
            } else {
                activity.put("buttons", new JSONArray().put(label));
                activity.put("metadata", new JSONObject().put("button_urls",
                        new JSONArray().put(trackUrl)));
            }
        }

        return activity;
    }

    /**
     * @param activity The activity to show, or null to remove the track from the profile.
     * @param status   Status the user chose in Discord, so the update does not change it.
     */
    static String gatewayPresenceUpdate(@Nullable JSONObject activity, String status) throws JSONException {
        JSONArray activities = new JSONArray();
        if (activity != null) {
            activities.put(activity);
        }
        JSONObject data = new JSONObject()
                .put("since", 0)
                .put("activities", activities)
                .put("status", status)
                .put("afk", true);
        return new JSONObject()
                .put("op", OPCODE_PRESENCE_UPDATE)
                .put("d", data)
                .toString();
    }

    /**
     * Fills in the placeholders {song.name}, {artist.name} and {album.name} of YouTube Music,
     * and {video.name} and {channel.name} of YouTube. A blank template uses the default template.
     */
    static String renderTemplate(StringSetting setting, Track track) {
        String template = setting.get();
        if (template.isBlank()) {
            template = setting.defaultValue;
        }
        return template
                .replace("{song.name}", track.title)
                .replace("{video.name}", track.title)
                .replace("{artist.name}", track.author)
                .replace("{channel.name}", track.author)
                .replace("{album.name}", track.album);
    }

    private static void putIfNotBlank(JSONObject object, String key, String text) throws JSONException {
        if (!text.isBlank()) {
            object.put(key, truncate(text.trim(), MAX_TEXT_LENGTH));
        }
    }

    private static String truncate(String text, int maxLength) {
        return text.length() <= maxLength ? text : text.substring(0, maxLength);
    }
}
