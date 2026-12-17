/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6571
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
import android.widget.FrameLayout;

import androidx.annotation.Nullable;

import app.morphe.extension.reddit.patches.GlassNavigationBarPreview;
import app.morphe.extension.shared.settings.preference.SettingsChangeListener;
import app.morphe.extension.shared.ui.Dim;

/**
 * Row with a live {@link GlassNavigationBarPreview}, which follows the saved settings.
 */
@SuppressWarnings("deprecation")
public final class NavigationBarPreviewPreference extends Preference {

    @Nullable
    private GlassNavigationBarPreview preview;
    private final Runnable refreshPreview = () -> {
        if (preview != null) {
            preview.refresh();
        }
    };
    private final SettingsChangeListener listener = new SettingsChangeListener(() -> {
        if (preview != null) {
            // A preset changes many settings at once.
            preview.removeCallbacks(refreshPreview);
            preview.post(refreshPreview);
        }
    });

    public NavigationBarPreviewPreference(Context context) {
        super(context);
        setKey("morphe_navigation_bar_preview");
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
    }

    @SuppressLint("MissingSuperCall")
    @Override
    protected View onCreateView(ViewGroup parent) {
        preview = new GlassNavigationBarPreview(getContext());

        FrameLayout container = new FrameLayout(getContext());
        container.setPaddingRelative(Dim.dp16, Dim.dp8, Dim.dp16, Dim.dp12);
        container.addView(preview, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));
        return container;
    }

    @Override
    protected void onBindView(View view) {
        super.onBindView(view);
        refreshPreview.run();
    }
}
