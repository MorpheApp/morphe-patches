/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4868
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;

import androidx.annotation.Nullable;

import app.morphe.extension.reddit.patches.FlairFiltersPatch;
import app.morphe.extension.reddit.settings.Settings;

/**
 * Lists the flair filters. Each filter is added, edited or removed in its own dialog.
 */
public final class FlairFiltersPreference extends RegexFiltersPreference {
    public FlairFiltersPreference(Context context) {
        super(context, Settings.FLAIR_FILTERS);
    }

    @Nullable
    @Override
    protected String getInvalidRuleMessage(String rule) {
        return FlairFiltersPatch.parseRule(rule) == null ? str("morphe_flair_filters_invalid") : null;
    }
}
