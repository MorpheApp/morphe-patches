/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7173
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

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.music.patches.lyrics.model.LyricsScrollAnimation;
import app.morphe.extension.music.patches.lyrics.ui.WordAnimationUtils.WordTimestamp;
import app.morphe.extension.music.settings.Settings.WordHighlightMode;
import app.morphe.extension.shared.ui.Dim;

/** Looping preview combining line scrolling and word highlight. */
public final class AnimationPreviewView extends LoopingPreviewView<AnimationPreviewView.Style> {

    public record Style(WordHighlightMode word, LyricsScrollAnimation scroll) {
    }

    private record SampleLine(String text, double[] starts, double[] ends) {
        List<WordTimestamp> wordTimings() {
            String[] tokens = text.split(" ");
            List<WordTimestamp> out = new ArrayList<>(tokens.length);
            for (int i = 0; i < tokens.length; i++) {
                out.add(new WordTimestamp(tokens[i],
                        starts[i] * (WORD_LOOP_MS / 1000.0), ends[i] * (WORD_LOOP_MS / 1000.0),
                        i < tokens.length - 1, false, null));
            }
            return out;
        }
    }

    private static final SampleLine[] SAMPLE_LINES = {
            new SampleLine("Feel the rhythm",
                    new double[]{0.10, 0.30, 0.45}, new double[]{0.30, 0.45, 0.90}),
            new SampleLine("Move with the beat",
                    new double[]{0.10, 0.30, 0.45, 0.60}, new double[]{0.30, 0.45, 0.60, 0.90}),
            new SampleLine("Let the music play",
                    new double[]{0.10, 0.25, 0.40, 0.65}, new double[]{0.25, 0.40, 0.65, 0.90}),
            new SampleLine("Fade into the night",
                    new double[]{0.10, 0.30, 0.50, 0.62}, new double[]{0.30, 0.50, 0.62, 0.90})
    };

    private static final long WORD_LOOP_MS = 5200L;
    private static final float UNSUNG_ALPHA = 0.38f;
    private static final float TEXT_SIZE_SP = 17f;
    private static final float LINE_SPACING_DP = 36f;
    private static final int LINES_BEFORE = 2;
    private static final int LINES_AFTER = 3;
    private static final float SPRING_TENSION = 1.35f;

    private record Motion(long stepMs, long scrollMs, long staggerMs,
                          float activeScale, float inactiveScale, float inactiveAlpha) {

        static Motion of(LyricsScrollAnimation style) {
            return switch (style) {
                case SIMPLE -> new Motion(2600, 240, 0, 1f, 0.86f, 0.38f);
                case SPRING -> new Motion(2600, 560, 75, 1.06f, 0.86f, 0.38f);
                case RELAXED -> new Motion(2600, 820, 95, 1f, 1f, 0.44f);
            };
        }
    }

    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint linePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final float lineSpacing = Dim.dp(LINE_SPACING_DP);
    private Motion motion;

    @Nullable
    private WordSweepAnimator[] animators;
    private int builtForWidth = -1;
    private long lastWordPosMs = Long.MIN_VALUE;
    private boolean wordHighlightEnabled = true;

    public void setWordHighlightEnabled(boolean enabled) {
        if (wordHighlightEnabled != enabled) {
            wordHighlightEnabled = enabled;
            invalidate();
        }
    }

