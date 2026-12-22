/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.languagelearning;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Set;

public class StudyLanguagesTest {

    @Test
    public void baseLanguageMatchesTheCodesOfCaptionTracks() {
        assertEquals("sv", LanguageLearningToolkit.baseLanguage("sv-SE"));
        assertEquals("he", LanguageLearningToolkit.baseLanguage("iw"));
        assertEquals("no", LanguageLearningToolkit.baseLanguage("nb-NO"));
    }

    @Test
    public void studiedLanguagesDropTheRegion() {
        assertEquals(Set.of("sv", "pt"), LanguageLearningToolkit.parseLanguages("sv, pt-BR,,", true));
    }

    @Test
    public void knownLanguagesLeaveOutOnesKnownInOneRegionOnly() {
        assertEquals(Set.of("de", "he"), LanguageLearningToolkit.parseLanguages("de,iw,zh-Hant", false));
    }
}
