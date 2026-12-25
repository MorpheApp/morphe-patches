/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7044
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class CommentTranslatePatchTest {

    private static boolean isCommentTextPath(String path) {
        return CommentTranslatePatch.isCommentTextPath(new StringBuilder(path));
    }

    private static String commentPath(int containers) {
        return "comment_thread.e|abc|comment.e|def|" + "ContainerType|".repeat(containers) + "TextType|";
    }

    @Test
    public void recognizesCommentBodyPath() {
        assertTrue(isCommentTextPath(commentPath(7)));
        assertTrue(isCommentTextPath(commentPath(9)));
        // The author and the time are nested less deeply than the body.
        assertFalse(isCommentTextPath(commentPath(3)));
        assertFalse(isCommentTextPath(commentPath(7).replace("|comment.e|def", "")));
        assertFalse(isCommentTextPath(commentPath(7) + "ContainerType|"));
        assertFalse(isCommentTextPath("|comment.e"));
    }

    @Test
    public void skipsTextsWithoutWords() {
        assertTrue(CommentTranslatePatch.shouldTranslate("Great video, thanks!"));
        assertTrue(CommentTranslatePatch.shouldTranslate("ありがとう"));
        assertFalse(CommentTranslatePatch.shouldTranslate("12:34 !!!"));
        assertFalse(CommentTranslatePatch.shouldTranslate("https://example.com/video"));
        assertTrue(CommentTranslatePatch.shouldTranslate("https://example.com/video\nGreat"));
        assertFalse(CommentTranslatePatch.shouldTranslate("a".repeat(2_001)));
    }

    @Test
    public void removesOnlyShortcodesFromWords() {
        assertEquals("hello   world", LithoTextTranslator.extractWords("hello :wave: world", 0));
        // The minutes of a timestamp are not a shortcode.
        assertEquals("1:23:45 best part\n😀", LithoTextTranslator.extractWords("1:23:45 best part\n😀", 0));
    }
}
