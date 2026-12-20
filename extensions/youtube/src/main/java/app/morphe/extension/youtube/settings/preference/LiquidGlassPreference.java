/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.settings.preference;

import android.app.Activity;
import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassSettings;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassStudio;

/**
 * Opens the interactive Liquid Glass live preview studio from Navigation bar settings.
 */
@SuppressWarnings({"unused", "deprecation"})
public class LiquidGlassPreference extends Preference {

    public LiquidGlassPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        initialize(context);
    }

    public LiquidGlassPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        initialize(context);
    }

    public LiquidGlassPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        initialize(context);
    }

    public LiquidGlassPreference(Context context) {
        super(context);
        initialize(context);
    }

    private void initialize(Context context) {
        LiquidGlassSettings.ensureLoaded(context);
        setSummary(LiquidGlassSettings.buildSummary());
    }

    @Override
    protected void onClick() {
        Context context = getContext();
        if (context instanceof Activity activity) {
            LiquidGlassSettings.ensureLoaded(activity);
            LiquidGlassStudio.show(activity, () -> setSummary(LiquidGlassSettings.buildSummary()));
        }
    }
}
