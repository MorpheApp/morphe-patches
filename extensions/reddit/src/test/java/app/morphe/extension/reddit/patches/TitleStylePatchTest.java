/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7381
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import org.junit.BeforeClass;
import org.junit.Test;

import app.morphe.extension.reddit.patches.TitleStylePatch.TextStyle;
import app.morphe.extension.reddit.patches.TitleStylePatch.TitleStyle;
import app.morphe.extension.shared.TestEnvironment;

public class TitleStylePatchTest {

    private static final float DELTA = 0.001f;

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    @Test
    public void packAndRoundSp() {
        final long packed = TitleStylePatch.packSp(24f);
        assertEquals(1L, packed >>> 32);
        assertEquals(24f, Float.intBitsToFloat((int) packed), DELTA);

        assertEquals(27f, TitleStylePatch.roundToHalfSp(26.88f), DELTA);
        assertEquals(34f, TitleStylePatch.roundToHalfSp(33.75f), DELTA);
        assertEquals(37.5f, TitleStylePatch.roundToHalfSp(37.5f), DELTA);
    }

    @Test
    public void scalesAndComputesLineHeightFromNewSize() {
        final long base = TitleStylePatch.packSp(24f);

        final long largerSize = TitleStylePatch.computeScaledFontSize(base, TitleStyle.LARGER);
        final long largerLineHeight = TitleStylePatch.computeLineHeight(largerSize);
        assertEquals(27f, Float.intBitsToFloat((int) largerSize), DELTA);
        assertEquals(34f, Float.intBitsToFloat((int) largerLineHeight), DELTA);

        final long expressiveSize = TitleStylePatch.computeScaledFontSize(base, TitleStyle.EXPRESSIVE);
        final long expressiveLineHeight = TitleStylePatch.computeLineHeight(expressiveSize);
        assertEquals(30f, Float.intBitsToFloat((int) expressiveSize), DELTA);
        assertEquals(37.5f, Float.intBitsToFloat((int) expressiveLineHeight), DELTA);
    }

    @Test
    public void redditDefaultReturnsOriginalStyle() {
        TextStyle style = new TextStyle() {
            @Override
            public long patch_getFontSize() {
                throw new AssertionError("Should not read font size at default");
            }

            @Override
            public Object patch_copyTitle(long fontSize, long lineHeight) {
                throw new AssertionError("Should not copy style at default");
            }
        };

        assertSame(style, TitleStylePatch.getTitleStyle(style));
    }
}
