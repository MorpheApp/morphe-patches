/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import androidx.annotation.Nullable;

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
}
