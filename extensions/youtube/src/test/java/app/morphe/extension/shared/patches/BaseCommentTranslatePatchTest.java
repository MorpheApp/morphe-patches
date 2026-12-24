/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7044
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import app.morphe.extension.shared.patches.BaseCommentTranslatePatch.TranslationStyle;
import app.morphe.extension.shared.translation.TextTranslator.Translation;

public class BaseCommentTranslatePatchTest {

    private static String commentPath(int containers) {
        StringBuilder path = new StringBuilder("comment_thread.e|abc|comment.e|def|");
        path.append("ContainerType|".repeat(containers)).append("TextType|");
        return path.toString();
    }

    @Test
    public void recognizesCommentBodyPath() {
        assertTrue(BaseCommentTranslatePatch.isCommentTextPath(commentPath(7)));
        assertTrue(BaseCommentTranslatePatch.isCommentTextPath(commentPath(9)));
        // The author and the time are nested less deeply than the body.
        assertFalse(BaseCommentTranslatePatch.isCommentTextPath(commentPath(3)));
        assertFalse(BaseCommentTranslatePatch.isCommentTextPath(
                "comment_thread.e|abc|ContainerType|ContainerType|ContainerType|ContainerType|"
                        + "ContainerType|ContainerType|ContainerType|TextType|"));
        assertFalse(BaseCommentTranslatePatch.isCommentTextPath(
                commentPath(7).replace("TextType|", "TextType|ContainerType|")));
        assertFalse(BaseCommentTranslatePatch.isCommentTextPath(""));
    }

    @Test
    public void skipsTextsWithoutWords() {
        assertTrue(BaseCommentTranslatePatch.shouldTranslate("Great video, thanks!"));
        assertTrue(BaseCommentTranslatePatch.shouldTranslate("ありがとう"));
        assertFalse(BaseCommentTranslatePatch.shouldTranslate(""));
        assertFalse(BaseCommentTranslatePatch.shouldTranslate("12345 !!!"));
        assertFalse(BaseCommentTranslatePatch.shouldTranslate("https://example.com/video"));
        assertTrue(BaseCommentTranslatePatch.shouldTranslate("see https://example.com please"));
        assertFalse(BaseCommentTranslatePatch.shouldTranslate("a".repeat(2_001)));
    }

    @Test
    public void extractsWordsWithoutEmojis() {
        assertEquals("Great video", BaseCommentTranslatePatch.extractMessage("Great video 😀😀"));
        assertEquals("hello world", BaseCommentTranslatePatch.extractMessage("hello :wave: world"));
        assertEquals("", BaseCommentTranslatePatch.extractMessage("😀😀"));
    }

    @Test
    public void buildsTranslatedTextInBothStyles() {
        assertEquals("Hola\n\n(Hello)", BaseCommentTranslatePatch.buildTranslatedText(
                "Hola", "Hello", TranslationStyle.ORIGINAL_AND_TRANSLATED));
        assertEquals("Hello", BaseCommentTranslatePatch.buildTranslatedText(
                "Hola", "Hello", TranslationStyle.TRANSLATED_ONLY));
    }

    @Test
    public void copiesWholeTextStyleToTheTranslation() {
        // The color and size spans of the whole original cover the translation as well,
        // in both styles, or the translation is drawn black in the dark theme.
        assertArrayEquals(new int[]{0, 13}, BaseCommentTranslatePatch.copiedSpanRange(
                0, 4, 4, 13, true, TranslationStyle.ORIGINAL_AND_TRANSLATED));
        assertArrayEquals(new int[]{0, 5}, BaseCommentTranslatePatch.copiedSpanRange(
                0, 4, 4, 5, true, TranslationStyle.TRANSLATED_ONLY));
        // A link of the original stays where the original is, and is not in the translation.
        assertArrayEquals(new int[]{1, 3}, BaseCommentTranslatePatch.copiedSpanRange(
                1, 3, 4, 13, false, TranslationStyle.ORIGINAL_AND_TRANSLATED));
        assertNull(BaseCommentTranslatePatch.copiedSpanRange(
                1, 3, 4, 5, false, TranslationStyle.TRANSLATED_ONLY));
    }

    @Test
    public void showsOnlyTranslationsOfForeignComments() {
        assertTrue(BaseCommentTranslatePatch.isTranslated(
                "おはよう", new Translation("Good morning", "ja"), "en", ""));
        assertTrue(BaseCommentTranslatePatch.isTranslated(
                "おはよう", new Translation("Good morning", null), "en", ""));
        assertFalse(BaseCommentTranslatePatch.isTranslated(
                "Hello", new Translation("hello", "en"), "en", ""));
        assertFalse(BaseCommentTranslatePatch.isTranslated(
                "Hi there", new Translation("Hello there", "en"), "en-US", ""));
        assertFalse(BaseCommentTranslatePatch.isTranslated(
                "おはよう", new Translation("Good morning", "ja"), "en", "ko, ja"));
        assertFalse(BaseCommentTranslatePatch.isTranslated(
                "おはよう", new Translation("  ", "ja"), "en", ""));
    }
}
