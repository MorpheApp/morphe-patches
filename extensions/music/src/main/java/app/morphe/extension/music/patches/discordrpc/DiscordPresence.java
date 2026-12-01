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
 * Builds the local Discord RPC activity payloads.
 */
final class DiscordPresence {

    private static final int ACTIVITY_TYPE_LISTENING = 2;
    private static final String ACTIVITY_NAME = "YouTube Music";
    private static final String TRACK_URL = "https://music.youtube.com/watch?v=";

    // Field limits of Discord activities.
    private static final int MAX_TEXT_LENGTH = 128;
    private static final int MAX_BUTTON_LABEL_LENGTH = 32;

    private DiscordPresence() {
    }

    /**
     * @param imageUrl Public URL of the artwork, or null to show no image.
     */
    static JSONObject listening(DiscordRpcManager.Track track, boolean playing, long startTimeMs,
                                @Nullable String imageUrl) throws JSONException {
        JSONObject activity = new JSONObject()
                .put("name", ACTIVITY_NAME)
                .put("type", ACTIVITY_TYPE_LISTENING)
                .put("status_display_type", 0);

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

        if (imageUrl != null && !imageUrl.isBlank()) {
            JSONObject assets = new JSONObject().put("large_image", imageUrl);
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
            String url = TRACK_URL + track.videoId;
            activity.put("details_url", url);
            activity.put("buttons", new JSONArray().put(new JSONObject()
                    .put("label", truncate(label, MAX_BUTTON_LABEL_LENGTH))
                    .put("url", url)));
        }

        return activity;
    }

    static String frame(@Nullable JSONObject activity, int pid, String nonce) throws JSONException {
        return new JSONObject()
                .put("cmd", "SET_ACTIVITY")
                .put("nonce", nonce)
                .put("args", new JSONObject()
                        .put("pid", pid)
                        .put("activity", activity == null ? JSONObject.NULL : activity))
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
