/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.theme;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import android.graphics.Color;

import org.junit.Test;

public class ThemeFilterPatchTest {

    private static final int RED = ThemeColorPatch.APP_ACCENT;

    private static void assertColor(int expected, int color, int tolerance) {
        for (int shift = 0; shift <= 24; shift += 8) {
            assertEquals(Integer.toHexString(expected) + " is " + Integer.toHexString(color),
                    (expected >> shift) & 0xFF, (color >> shift) & 0xFF, tolerance);
        }
    }

    @Test
    public void windowKeepsItsColorsIfTheThemeIsTheSame() {
        assertNull(ThemeFilterPatch.createWindowMatrix(true, true));
        assertNull(ThemeFilterPatch.createWindowMatrix(false, false));
    }

    @Test
    public void blackAndWhiteAreInvertedAndRedStays() {
        for (boolean appDark : new boolean[]{true, false}) {
            float[] matrix = ThemeFilterPatch.createWindowMatrix(appDark, !appDark);
            assertNotNull(matrix);
            assertColor(Color.WHITE, ThemeFilterPatch.applyMatrix(Color.BLACK, matrix), 1);
            assertColor(Color.BLACK, ThemeFilterPatch.applyMatrix(Color.WHITE, matrix), 1);
            assertColor(RED, ThemeFilterPatch.applyMatrix(RED, matrix), 1);
            assertColor(0x80FFFFFF, ThemeFilterPatch.applyMatrix(0x80000000, matrix), 1);
        }
    }

    @Test
    public void backgroundAndTextGetTheColorsOfTheTheme() {
        final int background = 0xFF102030;
        final int text = 0xFFE0D0C0;
        float[] matrix = ThemeFilterPatch.createWindowMatrix(Color.BLACK, Color.WHITE, background, text);
        assertNotNull(matrix);
        assertColor(background, ThemeFilterPatch.applyMatrix(Color.BLACK, matrix), 1);
        assertColor(text, ThemeFilterPatch.applyMatrix(Color.WHITE, matrix), 1);
        assertColor(RED, ThemeFilterPatch.applyMatrix(RED, matrix), 1);
    }

    @Test
    public void inverseGivesTheColorsBack() {
        float[] matrix = ThemeFilterPatch.createWindowMatrix(Color.BLACK, Color.WHITE, 0xFF202020, 0xFFE0E0E0);
        assertNotNull(matrix);
        float[] inverse = ThemeFilterPatch.invertMatrix(matrix);
        assertNotNull(inverse);
        for (int color : new int[]{0xFF808080, 0xFFA07050, 0xFF507090, 0xFF101010}) {
            assertColor(color, ThemeFilterPatch.applyMatrix(ThemeFilterPatch.applyMatrix(color, matrix), inverse), 2);
        }
        assertNull("A filter to one color", ThemeFilterPatch.invertMatrix(new float[20]));
    }

    @Test
    public void colorOfTheDarkThemeThatIsShownAsTheLightColor() {
        float[] inversion = ThemeFilterPatch.createWindowMatrix(true, false);
        for (int color : new int[]{Color.WHITE, Color.BLACK, 0xFF909090}) {
            assertColor(color, ThemeFilterPatch.applyMatrix(ThemeFilterPatch.darkThemeColorOf(color), inversion), 2);
        }
    }
}
