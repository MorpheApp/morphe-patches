/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6750
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import app.morphe.extension.youtube.patches.captions.CaptionChannelMemory.ChannelMemory;
import app.morphe.extension.youtube.patches.captions.CaptionChannelMemory.Choice;
import app.morphe.extension.youtube.patches.captions.CaptionChannelMemory.Stored;
import app.morphe.extension.youtube.patches.captions.CaptionVisibility.AutoCaptionsStyle;
import app.morphe.extension.youtube.patches.captions.CaptionVisibility.ManualVisibility;

public class CaptionChannelMemoryTest {
    @Test
    public void channelChoicesRoundTripThroughJson() {
        Map<String, ChannelMemory> channels = new LinkedHashMap<>();
        channels.put("UCfirst", new ChannelMemory(true, null));
        channels.put("UCsecond", new ChannelMemory(false, true));
        channels.put("UCthird", new ChannelMemory(null, false));

        Stored stored = new Stored("BOTH_ENABLED", channels);
        assertEquals(stored, CaptionChannelMemory.parse(CaptionChannelMemory.encode(stored)));
        assertEquals("", CaptionChannelMemory.encode(new Stored("BOTH_ENABLED", Map.of())));
    }

    @Test
    public void channelChoicesAreStoredIndependently() {
        Map<String, ChannelMemory> memory = Map.of();
        memory = CaptionChannelMemory.with(memory, "UCone", Choice.VISIBILITY, true);
        memory = CaptionChannelMemory.with(memory, "UCone", Choice.BILINGUAL, false);
        assertEquals(new ChannelMemory(true, false), memory.get("UCone"));
        assertSame(memory, CaptionChannelMemory.with(memory, "UCone", Choice.VISIBILITY, true));
    }

    @Test
    public void clearingOneChannelKeepsOtherChannels() {
        Map<String, ChannelMemory> memory = new LinkedHashMap<>();
        memory.put("UCone", new ChannelMemory(true, false));
        memory.put("UCtwo", new ChannelMemory(false, true));

        Map<String, ChannelMemory> cleared = CaptionChannelMemory.with(memory, "UCone", Choice.VISIBILITY, null);
        assertEquals(new ChannelMemory(null, false), cleared.get("UCone"));
        assertEquals(new ChannelMemory(false, true), cleared.get("UCtwo"));
        assertSame(cleared, CaptionChannelMemory.with(cleared, "UCone", Choice.VISIBILITY, null));
        assertSame(cleared, CaptionChannelMemory.with(cleared, "UCunknown", Choice.BILINGUAL, null));
        assertNull(CaptionChannelMemory.with(cleared, "UCone", Choice.BILINGUAL, null).get("UCone"));
    }

    @Test
    public void storedChannelsAreCappedWithLeastRecentlyUpdatedRemoved() {
        Map<String, ChannelMemory> memory = Map.of();
        for (int i = 0; i < CaptionChannelMemory.MAX_CHANNELS + 5; i++) {
            memory = CaptionChannelMemory.with(memory, "UC" + i, Choice.VISIBILITY, true);
        }
        assertEquals(CaptionChannelMemory.MAX_CHANNELS, memory.size());
        assertFalse(memory.containsKey("UC0"));
        assertTrue(memory.containsKey("UC" + (CaptionChannelMemory.MAX_CHANNELS + 4)));

        // Updating a channel makes it the most recent, so the next removal skips it.
        String oldest = memory.keySet().iterator().next();
        memory = CaptionChannelMemory.with(memory, oldest, Choice.VISIBILITY, false);
        memory = CaptionChannelMemory.with(memory, "UCnew", Choice.VISIBILITY, true);
        assertTrue(memory.containsKey(oldest));
        assertEquals(CaptionChannelMemory.MAX_CHANNELS, memory.size());
    }

