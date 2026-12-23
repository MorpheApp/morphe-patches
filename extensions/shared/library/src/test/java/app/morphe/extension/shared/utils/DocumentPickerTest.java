/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.utils;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class DocumentPickerTest {

    @Test
    public void fontFileNames() {
        assertTrue(DocumentPicker.isFontFileName("Roboto.ttf"));
        assertTrue(DocumentPicker.isFontFileName("Roboto.Regular.OTF"));
    }

    @Test
    public void otherFileNames() {
        assertFalse(DocumentPicker.isFontFileName("Roboto.woff2"));
        assertFalse(DocumentPicker.isFontFileName("ttf"));
        assertFalse(DocumentPicker.isFontFileName("font.ttf.zip"));
        assertFalse(DocumentPicker.isFontFileName(""));
    }
}
