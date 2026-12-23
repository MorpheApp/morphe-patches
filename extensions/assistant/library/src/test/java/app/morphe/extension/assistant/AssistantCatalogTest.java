/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.assistant.AssistantCatalog.SettingEntry;
import app.morphe.extension.shared.TestEnvironment;

public class AssistantCatalogTest {

    private static final SettingEntry SHELF = FakeHost.entry("shelf", "Hide shelf", "Hides the shelf");
    private static final SettingEntry SHORTS = FakeHost.entry("shorts", "Hide Shorts", "Needs Hide shelf\nto be on",
            "Feed > Shorts | more", "feed_screen", "no short videos");
    private static final List<SettingEntry> ENTRIES = List.of(SHELF, SHORTS);

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    @Test
    public void entriesAreFoundByTheirKey() {
        BuiltInSetting builtIn = FakeHost.builtIn("privacy", "Privacy", "");
        assertSame(SHORTS, AssistantCatalog.findEntry(ENTRIES, "shorts"));
        assertNull(AssistantCatalog.findEntry(ENTRIES, "other"));
        assertNull(AssistantCatalog.findEntry(ENTRIES, null));
        assertSame(builtIn, AssistantCatalog.findBuiltIn(List.of(builtIn), "builtin_privacy"));
        assertNull(AssistantCatalog.findBuiltIn(List.of(builtIn), "privacy"));
    }

    @Test
    public void screensOfAnEntry() {
        assertTrue(SHORTS.matchesScreenKeys(Set.of("other", "feed_screen")));
        assertFalse(SHORTS.matchesScreenKeys(Set.of("other")));
        assertFalse(SHORTS.matchesScreenKeys(null));
    }

    @Test
    public void settingIsLinkedToTheSettingsItsSummaryNames() {
        assertEquals(List.of(SHELF), AssistantCatalog.findLinkedEntries(SHORTS, ENTRIES));
        assertEquals(List.of(), AssistantCatalog.findLinkedEntries(SHELF, ENTRIES));
    }

    @Test
    public void detailsOfASetting() {
        assertEquals("""
                [shorts]
                where: Feed > Shorts   more
                title: Hide Shorts
                does: Needs Hide shelf to be on
                related: Hide shelf
                details: no short videos""", AssistantCatalog.getSettingDetail(SHORTS, ENTRIES, "Example"));
        assertEquals("""
                [builtin_privacy]
                where: Account > Privacy
                title: Privacy""", AssistantCatalog.getBuiltInDetail(FakeHost.builtIn("privacy", "Privacy", "")));
    }

    @Test
    public void pageMapCanBeParsed() {
        String map = AssistantCatalog.getPageMap(ENTRIES,
                List.of(FakeHost.builtIn("privacy", "Privacy", "")), "Example");
        assertEquals("""
                feed_screen | Feed | Hide shelf, Hide Shorts
                builtin | Example's own settings (not mods) | Privacy""", map);
        assertEquals(Map.of("feed_screen", "Feed", "builtin", "Example's own settings (not mods)"),
                AssistantModel.parsePageTitles(map));
    }

    @Test
    public void longPageMapKeepsEveryPage() {
        List<SettingEntry> entries = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            // One page with most of the settings, and a few small pages.
            String page = i % 100 == 0 ? "small_" + i : "large";
            entries.add(FakeHost.entry("key_" + i, "Title of the setting " + i, "", page, page, ""));
        }
        String map = AssistantCatalog.getPageMap(entries, List.of(), "Example");
        assertTrue("Length: " + map.length(), map.length() <= 6000);
        assertEquals(11, AssistantModel.parsePageTitles(map).size());
        assertTrue(map.contains("small_900 | small_900 | Title of the setting 900"));
        assertTrue("The large page is cut", map.contains(", …"));
    }
}
