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
        expected.put("UCfirst", new CaptionChannelMemory.ChannelMemory(true, null));
        expected.put("UCsecond", new CaptionChannelMemory.ChannelMemory(false, true));
        expected.put("UCthird", new CaptionChannelMemory.ChannelMemory(null, false));

        assertEquals(expected, CaptionChannelMemory.parse(CaptionChannelMemory.encode(expected)));
    }

    @Test
    public void channelChoicesAreStoredIndependently() {
        Map<String, CaptionChannelMemory.ChannelMemory> memory = Map.of();
        memory = CaptionChannelMemory.withVisibility(memory, "UCone", true);
        memory = CaptionChannelMemory.withBilingual(memory, "UCone", false);
        assertEquals(new CaptionChannelMemory.ChannelMemory(true, false), memory.get("UCone"));
        assertSame(memory, CaptionChannelMemory.withVisibility(memory, "UCone", true));
        // Channel names are not stored anymore, including in encoded data.
        assertFalse(CaptionChannelMemory.encode(memory).contains("name"));
    }

    @Test
    public void clearingOneChannelKeepsOtherChannels() {
        Map<String, CaptionChannelMemory.ChannelMemory> memory = new LinkedHashMap<>();
        memory.put("UCone", new CaptionChannelMemory.ChannelMemory(true, false));
        memory.put("UCtwo", new CaptionChannelMemory.ChannelMemory(false, true));

        Map<String, CaptionChannelMemory.ChannelMemory> cleared =
                CaptionChannelMemory.withoutChannelChoice(memory, "UCone", true);
        assertEquals(new CaptionChannelMemory.ChannelMemory(null, false), cleared.get("UCone"));
        assertEquals(new CaptionChannelMemory.ChannelMemory(false, true), cleared.get("UCtwo"));
        assertSame(cleared, CaptionChannelMemory.withoutChannelChoice(cleared, "UCone", true));
        assertFalse(CaptionChannelMemory.withoutChannelChoice(cleared, "UCone", false)
                .containsKey("UCone"));
    }

    @Test
    public void storedChannelsAreCappedWithLeastRecentlyUpdatedEvicted() {
        Map<String, CaptionChannelMemory.ChannelMemory> memory = Map.of();
        for (int i = 0; i < CaptionChannelMemory.MAX_CHANNELS + 5; i++) {
            memory = CaptionChannelMemory.withVisibility(memory, "UC" + i, true);
        }
        assertEquals(CaptionChannelMemory.MAX_CHANNELS, memory.size());
        assertFalse(memory.containsKey("UC0"));
        assertTrue(memory.containsKey("UC" + (CaptionChannelMemory.MAX_CHANNELS + 4)));
        // Updating a channel makes it most recent, so the next eviction skips it.
        String oldest = memory.keySet().iterator().next();
        memory = CaptionChannelMemory.withVisibility(memory, oldest, false);
        memory = CaptionChannelMemory.withVisibility(memory, "UCnew", true);
        assertTrue(memory.containsKey(oldest));
        assertEquals(CaptionChannelMemory.MAX_CHANNELS, memory.size());
    }

    @Test
    public void clearingOneChoiceKeepsTheOtherChoice() {
        Map<String, CaptionChannelMemory.ChannelMemory> memory = new LinkedHashMap<>();
        memory.put("UCboth", new CaptionChannelMemory.ChannelMemory(true, false));
        memory.put("UCvisibility", new CaptionChannelMemory.ChannelMemory(false, null));

        Map<String, CaptionChannelMemory.ChannelMemory> noVisibility =
                CaptionChannelMemory.withoutVisibility(memory);
        assertEquals(Map.of("UCboth", new CaptionChannelMemory.ChannelMemory(null, false)), noVisibility);
        assertTrue(CaptionChannelMemory.withoutBilingual(noVisibility).isEmpty());

        Map<String, CaptionChannelMemory.ChannelMemory> noBilingual =
                CaptionChannelMemory.withoutBilingual(memory);
        assertEquals(Map.of(
                "UCboth", new CaptionChannelMemory.ChannelMemory(true, null),
                "UCvisibility", new CaptionChannelMemory.ChannelMemory(false, null)), noBilingual);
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
        assertEquals(new CaptionChannelMemory.ChannelMemory(false, true), parsed.get("UCvalid"));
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
