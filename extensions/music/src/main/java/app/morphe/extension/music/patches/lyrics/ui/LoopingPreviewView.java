/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7134
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import android.content.Context;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.View;

import androidx.annotation.NonNull;

import java.util.Objects;

/**
 * Preview of an animation style in the settings. Plays in a loop for as long as it can be seen.
 *
 * @param <T> The style to choose.
 */
public abstract class LoopingPreviewView<T> extends View implements Choreographer.FrameCallback {

    private T style;
    private long loopStartUptimeMs;
    private long pausedElapsedMs;
    private boolean loopPaused;
    private boolean frameLoopActive;

    LoopingPreviewView(Context context, T initialStyle) {
        super(context);
        style = initialStyle;
        loopStartUptimeMs = SystemClock.uptimeMillis();
    }

    final T getStyle() {
        return style;
    }

    public final void setStyle(T newStyle) {
        if (!Objects.equals(style, newStyle)) {
            style = newStyle;
            onStyleChanged();
            invalidate();
        }
    }

    protected void onStyleChanged() {
    }

    /** Plays the animation from its start. */
    protected void restartLoop() {
        loopStartUptimeMs = SystemClock.uptimeMillis();
        pausedElapsedMs = 0;
        loopPaused = false;
        invalidate();
    }

    final long getLoopElapsedMs() {
        return loopPaused ? pausedElapsedMs : SystemClock.uptimeMillis() - loopStartUptimeMs;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        restartLoop();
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
        if (!isAttachedToWindow() || getWindowVisibility() != VISIBLE || !isShown()) {
            stopFrameLoop();
        } else if (!frameLoopActive) {
            if (loopPaused) {
                // Continue where it stopped.
                loopStartUptimeMs = SystemClock.uptimeMillis() - pausedElapsedMs;
                loopPaused = false;
            }
            frameLoopActive = true;
            Choreographer.getInstance().postFrameCallback(this);
        }
    }

    private void stopFrameLoop() {
        if (!loopPaused) {
            pausedElapsedMs = SystemClock.uptimeMillis() - loopStartUptimeMs;
            loopPaused = true;
        }
        frameLoopActive = false;
        Choreographer.getInstance().removeFrameCallback(this);
    }

    @Override
    public final void doFrame(long frameTimeNanos) {
        if (frameLoopActive) {
            invalidate();
            Choreographer.getInstance().postFrameCallback(this);
        }
    }
}
