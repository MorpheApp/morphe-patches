/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.graphics.Typeface;

import org.junit.BeforeClass;
import org.junit.Test;

import app.morphe.extension.shared.TestEnvironment;

public class CustomFontPatchTest {

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    @Test
    public void weightIsNamedInTheFile() {
        assertEquals(400, CustomFontPatch.weightFromPath(null));
        assertEquals(400, CustomFontPatch.weightFromPath("font/reddit_sans_regular.ttf"));
        assertEquals(100, CustomFontPatch.weightFromPath("Inter-Thin.ttf"));
        assertEquals(300, CustomFontPatch.weightFromPath("Inter-Light.ttf"));
        assertEquals(500, CustomFontPatch.weightFromPath("Inter-Medium.ttf"));
        assertEquals(700, CustomFontPatch.weightFromPath("Inter-Bold.ttf"));
        assertEquals(900, CustomFontPatch.weightFromPath("Inter-Black.ttf"));
    }

    @Test
    public void namesThatIncludeAnotherWeight() {
        for (String name : new String[]{"SemiBold", "semi_bold", "semi-bold", "DemiBold", "demi_bold"}) {
            assertEquals(name, 600, CustomFontPatch.weightFromPath(name));
        }
        for (String name : new String[]{"ExtraBold", "extra_bold", "extra-bold"}) {
            assertEquals(name, 800, CustomFontPatch.weightFromPath(name));
        }
    }

    @Test
    public void italicComesFromTheStyleOrTheFile() {
        assertTrue(CustomFontPatch.isItalic("font.ttf", Typeface.ITALIC));
        assertTrue(CustomFontPatch.isItalic("font.ttf", Typeface.BOLD_ITALIC));
        assertTrue(CustomFontPatch.isItalic("Font-Italic.ttf", Typeface.NORMAL));
        assertFalse(CustomFontPatch.isItalic("font.ttf", Typeface.BOLD));
        assertFalse(CustomFontPatch.isItalic(null, Typeface.NORMAL));
    }
}
