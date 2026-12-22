/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Locale;

public class CaptionLanguageSearchTest {

    private static void assertFound(String code, String... names) {
        String terms = CaptionLanguage.searchTerms(code).toLowerCase(Locale.ROOT);
        for (String name : names) {
            assertTrue(name + " in " + terms, terms.contains(name));
        }
    }

    @Test
    public void languagesAreFoundByEnglishAndOwnName() {
        assertFound("sv", "swedish", "svenska");
        assertFound("sv-SE", "swedish", "svenska");
        assertFound("de", "german", "deutsch");
        assertFound("no", "norwegian", "norsk");
    }

    @Test
    public void replacedCodesKeepTheirNames() {
        assertFound("iw", "hebrew");
        assertEquals(CaptionLanguage.nativeLanguageName("he"), CaptionLanguage.nativeLanguageName("iw"));
    }

    @Test
    public void nativeNameStartsWithTitleCase() {
        assertEquals("Svenska", CaptionLanguage.nativeLanguageName("sv"));
        // Georgian has upper case letters that are not used to start a word.
        String georgian = CaptionLanguage.nativeLanguageName("ka");
        assertTrue(georgian, georgian.charAt(0) < '\u1C90');
    }
}
