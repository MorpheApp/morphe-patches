/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/issues/1650
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.reddit.patches.RedditThemePatch.ThemeBackground;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.settings.preference.IconListPreference;
import app.morphe.extension.shared.ui.ColorDot;

/** Uses the same swatch dialog as the YouTube Theme settings. */
@SuppressWarnings("deprecation")
public final class RedditThemeColorPreference extends IconListPreference {
    private final boolean dark;
    private final List<ThemeBackground> backgrounds = new ArrayList<>();

    public RedditThemeColorPreference(Context context, boolean dark) {
        super(context);
        this.dark = dark;
        setKey((dark ? Settings.REDDIT_THEME_DARK_PRESET : Settings.REDDIT_THEME_LIGHT_PRESET).key);
        setTitle(str(getKey() + "_title"));

        List<CharSequence> entries = new ArrayList<>();
        List<CharSequence> values = new ArrayList<>();
        for (ThemeBackground background : ThemeBackground.values()) {
            if (background.isAvailable(dark)) {
                backgrounds.add(background);
                entries.add(getLabel(background, dark));
                values.add(background.name());
            }
        }
        setEntries(entries.toArray(CharSequence[]::new));
        setEntryValues(values.toArray(CharSequence[]::new));
    }

    private static String getLabel(ThemeBackground background, boolean dark) {
        String name = background.name().toLowerCase(Locale.ROOT);
        return switch (background) {
            case APP_DEFAULT -> str("morphe_settings_name_default_item");
            case CUSTOM -> str("morphe_settings_name_custom_item");
            case PURE_BLACK, MATERIAL_YOU_NEUTRAL, MATERIAL_YOU_PRIMARY,
                 MATERIAL_YOU_SECONDARY, MATERIAL_YOU_TERTIARY -> str("morphe_reddit_theme_" + name);
            default -> str("morphe_reddit_theme_" + (dark ? "dark_" : "light_") + name);
        };
    }

    @NonNull
    @Override
    protected Drawable[] resolveIconDrawables() {
        Drawable[] swatches = new Drawable[backgrounds.size()];
        for (int i = 0; i < swatches.length; i++) {
            swatches[i] = ColorDot.createColorDotDrawable(backgrounds.get(i).getColor(getContext(), dark));
        }
        return swatches;
    }
}
