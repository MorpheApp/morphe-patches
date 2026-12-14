/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.settings.lock;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.preference.Preference;
import android.preference.PreferenceManager;
import android.util.AttributeSet;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.SettingPreference;

/**
 * Preference that launches the Set / Change PIN dialog.
 */
@SuppressWarnings({"unused", "deprecation"})
public class SettingsLockSetPinPreference extends Preference implements SettingPreference {

    {
        setPersistent(false);
    }

    public SettingsLockSetPinPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public SettingsLockSetPinPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public SettingsLockSetPinPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public SettingsLockSetPinPreference(Context context) {
        super(context);
        setKey(SettingsLockManager.PREF_KEY_SET_PIN);
        updateFromSetting();
    }

    @Override
    protected void onAttachedToHierarchy(PreferenceManager preferenceManager) {
        super.onAttachedToHierarchy(preferenceManager);
        updateFromSetting();
    }

    @Override
    public void updateFromSetting() {
        final boolean hasPin = SettingsLockManager.hasPin();
        setTitle(str(hasPin
                ? "morphe_settings_lock_change_pin_title"
                : "morphe_settings_lock_set_pin_title"));
        setSummary(str(hasPin
                ? "morphe_settings_lock_set_pin_summary_set"
                : "morphe_settings_lock_set_pin_summary_unset"));
    }

    @Override
    protected void onClick() {
        try {
            Activity activity = SettingsLockPreferences.resolveActivity(getContext());
            if (activity == null) {
                return;
            }
            SettingsLockDialog.showSetPinDialog(activity, () -> {
                Utils.showToastShort(str("morphe_settings_lock_pin_saved"));
                SettingsLockPreferences.refreshAll();
            });
        } catch (Exception ex) {
            Logger.printException(() -> "onClick failure", ex);
        }
    }
}
