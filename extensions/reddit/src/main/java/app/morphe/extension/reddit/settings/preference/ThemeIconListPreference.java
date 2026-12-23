/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5717
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;

import java.util.List;
import java.util.function.Function;

import app.morphe.extension.shared.settings.preference.IconListPreference;
import app.morphe.extension.shared.ui.ColorDot;

/**
 * Theme color choice, with the color of every choice next to its name.
 * Shows the chosen entry above a description of what it colors.
 */
@SuppressWarnings("deprecation")
abstract class ThemeIconListPreference<T extends Enum<T>> extends IconListPreference {
    private final String description;
    private List<T> choices = List.of();

    ThemeIconListPreference(Context context, String key) {
        super(context);
        setKey(key);
        setTitle(str(key + "_title"));
        description = str(key + "_summary");
    }

    void setChoices(List<T> choices, Function<T, String> toEntry) {
        this.choices = choices;
        setEntries(choices.stream().map(toEntry).toArray(CharSequence[]::new));
        setEntryValues(choices.stream().map(Enum::name).toArray(CharSequence[]::new));
    }

    @ColorInt
    protected abstract int getColor(T choice);

    @Nullable
    @Override
    protected Drawable resolveIconDrawable(String value) {
        for (T choice : choices) {
            if (choice.name().equals(value)) {
                return ColorDot.createColorDotDrawable(getColor(choice));
            }
        }
        return null;
    }

    @Override
    public CharSequence getSummary() {
        CharSequence entry = super.getSummary();
        if (TextUtils.isEmpty(entry)) {
            return description;
        }
        return TextUtils.concat(entry, "\n", description);
    }
}
