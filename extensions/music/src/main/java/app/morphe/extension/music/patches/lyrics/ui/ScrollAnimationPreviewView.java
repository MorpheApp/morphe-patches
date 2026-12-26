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
import android.text.TextPaint;
import android.util.TypedValue;

import androidx.annotation.NonNull;

import app.morphe.extension.music.patches.lyrics.model.LyricsScrollAnimation;
import app.morphe.extension.shared.ui.Dim;

/**
 * Lines that scroll the way the lyrics do with the chosen {@link LyricsScrollAnimation}: all at once,
 * one after the other with an overshoot, or slower and without shrinking the inactive lines.
 */
public final class ScrollAnimationPreviewView extends LoopingPreviewView<LyricsScrollAnimation> {

    private static final String[] SAMPLE_LINES = {
            "Feel the rhythm",
            "Move with the beat",
            "Let the music play",
            "Fade into the night"
    };

    private static final float TEXT_SIZE_SP = 16f;
    private static final float LINE_SPACING_DP = 34f;
    /** Lines drawn before and after the active one, enough to fill the preview while it scrolls. */
    private static final int LINES_BEFORE = 2;
    private static final int LINES_AFTER = 3;
    /** How far the spring moves past its target before it settles. */
    private static final float SPRING_TENSION = 1.35f;

    /**
     * @param stepMs    Time from one line to the next.
     * @param scrollMs  Time a line moves within a step.
     * @param staggerMs Delay of a line after the one above it.
     */
    private record Motion(long stepMs, long scrollMs, long staggerMs,
                          float activeScale, float inactiveScale, float inactiveAlpha) {

        static Motion of(LyricsScrollAnimation style) {
            return switch (style) {
                case SIMPLE -> new Motion(1150, 240, 0, 1f, 0.86f, 0.38f);
                case SPRING -> new Motion(1250, 560, 75, 1.06f, 0.86f, 0.38f);
                case RELAXED -> new Motion(1600, 820, 95, 1f, 1f, 0.44f);
            };
        }
    }

    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final float lineSpacing = Dim.dp(LINE_SPACING_DP);
    private Motion motion;

    public ScrollAnimationPreviewView(Context context, LyricsScrollAnimation style) {
        super(context, style);
        motion = Motion.of(style);
        textPaint.setTypeface(LyricsFontManager.mainTypeface());
        textPaint.setTextSize(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, TEXT_SIZE_SP, getResources().getDisplayMetrics()));
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setColor(Color.WHITE);
    }

    @Override
    protected void onStyleChanged() {
        motion = Motion.of(getStyle());
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        final long elapsed = getLoopElapsedMs();
        final int step = (int) (elapsed / motion.stepMs());
        final long stepElapsed = elapsed % motion.stepMs();
        final float centerX = getWidth() * 0.5f;
        final float centerY = getHeight() * 0.5f;
        final float baselineOffset = -(textPaint.ascent() + textPaint.descent()) * 0.5f;

        for (int line = -LINES_BEFORE; line <= LINES_AFTER; line++) {
            final long delay = (line + LINES_BEFORE) * motion.staggerMs();
            final float progress = Math.max(0f, Math.min(1f,
                    (float) (stepElapsed - delay) / motion.scrollMs()));

            // Each step moves a line up by one, so the line below the center becomes the active one.
            final float position = line + 1 - ease(progress);
            final float distance = Math.abs(position);
            final float focus = Math.max(0f, 1f - distance);
            final float edgeFade = Math.max(0f, Math.min(1f, 2f - distance / 0.9f));
            final float alpha = (motion.inactiveAlpha() + (1f - motion.inactiveAlpha()) * focus) * edgeFade;
            final float scale = motion.inactiveScale()
                    + (motion.activeScale() - motion.inactiveScale()) * focus;
            final float y = centerY + position * lineSpacing;

            textPaint.setAlpha(Math.round(alpha * 255f));
            canvas.save();
            canvas.scale(scale, scale, centerX, y);
            canvas.drawText(SAMPLE_LINES[Math.floorMod(step + line + 1, SAMPLE_LINES.length)],
                    centerX, y + baselineOffset, textPaint);
            canvas.restore();
        }
    }

    private float ease(float progress) {
        final float left = 1f - progress;
        return switch (getStyle()) {
            case SIMPLE -> 1f - left * left;
            case SPRING -> 1f + left * left * (SPRING_TENSION - (SPRING_TENSION + 1f) * left);
            case RELAXED -> 1f - left * left * left;
        };
    }
}
