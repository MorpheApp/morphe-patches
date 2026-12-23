/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import android.content.Context;
import android.preference.Preference;
import android.preference.PreferenceManager;
import android.util.AttributeSet;

/**
 * A preference that updates itself when it's added to the screen,
 * and when any setting changes while it's on the screen.
 */
@SuppressWarnings("deprecation")
public abstract class SelfUpdatingPreference extends Preference {

    private final SettingsChangeListener listener = new SettingsChangeListener(this::updateUI);

    protected SelfUpdatingPreference(Context context) {
        super(context);
    }

    protected SelfUpdatingPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onAttachedToHierarchy(PreferenceManager preferenceManager) {
        super.onAttachedToHierarchy(preferenceManager);
        updateUI();
        listener.register();
    }

    @Override
    protected void onPrepareForRemoval() {
        super.onPrepareForRemoval();
        listener.unregister();
    }

    protected abstract void updateUI();
}
