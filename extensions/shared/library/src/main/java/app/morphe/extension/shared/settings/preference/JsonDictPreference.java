/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7173
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import app.morphe.extension.shared.settings.StringSetting;

/** Preference that edits a JSON object setting as key-value sections. */
@SuppressWarnings("deprecation")
public abstract class JsonDictPreference extends Preference {

    private final StringSetting setting;

    protected JsonDictPreference(Context context, AttributeSet attrs, StringSetting setting) {
        super(context, attrs);
        this.setting = setting;
        setPersistent(false);
    }

    @Override
    protected void onClick() {
        JsonDictDialog.show(getContext(), setting);
    }
}
