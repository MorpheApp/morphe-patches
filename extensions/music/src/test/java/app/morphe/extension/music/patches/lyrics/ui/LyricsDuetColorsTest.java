/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.Map;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;

public class LyricsDuetColorsTest {

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
        LyricsDuetColors.resetAllToDefaults();
    }

    private static Lyrics lyricsWith(LyricsLine... lines) {
        return new Lyrics(Arrays.asList(lines), "Test", true,
                null, null, null, null, null, "ttml", null);
    }

    private static LyricsLine line(String text, @androidx.annotation.Nullable String agentId, boolean isDuet, boolean isBg) {
        return new LyricsLine(1000L, 2000L, text, Collections.emptyList(), agentId, isDuet, isBg, null);
    }

    @Test
    public void soloSongTaggedWithSingleV1OrV1000IsNotDetectedAsDuet() {
        Lyrics soloV1 = lyricsWith(
                line("Line 1", "v1", false, false),
                line("Line 2", "v1", false, false));
        Lyrics soloV1000 = lyricsWith(
                line("Chorus 1", "v1000", false, false),
                line("Chorus 2", "v2000", false, false));

        assertFalse(LyricsDuetColors.isDuetSong(soloV1));
        assertFalse(LyricsDuetColors.isDuetSong(soloV1000));
        assertTrue(LyricsDuetColors.slotsFor(soloV1).isEmpty());
        assertTrue(LyricsDuetColors.planFor(soloV1).slots().isEmpty());
        assertEquals(0, LyricsDuetColors.planFor(soloV1).colorForLine(0));
    }

    @Test
    public void detectsTrueDuetsIncludingV1PlusGroup() {
        Lyrics v1V2 = lyricsWith(
                line("One", "v1", false, false),
                line("Two", "v2", true, false));
        Lyrics v1Group = lyricsWith(
                line("Lead", "v1", false, false),
                line("Together", "v1000", false, false));
        Lyrics v1V2V3 = lyricsWith(
                line("First", "v1", false, false),
                line("Second", "v2", true, false),
                line("Third", "v3", true, false),
                line("All", "v2000", false, false));

        assertTrue(LyricsDuetColors.isDuetSong(v1V2));
        assertTrue(LyricsDuetColors.isDuetSong(v1Group));
        assertTrue(LyricsDuetColors.isDuetSong(v1V2V3));

        assertEquals(Arrays.asList("v1", "v2"), keys(LyricsDuetColors.slotsFor(v1V2)));
        assertEquals(Arrays.asList("v1", "v1000"), keys(LyricsDuetColors.slotsFor(v1Group)));
        assertEquals(Arrays.asList("v1", "v2", "v3", "v2000"), keys(LyricsDuetColors.slotsFor(v1V2V3)));
    }

    @Test
    public void unresolvedLinesUseNullRoleAndZeroColor() {
        Lyrics multi = lyricsWith(
                line("Leading BG inherits next", null, false, true),
                line("V1 lead", "v1", false, false),
                line("V1 bg inherit", null, false, true),
                line("V2 lead", "v2", true, false),
                line("V1 echo bg on V2", "v1", false, true),
                line("V3 guest", "v4", true, false),
                line("Together", "v1000", false, false));

        LyricsDuetColors.DuetPlan plan = LyricsDuetColors.planFor(multi);
        assertEquals("v1", plan.slotForLine(0).key());
        assertEquals("v1", plan.slotForLine(1).key());
        assertEquals("v1", plan.slotForLine(2).key());
        assertEquals("v2", plan.slotForLine(3).key());
        assertEquals("v1", plan.slotForLine(4).key());
        assertEquals("v4", plan.slotForLine(5).key());
        assertEquals("v1000", plan.slotForLine(6).key());

        // No per-track palette saved: every line falls back to the normal lyric color.
        for (int i = 0; i < 7; i++) {
            assertEquals(0, plan.colorForLine(i));
        }
    }

    @Test
    public void savedGlobalColorsApplyToIndependentPerAgentSlotsOnly() {
        Lyrics multi = lyricsWith(
                line("Lead", "v1", false, false),
                line("Second", "v2", true, false),
                line("Third", "v3", true, false),
                line("Fourth", "v4", true, false),
                line("All", "v1000", false, false),
                line("All again", "v2000", false, false));

        LyricsDuetColors.DuetPlan plan = LyricsDuetColors.planFor(multi, Map.of(
                "v1", 0xFF010101,
                "v2", 0xFF112233,
                "v3", 0xFF223344,
                "v4", 0xFF334455,
                "v1000", 0xFF445566,
                "v2000", 0xFF556677));

        assertEquals(0, plan.colorForLine(0));
        assertEquals(0xFF112233, plan.colorForLine(1));
        assertEquals(0xFF223344, plan.colorForLine(2));
        assertEquals(0xFF334455, plan.colorForLine(3));
        assertEquals(0xFF445566, plan.colorForLine(4));
        assertEquals(0xFF556677, plan.colorForLine(5));
    }

    @Test
    public void namedAgentsUseGlobalSavedColors() {
        Lyrics named = lyricsWith(
                line("Alice", "alice", false, false),
                line("Bob", "v2", true, false));

        assertEquals("alice", LyricsDuetColors.firstEditableAgent(named));
        LyricsDuetColors.saveHex("alice", "#112233");
        assertEquals(0xFF112233, LyricsDuetColors.savedColor("alice"));
        assertEquals(0xFF112233,
                (int) LyricsDuetColors.globalSavedColors(named).get("alice"));

        LyricsDuetColors.resetAllToDefaults();
        assertEquals(LyricsDuetColors.defaultColor("alice"), LyricsDuetColors.savedColor("alice"));
    }

    @Test
    public void orderedAgentDefaultsUseDistinctGlobalTextColorPresets() {
        assertEquals(LyricsDuetColors.formatRgbHex(LyricsShareCardRenderer.textColorPreset(3)),
                LyricsDuetColors.defaultHex("v2"));
        assertEquals(LyricsDuetColors.formatRgbHex(LyricsShareCardRenderer.textColorPreset(4)),
                LyricsDuetColors.defaultHex("v3"));
        assertEquals(LyricsDuetColors.formatRgbHex(LyricsShareCardRenderer.textColorPreset(5)),
                LyricsDuetColors.defaultHex("v4"));
        assertEquals(LyricsDuetColors.formatRgbHex(LyricsShareCardRenderer.textColorPreset(6)),
                LyricsDuetColors.defaultHex("v1000"));
        assertEquals(LyricsDuetColors.formatRgbHex(LyricsShareCardRenderer.textColorPreset(7)),
                LyricsDuetColors.defaultHex("v2000"));
        assertEquals(LyricsDuetColors.formatRgbHex(LyricsShareCardRenderer.textColorPreset(6)),
                LyricsDuetColors.defaultHex("v5"));
    }

    @Test
    public void persistentSettingsMatchOrderedDefaults() {
        for (String agentId : LyricsDuetColors.COLOR_AGENT_IDS) {
            assertEquals(LyricsDuetColors.defaultColor(agentId), LyricsDuetColors.savedColor(agentId));
        }
    }

    @Test
    public void savedColorsApplyToMatchingSlotsOnly() {
        Lyrics multi = lyricsWith(
                line("Lead", "v1", false, false),
                line("Answer", "v2", true, false),
                line("All", "v1000", false, false));

        LyricsDuetColors.DuetPlan plan = LyricsDuetColors.planFor(multi, Map.of(
                "v1", 0xFF112233,
                "v1000", 0xFF445566));
        assertEquals(0, plan.colorForLine(0));
        assertEquals(0, plan.colorForLine(1));
        assertEquals(0xFF445566, plan.colorForLine(2));
    }

    @Test
    public void mapsNonNumericAgentsConsistentlyViaPlan() {
        Lyrics namedAgents = lyricsWith(
                line("A1", "alice", false, false),
                line("B1", "bob", true, false),
                line("C1", "carol", true, false),
                line("B2", "bob", true, false));

        LyricsDuetColors.DuetPlan plan = LyricsDuetColors.planFor(namedAgents);
        assertEquals(Arrays.asList("alice", "bob", "carol"), keys(LyricsDuetColors.slotsFor(namedAgents)));
        assertEquals("alice", plan.slotForLine(0).key());
        assertEquals("bob", plan.slotForLine(1).key());
        assertEquals("carol", plan.slotForLine(2).key());
        assertEquals("bob", plan.slotForLine(3).key());
        assertNull(plan.slotForLine(99));
    }

    @Test
    public void parsesHexAndRejectsSignedOrInvalidHex() {
        assertEquals(0xFF112233, LyricsDuetColors.parseHexOrDefault("#112233", 0xFFFFFFFF));
        assertEquals(0xFF445566, LyricsDuetColors.parseHexOrDefault("445566", 0xFFFFFFFF));
        assertEquals(0xFFFFFFFF, LyricsDuetColors.parseHexOrDefault("not-a-color", 0xFFFFFFFF));
        assertEquals(0xFFFFFFFF, LyricsDuetColors.parseHexOrDefault("-12345", 0xFFFFFFFF));
        assertEquals(0xFFFFFFFF, LyricsDuetColors.parseHexOrDefault("+12345", 0xFFFFFFFF));
    }

    private static java.util.List<String> keys(java.util.List<LyricsDuetColors.DuetSlot> slots) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (LyricsDuetColors.DuetSlot slot : slots) {
            out.add(slot.key());
        }
        return out;
    }
}
