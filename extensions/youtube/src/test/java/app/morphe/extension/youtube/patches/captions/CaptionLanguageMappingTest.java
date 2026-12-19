/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class CaptionLanguageMappingTest {
    @Test
    public void genericChineseSharesSimplifiedIdentityAndKeepsTraditionalSeparate() {
        assertEquals("zh-hans", CaptionLanguage.getLanguageKey("zh"));
        assertEquals("zh-hans", CaptionLanguage.getLanguageKey("zh-CN"));
        assertEquals("zh-hans", CaptionLanguage.getLanguageKey("zh-SG"));
        assertEquals("zh-hans", CaptionLanguage.getLanguageKey("zh-Hans"));
        assertEquals("zh-hant", CaptionLanguage.getLanguageKey("zh-TW"));
        assertEquals("zh-hant", CaptionLanguage.getLanguageKey("zh-HK"));
        assertEquals("zh-hant", CaptionLanguage.getLanguageKey("zh-MO"));
        assertEquals("zh-hant", CaptionLanguage.getLanguageKey("zh-Hant"));
        assertTrue(CaptionLanguage.sameLanguage("zh", "zh-Hans"));
        assertTrue(CaptionLanguage.sameLanguage("zh-CN", "zh-Hans"));
        assertFalse(CaptionLanguage.sameLanguage("zh", "zh-Hant"));
        assertFalse(CaptionLanguage.sameLanguage("zh-Hans", "zh-Hant"));
        assertFalse(CaptionLanguage.sameLanguage("en-US", "en-GB"));
        assertFalse(CaptionLanguage.sameLanguage("en-US", "en"));
        assertFalse(CaptionLanguage.sameLanguage("sr-Latn", "sr-Cyrl"));
        assertFalse(CaptionLanguage.sameLanguage("zha", "zh"));
        assertTrue(CaptionLanguage.sameLanguage("iw", "he"));
        // Unknown Chinese variants keep their own identity.
        assertEquals("zh-yue", CaptionLanguage.getLanguageKey("zh-yue"));
        assertFalse(CaptionLanguage.sameLanguage("zh-yue", "zh-Hans"));
        assertEquals("zh-Hans", CaptionLanguage.translationLanguage("zh"));
    }

    @Test
    public void genericChineseRemainsACompatibleFallbackForTrackSelection() {
        assertEquals(3, CaptionLanguage.matchRank("zh-Hans", "zh"));
        assertEquals(3, CaptionLanguage.matchRank("zh", "zh-Hans"));
        assertTrue(CaptionLanguage.matchRank("zh-Hant", "zh") >= 2);
        assertTrue(CaptionLanguage.matchRank("zh", "zh-Hant") >= 2);
        assertEquals(0, CaptionLanguage.matchRank("zh-Hant", "zh-Hans"));
        assertTrue(CaptionLanguage.matchesSourceLanguage("zh-Hans", "zh-CN"));
        assertTrue(CaptionLanguage.matchesSourceLanguage("zh", "zh-Hans"));
        assertFalse(CaptionLanguage.matchesSourceLanguage("zh-Hans", "zh-Hant"));
    }
}
