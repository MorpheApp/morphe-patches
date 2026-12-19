/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/4149
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.annotation.SuppressLint;
import android.graphics.text.LineBreaker;
import android.icu.text.BreakIterator;
import android.os.Build;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.LineBreakConfigSpan;
import android.text.style.MetricAffectingSpan;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.util.Locale;

/** The planner and text rows measure the same shaped paragraphs with the same paint contract. */
final class CaptionTextLayout {
    private CaptionTextLayout() {}

    /** A stable block is plain text with at most one full-range Morphe text style. */
    static boolean resolveBlockMetrics(CharSequence text, TextPaint base, TextPaint out) {
        out.set(base);
        if (text instanceof Spanned spans
                && spans.nextSpanTransition(-1, text.length(), MetricAffectingSpan.class) < text.length()) {
            MetricAffectingSpan[] styles = spans.getSpans(0, text.length(), MetricAffectingSpan.class);
            if (styles.length != 1 || !(styles[0] instanceof CaptionAppearanceStyle.TextStyle)
                    || spans.getSpanStart(styles[0]) != 0 || spans.getSpanEnd(styles[0]) != text.length()) {
                return false;
            }
            styles[0].updateMeasureState(out);
        }
        return true;
    }

    static int preferredReadingWidth(int cap, TextPaint paint) {
        // Measure a representative word with the effective typography, including stretch and spacing.
        return CaptionViewportPolicy.preferredReadingWidth(cap, paint.measureText("caption") / 7f);
    }

    @SuppressLint("NewApi")
    static boolean sameMetrics(TextPaint first, TextPaint second) {
        return first.baselineShift == second.baselineShift && first.density == second.density
                && first.equalsForTextMeasurement(second);
    }

    static StableCaptionBlockPolicy.Lines layoutLines(StaticLayout layout) {
        final int count = layout.getLineCount();
        float widest = 0;
        for (int line = 0; line < count; line++) widest = Math.max(widest, layout.getLineMax(line));
        return new StableCaptionBlockPolicy.Lines(count, (int) Math.ceil(widest));
    }

    /** The native row can be measured again at its intrinsic width. Keep the original
     * picture budget for that pass, so a shorter box cannot trigger another wrap. */
    static StaticLayout providerLayout(StaticLayout natural, int available, int height,
                                       String language, boolean includePad, TextPaint scratch) {
        StaticLayout pair = natural;
        if (natural.getLineCount() == 1) {
            // A small font on a wide screen can already fit a long translation comfortably.
            final float extent = natural.getLineMax(0);
            if (extent <= available / 2 || !resolveBlockMetrics(natural.getText(), natural.getPaint(), scratch))
                return natural;
            final int limit = CaptionViewportPolicy.providerLineLimit(available, preferredReadingWidth(available, scratch));
            if (extent <= limit) return natural;
            pair = blockLayout(natural.getText(), natural.getPaint(), limit)
                    .setLineSpacing(natural.getSpacingAdd(), natural.getSpacingMultiplier())
                    .setIncludePad(includePad).build();
            if (pair.getHeight() > height) return natural;
        }
        if (pair.getLineCount() != 2 || pair.getLineMax(0) > pair.getWidth()
                || pair.getLineMax(1) > pair.getWidth()) return natural;

        CharSequence text = pair.getText();
        final int cut = pair.getLineStart(1);
        if (cut <= 0 || cut >= text.length()) return natural;
        if (Character.isWhitespace(text.charAt(cut - 1))) {
            var phrasing = CaptionPhrasing.forLanguage(language);
            pair = phraseLines(pair, phrasing, includePad);
            return phrasing.binds(text, pair.getLineStart(1)) ? natural : pair;
        }

        // Use the translation's break opportunities without changing glyph selection.
        // ICU phrase breaks alone can bisect a dictionary word such as Japanese "ikutsuka".
        String value = text.toString();
        var phrases = BreakIterator.getLineInstance(Locale.forLanguageTag(language + "-u-lw-phrase"));
        var words = BreakIterator.getWordInstance(Locale.ROOT);
        phrases.setText(value);
        words.setText(value);
        if (phrases.isBoundary(cut) && words.isBoundary(cut)) return pair;
        if (Build.VERSION.SDK_INT < 35) return natural;

        final int start = Math.min(phrases.preceding(cut), words.preceding(cut));
        final int end = Math.max(phrases.following(cut), words.following(cut));
        if (start == 0 && end == value.length()) return natural;
        // The break after the final code point must remain available.
        pair = keepTogether(pair, start, value.offsetByCodePoints(end, -1), includePad);
        final int next = pair.getLineStart(1);
        return phrases.isBoundary(next) && words.isBoundary(next) ? pair : natural;
    }

    /** Rewrap only a split grammatical pair. All text, spans, pixels and existing line slots survive. */
    static StaticLayout phraseLines(StaticLayout original, @Nullable CaptionPhrasing phrasing, boolean includePad) {
        if (phrasing == null || Build.VERSION.SDK_INT < 35 || original.getLineCount() != 2) return original;
        CharSequence text = original.getText();
        final int cut = original.getLineStart(1);
        if (!phrasing.binds(text, cut) || TextUtils.indexOf(text, '\n') >= 0) return original;

        int left = cut, right = cut;
        while (left > 0 && text.charAt(left - 1) == ' ') left--;
        while (right < text.length() && text.charAt(right) == ' ') right++;
        int end = right;
        while (end < text.length() && !Character.isWhitespace(text.charAt(end))) end++;
        StaticLayout next = keepTogether(original, CaptionPhrasing.wordStart(text, left), end, includePad);
        final int split = next.getLineStart(1);
        return split > 0 && split < text.length() && split != cut && text.charAt(split - 1) == ' '
                && !phrasing.binds(text, split) ? next : original;
    }

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    private static StaticLayout keepTogether(StaticLayout original, int start, int end, boolean includePad) {
        var joined = new SpannableString(original.getText());
        joined.setSpan(LineBreakConfigSpan.createNoBreakSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        StaticLayout next = blockLayout(joined, original.getPaint(), original.getWidth())
                .setLineSpacing(original.getSpacingAdd(), original.getSpacingMultiplier())
                .setIncludePad(includePad).build();
        if (next.getLineCount() != 2 || next.getHeight() > original.getHeight()
                || next.getLineMax(0) > original.getWidth() || next.getLineMax(1) > original.getWidth()) return original;
        return next;
    }

    @SuppressLint("InlinedApi")
    static StaticLayout.Builder blockLayout(CharSequence text, TextPaint paint, int width) {
        return StaticLayout.Builder.obtain(text, 0, text.length(), paint, width)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setBreakStrategy(LineBreaker.BREAK_STRATEGY_BALANCED)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);
    }
}
