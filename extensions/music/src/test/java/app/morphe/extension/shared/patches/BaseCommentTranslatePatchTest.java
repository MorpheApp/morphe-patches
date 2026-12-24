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

import app.morphe.extension.shared.patches.BaseCommentTranslatePatch.TranslationStyle;

/**
 * The comment translation core is shared with YouTube, where it is tested in full.
 * This only checks that YouTube Music sees the same comment component and styles.
 */
public class BaseCommentTranslatePatchTest {

    @Test
    public void recognizesCommentBodyPath() {
        StringBuilder path = new StringBuilder("comment_thread.e|abc|comment.e|def|");
        path.append("ContainerType|".repeat(7)).append("TextType|");
        assertTrue(BaseCommentTranslatePatch.isCommentTextPath(path));
        assertFalse(BaseCommentTranslatePatch.isCommentTextPath("comment_composer.e|abc|TextType|"));
    }

    @Test
    public void buildsTranslatedTextInBothStyles() {
        assertEquals("Hola\n\n(Hello)", BaseCommentTranslatePatch.buildTranslatedText(
                "Hola", "Hello", TranslationStyle.ORIGINAL_AND_TRANSLATED));
        assertEquals("Hello", BaseCommentTranslatePatch.buildTranslatedText(
                "Hola", "Hello", TranslationStyle.TRANSLATED_ONLY));
    }
}
