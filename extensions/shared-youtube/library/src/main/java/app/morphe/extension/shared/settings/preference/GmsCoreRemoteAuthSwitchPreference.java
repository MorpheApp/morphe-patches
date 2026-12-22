/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6189
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import android.content.Context;
import android.util.AttributeSet;

import app.morphe.extension.shared.patches.GmsCoreSupportPatch;

@SuppressWarnings("unused")
public class GmsCoreRemoteAuthSwitchPreference extends UnavailableSwitchPreference {

    public GmsCoreRemoteAuthSwitchPreference(Context context, AttributeSet attrs) {
        // Not available if the installed GmsCore is not Morphe MicroG, or is too old.
        super(context, attrs, GmsCoreSupportPatch.isRemoteAuthSupported(), "morphe_gms_core_remote_auth_not_available");
    }
}
