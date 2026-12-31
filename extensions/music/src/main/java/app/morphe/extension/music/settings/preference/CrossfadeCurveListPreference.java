/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;

import app.morphe.extension.music.crossfade.plan.TransitionSettings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.IconListPreference;
import app.morphe.extension.shared.ui.Dim;

/**
 * List of the fade curves with a graph of each one. Opens the curve editor each time custom is picked.
 */
@SuppressWarnings({"unused", "deprecation"})
public final class CrossfadeCurveListPreference extends IconListPreference {

    public CrossfadeCurveListPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected int getIconWidth() {
        return Dim.dp(64);
    }

    @Override
    protected int getIconHeight() {
        return Dim.dp32;
    }

    @Override
    protected Drawable resolveIconDrawable(String value) {
        return new CrossfadeCurveDrawable(TransitionSettings.FadeCurve.valueOf(value));
    }

    @Override
    protected boolean callChangeListener(Object newValue) {
        // only a pick in the list dialog comes through here, not the screen loading the value
        boolean accepted = super.callChangeListener(newValue);
        if (accepted && TransitionSettings.FadeCurve.CUSTOM.name().equals(newValue)) {
            // posted so the dialog is gone and the value saved first
            Utils.runOnMainThread(() -> CrossfadeCurveEditor.show(getContext()));
        }
        return accepted;
    }
}
