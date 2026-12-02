/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5627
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

import app.morphe.extension.reddit.patches.ThemePatch.ThemeAccent;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.settings.preference.IconListPreference;
import app.morphe.extension.shared.ui.ColorDot;

/**
 * Accent color choice, with the color of every preset next to its name.
 * Only lists the presets the Android version supports.
 */
@SuppressWarnings("deprecation")
public final class ThemeAccentPreference extends IconListPreference {
    private final String description;
    private final List<ThemeAccent> accents = new ArrayList<>();
    @Nullable
    private ThemeCustomColorRow customColorRow;

    public ThemeAccentPreference(Context context) {
        super(context);
        setKey(Settings.THEME_ACCENT.key);
        setTitle(str(getKey() + "_title"));
        this.description = str(getKey() + "_summary");

        List<CharSequence> entries = new ArrayList<>();
        List<CharSequence> values = new ArrayList<>();
        for (ThemeAccent accent : ThemeAccent.values()) {
            if (accent.isAvailable()) {
                accents.add(accent);
                entries.add(getEntry(accent));
                values.add(accent.name());
            }
        }
        setEntries(entries.toArray(new CharSequence[0]));
        setEntryValues(values.toArray(new CharSequence[0]));
    }

    private static String getEntry(ThemeAccent accent) {
        return switch (accent) {
            case APP_DEFAULT -> str("morphe_settings_name_default_item");
            case CUSTOM -> str("morphe_settings_name_custom_item");
            default -> str("morphe_theme_entry_" + accent.name().toLowerCase(Locale.ROOT));
        };
    }

    @NonNull
    @Override
    protected Drawable[] resolveIconDrawables() {
        Context context = getContext();
        Drawable[] swatches = new Drawable[accents.size()];
        for (int i = 0; i < swatches.length; i++) {
            swatches[i] = ColorDot.createColorDotDrawable(accents.get(i).getColor(context));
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
