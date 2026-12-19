/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.List;
import java.util.Locale;

public class CaptionLanguageOrderTest {
    @org.junit.Test public void appOnlyExtensionsDoNotChangeLanguageIdentity() {
        var locale = java.util.Locale.forLanguageTag("zh-TW-u-nu-hanidec");
        org.junit.Assert.assertEquals("zh-hant", CaptionLanguage.secondaryTranslationTarget("default", locale));
        org.junit.Assert.assertEquals(java.util.List.of("zh-tw"),
                CaptionLanguage.orderedTargets(locale, java.util.List.of("default")));
    }

    @Test
    public void legacyOrderSkipsInactiveSlotsWithoutEnablingDormantFallbacks() {
        assertEquals(List.of(), CaptionLanguage.legacyChoices(true, "off", "tr", "en"));
        assertEquals(List.of("video"), CaptionLanguage.legacyChoices(true, "video", "tr", "en"));
        assertEquals(List.of("en", "tr"), CaptionLanguage.legacyChoices(true, "en", "off", "tr"));
    }

    @Test
    public void savedOrderCanBeEmptyAndPreservesRegionalVariantsAndOriginalLanguage() {
        assertEquals(List.of(), CaptionLanguage.parseOrder(""));
        assertEquals(List.of("en-us", "video", "en-gb"), CaptionLanguage.parseOrder("en-US,video,en-GB"));
        assertEquals(List.of("en", "tr"), CaptionLanguage.parseOrder("en,EN,tr"));
        assertEquals(List.of("tr-tr", "video", "en-us"), CaptionLanguage.orderedTargets(
                Locale.forLanguageTag("tr-TR"), List.of("default", "video", "en-us")));
    }

    @Test
    public void importedOrderBoundsApplyBeforeSplittingAndPerEffectiveChoice() {
        String tag = "ab" + "-xx".repeat(20) + "ab";
        assertEquals(64, tag.length());
        assertEquals(List.of(tag, "tr"), CaptionLanguage.parseOrder(tag + "," + tag + "a,tr"));
        assertEquals(List.of("de"), CaptionLanguage.parseOrder("de" + ",".repeat(193)));
        assertEquals(List.of(), CaptionLanguage.parseOrder("de" + ",".repeat(194)));
        assertEquals(tag + ",zh-hant", CaptionLanguageChoices.remember("zh-Hant", tag));
        assertEquals("zh-Hant", CaptionLanguageChoices.remember("zh-Hant", tag + "a"));
    }

    @Test
    public void skippedDuplicatesAndInactiveSlotsDoNotConsumeTheThreeEffectiveChoices() {
        assertEquals(List.of("en", "video", "ar"), CaptionLanguage.parseOrder("off,en,EN,off,VIDEO,ar,ja"));
        assertEquals(List.of("en", "video"), CaptionLanguage.legacyChoices(true, "en", "off", "VIDEO"));
    }
}
