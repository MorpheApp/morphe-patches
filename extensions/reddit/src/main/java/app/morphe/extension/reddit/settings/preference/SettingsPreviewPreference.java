/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6649
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import android.annotation.SuppressLint;
import android.content.Context;
import android.preference.Preference;
import android.preference.PreferenceManager;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.settings.preference.SettingsChangeListener;

/**
 * Row with a live preview, which follows the saved settings.
 * Settings search leaves these rows out.
 */
@SuppressWarnings("deprecation")
public abstract class SettingsPreviewPreference extends Preference {

    @Nullable
    private View view;
    private final Runnable refreshRunnable = this::refresh;
    private final SettingsChangeListener listener = new SettingsChangeListener(() -> {
        View current = view;
        if (current != null) {
            // A preset changes many settings at once.
            current.removeCallbacks(refreshRunnable);
            current.post(refreshRunnable);
        }
    });

    SettingsPreviewPreference(Context context, String key) {
        super(context);
        setKey(key);
        setPersistent(false);
        setSelectable(false);
    }

    @Override
    protected void onAttachedToHierarchy(PreferenceManager preferenceManager) {
        super.onAttachedToHierarchy(preferenceManager);
        listener.register();
    }

    @Override
    protected void onPrepareForRemoval() {
        super.onPrepareForRemoval();
        listener.unregister();
        if (view != null) {
            view.removeCallbacks(refreshRunnable);
        }
    }

    @SuppressLint("MissingSuperCall")
    @Override
    protected final View onCreateView(ViewGroup parent) {
        View created = createView(getContext());
        view = created;
        return created;
    }

    @Override
    protected void onBindView(View view) {
        super.onBindView(view);
        refresh();
    }

    protected abstract View createView(Context context);

    /**
     * Updates the view to the current settings.
     */
    protected abstract void refresh();
}
