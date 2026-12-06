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

import app.morphe.extension.assistant.BuiltInSetting;
import app.morphe.extension.shared.ResourceUtils;

final class MusicBuiltInSettings {
    private MusicBuiltInSettings() {
    }

    static List<BuiltInSetting> get(Runnable open) {
        List<BuiltInSetting> list = new ArrayList<>(17);
        add(list, open, "restricted_mode",
                "restricted", "mature", "explicit", "kids", "filter");
        add(list, open, "captions",
                "captions", "subtitles", "lyrics", "cc");
        add(list, open, "equalizer",
                "equalizer", "eq", "bass", "treble", "sound");
        add(list, open, "autoplay",
                "autoplay", "autoplaying", "endless", "radio", "queue");
        add(list, open, "external_devices",
                "car", "bluetooth", "headset", "headphones", "auto", "start");
        add(list, open, "double_tap_seek",
                "seek", "skip", "forward", "rewind", "seconds");
        add(list, open, "audio_quality_mobile",
                "audio", "quality", "bitrate", "mobile", "data");
        add(list, open, "audio_quality_wifi",
                "audio", "quality", "bitrate", "wifi", "high");
        add(list, open, "limit_mobile_data",
                "data", "mobile", "hd", "saver");
        add(list, open, "no_music_videos",
                "video", "audio", "only", "music video");
        add(list, open, "no_podcast_videos",
                "podcast", "video", "audio", "only");
        add(list, open, "device_files",
                "device", "local", "files", "mp3", "offline");
        add(list, open, "download_wifi",
                "download", "wifi", "mobile", "data");
        add(list, open, "download_quality",
                "download", "offline", "quality");
        add(list, open, "smart_downloads",
                "smart", "download", "automatic", "offline");
        add(list, open, "notifications",
                "notification", "push", "alert", "notify");
        add(list, open, "history",
                "history", "pause", "privacy", "search");
        return Collections.unmodifiableList(list);
    }

    private static void add(
            List<BuiltInSetting> list,
            Runnable open,
            String id,
            String... keywords) {
        String prefix = "morphe_music_builtin_" + id;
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
