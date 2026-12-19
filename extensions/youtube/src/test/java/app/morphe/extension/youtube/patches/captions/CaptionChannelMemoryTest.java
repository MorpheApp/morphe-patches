/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import app.morphe.extension.youtube.patches.captions.CaptionVisibility.ManualVisibility;

public class CaptionChannelMemoryTest {
    @Test
    public void channelChoicesRoundTripThroughJson() {
        Map<String, CaptionChannelMemory.ChannelMemory> expected = new LinkedHashMap<>();
        expected.put("UCfirst", new CaptionChannelMemory.ChannelMemory(true, null, "First channel"));
        expected.put("UCsecond", new CaptionChannelMemory.ChannelMemory(false, true, ""));
        expected.put("UCthird", new CaptionChannelMemory.ChannelMemory(null, false, "Third"));

        assertEquals(expected, CaptionChannelMemory.parse(CaptionChannelMemory.encode(expected)));
    }

    @Test
    public void channelChoicesAreStoredIndependentlyAndKeepTheirName() {
        Map<String, CaptionChannelMemory.ChannelMemory> memory = Map.of();
        memory = CaptionChannelMemory.withVisibility(memory, "UCone", "One", true);
        memory = CaptionChannelMemory.withBilingual(memory, "UCone", "", false);
        assertEquals(new CaptionChannelMemory.ChannelMemory(true, false, "One"), memory.get("UCone"));
        assertSame(memory, CaptionChannelMemory.withVisibility(memory, "UCone", "One", true));
        assertEquals("Renamed", CaptionChannelMemory.withVisibility(memory, "UCone", "Renamed", true)
                .get("UCone").name());
    }

    @Test
    public void clearingOneChoiceKeepsTheOtherChoice() {
        Map<String, CaptionChannelMemory.ChannelMemory> memory = new LinkedHashMap<>();
        memory.put("UCboth", new CaptionChannelMemory.ChannelMemory(true, false, "Both"));
        memory.put("UCvisibility", new CaptionChannelMemory.ChannelMemory(false, null, "Visibility"));

        Map<String, CaptionChannelMemory.ChannelMemory> noVisibility =
                CaptionChannelMemory.withoutVisibility(memory);
        assertEquals(Map.of("UCboth", new CaptionChannelMemory.ChannelMemory(null, false, "Both")), noVisibility);
        assertTrue(CaptionChannelMemory.withoutBilingual(noVisibility).isEmpty());

        Map<String, CaptionChannelMemory.ChannelMemory> noBilingual =
                CaptionChannelMemory.withoutBilingual(memory);
        assertEquals(Map.of(
                "UCboth", new CaptionChannelMemory.ChannelMemory(true, null, "Both"),
                "UCvisibility", new CaptionChannelMemory.ChannelMemory(false, null, "Visibility")), noBilingual);
    }

    @Test
    public void malformedEntriesAreIgnoredWithoutLosingValidChannels() {
        String json = """
                [null, "text", {"name": "No id", "visibility": true},
                 {"id": "UCvalid", "name": "Valid", "visibility": false, "bilingual": true},
                 {"id": "", "visibility": true},
                 {"id": "UCempty"}]
                """;
        Map<String, CaptionChannelMemory.ChannelMemory> parsed = CaptionChannelMemory.parse(json);
        assertEquals(1, parsed.size());
        assertEquals(new CaptionChannelMemory.ChannelMemory(false, true, "Valid"), parsed.get("UCvalid"));
        assertTrue(CaptionChannelMemory.parse("not json").isEmpty());
        assertTrue(CaptionChannelMemory.parse("").isEmpty());
    }

    @Test
    public void visibilityChoiceUsesChannelOverrideOnlyWhenMemoryIsOn() {
        ManualVisibility fallback = ManualVisibility.UNSET;
        assertSame(ManualVisibility.ON, AutoCaptionsPatch.chooseVisibility(true, true, fallback));
        assertSame(ManualVisibility.OFF, AutoCaptionsPatch.chooseVisibility(true, false, fallback));
        assertSame(fallback, AutoCaptionsPatch.chooseVisibility(true, null, fallback));
        assertSame(fallback, AutoCaptionsPatch.chooseVisibility(false, true, fallback));
    }

    @Test
    public void bilingualChoiceUsesChannelOverrideOnlyWhenMemoryIsOn() {
        assertTrue(CaptionChannelMemory.chooseBilingual(true, true, false));
        assertFalse(CaptionChannelMemory.chooseBilingual(true, false, true));
        assertTrue(CaptionChannelMemory.chooseBilingual(true, null, true));
        assertFalse(CaptionChannelMemory.chooseBilingual(false, true, false));
        assertTrue(CaptionChannelMemory.chooseBilingual(false, null, true));
    }
}
