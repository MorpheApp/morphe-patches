/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassPreview;

/**
 * Row with a live {@link LiquidGlassPreview}, which follows the saved settings.
 */
public abstract class LiquidGlassPreviewPreference extends SettingsPreviewPreference {

    private static final int HEIGHT_DP = 188;
    private static final int CORNER_RADIUS_DP = 12;

    @Nullable
    private LiquidGlassPreview preview;

    protected LiquidGlassPreviewPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    protected abstract LiquidGlassPreview createPreview(Context context);

    @Override
    protected final View createView(Context context) {
        preview = createPreview(context);
        preview.setBackground(CustomDialog.createRoundedBackground(CORNER_RADIUS_DP, 0));
        preview.setClipToOutline(true);
        return createRow(preview, Dim.dp(HEIGHT_DP));
    }

    @Override
    protected final void refresh() {
        if (preview != null) {
            preview.invalidate();
        }
    }
}
