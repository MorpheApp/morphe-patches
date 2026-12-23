/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;

import app.morphe.extension.shared.settings.search.SparkleDrawable;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SinglePaintDrawable;

/**
 * A small X, drawn in code like {@link SparkleDrawable} so no resource is needed.
 */
final class CloseDrawable extends SinglePaintDrawable {

    CloseDrawable(int color) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(Dim.dp(2) * 0.8f);
        paint.setColor(color);
    }

    @Override
    public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        float inset = Math.min(bounds.width(), bounds.height()) * 0.35f;
        float left = bounds.left + inset;
        float top = bounds.top + inset;
        float right = bounds.right - inset;
        float bottom = bounds.bottom - inset;
        canvas.drawLine(left, top, right, bottom, paint);
        canvas.drawLine(right, top, left, bottom, paint);
    }
}
