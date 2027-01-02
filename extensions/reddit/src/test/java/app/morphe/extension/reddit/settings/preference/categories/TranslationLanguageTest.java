/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7442
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference.categories;

import static app.morphe.extension.reddit.settings.preference.categories.MiscellaneousPreferenceCategory.translationLanguages;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.junit.Test;

public class TranslationLanguageTest {
    @Test
    public void languageListIsReusedUntilTheLocaleChanges() {
        var japanese = translationLanguages(Locale.JAPANESE, "Default");
        assertEquals(Locale.JAPANESE.getDisplayLanguage(Locale.JAPANESE), japanese.names()[1]);
        assertSame(japanese, translationLanguages(Locale.JAPANESE, "Default"));
        assertEquals("ja", japanese.codes()[1]);
        assertEquals("Other", translationLanguages(Locale.JAPANESE, "Other").names()[0]);
        assertEquals("fr", translationLanguages(Locale.FRENCH, "Default").codes()[1]);
    }

    @Test
    public void languageTagsAreUniqueAndTheDeviceLanguageComesFirst() {
        var languages = translationLanguages(Locale.getDefault(), "Default");
        assertEquals("", languages.codes()[0]);
        assertEquals(languages.codes().length, languages.names().length);
        Set<String> tags = new HashSet<>();
        for (String tag : languages.codes()) {
            assertTrue(tags.add(tag));
        }
        assertTrue(tags.containsAll(List.of("he", "id", "yi", "ja")));
        String current = Locale.getDefault().getLanguage();
        if (current.length() == 2 && tags.contains(current)) {
            assertEquals(current, Locale.forLanguageTag(languages.codes()[1]).getLanguage());
        }
    }
}
