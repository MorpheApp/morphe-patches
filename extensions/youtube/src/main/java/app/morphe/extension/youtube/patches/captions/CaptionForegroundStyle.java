/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.ForegroundColorSpan;

/** Applies the Android user RGB to authored runs without revealing transparent source glyphs. */
final class CaptionForegroundStyle {
    private CaptionForegroundStyle() {}

    static int resolve(int authored, int android) {
        int alpha = Math.min(authored >>> 24, android >>> 24);
        return (android & 0xFFFFFF) | (alpha << 24);
    }

    static CharSequence apply(CharSequence text, int android) {
        if (!(text instanceof Spanned spans)) return text;
        SpannableString copy = null;
        for (ForegroundColorSpan span : spans.getSpans(0, text.length(), ForegroundColorSpan.class)) {
            int original = span.getForegroundColor();
            int resolved = resolve(original, android);
            if (span instanceof AndroidForeground || resolved == original) continue;
            if (copy == null) copy = new SpannableString(text);
            copy.removeSpan(span);
            copy.setSpan(new AndroidForeground(resolved), spans.getSpanStart(span),
                    spans.getSpanEnd(span), spans.getSpanFlags(span));
        }
        return copy == null ? text : copy;
    }

    private static final class AndroidForeground extends ForegroundColorSpan {
        AndroidForeground(int color) {
            super(color);
        }

        @Override public void updateDrawState(TextPaint paint) {
            // Legacy restores fo in a separate span. Keep that cap regardless of span order.
            paint.setColor(resolve(paint.getColor(), getForegroundColor()));
        }
    }
}
