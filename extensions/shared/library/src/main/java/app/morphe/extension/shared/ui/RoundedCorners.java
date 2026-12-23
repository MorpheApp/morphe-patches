/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui;

import android.graphics.Outline;
import android.view.View;
import android.view.ViewOutlineProvider;

public final class RoundedCorners {

    private RoundedCorners() {
    }

    /**
     * Cuts off the corners of a view, and of everything drawn in it.
     *
     * @param radius Radius of the corners in pixels.
     */
    public static void clip(View view, float radius) {
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View outlineView, Outline outline) {
                outline.setRoundRect(0, 0, outlineView.getWidth(), outlineView.getHeight(), radius);
            }
        });
        view.setClipToOutline(true);
    }
}
