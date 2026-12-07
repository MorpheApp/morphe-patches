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

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.ui.LyricsDuetColors.AgentRole;
import app.morphe.extension.music.settings.Settings;

public class LyricsDuetColorsTest {

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
        Settings.LYRICS_DUET_COLORS_ENABLED.resetToDefault();
        Settings.LYRICS_DUET_COLOR_V1.resetToDefault();
        Settings.LYRICS_DUET_COLOR_V2.resetToDefault();
        Settings.LYRICS_DUET_COLOR_V3.resetToDefault();
        Settings.LYRICS_DUET_COLOR_GROUP.resetToDefault();
    }

    private static Lyrics lyricsWith(LyricsLine... lines) {
        return new Lyrics(Arrays.asList(lines), "Test", true,
                null, null, null, null, null, "ttml", null);
    }

    private static LyricsLine line(String text, @androidx.annotation.Nullable String agentId, boolean isDuet, boolean isBg) {
        return new LyricsLine(1000L, 2000L, text, Collections.emptyList(), agentId, isDuet, isBg, null);
    }

    @Test
    public void disabledByDefaultAndReturnsZero() {
        Lyrics duet = lyricsWith(
                line("A", "v1", false, false),
                line("B", "v2", true, false));
        assertFalse(LyricsDuetColors.isEnabled());
        assertEquals(0, LyricsDuetColors.resolveLineColorOrZero(duet, 0, false));
        assertEquals(0, LyricsDuetColors.resolveLineColorOrZero(duet, 1, false));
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
        Settings.LYRICS_DUET_COLORS_ENABLED.save(true);
        assertNull(LyricsDuetColors.resolveLineRole(soloV1, 0, false));
        assertEquals(0, LyricsDuetColors.resolveLineColorOrZero(soloV1, 0, false));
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
    }

    @Test
    public void resolvesRolesSwapAndBackgroundVocalsCorrectly() {
        Lyrics multi = lyricsWith(
                line("Leading BG inherits next", null, false, true),
                line("V1 lead", "v1", false, false),
                line("V1 bg inherit", null, false, true),
                line("V2 lead", "v2", true, false),
                line("V1 echo bg on V2", "v1", false, true),
                line("V3 guest", "v4", true, false),
                line("Together", "v1000", false, false));

        LyricsDuetColors.DuetPlan normalPlan = LyricsDuetColors.planFor(multi, false);
        assertTrue(normalPlan.isDuetTrack());
        assertEquals(AgentRole.VOICE_1, normalPlan.roleForLine(0));
        assertEquals(AgentRole.VOICE_1, normalPlan.roleForLine(1));
        assertEquals(AgentRole.VOICE_1, normalPlan.roleForLine(2));
        assertEquals(AgentRole.VOICE_2, normalPlan.roleForLine(3));
        assertEquals(AgentRole.VOICE_1, normalPlan.roleForLine(4));
        assertEquals(AgentRole.VOICE_3, normalPlan.roleForLine(5));
        assertEquals(AgentRole.GROUP, normalPlan.roleForLine(6));

        // Swapping flips VOICE_1 <-> VOICE_2 while leaving VOICE_3 and GROUP intact.
        LyricsDuetColors.DuetPlan swappedPlan = LyricsDuetColors.planFor(multi, true);
        assertEquals(AgentRole.VOICE_2, swappedPlan.roleForLine(0));
        assertEquals(AgentRole.VOICE_2, swappedPlan.roleForLine(1));
        assertEquals(AgentRole.VOICE_2, swappedPlan.roleForLine(2));
        assertEquals(AgentRole.VOICE_1, swappedPlan.roleForLine(3));
        assertEquals(AgentRole.VOICE_2, swappedPlan.roleForLine(4));
        assertEquals(AgentRole.VOICE_3, swappedPlan.roleForLine(5));
        assertEquals(AgentRole.GROUP, swappedPlan.roleForLine(6));
    }

    @Test
    public void mapsNonNumericAgentsConsistentlyViaPlan() {
        Lyrics namedAgents = lyricsWith(
                line("A1", "alice", false, false),
                line("B1", "bob", true, false),
                line("C1", "carol", true, false),
                line("B2", "bob", true, false));

        LyricsDuetColors.DuetPlan plan = LyricsDuetColors.planFor(namedAgents, false);
        assertEquals(AgentRole.VOICE_1, plan.roleForLine(0));
        assertEquals(AgentRole.VOICE_2, plan.roleForLine(1));
        assertEquals(AgentRole.VOICE_3, plan.roleForLine(2));
        assertEquals(AgentRole.VOICE_2, plan.roleForLine(3));
    }

    @Test
    public void supportsCustomHexAndRejectsSignedOrInvalidHex() {
        Settings.LYRICS_DUET_COLORS_ENABLED.save(true);
        LyricsDuetColors.saveHex(AgentRole.VOICE_1, "#112233");
        LyricsDuetColors.saveHex(AgentRole.GROUP, "445566");

        Lyrics duet = lyricsWith(
                line("Lead", "v1", false, false),
                line("All", "v1000", false, false));

        int v1Color = LyricsDuetColors.resolveLineColorOrZero(duet, 0, false);
        int groupColor = LyricsDuetColors.resolveLineColorOrZero(duet, 1, false);
        assertEquals(0xFF112233, v1Color);
        assertEquals(0xFF445566, groupColor);

        int unsung = LyricsDuetColors.toUnsungColor(v1Color);
        assertEquals(Math.round(LyricsColors.UNSUNG_ALPHA * 255f), unsung >>> 24);
        assertEquals(0x112233, unsung & 0x00FFFFFF);

        int fallback = LyricsDuetColors.defaultColor(AgentRole.VOICE_2);
        assertEquals(fallback, LyricsDuetColors.parseHexOrDefault("not-a-color", fallback));
        assertEquals(fallback, LyricsDuetColors.parseHexOrDefault("-12345", fallback));
        assertEquals(fallback, LyricsDuetColors.parseHexOrDefault("+12345", fallback));
    }
}
