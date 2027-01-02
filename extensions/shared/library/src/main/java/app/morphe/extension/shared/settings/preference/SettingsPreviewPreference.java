/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6649
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import android.annotation.SuppressLint;
import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.ui.Dim;

/**
 * Row with a live preview, which follows the saved settings.
 * Settings search leaves out the rows without a title.
 */
@SuppressWarnings("deprecation")
public abstract class SettingsPreviewPreference extends SelfUpdatingPreference {

    @Nullable
    private View view;
    private final Runnable refreshRunnable = this::refresh;

    protected SettingsPreviewPreference(Context context, String key) {
        super(context);
        setKey(key);
        init();
    }

    protected SettingsPreviewPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        setPersistent(false);
        setSelectable(false);
    }

    @Override
    protected final void updateUI() {
        View current = view;
        if (current != null) {
            // A preset changes many settings at once.
            current.removeCallbacks(refreshRunnable);
            current.post(refreshRunnable);
        }
    }

    @Override
    protected void onPrepareForRemoval() {
        super.onPrepareForRemoval();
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
     * @param height The height of the preview in pixels, or WRAP_CONTENT if the preview measures itself.
     * @return The preview with the margins of a settings row.
     */
    protected static View createRow(View preview, int height) {
        FrameLayout row = new FrameLayout(preview.getContext());
        row.setPadding(Dim.dp16, Dim.dp8, Dim.dp16, Dim.dp8);
        row.addView(preview, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height));
        return row;
    }

    /**
     * Updates the view to the current settings.
     */
    protected abstract void refresh();
}
