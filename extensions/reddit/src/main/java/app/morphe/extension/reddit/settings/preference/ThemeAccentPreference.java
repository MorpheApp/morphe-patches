/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5627
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;

import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

import app.morphe.extension.reddit.patches.ThemePatch.ThemeAccent;
import app.morphe.extension.reddit.settings.Settings;

/**
 * Accent color choice, with the color of every preset next to its name.
 * Only lists the presets the Android version supports.
 */
@SuppressWarnings("deprecation")
public final class ThemeAccentPreference extends ThemeIconListPreference<ThemeAccent> {

    public ThemeAccentPreference(Context context) {
        super(context, Settings.THEME_ACCENT.key);

        setChoices(Arrays.stream(ThemeAccent.values()).filter(ThemeAccent::isAvailable).collect(Collectors.toList()),
                ThemeAccentPreference::getEntry);
    }

    static String getEntry(ThemeAccent accent) {
        return switch (accent) {
            case APP_DEFAULT -> str("morphe_settings_name_default_item");
            case CUSTOM -> str("morphe_settings_name_custom_item");
            default -> str("morphe_theme_entry_" + accent.name().toLowerCase(Locale.ROOT));
        };
    }

    @Override
    protected int getColor(ThemeAccent accent) {
        return accent.getColor(getContext());
    }
}
