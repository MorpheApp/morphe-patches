/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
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
import android.text.Layout;
import android.text.TextPaint;
import android.util.TypedValue;
import android.view.Choreographer;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;

import app.morphe.extension.music.patches.lyrics.ui.WordAnimationUtils.WordTimestamp;
import app.morphe.extension.music.settings.Settings.WordHighlightMode;
import app.morphe.extension.shared.ui.Dim;

/**
 * Looping single-line preview powered directly by {@link WordSweepAnimator} so Smooth elevate,
 * per-character wave/spread/scale, glow blur, Sharp wipe, Character boundaries, and Karaoke match
 * the main lyrics panel identically.
 */
public final class WordHighlightPreviewView extends View implements Choreographer.FrameCallback {

    private static final String SAMPLE_TEXT = "Feel the music glow";
    private static final List<WordTimestamp> SAMPLE_WORDS = List.of(
            new WordTimestamp("Feel", 0.30, 0.70, true, false, null),
            new WordTimestamp("the", 0.70, 1.05, true, false, null),
            new WordTimestamp("music", 1.05, 2.75, true, false, null),
            new WordTimestamp("glow", 2.75, 3.25, false, false, null)
    );
    private static final long LOOP_DURATION_MS = 4000L;
    private static final float BASE_TEXT_SIZE_SP = 19f;
    private static final float UNSUNG_ALPHA = 0.38f;

    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);

    @Nullable
    private WordSweepAnimator animator;
    private int builtForWidth = -1;
    private WordHighlightMode mode = WordHighlightMode.SMOOTH;
    private long loopStartUptimeMs;
    private long lastPosMs = Long.MIN_VALUE;
    private boolean frameLoopActive;

    public WordHighlightPreviewView(Context context) {
        super(context);
        Typeface main = LyricsFontManager.mainTypeface();
        textPaint.setTypeface(main != null ? main : Typeface.DEFAULT_BOLD);
        textPaint.setFakeBoldText(main == null);
        textPaint.setColor(Color.WHITE);
    }

    public void setHighlightMode(WordHighlightMode highlightMode) {
        if (highlightMode == null || mode == highlightMode) {
            return;
        }
        mode = highlightMode;
        if (animator != null) {
            animator.setModeOverride(mode);
        }
        resetPlayback();
        invalidate();
    }

    private void resetPlayback() {
        loopStartUptimeMs = SystemClock.uptimeMillis();
        lastPosMs = Long.MIN_VALUE;
        if (animator != null) {
            animator.reset();
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && w != builtForWidth) {
            rebuildAnimator(w);
        }
    }

    private void rebuildAnimator(int viewWidth) {
        releaseAnimator();
        builtForWidth = viewWidth;

        float targetSizePx = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, BASE_TEXT_SIZE_SP, getResources().getDisplayMetrics());
        textPaint.setTextSize(targetSizePx);
        float maxWidth = Math.max(1f, viewWidth - Dim.dp(24));
        float measured = textPaint.measureText(SAMPLE_TEXT);
        if (measured > maxWidth && measured > 0f) {
            textPaint.setTextSize(targetSizePx * (maxWidth / measured));
        }

        int widthPx = Math.max(1, Math.round(maxWidth));
        WordSweepAnimator created = new WordSweepAnimator(
                SAMPLE_TEXT,
                SAMPLE_WORDS,
                null,
                null,
                false,
                false,
                false,
                false,
                false,
                null,
                textPaint,
                Layout.Alignment.ALIGN_CENTER,
                widthPx,
                Color.WHITE,
                true,
                null);
        created.setModeOverride(mode);
        animator = created;
        resetPlayback();
    }

    private void releaseAnimator() {
        if (animator != null) {
            animator.release();
            animator = null;
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        resetPlayback();
        syncFrameLoop();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopFrameLoop();
        releaseAnimator();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(@NonNull View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        syncFrameLoop();
    }

    private void syncFrameLoop() {
        boolean shouldRun = isAttachedToWindow() && isShown();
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
        WordSweepAnimator anim = animator;
        if (anim == null || getWidth() <= 0 || getHeight() <= 0) {
            return;
        }

        long now = SystemClock.uptimeMillis();
        long positionMs = (now - loopStartUptimeMs) % LOOP_DURATION_MS;
        if (positionMs < lastPosMs) {
            anim.reset();
        }
        lastPosMs = positionMs;

        float leftX = (getWidth() - anim.measuredWidth) * 0.5f;
        float topY = (getHeight() - anim.measuredHeight) * 0.5f;

        canvas.save();
        canvas.translate(leftX, topY);
        anim.draw(
                canvas,
                positionMs,
                true,
                false,
                Color.WHITE,
                Color.WHITE,
                UNSUNG_ALPHA,
                1.0f,
                true,
                now);
        canvas.restore();
    }
}
