/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.List;
import java.util.regex.Pattern;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.TestEnvironment;

public class RegexFiltersTest {

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    @After
    public void resetSettings() {
        Settings.KEYWORD_FILTERS.resetToDefault();
    }

    @Test
    public void rulesHaveNoEmptyLinesAndNoDuplicates() {
        assertEquals(List.of("one", "two words"), RegexFilters.getRules(" one \n\n two words\none\n  \n"));
        assertEquals(List.of(), RegexFilters.getRules(""));
    }

    @Test
    public void matchIgnoresTheCase() {
        List<Pattern> patterns = List.of(RegexFilters.compile("spoiler"), RegexFilters.compile("^über"));
        assertTrue(RegexFilters.matches(patterns, "Big SPOILER inside"));
        assertTrue(RegexFilters.matches(patterns, "Über alles"));
        assertFalse(RegexFilters.matches(patterns, "Nichts über alles"));
        assertFalse(RegexFilters.matches(patterns, ""));
        assertFalse(RegexFilters.matches(patterns, null));
        assertFalse(RegexFilters.matches(List.of(), "text"));
    }

    @Test
    public void invalidRulesOfTheSettingAreSkipped() {
        RegexFilters filters = new RegexFilters(Settings.KEYWORD_FILTERS);
        Settings.KEYWORD_FILTERS.save("valid\n(not closed\nalso valid");

        List<Pattern> patterns = filters.getPatterns();
        assertEquals(2, patterns.size());
        assertEquals("valid", patterns.get(0).pattern());
        assertEquals("also valid", patterns.get(1).pattern());
    }

    @Test
    public void patternsAreOnlyCompiledAgainAfterAChange() {
        RegexFilters filters = new RegexFilters(Settings.KEYWORD_FILTERS);
        assertTrue(filters.getPatterns().isEmpty());

        Settings.KEYWORD_FILTERS.save("one");
        List<Pattern> patterns = filters.getPatterns();
        assertSame(patterns, filters.getPatterns());

        Settings.KEYWORD_FILTERS.save("two");
        assertEquals("two", filters.getPatterns().get(0).pattern());
    }
}
