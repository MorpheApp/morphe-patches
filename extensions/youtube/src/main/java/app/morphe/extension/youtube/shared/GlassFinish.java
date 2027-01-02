/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6539
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.shared;

import static app.morphe.extension.shared.ui.glass.GlassCapsuleDrawable.UNIFORM_RIM_COLOR;
import static app.morphe.extension.shared.ui.glass.GlassCapsuleDrawable.UNIFORM_RIM_WIDTH_DP;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;

/**
 * The sheen at the top and the lit rim of a frosted glass shape, drawn over its blur and its tint.
 */
public final class GlassFinish {
    private static final int SHEEN_TOP_COLOR = 0x14FFFFFF;

    private final Paint tintPaint = new Paint();
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final boolean drawRim;
    /** The top and bottom of the shape the gradient was made for. */
    private float shaderTop = Float.NaN;
    private float shaderBottom = Float.NaN;

    public GlassFinish() {
        this(true);
    }

    /**
     * @param drawRim If the light rim around the shape is drawn.
     */
    public GlassFinish(boolean drawRim) {
        this.drawRim = drawRim;
        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setColor(UNIFORM_RIM_COLOR);
    }

    /**
     * Draws inside the shape, clipping the canvas to it.
     *
     * @param tint A color the glass is tinted with below the sheen, or transparent.
     */
    public void drawClipped(Canvas canvas, Path shape, RectF bounds, int alpha, float density, int tint) {
        final int saveCount = canvas.save();
        canvas.clipPath(shape);
        final int tintAlpha = Color.alpha(tint) * alpha / 255;
        if (tintAlpha > 0) {
            tintPaint.setColor(tint);
            tintPaint.setAlpha(tintAlpha);
            canvas.drawRect(bounds, tintPaint);
        }
        draw(canvas, shape, bounds, alpha, density);
        canvas.restoreToCount(saveCount);
    }

    /**
     * Draws inside the shape, which the canvas is clipped to.
     *
     * @param shape  The outline of the shape.
     * @param bounds The bounds of the shape.
     * @param alpha  How opaque the glass is, such as while it fades in.
     */
    public void draw(Canvas canvas, Path shape, RectF bounds, int alpha, float density) {
        if (bounds.top != shaderTop || bounds.bottom != shaderBottom) {
            shaderTop = bounds.top;
            shaderBottom = bounds.bottom;
            sheenPaint.setShader(new LinearGradient(0, bounds.top, 0, bounds.centerY(),
                    SHEEN_TOP_COLOR, Color.TRANSPARENT, Shader.TileMode.CLAMP));
        }
        sheenPaint.setAlpha(alpha);
        canvas.drawRect(bounds, sheenPaint);
        if (!drawRim) {
            return;
        }
        rimPaint.setAlpha(Color.alpha(UNIFORM_RIM_COLOR) * alpha / 255);
        // Half of the stroke is outside the shape, which the canvas is clipped to.
        rimPaint.setStrokeWidth(UNIFORM_RIM_WIDTH_DP * density * 2);
        canvas.drawPath(shape, rimPaint);
    }
}
