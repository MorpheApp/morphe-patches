/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3187
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.patches;

import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.CharacterStyle;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.MetricAffectingSpan;
import android.text.style.ReplacementSpan;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.theme.ThemeColorPatch;
import app.morphe.extension.shared.theme.ThemeUtils;

@SuppressWarnings("unused")
public final class TextComponentPatch {
    /**
     * Injection point.
     * <p>
     * Logs if new litho text layout is used.
     */
    public static boolean useNewLithoTextCreation(boolean useNewLithoTextCreation) {
        // Don't force flag on/off unless debugging patch hooks,
        // because forcing off with newer YT targets causes Shorts player to show no buttons,
        // presumably because the old litho data isn't in the layout data.
        Logger.printDebug(() -> "useNewLithoTextCreation: " + useNewLithoTextCreation);
        return useNewLithoTextCreation;
    }

    public static SpannableString newSpanUsingStylingOfAnotherSpan(Spanned sourceStyle, CharSequence newSpanText) {
        return newSpanUsingStylingOfAnotherSpan(sourceStyle, newSpanText, false);
    }

    /**
     * @param onlyEntireTextStyle If only the spans that style the entire source text are used.
     *                            Spans of part of the text and clickable spans (such as a timestamp
     *                            link of a comment) would otherwise apply to the entire new text.
     */
    public static SpannableString newSpanUsingStylingOfAnotherSpan(Spanned sourceStyle, CharSequence newSpanText,
                                                                   boolean onlyEntireTextStyle) {
        if (sourceStyle == newSpanText && sourceStyle instanceof SpannableString spannable) {
            return setSpanForegroundColor(spannable);
        }

        SpannableString destination = new SpannableString(newSpanText);
        final int sourceLength = sourceStyle.length();
        Object[] spans = sourceStyle.getSpans(0, sourceLength, Object.class);
        for (Object span : spans) {
            if (onlyEntireTextStyle && (span instanceof ClickableSpan
                    || sourceStyle.getSpanStart(span) > 0 || sourceStyle.getSpanEnd(span) < sourceLength)) {
                continue;
            }
            destination.setSpan(span, 0, destination.length(), sourceStyle.getSpanFlags(span));
        }

        // Apply theme color.
        setSpanForegroundColor(destination);

        return destination;
    }

    /**
     * Gives the range of a text the style of another text, such as the color and size of the original
     * for its translation, which the app gives to the text as spans and not to the paint.
     * Links and images are not used, as they are not in the new text.
     */
    public static void copyTextStyle(CharSequence source, Spannable destination, int start, int end) {
        if (!(source instanceof Spanned spanned) || start >= end) {
            return;
        }
        final int length = spanned.length();
        boolean hasColor = false;
        boolean hasSize = false;
        for (CharacterStyle span : spanned.getSpans(0, length, CharacterStyle.class)) {
            if (!isLinkOrImage(span) && isEntireTextSpan(spanned, span)) {
                setTextStyleSpan(destination, span, start, end);
                hasColor |= span instanceof ForegroundColorSpan;
                hasSize |= span instanceof MetricAffectingSpan;
            }
        }
        if (hasColor && hasSize) {
            return;
        }

        // The color and the size of a letter, if the text is made of many parts, such as a text with links,
        // which has the size of the text in each part and not in the paint. Otherwise, the new text
        // would have the smaller size of the paint.
        final int letter = findLetterOutsideOfLinks(spanned);
        if (letter < 0) {
            return;
        }
        for (CharacterStyle span : spanned.getSpans(letter, letter + 1, CharacterStyle.class)) {
            if (isLinkOrImage(span) || isEntireTextSpan(spanned, span)) {
                continue;
            }
            if ((!hasColor && span instanceof ForegroundColorSpan)
                    || (!hasSize && span instanceof MetricAffectingSpan)) {
                setTextStyleSpan(destination, span, start, end);
            }
        }
    }

    private static boolean isLinkOrImage(CharacterStyle span) {
        return span instanceof ClickableSpan || span instanceof ReplacementSpan;
    }

    private static boolean isEntireTextSpan(Spanned text, CharacterStyle span) {
        return text.getSpanStart(span) <= 0 && text.getSpanEnd(span) >= text.length();
    }

    /**
     * @return The first letter that is not in a link, which has another color, such as the mention
     *         at the start of a reply. The first letter if all are in links, or -1 if there is no letter.
     */
    private static int findLetterOutsideOfLinks(Spanned text) {
        int firstLetter = -1;
        for (int i = 0, length = text.length(); i < length; i++) {
            if (Character.isLetter(text.charAt(i))) {
                if (text.getSpans(i, i + 1, ClickableSpan.class).length == 0) {
                    return i;
                }
                if (firstLetter < 0) {
                    firstLetter = i;
                }
            }
        }
        return firstLetter;
    }

    /**
     * A span has only one range in a text, so a span that the text already has is wrapped in another span.
     */
    private static void setTextStyleSpan(Spannable text, CharacterStyle span, int start, int end) {
        text.setSpan(text.getSpanStart(span) >= 0 ? CharacterStyle.wrap(span) : span,
                start, end, Spanned.SPAN_INCLUSIVE_INCLUSIVE);
    }

    /**
     * Gives the text the foreground color of the app, if the theme color patch is included.
     */
    public static SpannableString setSpanForegroundColor(SpannableString span) {
        if (ThemeColorPatch.isPatchIncluded()) {
            // Remove any existing colors
            ForegroundColorSpan[] existing = span.getSpans(0, span.length(), ForegroundColorSpan.class);
            for (ForegroundColorSpan fcs : existing) {
                span.removeSpan(fcs);
            }

            span.setSpan(
                    new ForegroundColorSpan(ThemeUtils.getAppForegroundColor()),
                    0,
                    span.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            );
        }
        return span;
    }
}
