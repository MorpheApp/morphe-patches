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
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;

/**
 * Search icon with the AI sparkle badge; a glow pulses behind it while {@link #startPulse()} runs,
 * and only the search icon takes a color filter.
 */
public final class AiSearchIconDrawable extends Drawable {

    private static final int GLOW_CENTER_COLOR = 0x737C4DFF;
    private static final int GLOW_EDGE_COLOR = 0x007C4DFF;
    private static final float SPARKLE_SCALE = 0.4f;
    private static final float SPARKLE_CENTER_X = 0.82f;
    private static final float SPARKLE_CENTER_Y = 0.18f;
    private static final float CUTOUT_RADIUS_MULTIPLIER = 0.62f;
    private static final float GLOW_RADIUS_MULTIPLIER = 0.5f;
    private static final long PULSE_DURATION_MS = 900L;
    private static final int PULSE_REPEAT_COUNT = 2;

    private final Drawable searchIcon;
    private final SparkleDrawable sparkleDrawable = new SparkleDrawable();
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cutoutPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private float sparkleCx;
    private float sparkleCy;
    private float cutoutRadius;
    private float glowCx;
    private float glowCy;
    private float glowRadius;
    private int glowAlpha;
    private int baseAlpha = 255;
    private ValueAnimator pulseAnimator;

    public AiSearchIconDrawable(Drawable searchIcon) {
        this.searchIcon = searchIcon.mutate();
        glowPaint.setStyle(Paint.Style.FILL);
        cutoutPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        updateGeometry(bounds);
    }

    @Override
    public boolean onLayoutDirectionChanged(int layoutDirection) {
        updateGeometry(getBounds());
        return true;
    }

    private void updateGeometry(Rect bounds) {
        searchIcon.setBounds(bounds);
        int width = bounds.width();
        int height = bounds.height();
        int size = Math.min(width, height);
        if (size <= 0) {
            glowRadius = 0f;
            cutoutRadius = 0f;
            return;
        }
        int sparkleSize = Math.max(1, Math.round(size * SPARKLE_SCALE));
        boolean rtl = getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        sparkleCx = rtl ? bounds.right - width * SPARKLE_CENTER_X : bounds.left + width * SPARKLE_CENTER_X;
        sparkleCy = bounds.top + height * SPARKLE_CENTER_Y;
        int left = Math.round(sparkleCx - sparkleSize * 0.5f);
        int top = Math.round(sparkleCy - sparkleSize * 0.5f);
        sparkleDrawable.setBounds(left, top, left + sparkleSize, top + sparkleSize);
        cutoutRadius = sparkleSize * CUTOUT_RADIUS_MULTIPLIER;

        glowCx = bounds.exactCenterX();
        glowCy = bounds.exactCenterY();
        glowRadius = size * GLOW_RADIUS_MULTIPLIER;
        glowPaint.setShader(new RadialGradient(
                glowCx,
                glowCy,
                glowRadius,
                GLOW_CENTER_COLOR,
                GLOW_EDGE_COLOR,
                Shader.TileMode.CLAMP));
    }

    @Override
    public void draw(Canvas canvas) {
        if (glowRadius > 0f && glowAlpha > 0) {
            glowPaint.setAlpha((glowAlpha * baseAlpha) / 255);
            canvas.drawCircle(glowCx, glowCy, glowRadius, glowPaint);
        }
        Rect bounds = getBounds();
        if (cutoutRadius > 0f && !bounds.isEmpty()) {
            int saveCount = canvas.saveLayer(bounds.left, bounds.top, bounds.right, bounds.bottom, null);
            searchIcon.draw(canvas);
            canvas.drawCircle(sparkleCx, sparkleCy, cutoutRadius, cutoutPaint);
            canvas.restoreToCount(saveCount);
        } else {
            searchIcon.draw(canvas);
        }
        sparkleDrawable.draw(canvas);
    }

    @Override
    public void setAlpha(int alpha) {
        baseAlpha = alpha;
        searchIcon.setAlpha(alpha);
        sparkleDrawable.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        if (colorFilter == null) {
            return;
        }
        // Tint only the base search icon so the sparkle and glow keep their own colors.
        searchIcon.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    @SuppressWarnings("deprecation")
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    @Override
    public int getIntrinsicWidth() {
        return searchIcon.getIntrinsicWidth();
    }

    @Override
    public int getIntrinsicHeight() {
        return searchIcon.getIntrinsicHeight();
    }

    /**
     * Pulses the purple glow behind the icon.
     */
    public void startPulse() {
        cancelPulse();
        ValueAnimator animator = ValueAnimator.ofInt(0, 255, 0);
        animator.setDuration(PULSE_DURATION_MS);
        animator.setRepeatCount(PULSE_REPEAT_COUNT);
        animator.setInterpolator(new AccelerateDecelerateInterpolator());
        animator.addUpdateListener(anim -> {
            glowAlpha = (int) anim.getAnimatedValue();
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
                if (pulseAnimator == animation) {
                    pulseAnimator = null;
                }
                if (!cancelled) {
                    glowAlpha = 0;
                    invalidateSelf();
                }
            }
        });
        pulseAnimator = animator;
        animator.start();
    }

    /**
     * Stops any running glow pulse and hides the glow.
     */
    public void cancelPulse() {
        if (pulseAnimator != null) {
            ValueAnimator animator = pulseAnimator;
            pulseAnimator = null;
            animator.cancel();
        }
        glowAlpha = 0;
        invalidateSelf();
    }
}
