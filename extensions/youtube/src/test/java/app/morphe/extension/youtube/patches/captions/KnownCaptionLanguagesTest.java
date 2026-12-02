/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5733
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class KnownCaptionLanguagesTest {
    @Test
    public void languageMatchesItsBaseLanguageAndExactRegion() {
        assertTrue(KnownCaptionLanguages.isKnownLanguage("en", "de,en"));
        assertTrue(KnownCaptionLanguages.isKnownLanguage("en-US", "en"));
        assertTrue(KnownCaptionLanguages.isKnownLanguage("pt-BR", "pt-BR"));
        assertTrue(KnownCaptionLanguages.isKnownLanguage("iw", "he"));
        assertFalse(KnownCaptionLanguages.isKnownLanguage("en", "en-GB"));
        assertFalse(KnownCaptionLanguages.isKnownLanguage("pt-PT", "pt-BR"));
        assertFalse(KnownCaptionLanguages.isKnownLanguage("fr", "de,,en"));
        assertFalse(KnownCaptionLanguages.isKnownLanguage("fr", ""));
    }

    @Test
    public void scriptIncludesTheRegionsOfThatScript() {
        assertTrue(KnownCaptionLanguages.isKnownLanguage("zh-TW", "zh-Hant"));
        assertTrue(KnownCaptionLanguages.isKnownLanguage("zh-Hant", "zh-Hant"));
        assertFalse(KnownCaptionLanguages.isKnownLanguage("zh-CN", "zh-Hant"));
    }
}
