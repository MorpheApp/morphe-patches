/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.assistant;

import static app.morphe.extension.shared.StringRef.str;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.assistant.BuiltInSetting;
import app.morphe.extension.shared.ResourceUtils;

final class YouTubeBuiltInSettings {
    private YouTubeBuiltInSettings() {
    }

    static List<BuiltInSetting> get(Runnable open) {
        List<BuiltInSetting> list = new ArrayList<>(23);
        add(list, open, "appearance",
                "dark", "dark mode", "mode", "theme", "light", "night", "black", "white");
        add(list, open, "playback_in_feeds",
                "autoplay", "autoplaying", "feed", "preview", "scroll", "muted", "home");
        add(list, open, "rotate_shorts",
                "shorts", "rotate", "landscape", "horizontal");
        add(list, open, "location",
                "country", "region", "location", "trending");
        add(list, open, "restricted_mode",
                "restricted", "mature", "kids", "family", "filter", "safe");
        add(list, open, "stats_for_nerds",
                "stats", "nerds", "codec", "bitrate", "debug");
        add(list, open, "autoplay_next",
                "autoplay", "autoplaying", "next", "continuous", "suggested");
        add(list, open, "double_tap_seek",
                "seek", "skip", "forward", "rewind", "seconds", "double");
        add(list, open, "zoom_to_fill",
                "zoom", "fill", "crop", "fullscreen", "stretch");
        add(list, open, "picture_in_picture",
                "pip", "miniplayer", "floating", "window", "home");
        add(list, open, "captions",
                "captions", "subtitles", "cc", "text");
        add(list, open, "data_saving",
                "data", "saver", "mobile", "cellular");
        add(list, open, "video_quality",
                "quality", "resolution", "hd", "1080", "4k", "default");
        add(list, open, "background_play",
                "background", "screen", "off", "audio", "lock");
        add(list, open, "download_quality",
                "download", "offline", "quality");
        add(list, open, "download_wifi",
                "download", "wifi", "mobile", "data");
        add(list, open, "app_language",
                "language", "translate", "english");
        add(list, open, "preferred_languages",
                "language", "audio", "dubbed", "track");
        add(list, open, "bedtime_reminder",
                "bedtime", "sleep", "night", "reminder");
        add(list, open, "break_reminder",
                "break", "reminder", "time", "limit");
        add(list, open, "notifications",
                "notification", "push", "alert", "notify");
        add(list, open, "watch_history",
                "history", "watched", "pause", "clear", "delete");
        add(list, open, "search_history",
                "history", "search", "pause", "clear", "delete");
        return Collections.unmodifiableList(list);
    }

    private static void add(
            List<BuiltInSetting> list,
            Runnable open,
            String id,
            String... keywords) {
        String prefix = "morphe_youtube_builtin_" + id;
        String title = optionalString(prefix + "_title");
        if (title.isEmpty()) {
            return;
        }
        String path = optionalString(prefix + "_path");
        String does = optionalString(prefix + "_does");
        list.add(new BuiltInSetting(id, title, path, does, keywords, open));
    }

    private static String optionalString(String key) {
        if (ResourceUtils.getStringIdentifier(key) == 0) {
            return "";
        }
        String value = str(key);
        return value != null ? value : "";
    }
}
