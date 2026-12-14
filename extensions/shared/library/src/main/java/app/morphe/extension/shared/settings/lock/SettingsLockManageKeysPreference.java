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
import app.morphe.extension.shared.settings.lock.SettingsLockMode.LockScope;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.settings.preference.SettingPreference;

/**
 * Preference that opens {@link LockedSettingsPickerDialog} in {@code SELECTED_SETTINGS} mode.
 */
@SuppressWarnings({"unused", "deprecation"})
public class SettingsLockManageKeysPreference extends Preference implements SettingPreference {

    {
        setPersistent(false);
    }

    public SettingsLockManageKeysPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public SettingsLockManageKeysPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public SettingsLockManageKeysPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public SettingsLockManageKeysPreference(Context context) {
        super(context);
        setKey(SettingsLockManager.PREF_KEY_MANAGE_KEYS);
        setTitle(str("morphe_settings_lock_manage_keys_title"));
        updateFromSetting();
    }

    @Override
    protected void onAttachedToHierarchy(PreferenceManager preferenceManager) {
        super.onAttachedToHierarchy(preferenceManager);
        updateFromSetting();
    }

    @Override
    public void updateFromSetting() {
        setSummary(str("morphe_settings_lock_manage_keys_summary",
                SettingsLockManager.getLockedKeys().size()));
        setEnabled(SettingsLockManager.getLockScope() == LockScope.SELECTED_SETTINGS);
    }

    @Override
    protected void onClick() {
        try {
            AbstractPreferenceFragment fragment = AbstractPreferenceFragment.instance.get();
            Activity activity = SettingsLockPreferences.resolveActivity(getContext());
            if (fragment == null || activity == null) {
                return;
            }
            LockedSettingsPickerDialog.show(
                    activity,
                    fragment.getPreferenceScreen(),
                    SettingsLockPreferences::refreshAll);
        } catch (Exception ex) {
            Logger.printException(() -> "onClick failure", ex);
        }
    }
}
