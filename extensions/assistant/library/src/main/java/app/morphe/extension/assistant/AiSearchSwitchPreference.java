/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.util.AttributeSet;

import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.settings.preference.BooleanSettingPreference;

/**
 * The AI search switch. On phones that can't run AI search it is shown off and disabled, with a
 * summary that says why. The saved value is kept, so it still applies after a settings import
 * on another phone.
 */
@SuppressWarnings({"unused", "deprecation"})
public final class AiSearchSwitchPreference extends BooleanSettingPreference {

    public AiSearchSwitchPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }
    public AiSearchSwitchPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }
    public AiSearchSwitchPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }
    public AiSearchSwitchPreference(Context context) {
        super(context);
    }

    /**
     * For a preference made in code.
     */
    public AiSearchSwitchPreference(Context context, BooleanSetting setting) {
        super(context, setting);
    }

    /**
     * Set while the switch is shown off on a phone that can't run AI search. setChecked also
     * saves the value, and the saved value must be kept.
     */
    private boolean showingOffOnly;

    @Override
    public void updateFromSetting() {
        super.updateFromSetting();
        if (!SharedSettings.SETTINGS_AI_SEARCH.isAvailable()) {
            showingOffOnly = true;
            try {
                setChecked(false);
            } finally {
                showingOffOnly = false;
            }
            setSummary(str("morphe_settings_ai_search_summary_unavailable"));
        }
    }

    @Override
    protected boolean persistBoolean(boolean value) {
        if (showingOffOnly) {
            return true;
        }
        return super.persistBoolean(value);
    }
}
