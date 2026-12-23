/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class PostTextsTest {

    @Test
    public void shownTextMatchesTextOfElement() {
        // The shown text joins the lines and starts with an invisible direction character.
        assertEquals(PostTexts.normalize("First line\n\nSecond line"),
                PostTexts.normalize("‎First line Second line"));
    }

    @Test
    public void findsStartOfCutOffText() {
        assertEquals("A long post", PostTexts.getCutOffStart("A long\npost … Read more", 10));
        assertEquals("A long post", PostTexts.getCutOffStart("A long post... Read more", 10));
        assertNull(PostTexts.getCutOffStart("Short… Read more", 10));
        assertNull(PostTexts.getCutOffStart("A long post that is shown in full", 10));
    }
}
