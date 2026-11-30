/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.discordrpc;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.settings.StringSetting;

/**
 * Builds the gateway presence update payloads.
 */
final class DiscordPresence {

    private static final int OPCODE_PRESENCE_UPDATE = 3;
    private static final int ACTIVITY_TYPE_LISTENING = 2;
    private static final String ACTIVITY_NAME = "YouTube Music";
    private static final String TRACK_URL = "https://music.youtube.com/watch?v=";

    // Field limits of Discord activities.
    private static final int MAX_TEXT_LENGTH = 128;
    private static final int MAX_BUTTON_LABEL_LENGTH = 32;

    private DiscordPresence() {
    }

    /**
     * Presence with no activity, which removes the track from the profile.
     */
    static String clear() throws JSONException {
        return presenceUpdate(new JSONArray());
    }

    /**
     * @param imageAsset Asset key of the artwork, or null to show no image.
     */
    static String listening(DiscordRpcManager.Track track, boolean playing, long startTimeMs,
                            @Nullable String imageAsset) throws JSONException {
        JSONObject activity = new JSONObject()
                .put("name", ACTIVITY_NAME)
                .put("type", ACTIVITY_TYPE_LISTENING)
                .put("application_id", DiscordApi.APPLICATION_ID);

        putIfNotBlank(activity, "details", renderTemplate(
                Settings.DISCORD_RPC_DETAILS_TEMPLATE, track));
        putIfNotBlank(activity, "state", renderTemplate(
                Settings.DISCORD_RPC_STATE_TEMPLATE, track));

        if (playing && Settings.DISCORD_RPC_SHOW_TIMESTAMPS.get()) {
            JSONObject timestamps = new JSONObject().put("start", startTimeMs);
            if (track.durationMs > 0) {
                timestamps.put("end", startTimeMs + track.durationMs);
            }
            activity.put("timestamps", timestamps);
        }

        if (imageAsset != null) {
            JSONObject assets = new JSONObject().put("large_image", imageAsset);
            if (Settings.DISCORD_RPC_SHOW_ALBUM.get()) {
                putIfNotBlank(assets, "large_text", track.album);
            }
            activity.put("assets", assets);
        }

        if (Settings.DISCORD_RPC_SHOW_BUTTONS.get() && !track.videoId.isEmpty()) {
            String label = Settings.DISCORD_RPC_BUTTON_LABEL.get();
            if (label.isBlank()) {
                label = Settings.DISCORD_RPC_BUTTON_LABEL.defaultValue;
            }
            activity.put("buttons", new JSONArray().put(truncate(label, MAX_BUTTON_LABEL_LENGTH)));
            activity.put("metadata", new JSONObject().put("button_urls",
                    new JSONArray().put(TRACK_URL + track.videoId)));
        }

        return presenceUpdate(new JSONArray().put(activity));
    }

    private static String presenceUpdate(JSONArray activities) throws JSONException {
        JSONObject data = new JSONObject()
                .put("since", 0)
                .put("activities", activities)
                .put("status", "online")
                .put("afk", false);
        return new JSONObject()
                .put("op", OPCODE_PRESENCE_UPDATE)
                .put("d", data)
                .toString();
    }

    /**
     * Fills in the placeholders {song.name}, {artist.name} and {album.name}.
     * A blank template uses the default template.
     */
    private static String renderTemplate(
            StringSetting setting,
            DiscordRpcManager.Track track) {
        String template = setting.get();
        if (template.isBlank()) {
            template = setting.defaultValue;
        }
        return template
                .replace("{song.name}", track.title)
                .replace("{artist.name}", track.artist)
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