    public AnimationPreviewView(Context context, Style style) {
        super(context, style);
        motion = Motion.of(style.scroll());
        Typeface main = LyricsFontManager.mainTypeface();
        textPaint.setTypeface(main != null ? main : Typeface.DEFAULT_BOLD);
        textPaint.setFakeBoldText(main == null);
        float textSizePx = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, TEXT_SIZE_SP, getResources().getDisplayMetrics());
        textPaint.setTextSize(textSizePx);
        textPaint.setColor(Color.WHITE);
        linePaint.set(textPaint);
        linePaint.setTextAlign(Paint.Align.CENTER);
    }

    @Override
    protected void onStyleChanged() {
        motion = Motion.of(getStyle().scroll());
        if (animators != null) {
            for (WordSweepAnimator animator : animators) {
                animator.setModeOverride(getStyle().word());
            }
        }
        rebuildAnimators();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w != builtForWidth) {
            rebuildAnimators();
        }
    }

    private void rebuildAnimators() {
        releaseAnimators();
        lastWordPosMs = Long.MIN_VALUE;
        builtForWidth = getWidth();
        if (builtForWidth <= 0) {
            return;
        }
        int widthPx = Math.max(1, builtForWidth - Dim.dp(24));
        animators = new WordSweepAnimator[SAMPLE_LINES.length];
        for (int i = 0; i < SAMPLE_LINES.length; i++) {
            SampleLine sample = SAMPLE_LINES[i];
            WordSweepAnimator created = new WordSweepAnimator(
                    sample.text(),
                    sample.wordTimings(),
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
            created.setModeOverride(getStyle().word());
            animators[i] = created;
        }
        invalidate();
    }

    private void releaseAnimators() {
        if (animators != null) {
            for (WordSweepAnimator animator : animators) {
                animator.release();
            }
            animators = null;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        releaseAnimators();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        final long elapsed = getLoopElapsedMs();
        final int step = (int) (elapsed / motion.stepMs());
        final long stepElapsed = elapsed % motion.stepMs();
        final float centerX = getWidth() * 0.5f;
        final float centerY = getHeight() * 0.5f;
        final float baselineOffset = -(linePaint.ascent() + linePaint.descent()) * 0.5f;

        int activeLine = Integer.MIN_VALUE;
        float bestFocus = 0f;
        for (int line = -LINES_BEFORE; line <= LINES_AFTER; line++) {
            final long delay = (line + LINES_BEFORE) * motion.staggerMs();
            final float progress = Math.max(0f, Math.min(1f,
                    (float) (stepElapsed - delay) / motion.scrollMs()));
            final float focus = Math.max(0f, 1f - Math.abs(line + 1 - ease(progress)));
            if (focus > bestFocus) {
                bestFocus = focus;
                activeLine = line;
            }
        }

        for (int line = -LINES_BEFORE; line <= LINES_AFTER; line++) {
            final long delay = (line + LINES_BEFORE) * motion.staggerMs();
            final float progress = Math.max(0f, Math.min(1f,
                    (float) (stepElapsed - delay) / motion.scrollMs()));
            final float position = line + 1 - ease(progress);
            final float distance = Math.abs(position);
            final float focus = Math.max(0f, 1f - distance);
            final float edgeFade = Math.max(0f, Math.min(1f, 2f - distance / 0.9f));
            final float alpha = (motion.inactiveAlpha() + (1f - motion.inactiveAlpha()) * focus) * edgeFade;
            final float scale = motion.inactiveScale()
                    + (motion.activeScale() - motion.inactiveScale()) * focus;
            final float y = centerY + position * lineSpacing;
            final int index = Math.floorMod(step + line + 1, SAMPLE_LINES.length);

            linePaint.setAlpha(Math.round(alpha * 255f));
            canvas.save();
            canvas.scale(scale, scale, centerX, y);
            WordSweepAnimator animator = wordHighlightEnabled
                    && line == activeLine && bestFocus > 0.35f && animators != null
                    ? animators[index] : null;
            if (animator != null) {
                long wordPos = elapsed % WORD_LOOP_MS;
                if (wordPos < lastWordPosMs) {
                    animator.reset();
                }
                lastWordPosMs = wordPos;
                float leftX = (getWidth() - animator.measuredWidth) * 0.5f;
                float topY = y - animator.measuredHeight * 0.5f;
                canvas.save();
                canvas.translate(leftX, topY);
                animator.draw(
                        canvas,
                        wordPos,
                        true,
                        false,
                        Color.WHITE,
                        Color.WHITE,
                        UNSUNG_ALPHA * alpha,
                        1.0f,
                        true,
                        SystemClock.uptimeMillis());
                canvas.restore();
            } else {
                canvas.drawText(SAMPLE_LINES[index].text(), centerX, y + baselineOffset, linePaint);
            }
            canvas.restore();
        }
    }

    private float ease(float progress) {
        final float left = 1f - progress;
        return switch (getStyle().scroll()) {
            case SIMPLE -> 1f - left * left;
            case SPRING -> 1f + left * left * (SPRING_TENSION - (SPRING_TENSION + 1f) * left);
            case RELAXED -> 1f - left * left * left;
        };
    }
}
