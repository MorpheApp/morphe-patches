/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6048
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.search;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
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
import android.view.animation.LinearInterpolator;

import app.morphe.extension.shared.ui.Dim;

/**
 * The search field background; while AI search is on, a Gemini-gradient border spins around it
 * briefly, then fades out.
 */
public final class AiSearchBorderDrawable extends Drawable {

    private static final long SPIN_DURATION_MS = 2700L;
    private static final int SPIN_TURNS = 2;
    // Fraction of the spin where the border starts fading out.
    private static final float FADE_START = 0.75f;
    private static final int[] BORDER_COLORS = buildBorderColors();

    private final Drawable background;
    private final float cornerRadius;
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF borderRect = new RectF();
    private final Matrix gradientMatrix = new Matrix();

    private SweepGradient sweepGradient;
    private float angle;
    private int borderAlpha;
    private ValueAnimator spinAnimator;

    public AiSearchBorderDrawable(Drawable background, float cornerRadius) {
        this.background = background;
        this.cornerRadius = cornerRadius;
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(Dim.dp2);
    }

    private static int[] buildBorderColors() {
        int[] base = SparkleDrawable.GRADIENT_COLORS;
        int[] colors = new int[base.length + 1];
        System.arraycopy(base, 0, colors, 0, base.length);
        colors[base.length] = base[0];
        return colors;
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        background.setBounds(bounds);
        float inset = Dim.dp2 * 0.5f;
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
     * Spins the gradient border around the search field, then fades it out.
     */
    public void startSpin() {
        cancelSpin();
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(SPIN_DURATION_MS);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(anim -> {
            float fraction = (float) anim.getAnimatedValue();
            angle = fraction * 360f * SPIN_TURNS;
            if (fraction <= FADE_START) {
                borderAlpha = 255;
            } else {
                float fadeFraction = (fraction - FADE_START) / (1f - FADE_START);
                borderAlpha = Math.max(0, Math.round(255f * (1f - fadeFraction)));
            }
            invalidateSelf();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(Animator animation) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (spinAnimator == animation) {
                    spinAnimator = null;
                }
                if (!cancelled) {
                    borderAlpha = 0;
                    invalidateSelf();
                }
            }
        });
        spinAnimator = animator;
        animator.start();
    }

    /**
     * Stops any running border spin and hides the border.
     */
    public void cancelSpin() {
        if (spinAnimator != null) {
            ValueAnimator animator = spinAnimator;
            spinAnimator = null;
            animator.cancel();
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
    public void setColorFilter(ColorFilter colorFilter) {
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
