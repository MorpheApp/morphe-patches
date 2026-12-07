/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6048
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.search;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.animation.LinearInterpolator;

import androidx.annotation.Nullable;

import java.util.Arrays;

import app.morphe.extension.shared.ui.Dim;

/**
 * The search field background. {@link #startSpin()} and {@link #startGlow()} show a border with
 * the colors of the AI sparkle that turns around the field, then fades out.
 */
public final class AiSearchBorderDrawable extends Drawable {

    private static final long SPIN_DURATION_MS = 2700L;
    private static final float SPIN_DEGREES = 720f;
    // Fraction of the spin where the border starts fading out.
    private static final float SPIN_FADE_OUT_START = 0.75f;

    private static final long GLOW_DURATION_MS = 600L;
    private static final float GLOW_DEGREES = 90f;
    // Fractions of the glow where the border is fully shown and where it starts fading out.
    private static final float GLOW_FADE_IN_END = 0.05f;
    private static final float GLOW_FADE_OUT_START = 0.3f;
    // The glow is more subdued than the spin.
    private static final float GLOW_MAX_ALPHA = 0.7f;
    private static final int[] BORDER_COLORS = buildBorderColors();
    private static final float BORDER_WIDTH = Dim.dp2;

    private final GradientDrawable background;
    private final float cornerRadius;
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF borderRect = new RectF();
    private final Matrix gradientMatrix = new Matrix();

    private SweepGradient sweepGradient;
    private float angle;
    private int borderAlpha;
    @Nullable
    private ValueAnimator spinAnimator;

    public AiSearchBorderDrawable(GradientDrawable background) {
        this.background = background;
        this.cornerRadius = background.getCornerRadius();
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(BORDER_WIDTH);
    }

    /**
     * @return The field background inside the border.
     */
    public GradientDrawable getBackground() {
        return background;
    }

    /**
     * @return The sparkle colors, with the first color again at the end so the sweep has no seam.
     */
    private static int[] buildBorderColors() {
        int[] base = SparkleDrawable.GRADIENT_COLORS;
        int[] colors = Arrays.copyOf(base, base.length + 1);
        colors[base.length] = base[0];
        return colors;
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        background.setBounds(bounds);
        float inset = BORDER_WIDTH * 0.5f;
        borderRect.set(bounds.left + inset, bounds.top + inset, bounds.right - inset, bounds.bottom - inset);
        if (bounds.isEmpty()) {
            sweepGradient = null;
            borderPaint.setShader(null);
        } else {
            sweepGradient = new SweepGradient(bounds.exactCenterX(), bounds.exactCenterY(), BORDER_COLORS, null);
            borderPaint.setShader(sweepGradient);
        }
    }

    @Override
    public void draw(Canvas canvas) {
        background.draw(canvas);
        if (borderAlpha > 0 && sweepGradient != null) {
            Rect bounds = getBounds();
            gradientMatrix.setRotate(angle, bounds.exactCenterX(), bounds.exactCenterY());
            sweepGradient.setLocalMatrix(gradientMatrix);
            borderPaint.setAlpha(borderAlpha);
            canvas.drawRoundRect(borderRect, cornerRadius, cornerRadius, borderPaint);
        }
    }

    /**
     * Spins the border around the search field twice, then fades it out.
     */
    public void startSpin() {
        startAnimation(SPIN_DURATION_MS, SPIN_DEGREES, 1f, 0f, SPIN_FADE_OUT_START);
    }

    /**
     * Briefly fades the border in and out while it turns a little.
     */
    public void startGlow() {
        startAnimation(GLOW_DURATION_MS, GLOW_DEGREES, GLOW_MAX_ALPHA, GLOW_FADE_IN_END, GLOW_FADE_OUT_START);
    }

    /**
     * @param maxAlpha     Alpha of the border while it is fully shown, from 0 to 1.
     * @param fadeInEnd    Fraction of the animation where the border is fully shown,
     *                     0 to show it at once.
     * @param fadeOutStart Fraction of the animation where the border starts fading out.
     */
    private void startAnimation(long durationMs, float degrees, float maxAlpha,
                                float fadeInEnd, float fadeOutStart) {
        cancelAnimation();
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(durationMs);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(anim -> {
            float fraction = (float) anim.getAnimatedValue();
            angle = fraction * degrees;
            float visibility;
            if (fraction < fadeInEnd) {
                visibility = fraction / fadeInEnd;
            } else if (fraction <= fadeOutStart) {
                visibility = 1f;
            } else {
                visibility = 1f - (fraction - fadeOutStart) / (1f - fadeOutStart);
            }
            borderAlpha = Math.round(255f * maxAlpha * visibility);
            invalidateSelf();
        });
        spinAnimator = animator;
        animator.start();
    }

    /**
     * @return If a border animation was started and has not ended.
     */
    public boolean isAnimating() {
        return spinAnimator != null && spinAnimator.isStarted();
    }

    /**
     * Stops any running border animation and hides the border.
     */
    public void cancelAnimation() {
        if (spinAnimator != null) {
            spinAnimator.cancel();
            spinAnimator = null;
        }
        borderAlpha = 0;
        invalidateSelf();
    }

    @Override
    public void setAlpha(int alpha) {
        background.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        background.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    @SuppressWarnings("deprecation")
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    @Override
    public boolean getPadding(Rect padding) {
        return background.getPadding(padding);
    }

    @Override
    public void getOutline(Outline outline) {
        background.getOutline(outline);
    }
}
