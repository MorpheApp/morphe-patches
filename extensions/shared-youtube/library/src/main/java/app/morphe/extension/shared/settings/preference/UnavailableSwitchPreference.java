/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.util.AttributeSet;

/**
 * A switch that is always disabled if its feature cannot be used, with a summary that shows why.
 */
@SuppressWarnings("deprecation")
abstract class UnavailableSwitchPreference extends BooleanSettingPreference {

    /**
     * If the feature cannot be used. False until the constructor is done.
     */
    private final boolean unavailable;

    /**
     * @param reasonKey String of the summary to show if the feature is not available.
     */
    UnavailableSwitchPreference(Context context, AttributeSet attrs, boolean available, String reasonKey) {
        super(context, attrs);
        if (!available) {
            super.setSummary(str(reasonKey));
            super.setEnabled(false);
        }
        unavailable = !available;
    }

    @Override
    public void setEnabled(boolean enabled) {
        if (!unavailable) {
            super.setEnabled(enabled);
        }
    }

    @Override
    public void setSummary(CharSequence summary) {
        if (!unavailable) {
            super.setSummary(summary);
        }
    }
}
