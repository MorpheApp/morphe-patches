/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.discordrpc;

import org.json.JSONArray;
import org.json.JSONObject;

import app.morphe.extension.shared.Logger;

/**
 * Builds Discord Rich Presence payloads and renders templates,
 * modeled after Metrolist's DiscordPresence, DiscordActivityBuilder, and DiscordTemplateRenderer.
 */
public final class DiscordPresenceBuilder {
    public static final String DISCORD_APP_ID = "1447278780795064401";
    public static final String YOUTUBE_WATCH_URL = "https://music.youtube.com/watch?v=";
    public static final String DEFAULT_DETAILS_TEMPLATE = "{song.name}";
    public static final String DEFAULT_STATE_TEMPLATE = "{artist.name}";
    public static final String DEFAULT_BUTTON1_LABEL = "Listen on YouTube Music";
    public static final int ACTIVITY_TYPE_LISTENING = 2;

    private static final int MAX_ACTIVITY_TEXT = 128;
    private static final int MAX_ACTIVITY_URL = 512;
    private static final int MAX_ASSET_IMAGE = 313;
    private static final int MAX_BUTTON_LABEL = 32;

    private DiscordPresenceBuilder() {
    }

    public static String renderTemplate(
            String template,
            String title,
            String artist,
            String album,
            String songId
    ) {
        if (template == null) return "";
        String safeTitle = title != null ? title : "";
        String safeArtist = artist != null ? artist : "";
        String safeAlbum = album != null ? album : "";
        String safeSongId = songId != null ? songId : "";
        String songUrl = !safeSongId.isEmpty() ? YOUTUBE_WATCH_URL + safeSongId : "";

        return template
                .replace("{song.name}", safeTitle)
                .replace("{song_name}", safeTitle)
                .replace("{song.title}", safeTitle)
                .replace("{song_title}", safeTitle)
                .replace("{song.url}", songUrl)
                .replace("{song_url}", songUrl)
                .replace("{artist.name}", safeArtist)
                .replace("{artist_name}", safeArtist)
                .replace("{album.name}", safeAlbum)
                .replace("{album_name}", safeAlbum)
                .replace("{video_id}", safeSongId)
                .replace("{video.id}", safeSongId)
                .replace("{song.id}", safeSongId)
                .replace("{song_id}", safeSongId);
    }

    public static String buildClearPresence() {
        return buildPresenceFrame(null);
    }

    public static String buildListeningPresence(
            String title,
            String artist,
            String album,
            String songId,
            String largeImageAsset,
            Long startTimestampMs,
            Long endTimestampMs,
            String detailsTemplate,
            String stateTemplate,
            boolean showAlbum,
            boolean showButtons,
            String buttonLabel
    ) {
        try {
            JSONObject activity = new JSONObject();
            String details = renderTemplate(
                    isNotBlank(detailsTemplate) ? detailsTemplate : DEFAULT_DETAILS_TEMPLATE,
                    title, artist, album, songId);
            String state = renderTemplate(
                    isNotBlank(stateTemplate) ? stateTemplate : DEFAULT_STATE_TEMPLATE,
                    title, artist, album, songId);

            activity.put("name", truncate("YouTube Music", MAX_ACTIVITY_TEXT));
            activity.put("type", ACTIVITY_TYPE_LISTENING);
            activity.put("application_id", DISCORD_APP_ID);
            activity.put("created_at", System.currentTimeMillis());

            if (isNotBlank(details)) {
                activity.put("details", truncate(details, MAX_ACTIVITY_TEXT));
            }
            if (isNotBlank(state)) {
                activity.put("state", truncate(state, MAX_ACTIVITY_TEXT));
            }

            if (startTimestampMs != null || endTimestampMs != null) {
                JSONObject timestamps = new JSONObject();
                if (startTimestampMs != null && startTimestampMs > 0) {
                    timestamps.put("start", startTimestampMs);
                }
                if (endTimestampMs != null && endTimestampMs > 0) {
                    timestamps.put("end", endTimestampMs);
                }
                if (timestamps.length() > 0) {
                    activity.put("timestamps", timestamps);
                }
            }

            if (isNotBlank(largeImageAsset) && largeImageAsset.length() <= MAX_ASSET_IMAGE) {
                JSONObject assets = new JSONObject();
                assets.put("large_image", largeImageAsset);
                if (showAlbum && isNotBlank(album)) {
                    assets.put("large_text", truncate(album, MAX_ACTIVITY_TEXT));
                }
                activity.put("assets", assets);
            }

            if (showButtons && isNotBlank(songId)) {
                String label = isNotBlank(buttonLabel) ? buttonLabel : DEFAULT_BUTTON1_LABEL;
                String url = YOUTUBE_WATCH_URL + songId;
                if (url.length() <= MAX_ACTIVITY_URL) {
                    JSONArray buttons = new JSONArray();
                    buttons.put(truncate(label, MAX_BUTTON_LABEL));
                    activity.put("buttons", buttons);

                    JSONArray buttonUrls = new JSONArray();
                    buttonUrls.put(url);
                    JSONObject metadata = new JSONObject();
                    metadata.put("button_urls", buttonUrls);
                    activity.put("metadata", metadata);
                }
            }

            return buildPresenceFrame(activity);
        } catch (Exception ex) {
            Logger.printException(() -> "Failed to build Discord listening presence", ex);
            return buildClearPresence();
        }
    }

    private static String buildPresenceFrame(JSONObject activity) {
        try {
            JSONArray activities = new JSONArray();
            if (activity != null) {
                activities.put(activity);
            }

            JSONObject d = new JSONObject();
            d.put("since", 0);
            d.put("activities", activities);
            d.put("status", "online");
            d.put("afk", false);

            JSONObject root = new JSONObject();
            root.put("op", 3);
            root.put("d", d);
            return root.toString();
        } catch (Exception ex) {
            Logger.printException(() -> "Failed to build Discord presence frame", ex);
            return "{\"op\":3,\"d\":{\"since\":0,\"activities\":[],\"status\":\"online\",\"afk\":false}}";
        }
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static boolean isNotBlank(String s) {
        return s != null && !s.isBlank();
    }
}
