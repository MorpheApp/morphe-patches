/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5717
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.text.TextUtils;

import app.morphe.extension.shared.settings.preference.IconListPreference;

/**
 * Theme color choice that shows the chosen entry above a description of what it colors.
 */
@SuppressWarnings("deprecation")
abstract class ThemeIconListPreference extends IconListPreference {
    private final String description;

    ThemeIconListPreference(Context context, String key) {
        super(context);
        setKey(key);
        setTitle(str(key + "_title"));
        description = str(key + "_summary");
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
