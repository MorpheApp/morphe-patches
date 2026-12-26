/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7134
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.TextPaint;
import android.util.TypedValue;
import android.view.Choreographer;
import android.view.View;

import androidx.annotation.NonNull;

import app.morphe.extension.music.patches.lyrics.model.LyricsScrollAnimation;
import app.morphe.extension.shared.ui.Dim;

/**
 * Looping multi-line preview demonstrating {@link LyricsScrollAnimation} modes:
 * Simple (direct uniform scroll), Spring (staggered cascade with overshoot and inactive scaling),
 * and Relaxed (slower gentle wave keeping inactive lines full size).
 */
public final class ScrollAnimationPreviewView extends View implements Choreographer.FrameCallback {

    private static final String[] SAMPLE_LINES = {
            "Feel the rhythm",
            "Move with the beat",
            "Let the music play",
            "Fade into the night"
    };

    private static final float BASE_TEXT_SIZE_SP = 16f;
    private static final float ACTIVE_ALPHA = 1.0f;
    private static final float INACTIVE_ALPHA = 0.38f;
    private static final float RELAXED_INACTIVE_ALPHA = 0.44f;

    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final float baselineOffset;
    private LyricsScrollAnimation mode = LyricsScrollAnimation.SPRING;
    private long loopStartUptimeMs;
    private boolean frameLoopActive;

    public ScrollAnimationPreviewView(Context context) {
        super(context);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        textPaint.setTextSize(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, BASE_TEXT_SIZE_SP, getResources().getDisplayMetrics()));
        textPaint.setTextAlign(Paint.Align.CENTER);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        baselineOffset = -(fm.ascent + fm.descent) * 0.5f;
        loopStartUptimeMs = SystemClock.uptimeMillis();
    }

    public void setScrollMode(@NonNull LyricsScrollAnimation mode) {
        if (this.mode == mode) {
            return;
        }
        this.mode = mode;
        loopStartUptimeMs = SystemClock.uptimeMillis();
        invalidate();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        loopStartUptimeMs = SystemClock.uptimeMillis();
        updateFrameLoop();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopFrameLoop();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        updateFrameLoop();
    }

    @Override
    protected void onVisibilityChanged(@NonNull View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        updateFrameLoop();
    }

    private void updateFrameLoop() {
        boolean shouldRun = isAttachedToWindow() && getWindowVisibility() == VISIBLE && isShown();
        if (shouldRun && !frameLoopActive) {
            frameLoopActive = true;
            Choreographer.getInstance().postFrameCallback(this);
        } else if (!shouldRun && frameLoopActive) {
            stopFrameLoop();
        }
    }

    private void stopFrameLoop() {
        if (!frameLoopActive) {
            return;
        }
        frameLoopActive = false;
        Choreographer.getInstance().removeFrameCallback(this);
    }

    @Override
    public void doFrame(long frameTimeNanos) {
        if (!frameLoopActive) {
            return;
        }
        if (!isAttachedToWindow() || !isShown()) {
            stopFrameLoop();
            return;
        }
        invalidate();
        Choreographer.getInstance().postFrameCallback(this);
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        if (getWidth() <= 0 || getHeight() <= 0) {
            return;
        }

        final long stepMs = switch (mode) {
            case SIMPLE -> 1150L;
            case SPRING -> 1250L;
            case RELAXED -> 1600L;
        };
        final long animMs = switch (mode) {
            case SIMPLE -> 240L;
            case SPRING -> 560L;
            case RELAXED -> 820L;
        };
        final long staggerMs = switch (mode) {
            case SIMPLE -> 0L;
            case SPRING -> 75L;
            case RELAXED -> 95L;
        };

        long elapsed = SystemClock.uptimeMillis() - loopStartUptimeMs;
        int currentStep = (int) (elapsed / stepMs);
        long stepElapsed = elapsed % stepMs;

        float lineSpacing = Dim.dp(34);
        float centerX = getWidth() * 0.5f;
        float centerY = getHeight() * 0.5f + baselineOffset;

        // Draw visible window around the active line (-2..+3) for seamless infinite scrolling.
        for (int rel = -2; rel <= 3; rel++) {
            int staggerSlot = rel + 2;
            long localElapsed = Math.max(0L, stepElapsed - staggerSlot * staggerMs);
            float rawT = Math.min(1f, (float) localElapsed / animMs);
            float easedT = easeForMode(rawT, mode);

            // Transition moves each line up by 1 slot from (rel + 1) to rel.
            float visualSlot = (rel + 1) - easedT;
            float y = centerY + visualSlot * lineSpacing;
            if (y < -lineSpacing || y > getHeight() + lineSpacing) {
                continue;
            }

            float focus = Math.max(0f, 1f - Math.abs(visualSlot));
            float inactiveScale = mode == LyricsScrollAnimation.RELAXED ? 1.0f : 0.86f;
            float activeScale = mode == LyricsScrollAnimation.SPRING ? 1.06f : 1.0f;
            float scale = inactiveScale + (activeScale - inactiveScale) * focus;

            float baseInactiveAlpha = mode == LyricsScrollAnimation.RELAXED
                    ? RELAXED_INACTIVE_ALPHA
                    : INACTIVE_ALPHA;
            float alpha = baseInactiveAlpha + (ACTIVE_ALPHA - baseInactiveAlpha) * focus;
            // Fade smoothly near top and bottom card edges.
            float distFromCenter = Math.abs(y - centerY);
            float edgeFade = Math.max(0f, 1f - Math.max(0f, distFromCenter - lineSpacing * 0.9f) / (lineSpacing * 0.9f));
            alpha *= edgeFade;

            int lineIndex = Math.floorMod(currentStep + rel + 1, SAMPLE_LINES.length);
            String line = SAMPLE_LINES[lineIndex];

            textPaint.setColor(Color.WHITE);
            textPaint.setAlpha(Math.max(0, Math.min(255, Math.round(alpha * 255f))));

            canvas.save();
            canvas.scale(scale, scale, centerX, y - baselineOffset);
            canvas.drawText(line, centerX, y, textPaint);
            canvas.restore();
        }
    }

    private static float easeForMode(float t, LyricsScrollAnimation mode) {
        return switch (mode) {
            case SIMPLE -> 1f - (1f - t) * (1f - t);
            case RELAXED -> {
                float inv = 1f - t;
                yield 1f - inv * inv * inv;
            }
            case SPRING -> {
                // Critically damped-like spring with a subtle overshoot.
                float s = t - 1f;
                float tension = 1.35f;
                yield s * s * ((tension + 1f) * s + tension) + 1f;
            }
        };
    }
}
