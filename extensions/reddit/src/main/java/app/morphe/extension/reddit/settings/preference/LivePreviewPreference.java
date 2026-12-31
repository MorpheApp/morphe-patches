/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7381
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import app.morphe.extension.reddit.patches.LivePreview;
import app.morphe.extension.shared.settings.preference.SettingsPreviewPreference;

/**
 * Row with a live {@link LivePreview}, which follows the saved settings.
 */
public final class LivePreviewPreference extends SettingsPreviewPreference {

    public interface PreviewFactory {
        LivePreview create(Context context);
    }

    private final PreviewFactory factory;
    @Nullable
    private LivePreview preview;

    public LivePreviewPreference(Context context, String key, PreviewFactory factory) {
        super(context, key);
        this.factory = factory;
        // Avoid recycling views between preferences that host different preview scenes.
        setRecycleEnabled(false);
    }

    @Override
    protected View createView(Context context) {
        preview = factory.create(context);
        return createRow(preview, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    @Override
    protected void refresh() {
        if (preview != null) {
            preview.refresh();
        }
    }
}
