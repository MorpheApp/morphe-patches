/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2269
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import android.content.Context;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.Objects;

import app.morphe.extension.shared.Utils;

final class LyricsFit {
    private static final int ORPHAN_MAX_CHARS = 2;
    private static final int FIT_MAX_STEPS = 10;
    private static final float FIT_LETTER_SPACING_STEP_EM = 0.005f;
    private static final float FIT_MIN_LETTER_SPACING_EM = -0.05f;
    private static final float FIT_SCALE_X_STEP = 0.015f;
    private static final float FIT_MIN_SCALE_X = 0.85f;

    private static boolean hasOrphanTail(Layout layout, CharSequence text) {
        final int length = text.length();
        int segmentStart = 0;
        while (segmentStart < length) {
            int segmentEnd = length;
            for (int i = segmentStart; i < length; i++) {
                if (text.charAt(i) == '\n') {
                    segmentEnd = i;
                    break;
                }
            }
            if (segmentEnd > segmentStart) {
                final int firstLine = layout.getLineForOffset(segmentStart);
                final int lastLine = layout.getLineForOffset(segmentEnd - 1);
                if (lastLine > firstLine) {
                    int start = layout.getLineStart(lastLine);
                    int end = Math.min(layout.getLineEnd(lastLine), segmentEnd);
                    while (start < end && Character.isWhitespace(text.charAt(start))) {
                        start++;
                    }
                    while (end > start && Character.isWhitespace(text.charAt(end - 1))) {
                        end--;
                    }
                    final int tailLength = end - start;
                    if (tailLength > 0) {
                        if (tailLength <= ORPHAN_MAX_CHARS) {
                            return true;
                        }
                        boolean letterOrDigit = false;
                        for (int i = start; i < end; i++) {
                            if (Character.isLetterOrDigit(text.charAt(i))) {
                                letterOrDigit = true;
                                break;
                            }
                        }
                        if (!letterOrDigit) {
                            return true;
                        }
                    }
                }
            }
            segmentStart = segmentEnd + 1;
        }
        return false;
    }

    private static Layout buildCandidateLayout(TextView view, int sizePx, int width,
                                               CharSequence text, float letterSpacingEm, float scaleX) {
        final TextPaint paint = new TextPaint(view.getPaint());
        paint.setTextSize(sizePx);
        paint.setLetterSpacing(letterSpacingEm);
        paint.setTextScaleX(scaleX);
        final Layout current = view.getLayout();
        final Layout.Alignment alignment = current != null
                ? current.getAlignment() : Layout.Alignment.ALIGN_NORMAL;
        return StaticLayout.Builder.obtain(text, 0, text.length(), paint, width)
                .setAlignment(alignment)
                .setIncludePad(false)
                .setBreakStrategy(view.getBreakStrategy())
                .setHyphenationFrequency(view.getHyphenationFrequency())
                .build();
    }

    @Nullable
    private static CompressionFit findCompression(TextView view, int sizePx, int width,
                                                  CharSequence text, boolean allowScaleX) {
        for (int i = 1; i <= FIT_MAX_STEPS; i++) {
            final float spacing = letterSpacingForStep(i);
            final float scaleX = allowScaleX ? scaleXForStep(i) : 1f;
            if (!hasOrphanTail(buildCandidateLayout(view, sizePx, width, text, spacing,
                    scaleX), text)) {
                return new CompressionFit(spacing, scaleX);
            }
        }
        return null;
    }

    static float letterSpacingForStep(int step) {
        return Math.max(FIT_MIN_LETTER_SPACING_EM, -step * FIT_LETTER_SPACING_STEP_EM);
    }

    static float scaleXForStep(int step) {
        return Math.max(FIT_MIN_SCALE_X, 1f - step * FIT_SCALE_X_STEP);
    }

    static boolean applyOrphanFit(TextView view, int width, CharSequence text,
                                  FittedState state) {
        return applyOrphanFit(view, width, text, state, true);
    }

    static boolean applyOrphanFit(TextView view, int width, CharSequence text,
                                  FittedState state, boolean allowScaleX) {
        if (width <= 0) return false;  // never fit on a transient zero/negative width
        final int sizePx = (int) view.getTextSize();
        final float currentScaleX = view.getTextScaleX();
        if (width == state.width && sizePx == state.textSizePx
                && view.getLetterSpacing() == state.letterSpacingEm
                && currentScaleX == state.textScaleX
                && (allowScaleX || currentScaleX == 1f)) {
            return false;
        }
        Layout base = view.getLayout();
        if (base == null) {
            return false;
        }
        if (view.getLetterSpacing() != 0f || currentScaleX != 1f) {
            base = buildCandidateLayout(view, sizePx, width, text, 0f, 1f);
        }
        float spacing = 0f;
        float scaleX = 1f;
        if (hasOrphanTail(base, text)) {
            final CompressionFit fit = findCompression(view, sizePx, width, text, allowScaleX);
            if (fit != null) {
                spacing = fit.letterSpacingEm();
                scaleX = fit.scaleX();
            }
        }
        final boolean changed = view.getLetterSpacing() != spacing || currentScaleX != scaleX;
        if (view.getLetterSpacing() != spacing) {
            view.setLetterSpacing(spacing);
        }
        if (currentScaleX != scaleX) {
            view.setTextScaleX(scaleX);
        }
        state.width = width;
        state.textSizePx = sizePx;
        state.letterSpacingEm = spacing;
        state.textScaleX = scaleX;
        state.text = text;
        return changed;
    }

    static boolean resetOrphanFit(TextView view, FittedState state) {
        boolean changed = false;
        if (state.letterSpacingEm != 0f && view.getLetterSpacing() == state.letterSpacingEm) {
            view.setLetterSpacing(0f);
            changed = true;
        }
        if (view.getTextScaleX() != 1f) {
            view.setTextScaleX(1f);
            changed = true;
        }
        state.width = -1;
        state.textSizePx = 0;
        state.letterSpacingEm = 0f;
        state.textScaleX = 1f;
        state.text = null;
        return changed;
    }

    private record CompressionFit(float letterSpacingEm, float scaleX) {
    }

    static final class FittedState {
        int width = -1;
        int textSizePx;
        float letterSpacingEm;
        float textScaleX = 1f;
        @Nullable
        CharSequence text;
    }

    static final class FittingTextView extends TextView {
        private final FittedState fittedState = new FittedState();

        FittingTextView(Context context) {
            super(context);
        }

        @SuppressWarnings("ConstantValue")
        @Override
        public void setText(CharSequence text, BufferType type) {
            super.setText(text, type);
            if (fittedState != null && !Objects.equals(fittedState.text, text)) {
                fittedState.width = -1;
            }
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            final int width = getMeasuredWidth() - getPaddingLeft() - getPaddingRight();
            if (width <= 0) {
                return;
            }
            final CharSequence text = getText();
            if (Utils.isEmpty(text)) {
                return;
            }
            if (applyOrphanFit(this, width, text, fittedState)) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            }
        }
    }
}
