/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui;

import android.content.Context;
import android.graphics.Point;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.ColorInt;

import app.morphe.extension.shared.Utils;

/**
 * The handle a row of a reorderable list is dragged by, and the shadow that follows the finger.
 */
public final class DragGrip {

    private DragGrip() {
    }

    /**
     * @param color The text color of the list, which the grip is a dimmer shade of.
     * @return The grip, without layout params, which the caller sets for its row.
     */
    public static TextView create(Context context, @ColorInt int color) {
        TextView grip = new TextView(context);
        grip.setText("⠿");
        // An icon, so it keeps its size when the system font changes.
        grip.setTextSize(TypedValue.COMPLEX_UNIT_PX, Dim.dp20);
        grip.setGravity(Gravity.CENTER);
        grip.setTextColor(Utils.withAlpha(color, 0xAA));
        // Screen reader users move rows with actions of the row, not by dragging.
        grip.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return grip;
    }

    /**
     * @param touch Where the row was touched, in the coordinates of the row.
     * @return A shadow of the row held where it was touched. The default centers the row on the
     *         finger, which shifts it sideways when the grip at its end is held.
     */
    public static View.DragShadowBuilder shadow(View row, Point touch) {
        return new View.DragShadowBuilder(row) {
            @Override
            public void onProvideShadowMetrics(Point size, Point touchPoint) {
                super.onProvideShadowMetrics(size, touchPoint);
                touchPoint.set(touch.x, touch.y);
            }
        };
    }
}
