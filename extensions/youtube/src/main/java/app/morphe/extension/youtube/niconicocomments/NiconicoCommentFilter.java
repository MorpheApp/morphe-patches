/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6129
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.niconicocomments;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import app.morphe.extension.youtube.niconicocomments.NiconicoCommentsController.CommentFilter;

/**
 * Filters comments by whether they contain text, emojis, or both.
 */
final class NiconicoCommentFilter {
    private static final Pattern WHITESPACE_RUN = Pattern.compile("\\s+");

    private NiconicoCommentFilter() {
    }

    static List<NiconicoComment> filter(List<NiconicoComment> comments, CommentFilter mode) {
        if (mode == CommentFilter.ALL || comments.isEmpty()) {
            return comments;
        }
        List<NiconicoComment> filtered = new ArrayList<>(comments.size());
        for (NiconicoComment comment : comments) {
            if (mode == CommentFilter.TEXT_ONLY) {
                NiconicoComment textOnly = toTextOnly(comment);
                if (textOnly != null) {
                    filtered.add(textOnly);
                }
            } else if (mode == CommentFilter.EMOJI_ONLY && isEmojiOnly(comment)) {
                filtered.add(comment);
            }
        }
        return filtered;
    }

    /**
     * Removes custom and Unicode emojis from a comment, returning null if no text remains.
     */
    static NiconicoComment toTextOnly(NiconicoComment comment) {
        StringBuilder text = new StringBuilder();
        for (NiconicoComment.Segment segment : comment.segments()) {
            if (segment.isEmoji()) {
                if (text.length() > 0) {
                    text.append(' ');
                }
                continue;
            }
            String stripped = stripUnicodeEmojis(segment.text);
            if (!stripped.isEmpty()) {
                if (text.length() > 0) {
                    text.append(' ');
                }
                text.append(stripped);
            }
        }
        String cleaned = collapseWhitespace(text);
        if (cleaned.isEmpty()) {
            return null;
        }
        return new NiconicoComment(
                comment.id(),
                cleaned,
                comment.membership(),
                comment.backgroundColor(),
                comment.videoOffsetMs()
        );
    }

    /**
     * @return If the comment has at least one custom or Unicode emoji and no visible non-emoji text.
     */
    static boolean isEmojiOnly(NiconicoComment comment) {
        boolean hasEmoji = false;
        for (NiconicoComment.Segment segment : comment.segments()) {
            if (segment.isEmoji()) {
                hasEmoji = true;
                continue;
            }
            String text = segment.text;
            final int length = text.length();
            for (int i = 0; i < length; ) {
                final int keycapEnd = keycapSequenceEnd(text, i);
                if (keycapEnd > i) {
                    hasEmoji = true;
                    i = keycapEnd;
                    continue;
                }
                final int cp = text.codePointAt(i);
                final int next = i + Character.charCount(cp);
                if (isEmojiPresentationSymbol(cp, text, next)) {
                    hasEmoji = true;
                    i = next + 1;
                    continue;
                }
                if (isEmojiModifierOrJoiner(cp)) {
                    i = next;
                    continue;
                }
                if (isBaseEmoji(cp)) {
                    hasEmoji = true;
                    i = next;
                    continue;
                }
                if (!Character.isWhitespace(cp)) {
                    return false;
                }
                i = next;
            }
        }
        return hasEmoji;
    }

    /**
     * Removes Unicode emojis and their modifiers/joiners from plain text.
     */
    static String stripUnicodeEmojis(String text) {
        final int length = text.length();
        StringBuilder out = new StringBuilder(length);
        for (int i = 0; i < length; ) {
            final int keycapEnd = keycapSequenceEnd(text, i);
            if (keycapEnd > i) {
                out.append(' ');
                i = keycapEnd;
                continue;
            }
            final int cp = text.codePointAt(i);
            final int next = i + Character.charCount(cp);
            if (isEmojiPresentationSymbol(cp, text, next)) {
                out.append(' ');
                i = next + 1;
                continue;
            }
            if (isEmojiModifierOrJoiner(cp)) {
                i = next;
                continue;
            }
            if (isBaseEmoji(cp)) {
                out.append(' ');
                i = next;
                continue;
            }
            out.appendCodePoint(cp);
            i = next;
        }
        return collapseWhitespace(out);
    }

    static String collapseWhitespace(CharSequence text) {
        return WHITESPACE_RUN.matcher(text).replaceAll(" ").trim();
    }

    /**
     * Matches keycap emoji sequences: {@code [0-9#*]} + optional U+FE0F + U+20E3.
     */
    private static int keycapSequenceEnd(String text, int start) {
        final int length = text.length();
        if (start >= length) {
            return -1;
        }
        final char c = text.charAt(start);
        if (!((c >= '0' && c <= '9') || c == '#' || c == '*')) {
            return -1;
        }
        int pos = start + 1;
        if (pos < length && text.charAt(pos) == 0xFE0F) {
            pos++;
        }
        if (pos < length && text.charAt(pos) == 0x20E3) {
            return pos + 1;
        }
        return -1;
    }

    /**
     * Matches text-default symbols explicitly given emoji presentation via U+FE0F
     * (such as copyright, registered, trademark, or arrow symbols).
     */
    private static boolean isEmojiPresentationSymbol(int cp, String text, int nextIndex) {
        if (nextIndex >= text.length() || text.charAt(nextIndex) != 0xFE0F) {
            return false;
        }
        return cp == 0x00A9 || cp == 0x00AE || cp == 0x2122 || cp == 0x2139
                || (cp >= 0x2194 && cp <= 0x2199)
                || cp == 0x21A9 || cp == 0x21AA
                || cp == 0x24C2
                || Character.getType(cp) == Character.OTHER_SYMBOL;
    }

    private static boolean isEmojiModifierOrJoiner(int cp) {
        return cp == 0x200D
                || cp == 0x20E3
                || (cp >= 0xFE00 && cp <= 0xFE0F)
                || (cp >= 0x1F3FB && cp <= 0x1F3FF)
                || (cp >= 0xE0020 && cp <= 0xE007F);
    }

    private static boolean isBaseEmoji(int cp) {
        return (cp >= 0x1F000 && cp <= 0x1FAFF)
                || (cp >= 0x2600 && cp <= 0x27BF)
                || (cp >= 0x231A && cp <= 0x231B)
                || cp == 0x2328 || cp == 0x23CF
                || (cp >= 0x23E9 && cp <= 0x23F3)
                || (cp >= 0x23F8 && cp <= 0x23FA)
                || (cp >= 0x25AA && cp <= 0x25AB)
                || cp == 0x25B6 || cp == 0x25C0
                || (cp >= 0x25FB && cp <= 0x25FE)
                || (cp >= 0x2934 && cp <= 0x2935)
                || (cp >= 0x2B05 && cp <= 0x2B07)
                || (cp >= 0x2B1B && cp <= 0x2B1C)
                || cp == 0x2B50 || cp == 0x2B55
                || cp == 0x203C || cp == 0x2049
                || cp == 0x3030 || cp == 0x303D
                || cp == 0x3297 || cp == 0x3299
                || Character.getType(cp) == Character.PRIVATE_USE;
    }
}
