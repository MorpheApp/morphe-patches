/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ColorMixTest {

    @Test
    public void mixesEachChannel() {
        assertEquals(0xFF000000, ColorMix.mix(0xFF000000, 0x00FFFFFF, 0));
        assertEquals(0x00FFFFFF, ColorMix.mix(0xFF000000, 0x00FFFFFF, 1));
        assertEquals(0xC0406880, ColorMix.mix(0x80804000, 0xFF008FFF, 0.5f));
    }
}
