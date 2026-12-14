/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.settings.lock;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.preference.Preference;
import android.preference.PreferenceManager;
import android.preference.PreferenceScreen;
import android.util.AttributeSet;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.lock.SettingsLockMode.LockScope;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.settings.preference.SettingPreference;

/**
 * Preference that immediately clears the in-memory session unlock state.
 */
@SuppressWarnings({"unused", "deprecation"})
public class SettingsLockNowPreference extends Preference implements SettingPreference {

    {
        setPersistent(false);
    }

    public SettingsLockNowPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public SettingsLockNowPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public SettingsLockNowPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public SettingsLockNowPreference(Context context) {
        super(context);
        setKey(SettingsLockManager.PREF_KEY_LOCK_NOW);
        setTitle(str("morphe_settings_lock_now_title"));
        setSummary(str("morphe_settings_lock_now_summary"));
        updateFromSetting();
    }

    @Override
    protected void onAttachedToHierarchy(PreferenceManager preferenceManager) {
        super.onAttachedToHierarchy(preferenceManager);
        updateFromSetting();
    }

    @Override
    public void updateFromSetting() {
        setEnabled(SettingsLockManager.isLockActive());
    }

    @Override
    protected void onClick() {
        try {
            SettingsLockManager.lockSession();
            Utils.showToastShort(str("morphe_settings_lock_now_toast"));

            AbstractPreferenceFragment fragment = AbstractPreferenceFragment.instance.get();
            if (fragment != null) {
                Preference lockScreenPref = fragment.findPreference(SettingsLockManager.LOCK_SCREEN_KEY);
                if (lockScreenPref instanceof PreferenceScreen screen) {
                    Dialog dialog = screen.getDialog();
                    if (dialog != null && dialog.isShowing()) {
                        dialog.dismiss();
                    }
                }
            }

            if (SettingsLockManager.getLockScope() == LockScope.FULL_SETTINGS) {
                Activity activity = SettingsLockPreferences.resolveActivity(getContext());
                if (activity != null && !activity.isFinishing()) {
                    activity.finish();
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onClick failure", ex);
        }
    }
}
