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
import java.util.function.Consumer;

import androidx.annotation.Nullable;

import app.morphe.extension.assistant.BuiltInSetting;
import app.morphe.extension.shared.ResourceUtils;

final class YouTubeBuiltInSettings {
    private static final String PAGE_PREFIX = "com.google.android.apps.youtube.app.settings.";
    private static final String PAGE_GENERAL = PAGE_PREFIX + "GeneralPrefsFragment";
    private static final String PAGE_AUTOPLAY = PAGE_PREFIX + "AutoplayPrefsFragment";
    private static final String PAGE_DATA_SAVING = PAGE_PREFIX + "datasaving.DataSavingPrefsFragment";
    private static final String PAGE_VIDEO_QUALITY = PAGE_PREFIX + "videoquality.VideoQualityPrefsFragment";
    private static final String PAGE_OFFLINE = PAGE_PREFIX + "OfflinePrefsFragment";
    private static final String PAGE_LANGUAGE = PAGE_PREFIX + "language.LanguagePrefsFragment";
    private static final String PAGE_TIME_MANAGEMENT = PAGE_PREFIX + "timemanagement.TimeManagementPrefsFragment";
    private static final String PAGE_NOTIFICATIONS = PAGE_PREFIX + "NotificationPrefsFragment";
    private static final String PAGE_PRIVACY = PAGE_PREFIX + "PrivacyPrefsFragment";

    private YouTubeBuiltInSettings() {
    }

    static List<BuiltInSetting> get(Consumer<String> openPage) {
        List<BuiltInSetting> list = new ArrayList<>(23);
        add(list, openPage, "appearance", PAGE_GENERAL,
                "dark", "dark mode", "mode", "theme", "light", "night", "black", "white");
        add(list, openPage, "playback_in_feeds", PAGE_GENERAL,
                "autoplay", "autoplaying", "feed", "preview", "scroll", "muted", "home");
        add(list, openPage, "rotate_shorts", PAGE_GENERAL,
                "shorts", "rotate", "landscape", "horizontal");
        add(list, openPage, "location", PAGE_GENERAL,
                "country", "region", "location", "trending");
        add(list, openPage, "restricted_mode", PAGE_GENERAL,
                "restricted", "mature", "kids", "family", "filter", "safe");
        add(list, openPage, "stats_for_nerds", PAGE_GENERAL,
                "stats", "nerds", "codec", "bitrate", "debug");
        add(list, openPage, "autoplay_next", PAGE_AUTOPLAY,
                "autoplay", "autoplaying", "next", "continuous", "suggested");
        add(list, openPage, "double_tap_seek", PAGE_AUTOPLAY,
                "seek", "skip", "forward", "rewind", "seconds", "double");
        add(list, openPage, "zoom_to_fill", PAGE_AUTOPLAY,
                "zoom", "fill", "crop", "fullscreen", "stretch");
        add(list, openPage, "picture_in_picture", PAGE_AUTOPLAY,
                "pip", "miniplayer", "floating", "window", "home");
        add(list, openPage, "captions", null,
                "captions", "subtitles", "cc", "text");
        add(list, openPage, "data_saving", PAGE_DATA_SAVING,
                "data", "saver", "mobile", "cellular");
        add(list, openPage, "video_quality", PAGE_VIDEO_QUALITY,
                "quality", "resolution", "hd", "1080", "4k", "default");
        add(list, openPage, "background_play", PAGE_OFFLINE,
                "background", "screen", "off", "audio", "lock");
        add(list, openPage, "download_quality", PAGE_OFFLINE,
                "download", "offline", "quality");
        add(list, openPage, "download_wifi", PAGE_OFFLINE,
                "download", "wifi", "mobile", "data");
        add(list, openPage, "app_language", PAGE_LANGUAGE,
                "language", "translate", "english");
        add(list, openPage, "preferred_languages", PAGE_LANGUAGE,
                "language", "audio", "dubbed", "track");
        add(list, openPage, "bedtime_reminder", PAGE_TIME_MANAGEMENT,
                "bedtime", "sleep", "night", "reminder");
        add(list, openPage, "break_reminder", PAGE_TIME_MANAGEMENT,
                "break", "reminder", "time", "limit");
        add(list, openPage, "notifications", PAGE_NOTIFICATIONS,
                "notification", "push", "alert", "notify");
        add(list, openPage, "watch_history", PAGE_PRIVACY,
                "history", "watched", "pause", "clear", "delete");
        add(list, openPage, "search_history", PAGE_PRIVACY,
                "history", "search", "pause", "clear", "delete");
        return Collections.unmodifiableList(list);
    }

    private static void add(
            List<BuiltInSetting> list,
            Consumer<String> openPage,
            String id,
            @Nullable String page,
            String... keywords) {
        String prefix = "morphe_youtube_builtin_" + id;
        String title = optionalString(prefix + "_title");
        if (title.isEmpty()) {
            return;
        }
        String path = optionalString(prefix + "_path");
        String does = optionalString(prefix + "_does");
        list.add(new BuiltInSetting(id, title, path, does, keywords, () -> openPage.accept(page)));
    }

    private static String optionalString(String key) {
        if (ResourceUtils.getStringIdentifier(key) == 0) {
            return "";
        }
        String value = str(key);
        return value != null ? value : "";
    }
}
