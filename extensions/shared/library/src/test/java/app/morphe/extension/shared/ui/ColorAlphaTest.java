/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ColorAlphaTest {

    @Test
    public void opacityReplacesTheAlpha() {
        assertEquals(0x80123456, ColorAlpha.withOpacity(0xFF123456, 0.5f));
        assertEquals(0x80123456, ColorAlpha.withOpacity(0x00123456, 0.5f));
        assertEquals(0x00FFFFFF, ColorAlpha.withOpacity(0xFFFFFFFF, 0));
        assertEquals(0xFFFFFFFF, ColorAlpha.withOpacity(0x00FFFFFF, 1));
    }

    @Test
    public void factorScalesTheAlpha() {
        assertEquals(0x80123456, ColorAlpha.scaleAlpha(0xFF123456, 0.5f));
        assertEquals(0x40123456, ColorAlpha.scaleAlpha(0x80123456, 0.5f));
        assertEquals(0x80123456, ColorAlpha.scaleAlpha(0x80123456, 1));
        assertEquals(0x00123456, ColorAlpha.scaleAlpha(0x80123456, 0));
    }

    @Test
    public void valuesOutsideTheRangeAreLimited() {
        assertEquals(0xFF123456, ColorAlpha.withOpacity(0x80123456, 1.5f));
        assertEquals(0x00123456, ColorAlpha.withOpacity(0x80123456, -1));
        assertEquals(0x80123456, ColorAlpha.scaleAlpha(0x80123456, 1.5f));
        assertEquals(0x00123456, ColorAlpha.scaleAlpha(0x80123456, -1));
    }
}