    @Test
    public void clearingOneChoiceKeepsTheOtherChoice() {
        Map<String, ChannelMemory> memory = new LinkedHashMap<>();
        memory.put("UCboth", new ChannelMemory(true, false));
        memory.put("UCvisibility", new ChannelMemory(false, null));

        Map<String, ChannelMemory> noVisibility = CaptionChannelMemory.without(memory, Choice.VISIBILITY);
        assertEquals(Map.of("UCboth", new ChannelMemory(null, false)), noVisibility);
        assertTrue(CaptionChannelMemory.without(noVisibility, Choice.BILINGUAL).isEmpty());
        assertSame(noVisibility, CaptionChannelMemory.without(noVisibility, Choice.VISIBILITY));

        assertEquals(Map.of(
                "UCboth", new ChannelMemory(true, null),
                "UCvisibility", new ChannelMemory(false, null)),
                CaptionChannelMemory.without(memory, Choice.BILINGUAL));
    }

    @Test
    public void emptyOrMalformedDataHasNoChoices() {
        assertTrue(CaptionChannelMemory.parse("").channels().isEmpty());
        assertNull(CaptionChannelMemory.parse("").style());
        assertTrue(CaptionChannelMemory.parse("not json").channels().isEmpty());
        assertEquals(Map.of("UCvalid", new ChannelMemory(false, true)), CaptionChannelMemory.parse(
                "{\"channels\":[{\"id\":\"UCvalid\",\"visibility\":false,\"bilingual\":true},{\"id\":\"UCempty\"}]}"
        ).channels());
    }

    @Test
    public void channelIdResolutionRejectsMismatchedPublishedVideos() {
        assertEquals("UCb", CaptionChannelMemory.resolveChannelIdForVideo("V2", "V2", true, "UCb"));
        assertNull(CaptionChannelMemory.resolveChannelIdForVideo("V2", "V1", true, "UCa"));
        assertEquals("UCb", CaptionChannelMemory.resolveChannelIdForVideo("V2", "V1", false, "UCb"));
        assertEquals("UCa", CaptionChannelMemory.resolveChannelIdForVideo("V1", "V1", false, "UCa"));
        assertNull(CaptionChannelMemory.resolveChannelIdForVideo("V2", "V2", true, ""));
        assertNull(CaptionChannelMemory.resolveChannelIdForVideo("V2", "V2", true, null));
    }

    @Test
    public void channelVisibilityReappliesOnlyWhenEffectiveChoiceChanges() {
        assertFalse(AutoCaptionsPatch.shouldReapplyChannelVisibility(null, null));
        assertFalse(AutoCaptionsPatch.shouldReapplyChannelVisibility(true, true));
        assertFalse(AutoCaptionsPatch.shouldReapplyChannelVisibility(false, false));
        assertTrue(AutoCaptionsPatch.shouldReapplyChannelVisibility(null, true));
        assertTrue(AutoCaptionsPatch.shouldReapplyChannelVisibility(null, false));
        assertTrue(AutoCaptionsPatch.shouldReapplyChannelVisibility(true, false));
        assertTrue(AutoCaptionsPatch.shouldReapplyChannelVisibility(false, null));
    }

    @Test
    public void forcedCaptionsFollowManualAndChannelVisibility() {
        assertFalse(AutoCaptionsPatch.showForcedCaptions(AutoCaptionsStyle.DEFAULT, ManualVisibility.OFF));
        assertFalse(AutoCaptionsPatch.showForcedCaptions(AutoCaptionsStyle.BOTH_ENABLED, ManualVisibility.OFF));
        assertTrue(AutoCaptionsPatch.showForcedCaptions(AutoCaptionsStyle.BOTH_DISABLED, ManualVisibility.ON));
        assertFalse(AutoCaptionsPatch.showForcedCaptions(AutoCaptionsStyle.BOTH_DISABLED, ManualVisibility.UNSET));
        assertTrue(AutoCaptionsPatch.showForcedCaptions(AutoCaptionsStyle.DEFAULT, ManualVisibility.UNSET));
    }
}
