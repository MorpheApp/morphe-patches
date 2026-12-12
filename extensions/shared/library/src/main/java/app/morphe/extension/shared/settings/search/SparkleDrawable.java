/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.search;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * The four-pointed Gemini sparkle, drawn in code.
 */
public final class SparkleDrawable extends Drawable {
    static final int[] GRADIENT_COLORS = {0xFF4285F4, 0xFF9B72CB, 0xFFD96570};

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    public SparkleDrawable() {
        paint.setStyle(Paint.Style.FILL);
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        float w = bounds.width();
        float h = bounds.height();
        float cx = bounds.exactCenterX();
        float cy = bounds.exactCenterY();
        float r = Math.min(w, h) * 0.5f;

        path.reset();
        path.moveTo(cx, cy - r);
        path.quadTo(cx, cy, cx + r, cy);
        path.quadTo(cx, cy, cx, cy + r);
        path.quadTo(cx, cy, cx - r, cy);
        path.quadTo(cx, cy, cx, cy - r);
        path.close();

        paint.setShader(new LinearGradient(
                bounds.left, bounds.top,
                bounds.right, bounds.bottom,
                GRADIENT_COLORS, null, Shader.TileMode.CLAMP));
    }

    @Override
    public void draw(Canvas canvas) {
        canvas.drawPath(path, paint);
    }

    @Override
    public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        paint.setColorFilter(colorFilter);
    }

    @Override
    @SuppressWarnings("deprecation")
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
