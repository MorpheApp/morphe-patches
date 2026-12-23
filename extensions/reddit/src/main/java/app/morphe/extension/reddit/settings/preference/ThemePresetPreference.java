/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5578
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;

import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

import app.morphe.extension.reddit.patches.ThemePatch.ThemeBackground;
import app.morphe.extension.shared.settings.EnumSetting;
import app.morphe.extension.shared.settings.StringSetting;

/**
 * Background preset of the light or dark theme, with the color of every preset next to its name.
 * Only lists the presets the theme and the Android version support.
 */
@SuppressWarnings("deprecation")
public final class ThemePresetPreference extends ThemeIconListPreference<ThemeBackground> {
    private final boolean dark;
    private final StringSetting customColorSetting;

    public ThemePresetPreference(Context context,
                                 EnumSetting<ThemeBackground> setting,
                                 StringSetting customColorSetting,
                                 boolean dark) {
        super(context, setting.key);
        this.dark = dark;
        this.customColorSetting = customColorSetting;

        setChoices(Arrays.stream(ThemeBackground.values())
                        .filter(background -> background.isAvailable(dark))
                        .collect(Collectors.toList()),
                background -> getEntry(background, dark));
    }

    static String getEntry(ThemeBackground background, boolean dark) {
        return switch (background) {
            case APP_DEFAULT -> str("morphe_settings_name_default_item");
            case CUSTOM -> str("morphe_settings_name_custom_item");
            case PURE_BLACK, MATERIAL_YOU_NEUTRAL, MATERIAL_YOU_PRIMARY,
                 MATERIAL_YOU_SECONDARY, MATERIAL_YOU_TERTIARY ->
                    str("morphe_theme_entry_" + background.name().toLowerCase(Locale.ROOT));
            default -> str("morphe_theme_entry_" + (dark ? "dark_" : "light_")
                    + background.name().toLowerCase(Locale.ROOT));
        };
    }

    @Override
    protected int getColor(ThemeBackground background) {
        return background.getColor(getContext(), dark, customColorSetting);
    }
}
