/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6129
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.niconicocomments;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

import app.morphe.extension.youtube.niconicocomments.NiconicoCommentsController.CommentFilter;

public class NiconicoCommentFilterTest {
    private static NiconicoComment textComment(String id, String text) {
        return new NiconicoComment(id, text, false, 0, 1000);
    }

    private static NiconicoComment customEmojiOnly(String id) {
        return new NiconicoComment(id, ":smile::fire:", List.of(
                NiconicoComment.Segment.emoji(":smile:", "https://example.com/1.png"),
                NiconicoComment.Segment.text(" "),
                NiconicoComment.Segment.emoji(":fire:", "https://example.com/2.png")
        ), false, 0, 1000);
    }

    private static NiconicoComment mixedCustomEmoji(String id) {
        return new NiconicoComment(id, "nice :smile: play", List.of(
                NiconicoComment.Segment.text("nice "),
                NiconicoComment.Segment.emoji(":smile:", "https://example.com/1.png"),
                NiconicoComment.Segment.text(" play")
        ), false, 0, 1000);
    }

    @Test
    public void allFilterReturnsCommentsUnchanged() {
        List<NiconicoComment> input = List.of(
                textComment("1", "hello"),
                customEmojiOnly("2"),
                mixedCustomEmoji("3")
        );
        assertEquals(input, NiconicoCommentFilter.filter(input, CommentFilter.ALL));
    }

    @Test
    public void textOnlyStripsEmojisAndDropsEmojiOnlyComments() {
        List<NiconicoComment> input = List.of(
                textComment("1", "hello world"),
                textComment("2", "😂🔥👍🏽"),
                textComment("3", "hello 😂 world"),
                customEmojiOnly("4"),
                mixedCustomEmoji("5"),
                textComment("6", "1️⃣2️⃣"),
                textComment("7", "12345")
        );

        List<NiconicoComment> result = NiconicoCommentFilter.filter(input, CommentFilter.TEXT_ONLY);
        assertEquals(4, result.size());
        assertEquals("hello world", result.get(0).text());
        assertEquals("hello world", result.get(1).text());
        assertEquals("nice play", result.get(2).text());
        assertEquals(1, result.get(2).segments().size());
        assertFalse(result.get(2).segments().get(0).isEmoji());
        assertEquals("12345", result.get(3).text());
    }

    @Test
    public void emojiOnlyKeepsCustomAndUnicodeEmojiComments() {
        List<NiconicoComment> input = List.of(
                textComment("1", "hello"),
                textComment("2", "😂🔥👍🏽"),
                textComment("3", "👨‍👩‍👧‍👦"),
                textComment("4", "🇯🇵"),
                textComment("5", "1️⃣2️⃣"),
                textComment("6", "123"),
                textComment("7", "hello 😂"),
                customEmojiOnly("8"),
                mixedCustomEmoji("9"),
                textComment("10", "   ")
        );

        List<NiconicoComment> result = NiconicoCommentFilter.filter(input, CommentFilter.EMOJI_ONLY);
        assertEquals(5, result.size());
        assertEquals("2", result.get(0).id());
        assertEquals("3", result.get(1).id());
        assertEquals("4", result.get(2).id());
        assertEquals("5", result.get(3).id());
        assertEquals("8", result.get(4).id());
    }

    @Test
    public void handlesVariationSelectorAndPrivateUseEmojis() {
        assertTrue(NiconicoCommentFilter.isEmojiOnly(textComment("1", "❤️✨")));
        assertTrue(NiconicoCommentFilter.isEmojiOnly(textComment("2", "\u00A9\uFE0F")));
        assertFalse(NiconicoCommentFilter.isEmojiOnly(textComment("3", "\uFE0F")));
        assertFalse(NiconicoCommentFilter.isEmojiOnly(textComment("4", "草")));
    }
}
