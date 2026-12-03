/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.learning;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;

/**
 * A thin horizontal bar filled to a value from 0 to 1, with an optional marker for a second value.
 */
final class TasteBarView extends View {

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private double value;
    /** Negative for no marker. */
    private double marker = -1;

    TasteBarView(Context context) {
        super(context);
        final int foreground = ThemeUtils.getAppForegroundColor();
        trackPaint.setColor(TasteRadarView.withAlpha(foreground, 40));
        fillPaint.setColor(foreground);
        markerPaint.setColor(TasteRadarView.withAlpha(foreground, 200));
    }

    /**
     * @param marker A second value to show as a mark on the bar, or a negative number for none.
     */
    void setValues(double value, double marker) {
        this.value = Math.max(0, Math.min(1, value));
        this.marker = marker < 0 ? -1 : Math.min(1, marker);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        final float width = getWidth();
        final float height = getHeight();
        final float barHeight = Dim.dp(6);
        final float top = (height - barHeight) / 2f;
        final float round = barHeight / 2f;

        rect.set(0, top, width, top + barHeight);
        canvas.drawRoundRect(rect, round, round, trackPaint);

        if (value > 0) {
            rect.set(0, top, Math.max(barHeight, (float) (width * value)), top + barHeight);
            canvas.drawRoundRect(rect, round, round, fillPaint);
        }
        if (marker >= 0) {
            final float x = Math.max(Dim.dp1, Math.min(width - Dim.dp1, (float) (width * marker)));
            rect.set(x - Dim.dp1, top - Dim.dp2, x + Dim.dp1, top + barHeight + Dim.dp2);
            canvas.drawRoundRect(rect, Dim.dp1, Dim.dp1, markerPaint);
        }
    }
}
