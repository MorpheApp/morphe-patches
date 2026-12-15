/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import static app.morphe.extension.shared.StringRef.str;

import androidx.annotation.Nullable;

import java.util.List;

import app.morphe.extension.shared.ResourceUtils;

public final class BuiltInSetting {
    public static final String KEY_PREFIX = "builtin_";

    public final String id;
    public final String key;
    public final String title;
    public final String path;
    public final String does;
    public final String[] keywords;
    @Nullable
    public final Runnable open;

    public BuiltInSetting(
            String id,
            String title,
            String path,
            String does,
            String[] keywords,
            @Nullable Runnable open) {
        this.id = id;
        this.key = KEY_PREFIX + id;
        this.title = title;
        this.path = path;
        this.does = does;
        this.keywords = keywords != null ? keywords : new String[0];
        this.open = open;
    }

    /**
     * Adds the setting with the title, path and description strings of [stringPrefix] + [id],
     * if the strings have its title.
     */
    public static void addFromStrings(
            List<BuiltInSetting> list,
            String stringPrefix,
            String id,
            @Nullable Runnable open,
            String... keywords) {
        String prefix = stringPrefix + id;
        String title = optionalString(prefix + "_title");
        if (title.isEmpty()) {
            return;
        }
        String path = optionalString(prefix + "_path");
        String does = optionalString(prefix + "_does");
        list.add(new BuiltInSetting(id, title, path, does, keywords, open));
    }

    /**
     * @return The string, or an empty string if the strings do not have it.
     */
    static String optionalString(String key) {
        if (ResourceUtils.getStringIdentifier(key) == 0) {
            return "";
        }
        String value = str(key);
        return value != null ? value : "";
    }
}
