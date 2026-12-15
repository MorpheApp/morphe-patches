/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class CaptionPickerIdentityTest {
    @Test public void existingKeysSelectExactlyOneEntryIncludingLegacyAliases() {
        for (String wire : CaptionLanguage.translationLanguages("")) {
            String saved = CaptionLanguage.normalizeLanguageCode(wire);
            var menu = CaptionLanguage.pickerValues(List.of(saved));
            assertTrue(menu.contains(saved));
            assertEquals(1, menu.stream().map(CaptionLanguage::normalizeLanguageCode).filter(saved::equals).count());
            assertTrue(CaptionLanguage.pickerValues(List.of(wire)).contains(wire));
        }
    }
}
