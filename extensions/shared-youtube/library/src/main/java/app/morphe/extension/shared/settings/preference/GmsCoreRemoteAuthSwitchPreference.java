/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6189
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.util.AttributeSet;

import app.morphe.extension.shared.patches.GmsCoreSupportPatch;

@SuppressWarnings({"deprecation", "unused"})
public class GmsCoreRemoteAuthSwitchPreference extends BooleanSettingPreference {

    // GmsCore support is not included, or the MicroG-RE is outdated.
    private static final boolean unAvailable = !GmsCoreSupportPatch.isRemoteAuthSupported();

    {
        if (unAvailable) {
            // Show why remote auth is not available.
            String summary = str("morphe_gms_core_remote_auth_not_available");
            super.setSummary(summary);
            super.setEnabled(false);
        }
    }

    public GmsCoreRemoteAuthSwitchPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }
    public GmsCoreRemoteAuthSwitchPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }
    public GmsCoreRemoteAuthSwitchPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }
    public GmsCoreRemoteAuthSwitchPreference(Context context) {
        super(context);
    }

    @Override
    public void setEnabled(boolean enabled) {
        if (unAvailable) {
            return;
        }

        super.setEnabled(enabled);
    }

    @Override
    public void setSummary(CharSequence summary) {
        if (unAvailable) {
            return;
        }

        super.setSummary(summary);
    }
}

