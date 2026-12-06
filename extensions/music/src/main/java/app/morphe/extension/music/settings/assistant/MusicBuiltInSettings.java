/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.assistant;

import static app.morphe.extension.shared.StringRef.str;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

import androidx.annotation.Nullable;

import app.morphe.extension.assistant.BuiltInSetting;
import app.morphe.extension.shared.ResourceUtils;

final class MusicBuiltInSettings {
    private static final String PAGE_PREFIX = "com.google.android.apps.youtube.music.settings.fragment.";
    private static final String PAGE_GENERAL = PAGE_PREFIX + "GeneralSettingsFragment";
    private static final String PAGE_PLAYBACK = PAGE_PREFIX + "PlaybackSettingsFragment";
    private static final String PAGE_DATA_SAVING = PAGE_PREFIX + "DataSavingSettingsFragment";
    private static final String PAGE_OFFLINE = PAGE_PREFIX + "OfflineSettingsFragmentCompat";
    private static final String PAGE_NOTIFICATIONS = PAGE_PREFIX + "NotificationsSettingsFragment";
    private static final String PAGE_PRIVACY = PAGE_PREFIX + "PrivacyPrefsFragmentCompat";

    private MusicBuiltInSettings() {
    }

    static List<BuiltInSetting> get(Consumer<String> openPage) {
        List<BuiltInSetting> list = new ArrayList<>(17);
        add(list, openPage, "restricted_mode", PAGE_GENERAL,
                "restricted", "mature", "explicit", "kids", "filter");
        add(list, openPage, "captions", PAGE_GENERAL,
                "captions", "subtitles", "lyrics", "cc");
        add(list, openPage, "equalizer", PAGE_PLAYBACK,
                "equalizer", "eq", "bass", "treble", "sound");
        add(list, openPage, "autoplay", PAGE_PLAYBACK,
                "autoplay", "autoplaying", "endless", "radio", "queue");
        add(list, openPage, "external_devices", PAGE_PLAYBACK,
                "car", "bluetooth", "headset", "headphones", "auto", "start");
        add(list, openPage, "double_tap_seek", PAGE_PLAYBACK,
                "seek", "skip", "forward", "rewind", "seconds");
        add(list, openPage, "audio_quality_mobile", PAGE_DATA_SAVING,
                "audio", "quality", "bitrate", "mobile", "data");
        add(list, openPage, "audio_quality_wifi", PAGE_DATA_SAVING,
                "audio", "quality", "bitrate", "wifi", "high");
        add(list, openPage, "limit_mobile_data", PAGE_DATA_SAVING,
                "data", "mobile", "hd", "saver");
        add(list, openPage, "no_music_videos", PAGE_DATA_SAVING,
                "video", "audio", "only", "music video");
        add(list, openPage, "no_podcast_videos", PAGE_DATA_SAVING,
                "podcast", "video", "audio", "only");
        add(list, openPage, "device_files", PAGE_OFFLINE,
                "device", "local", "files", "mp3", "offline");
        add(list, openPage, "download_wifi", PAGE_OFFLINE,
                "download", "wifi", "mobile", "data");
        add(list, openPage, "download_quality", PAGE_OFFLINE,
                "download", "offline", "quality");
        add(list, openPage, "smart_downloads", PAGE_OFFLINE,
                "smart", "download", "automatic", "offline");
        add(list, openPage, "notifications", PAGE_NOTIFICATIONS,
                "notification", "push", "alert", "notify");
        add(list, openPage, "history", PAGE_PRIVACY,
                "history", "pause", "privacy", "search");
        return Collections.unmodifiableList(list);
    }

    private static void add(
            List<BuiltInSetting> list,
            Consumer<String> openPage,
            String id,
            @Nullable String page,
            String... keywords) {
        String prefix = "morphe_music_builtin_" + id;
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
