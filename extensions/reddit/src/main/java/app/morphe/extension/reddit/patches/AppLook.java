/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7456
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.shared.StringRef.str;

import androidx.annotation.Nullable;

import java.util.Locale;
import java.util.Map;

import app.morphe.extension.reddit.settings.Settings;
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

    /**
     * What the user sees as one setting of a look.
     */
    public enum Part {
        BAR(null),
        SEARCH(Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON),
        HOME_TABS(Settings.GLASS_NAVIGATION_BAR_TOP_TABS),
        TABS(Settings.TAB_STYLE),
        CORNERS(Settings.CORNER_STYLE),
        TITLES(Settings.TITLE_STYLE),
        LOADING(Settings.LOADING_STYLE),
        BUTTONS(Settings.POST_BUTTON_STYLE),
        CARDS(Settings.POST_CARD_STYLE),
        AVATARS(Settings.AVATAR_SHAPE),
        COLORS(null);

        /**
         * Null if the part is more than one setting.
         */
        @Nullable
        public final Setting<?> setting;

        Part(@Nullable Setting<?> setting) {
            this.setting = setting;
        }
    }

    public final Id id;
    private final Map<Setting<?>, Object> values;

    /**
     * @param values Value of each setting this look sets, without the settings that are not supported.
     */
    AppLook(Id id, Map<Setting<?>, Object> values) {
        this.id = id;
        this.values = values;
    }

    /**
     * @return The value of this look, or the default if it does not set the setting.
     */
    @SuppressWarnings("unchecked")
    public <T> T valueOf(Setting<T> setting) {
        Object value = values.get(setting);
        return value != null ? (T) value : setting.defaultValue;
    }

    public boolean sets(Setting<?> setting) {
        return values.containsKey(setting);
    }

    void save() {
        for (Setting<?> setting : values.keySet()) {
            save(setting);
        }
    }

    private <T> void save(Setting<T> setting) {
        setting.save(valueOf(setting));
    }

    public String getName() {
        return str("morphe_app_look_entry_" + id.name().toLowerCase(Locale.ROOT));
    }

    public String getCardName() {
        return id == Id.IOS ? str("morphe_app_look_entry_ios_short") : getName();
    }
}
