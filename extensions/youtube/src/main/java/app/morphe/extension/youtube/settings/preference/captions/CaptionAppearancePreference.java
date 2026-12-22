/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference.captions;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;

@SuppressWarnings({"unused", "deprecation"})
public final class CaptionAppearancePreference extends Preference {
    public CaptionAppearancePreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onClick() {
        CaptionAppearanceEditor.show(getContext(), AbstractPreferenceFragment::setRestartNeeded);
    }
}
