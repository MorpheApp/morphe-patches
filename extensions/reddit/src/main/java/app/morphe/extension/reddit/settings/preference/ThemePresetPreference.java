/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5578
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.reddit.patches.ThemePatch.ThemeBackground;
import app.morphe.extension.shared.settings.EnumSetting;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.settings.preference.IconListPreference;
import app.morphe.extension.shared.ui.ColorDot;

/**
 * Background preset of the light or dark theme, with the color of every preset next to its name.
 * Only lists the presets the theme and the Android version support.
 */
@SuppressWarnings("deprecation")
public final class ThemePresetPreference extends IconListPreference {
    private final boolean dark;
    private final StringSetting customColorSetting;
    private final String description;
    private final List<ThemeBackground> backgrounds = new ArrayList<>();
    @Nullable
    private ThemeCustomColorRow customColorRow;

    public ThemePresetPreference(Context context,
                                 EnumSetting<ThemeBackground> setting,
                                 StringSetting customColorSetting,
                                 boolean dark) {
        super(context);
        this.dark = dark;
        this.customColorSetting = customColorSetting;
        setKey(setting.key);
        setTitle(str(getKey() + "_title"));
        this.description = str(getKey() + "_summary");

        List<CharSequence> entries = new ArrayList<>();
        List<CharSequence> values = new ArrayList<>();
        for (ThemeBackground background : ThemeBackground.values()) {
            if (background.isAvailable(dark)) {
                backgrounds.add(background);
                entries.add(getEntry(background, dark));
                values.add(background.name());
            }
        }
        setEntries(entries.toArray(new CharSequence[0]));
        setEntryValues(values.toArray(new CharSequence[0]));
    }

    private static String getEntry(ThemeBackground background, boolean dark) {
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

    @NonNull
    @Override
    protected Drawable[] resolveIconDrawables() {
        Context context = getContext();
        Drawable[] swatches = new Drawable[backgrounds.size()];
        for (int i = 0; i < swatches.length; i++) {
            swatches[i] = ColorDot.createColorDotDrawable(
                    backgrounds.get(i).getColor(context, dark, customColorSetting));
        }
        return swatches;
    }

    public void setCustomColorRow(ThemeCustomColorRow row) {
        customColorRow = row;
        row.start();
    }

    @Override
    public CharSequence getSummary() {
        CharSequence value = super.getSummary();
        if (TextUtils.isEmpty(value)) {
            return description;
        }
        return TextUtils.concat(value, "\n", description);
    }

    @Override
    protected void onPrepareForRemoval() {
        super.onPrepareForRemoval();
        if (customColorRow != null) {
            customColorRow.stop();
        }
    }
}
