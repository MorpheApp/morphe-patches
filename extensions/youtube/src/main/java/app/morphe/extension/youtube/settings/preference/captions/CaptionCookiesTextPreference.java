/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference.captions;

import android.content.Context;
import android.util.AttributeSet;

import app.morphe.extension.shared.StringRef;
import app.morphe.extension.shared.settings.preference.ResettableEditTextPreference;

@SuppressWarnings("unused")
public final class CaptionCookiesTextPreference extends ResettableEditTextPreference {
    public CaptionCookiesTextPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected CharSequence confirmationButtonText() {
        return StringRef.str("morphe_settings_save");
    }
}
