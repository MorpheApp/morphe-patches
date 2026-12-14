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
import android.util.AttributeSet;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.settings.lock.SettingsLockMode.LockScope;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;

/**
 * ListPreference for selecting the Settings Lock scope with PIN-required validation.
 */
@SuppressWarnings({"unused", "deprecation"})
public class SettingsLockScopePreference extends CustomDialogListPreference {

    public SettingsLockScopePreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public SettingsLockScopePreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public SettingsLockScopePreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public SettingsLockScopePreference(Context context) {
        super(context, SharedSettings.SETTINGS_LOCK_SCOPE);
    }

    @Override
    protected boolean callChangeListener(@Nullable Object newValue) {
        if (newValue == null || !super.callChangeListener(newValue)) {
            return false;
        }

        try {
            LockScope targetScope = LockScope.valueOf(newValue.toString());
            if (!SettingsLockManager.canActivateScope(targetScope)) {
                Activity activity = SettingsLockPreferences.resolveActivity(getContext());
                if (activity != null) {
                    Utils.showToastShort(str("morphe_settings_lock_pin_required_toast"));
                    SettingsLockDialog.showSetPinDialog(activity, () -> {
                        SharedSettings.SETTINGS_LOCK_SCOPE.save(targetScope);
                        SettingsLockManager.markFullSettingsUnlocked();
                        SettingsLockPreferences.refreshAll();
                    });
                }
                return false;
            }
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "callChangeListener failure", ex);
            return false;
        }
    }

    @Override
    protected boolean persistString(String value) {
        final boolean wasActive = SettingsLockManager.isLockActive();
        final boolean persisted = super.persistString(value);
        if (SettingsLockManager.getLockScope() == LockScope.OFF) {
            SettingsLockManager.lockSession();
            SettingsLockManager.clearAllPendingUnlocks();
        } else if (!wasActive) {
            SettingsLockManager.markFullSettingsUnlocked();
        }
        SettingsLockPreferences.refreshAll();
        return persisted;
    }
}
