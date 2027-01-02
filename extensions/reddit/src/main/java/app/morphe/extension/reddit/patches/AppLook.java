/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7456
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.shared.StringRef.str;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import app.morphe.extension.shared.settings.Setting;

/**
 * A named combination of appearance settings.
 */
public final class AppLook {

    public enum Id {
        REDDIT,
        MINE,
        MATERIAL,
        IOS,
        ONE_UI,
        COLOR_OS,
        HARMONY_OS
    }

    public enum Part {
        BAR,
        SEARCH,
        HOME_TABS,
        TABS,
        CORNERS,
        TITLES,
        LOADING,
        BUTTONS,
        CARDS,
        AVATARS,
        COLORS
    }

    public final Id id;
    private final Map<Setting<?>, Object> values;

    AppLook(Id id, Map<Setting<?>, Object> values) {
        this.id = id;
        this.values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }

    @SuppressWarnings("unchecked")
    public <T> T valueOf(Setting<T> setting) {
        Object value = values.get(setting);
        return value != null ? (T) value : setting.defaultValue;
    }

    public boolean sets(Setting<?> setting) {
        return values.containsKey(setting);
    }

    public String getName() {
        return str("morphe_app_look_entry_" + id.name().toLowerCase(Locale.ROOT));
    }

    public String getCardName() {
        return id == Id.IOS ? str("morphe_app_look_entry_ios_short") : getName();
    }
}
