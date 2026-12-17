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
 * Non-interactive preference row displaying a live {@link GlassNavigationBarPreview}.
 */
@SuppressWarnings({"deprecation", "unused"})
public final class NavigationBarPreviewPreference extends Preference {

    private static final String KEY = "morphe_navigation_bar_preview";

    private final SettingsChangeListener listener = new SettingsChangeListener(this::scheduleRefresh);
    @Nullable
    private GlassNavigationBarPreview preview;
    private boolean refreshPosted;

    public NavigationBarPreviewPreference(Context context) {
        super(context);
        setKey(KEY);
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
        FrameLayout container = new FrameLayout(getContext());
        container.setClickable(false);
        container.setFocusable(false);
        container.setPaddingRelative(Dim.dp16, Dim.dp8, Dim.dp16, 0);

        GlassNavigationBarPreview view = new GlassNavigationBarPreview(getContext());
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = Dim.dp12;
        container.addView(view, params);

        preview = view;
        refreshPosted = false;
        return container;
    }

    @Override
    protected void onBindView(View view) {
        super.onBindView(view);
        if (preview != null) {
            preview.refresh();
        }
    }

    private void scheduleRefresh() {
        GlassNavigationBarPreview target = preview;
        if (target == null || refreshPosted) {
            return;
        }
        refreshPosted = true;
        target.post(() -> {
            refreshPosted = false;
            if (target == preview) {
                target.refresh();
            }
        });
    }
}
