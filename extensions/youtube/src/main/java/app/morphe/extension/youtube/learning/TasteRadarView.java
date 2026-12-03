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
import android.graphics.Path;
import android.view.View;

import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;

/**
 * A radar chart of {@link TasteProfile#AXES} values from 0 to 1. Draws the whole profile, and
 * optionally the current part of the week over it.
 */
final class TasteRadarView extends View {

    private static final int RINGS = 3;
    private static final double MIN_DRAWN = 0.04;

    private final String[] labels;
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint profileFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint profileStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint nowFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint nowStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    private double[] profile = new double[TasteProfile.AXES];
    private double[] now;

    TasteRadarView(Context context, String[] labels) {
        super(context);
        this.labels = labels;
        final int foreground = ThemeUtils.getAppForegroundColor();

        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(Dim.dp1);
        ringPaint.setColor(withAlpha(foreground, 50));

        profileFill.setStyle(Paint.Style.FILL);
        profileFill.setColor(withAlpha(foreground, 90));
        profileStroke.setStyle(Paint.Style.STROKE);
        profileStroke.setStrokeWidth(Dim.dp2);
        profileStroke.setColor(foreground);

        nowFill.setStyle(Paint.Style.FILL);
        nowFill.setColor(withAlpha(foreground, 45));
        nowStroke.setStyle(Paint.Style.STROKE);
        nowStroke.setStrokeWidth(Dim.dp2);
        nowStroke.setColor(withAlpha(foreground, 130));

        labelPaint.setColor(withAlpha(foreground, 190));
        labelPaint.setTextSize(Dim.dp(12));
    }

    /**
     * @param now Values for the current part of the week, or null to draw only the profile.
     */
    void setData(double[] profile, double[] now) {
        this.profile = profile;
        this.now = now;
        invalidate();
    }

    static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        final float width = getWidth();
        final float height = getHeight();
        final float labelSpace = Dim.dp(34);
        final float radius = Math.min(width, height) / 2f - labelSpace;
        if (radius <= 0) {
            return;
        }
        final float cx = width / 2f;
        final float cy = height / 2f;
        final int axes = TasteProfile.AXES;

        for (int ring = 1; ring <= RINGS; ring++) {
            polygon(cx, cy, radius * ring / RINGS, null);
            canvas.drawPath(path, ringPaint);
        }
        for (int i = 0; i < axes; i++) {
            final double angle = angle(i);
            canvas.drawLine(cx, cy, (float) (cx + radius * Math.cos(angle)),
                    (float) (cy + radius * Math.sin(angle)), ringPaint);
        }

        if (now != null) {
            polygon(cx, cy, radius, now);
            canvas.drawPath(path, nowFill);
            canvas.drawPath(path, nowStroke);
        }
        polygon(cx, cy, radius, profile);
        canvas.drawPath(path, profileFill);
        canvas.drawPath(path, profileStroke);

        for (int i = 0; i < axes && i < labels.length; i++) {
            final double angle = angle(i);
            final float x = (float) (cx + (radius + Dim.dp8) * Math.cos(angle));
            final float y = (float) (cy + (radius + Dim.dp8) * Math.sin(angle));
            final float textWidth = labelPaint.measureText(labels[i]);
            final double cos = Math.cos(angle);
            final float left = Math.abs(cos) < 0.3 ? x - textWidth / 2f : (cos > 0 ? x : x - textWidth);
            final float baseline = y + (Math.sin(angle) > 0.3 ? labelPaint.getTextSize() : 0)
                    + (Math.abs(Math.sin(angle)) <= 0.3 ? labelPaint.getTextSize() / 3f : 0);
            canvas.drawText(labels[i], left, baseline, labelPaint);
        }
    }

    private static double angle(int axis) {
        return -Math.PI / 2 + axis * 2 * Math.PI / TasteProfile.AXES;
    }

    /**
     * Builds {@link #path} as a polygon. With no values every corner is at the full radius.
     */
    private void polygon(float cx, float cy, float radius, double[] values) {
        path.reset();
        for (int i = 0; i < TasteProfile.AXES; i++) {
            final double v = values == null ? 1 : Math.max(MIN_DRAWN, Math.min(1, values[i]));
            final float x = (float) (cx + radius * v * Math.cos(angle(i)));
            final float y = (float) (cy + radius * v * Math.sin(angle(i)));
            if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
        }
        path.close();
    }
}
