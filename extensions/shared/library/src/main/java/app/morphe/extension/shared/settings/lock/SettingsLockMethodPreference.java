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
import app.morphe.extension.shared.settings.lock.SettingsLockMode.UnlockMethod;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;

/**
 * ListPreference for selecting the unlock method with PIN validation when lock is active.
 */
@SuppressWarnings({"unused", "deprecation"})
public class SettingsLockMethodPreference extends CustomDialogListPreference {

    public SettingsLockMethodPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public SettingsLockMethodPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public SettingsLockMethodPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public SettingsLockMethodPreference(Context context) {
        super(context, SharedSettings.SETTINGS_LOCK_METHOD);
    }

    @Override
    protected boolean callChangeListener(@Nullable Object newValue) {
        if (newValue == null || !super.callChangeListener(newValue)) {
            return false;
        }

        try {
            UnlockMethod targetMethod = UnlockMethod.valueOf(newValue.toString());
            if (SettingsLockManager.isLockActive()
                    && targetMethod.requiresPin()
                    && !SettingsLockManager.hasPin()) {
                Activity activity = SettingsLockPreferences.resolveActivity(getContext());
                if (activity != null) {
                    Utils.showToastShort(str("morphe_settings_lock_pin_required_toast"));
                    SettingsLockDialog.showSetPinDialog(activity, () -> {
                        SharedSettings.SETTINGS_LOCK_METHOD.save(targetMethod);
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
        final boolean persisted = super.persistString(value);
        SettingsLockPreferences.refreshAll();
        return persisted;
    }
}
