/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.assistant;

import static app.morphe.extension.shared.StringRef.str;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

import app.morphe.extension.assistant.BuiltInSetting;
import app.morphe.extension.shared.ResourceUtils;

final class RedditBuiltInSettings {
    private static final String TARGET_ROOT = "reddit://reddit/settings";
    private static final String TARGET_ACCOUNT = "reddit://reddit/settings/account";
    private static final String TARGET_NOTIFICATIONS = "reddit://reddit/settings/notifications";

    private RedditBuiltInSettings() {
    }

    static List<BuiltInSetting> get(Consumer<String> opener) {
        List<BuiltInSetting> list = new ArrayList<>(23);
        add(list, opener, "dark_mode", TARGET_ROOT,
                "dark", "night", "black", "theme", "light", "white");
        add(list, opener, "auto_dark_mode", TARGET_ROOT,
                "dark", "automatic", "auto", "sunset", "sunrise", "system", "os");
        add(list, opener, "themes", TARGET_ROOT,
                "theme", "colour", "color", "amoled", "midnight", "black", "mint", "pony", "trees", "night");
        add(list, opener, "default_view", TARGET_ROOT,
                "card", "compact", "view", "layout", "list", "classic");
        add(list, opener, "thumbnails", TARGET_ROOT,
                "thumbnail", "preview", "image");
        add(list, opener, "show_mature", TARGET_ROOT,
                "nsfw", "mature", "adult", "18");
        add(list, opener, "blur_mature", TARGET_ROOT,
                "nsfw", "mature", "blur", "adult");
        add(list, opener, "low_data", TARGET_ROOT,
                "data", "saver", "mobile", "cellular", "quality", "bandwidth");
        add(list, opener, "text_size", TARGET_ROOT,
                "text", "font", "size", "bigger", "smaller", "larger", "read");
        add(list, opener, "autoplay_videos", TARGET_ROOT,
                "autoplay", "autoplaying", "video", "play", "wifi");
        add(list, opener, "autoplay_gifs", TARGET_ROOT,
                "autoplay", "autoplaying", "gif", "animated", "animation");
        add(list, opener, "reduce_motion", TARGET_ROOT,
                "motion", "animation", "transition", "accessibility");
        add(list, opener, "language", TARGET_ROOT,
                "language", "translate", "translation", "english");
        add(list, opener, "open_links", TARGET_ROOT,
                "link", "browser", "chrome", "url", "web");
        add(list, opener, "comment_sort", TARGET_ROOT,
                "comment", "sort", "order", "best", "top", "new");
        add(list, opener, "comment_jump", TARGET_ROOT,
                "comment", "jump", "next", "button", "navigate");
        add(list, opener, "keyword_highlights", TARGET_ROOT,
                "comment", "keyword", "highlight", "search");
        add(list, opener, "image_attribution", TARGET_ROOT,
                "save", "image", "watermark", "attribution", "share", "download");
        add(list, opener, "notifications", TARGET_NOTIFICATIONS,
                "notification", "push", "alert", "notify", "inbox", "upvote", "reply");
        add(list, opener, "chat_permissions", TARGET_ACCOUNT,
                "chat", "message", "dm", "request", "permission");
        add(list, opener, "muted_communities", TARGET_ACCOUNT,
                "mute", "community", "subreddit", "hide");
        add(list, opener, "blocked_accounts", TARGET_ACCOUNT,
                "block", "blocked", "user", "account");
        add(list, opener, "account", TARGET_ACCOUNT,
                "account", "email", "password", "login", "location");
        return Collections.unmodifiableList(list);
    }

    private static void add(
            List<BuiltInSetting> list,
            Consumer<String> opener,
            String id,
            String target,
            String... keywords) {
        String prefix = "morphe_reddit_builtin_" + id;
        String title = optionalString(prefix + "_title");
        if (title.isEmpty()) {
            return;
        }
        String path = optionalString(prefix + "_path");
        String does = optionalString(prefix + "_does");
        list.add(new BuiltInSetting(id, title, path, does, keywords, () -> opener.accept(target)));
    }

    private static String optionalString(String key) {
        if (ResourceUtils.getStringIdentifier(key) == 0) {
            return "";
        }
        String value = str(key);
        return value != null ? value : "";
    }
}
