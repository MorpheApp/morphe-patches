/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6591
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.StringSetting;

/**
 * Names of the items of a menu that were seen, such as the items of the feed video menu, so the
 * filter of the menu can list them to pick from. The names follow the language of the app.
 */
public final class DiscoveredNames {
    /** Enough for every item of a menu, without growing with names of old app versions. */
    private static final int MAX_NAMES = 60;
    /** Longer texts are not names of menu items. */
    private static final int MAX_NAME_LENGTH = 60;

    private final StringSetting setting;
    /** Synchronized on itself. Loaded once it is used. */
    @Nullable
    private Set<String> names;

    /**
     * @param setting Keeps the names, one per line.
     */
    public DiscoveredNames(StringSetting setting) {
        this.setting = setting;
    }

    private Set<String> load() {
        if (names == null) {
            names = new LinkedHashSet<>();
            for (String line : setting.get().split("\n")) {
                final String name = line.trim();
                if (!name.isEmpty()) {
                    names.add(name);
                }
            }
        }
        return names;
    }

    /**
     * Saves a name that is seen for the first time.
     */
    public void add(@Nullable CharSequence text) {
        if (text == null) return;
        final String name = text.toString().trim();
        // A text that ends with an ellipsis is shown while an item loads, such as the download item.
        if (name.isEmpty() || name.length() > MAX_NAME_LENGTH || name.contains("\n")
                || name.endsWith("…") || name.endsWith("...")) return;

        synchronized (this) {
            Set<String> loaded = load();
            if (!loaded.add(name)) return;
            if (loaded.size() > MAX_NAMES) {
                Iterator<String> oldest = loaded.iterator();
                oldest.next();
                oldest.remove();
            }
            Logger.printDebug(() -> "Discovered menu item: " + name + " of: " + setting);
            setting.save(String.join("\n", loaded));
        }
    }

    /**
     * @return The names in the order they were seen.
     */
    public List<String> get() {
        synchronized (this) {
            return new ArrayList<>(load());
        }
    }
}
