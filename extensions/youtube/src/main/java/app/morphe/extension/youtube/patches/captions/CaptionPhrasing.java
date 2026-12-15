/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/4149
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import androidx.annotation.Nullable;

import java.util.Locale;
import java.util.Set;

/** Local evidence for a soft break in plain dialogue. Language comes from the actual rendition. */
enum CaptionPhrasing {
    UNKNOWN, EN, TR, DE, AR, HI, CJK;

    private static final Set<String> EN_FORWARD = Set.of("a", "an", "the", "my", "your", "our",
            "their", "its", "of", "to", "with", "into");
    private static final Set<String> DE_FORWARD = Set.of("der", "die", "das", "den", "dem", "des",
            "ein", "eine", "einen", "einem", "einer", "eines", "im", "am", "zum", "zur", "mit", "von");
    private static final Set<String> AR_FORWARD = Set.of("في", "إلى", "على", "من", "عن");
    private static final Set<String> TR_BACKWARD = Set.of("için", "gibi", "kadar", "ile", "mi", "mı", "mu", "mü");
    private static final Set<String> HI_BACKWARD = Set.of("में", "को", "से", "पर", "तक", "का", "की", "के", "ने");
    private static final Locale TURKISH = Locale.forLanguageTag("tr");

    static CaptionPhrasing forLanguage(@Nullable String tag) {
        if (tag == null || tag.isEmpty()) return UNKNOWN;
        final int region = tag.indexOf('-');
        String language = region < 0 ? tag : tag.substring(0, region);
        return switch (language.toLowerCase(Locale.ROOT)) {
            case "en" -> EN;
            case "tr" -> TR;
            case "de" -> DE;
            case "ar" -> AR;
            case "hi" -> HI;
            case "zh", "ja" -> CJK;
            default -> UNKNOWN;
        };
    }

    /** Test an inter-word space. The caller supplies complete source or shaped line context. */
    boolean binds(CharSequence text, int cut) {
        int left = cut, right = cut;
        final int length = text.length();
        while (left > 0 && text.charAt(left - 1) == ' ') left--;
        while (right < length && text.charAt(right) == ' ') right++;
        if (left == right || left == 0 || right == length) return false;
        if (left >= 2 && text.charAt(left - 1) == '>' && text.charAt(left - 2) == '>'
                && (left == 2 || text.charAt(left - 3) == ' ')) return true;
        if (this == UNKNOWN || this == CJK || !Character.isLetter(Character.codePointAt(text, right))) return false;
        final boolean backward = this == TR || this == HI;
        final int start;
        int end;
        if (backward) {
            start = right;
            end = start;
            while (end < length) {
                final int cp = Character.codePointAt(text, end);
                final int type = Character.getType(cp);
                if (!Character.isLetter(cp) && type != Character.NON_SPACING_MARK
                        && type != Character.COMBINING_SPACING_MARK) break;
                end += Character.charCount(cp);
            }
            if (end < length && Character.isDigit(Character.codePointAt(text, end))) return false;
            final int prev = Character.codePointBefore(text, left);
            if (!Character.isLetterOrDigit(prev) && Character.getType(prev) != Character.NON_SPACING_MARK
                    && Character.getType(prev) != Character.COMBINING_SPACING_MARK) return false;
        } else {
            end = left;
            start = wordStart(text, end);
        }
        String word = text.subSequence(start, end).toString().toLowerCase(this == TR ? TURKISH : Locale.ROOT);
        return switch (this) {
            case EN -> EN_FORWARD.contains(word);
            case DE -> DE_FORWARD.contains(word);
            case AR -> AR_FORWARD.contains(word);
            case TR -> TR_BACKWARD.contains(word);
            case HI -> HI_BACKWARD.contains(word);
            default -> false;
        };
    }

    static int wordStart(CharSequence text, int end) {
        while (end > 0 && !Character.isWhitespace(text.charAt(end - 1))) end--;
        return end;
    }

    boolean unspacedJoin(String left, String right) {
        return this == CJK && japaneseOrHan(left.codePointBefore(left.length()))
                && japaneseOrHan(right.codePointAt(0));
    }

    private static boolean japaneseOrHan(int cp) {
        var script = Character.UnicodeScript.of(cp);
        return script == Character.UnicodeScript.HAN || script == Character.UnicodeScript.HIRAGANA
                || script == Character.UnicodeScript.KATAKANA;
    }
}
