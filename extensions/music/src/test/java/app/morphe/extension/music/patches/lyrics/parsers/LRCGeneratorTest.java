/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6790
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.parsers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import java.util.List;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.LyricsTextFormatter;
import app.morphe.extension.music.patches.lyrics.model.Word;

public class LRCGeneratorTest {

    @BeforeClass
    public static void setUp() {
        LyricsTestEnv.bootstrap();
    }

    @Test
    public void generateBasicSyncedLyrics() {
        List<LyricsLine> lines = List.of(
                new LyricsLine(1000, 3000, "Hello world", List.of(), null, false, false, "Verse"));
        Lyrics lyrics = new Lyrics(lines, "TestProvider", true,
                null, null, null, null, null, "lrc", null, null, null);

        String lrc = LRCGenerator.generate(lyrics, LyricsFileFormat.UNCHANGED);
        assertNotNull(lrc);
        assertTrue(lrc.contains("[00:01.000]Hello world"));
        assertFalse(lrc.contains("[Verse]"));
    }

    @Test
    public void generateWordTimings() {
        List<Word> words = List.of(
                new Word(1000, 1500, "Hello", null, false, null),
                new Word(1500, 2000, "world", null, false, null));
        List<LyricsLine> lines = List.of(
                new LyricsLine(1000, 2000, "Hello world", words, null, false, false, null));
        Lyrics lyrics = new Lyrics(lines, "TestProvider", true,
                null, null, null, null, null, "lrc", null, null, null);

        String lrc = LRCGenerator.generate(lyrics, LyricsFileFormat.UNCHANGED);
        assertNotNull(lrc);
        assertTrue(lrc.contains("<00:01.000>Hello"));
        assertTrue(lrc.contains("<00:01.500>world"));
    }

    @Test
    public void unsyncedLyricsReturnNull() {
        List<LyricsLine> lines = List.of(
                new LyricsLine(0, 0, "plain text", List.of(), null, false, false, null));
        Lyrics lyrics = new Lyrics(lines, "TestProvider", false,
                null, null, null, null, null, "txt", null, null, null);
        assertNull(LRCGenerator.generate(lyrics, LyricsFileFormat.UNCHANGED));
    }

    @Test
    public void nullLyricsReturnNull() {
        assertNull(LRCGenerator.generate(null, LyricsFileFormat.UNCHANGED));
    }

    @Test
    public void writesOnlyOriginalTextWithoutSectionBgDuetOrAgentMarkers() {
        List<LyricsLine> original = List.of(
                new LyricsLine(1000, 3000, "Verse line", List.of(), null, false, false, "Verse 1"),
                new LyricsLine(3000, 5000, "Background line", List.of(), null, false, true, null),
                new LyricsLine(5000, 7000, "Duet line", List.of(), null, true, false, null),
                new LyricsLine(7000, 9000, "Agent two line", List.of(), "v2", false, false, null));
        Lyrics lyrics = new Lyrics(original, "TestProvider", true,
                null, null, null, null, null, "lrc", null, null, null);

        String lrc = LRCGenerator.generate(lyrics, LyricsFileFormat.UNCHANGED);
        assertNotNull(lrc);
        assertTrue(lrc.contains("[00:01.000]Verse line"));
        assertTrue(lrc.contains("[00:03.000]Background line"));
        assertTrue(lrc.contains("[00:05.000]Duet line"));
        assertTrue(lrc.contains("[00:07.000]Agent two line"));
        assertFalse(lrc.contains("[Verse 1]"));
        assertFalse(lrc.contains("[bg:1]"));
        assertFalse(lrc.contains("[duet]"));
        assertFalse(lrc.contains("v2:"));

        List<LyricsLine> parsed = LRCParser.parseSynced(lrc, false);
        assertEquals(4, parsed.size());
        assertEquals("Verse line", parsed.get(0).text());
        assertNull(parsed.get(0).songPart());
        assertEquals("Background line", parsed.get(1).text());
        assertFalse(parsed.get(1).isBG());
        assertEquals("Duet line", parsed.get(2).text());
        assertFalse(parsed.get(2).isDuet());
        assertEquals("Agent two line", parsed.get(3).text());
        assertNull(parsed.get(3).agentId());
    }

    @Test
    public void writesMillisecondPrecisionAndRoundTrips() {
        List<Word> words = List.of(
                new Word(1234, 1567, "Hello", null, true, null),
                new Word(1567, 2001, "world", null, false, null));
        List<LyricsLine> original = List.of(
                new LyricsLine(1234, 2001, "Hello world", words, null, false, false, null));
        Lyrics lyrics = new Lyrics(original, "TestProvider", true,
                null, null, null, null, null, "lrc", null, null, null);

        String lrc = LRCGenerator.generate(lyrics, LyricsFileFormat.UNCHANGED);
        assertNotNull(lrc);
        assertTrue(lrc.contains("[00:01.234]"));
        assertTrue(lrc.contains("<00:01.234>Hello"));
        assertTrue(lrc.contains("<00:01.567>world"));
        assertTrue(lrc.contains("<00:02.001>"));

        List<LyricsLine> parsed = LRCParser.parseSynced(lrc, false);
        assertEquals(1, parsed.size());
        assertEquals(1234, parsed.get(0).startTimeMs());
        assertEquals(2, parsed.get(0).words().size());
        assertEquals(1234, parsed.get(0).words().get(0).startMs());
        assertEquals(1567, parsed.get(0).words().get(1).startMs());
    }

    @Test
    public void roundTripsWordTimingsThroughParser() {
        List<Word> words = List.of(
                new Word(1000, 1500, "Hello", null, true, null),
                new Word(1500, 2000, "world", null, false, null));
        List<LyricsLine> original = List.of(
                new LyricsLine(1000, 2000, "Hello world", words, null, false, false, null));
        Lyrics lyrics = new Lyrics(original, "TestProvider", true,
                null, null, null, null, null, "lrc", null, null, null);

        String lrc = LRCGenerator.generate(lyrics, LyricsFileFormat.UNCHANGED);
        assertNotNull(lrc);
        List<LyricsLine> parsed = LRCParser.parseSynced(lrc, false);
        assertEquals(1, parsed.size());
        assertEquals(2, parsed.get(0).words().size());
        assertEquals("Hello", parsed.get(0).words().get(0).text());
        assertEquals(1000, parsed.get(0).words().get(0).startMs());
        assertEquals("world", parsed.get(0).words().get(1).text());
        assertEquals(1500, parsed.get(0).words().get(1).startMs());
    }

    @Test
    public void returnsNullWhenNoTimestampsEvenIfMarkedSynced() {
        // No line/word timestamps means there is no real LRC timing; saving this as .lrc would
        // produce a fake [00:00.00] file, so the generator declines and the saver writes .txt.
        List<LyricsLine> lines = List.of(new LyricsLine(LyricsLine.NO_TIME, "Plain line"));
        Lyrics lyrics = new Lyrics(lines, "TestProvider", true,
                null, null, null, null, null, "lrc", null, null, null);

        assertFalse(LRCGenerator.hasAnyTiming(lyrics));
        assertNull(LRCGenerator.generate(lyrics, LyricsFileFormat.UNCHANGED));
    }

    private static String generate(LyricsLine line, LyricsFileFormat format) {
        return LRCGenerator.generate(new Lyrics(List.of(line), "TestProvider", true,
                null, null, null, null, null, "lrc", null, null, null), format);
    }

    @Test
    public void spacesOnlyInTheLineTextAreKept() {
        List<Word> words = List.of(
                new Word(1000, 1500, "Hello", null, false, null),
                new Word(1500, 2000, "world", null, false, null));

        assertEquals("[00:01.000]<00:01.000>Hello <00:01.500>world<00:02.000>\n",
                generate(new LyricsLine(1000, 2000, "Hello world", words), LyricsFileFormat.UNCHANGED));
    }

    @Test
    public void lineWithoutTimeStartsAtItsFirstWord() {
        List<Word> words = List.of(new Word(1500, 2000, "Hello", null, false, null));

        assertEquals("[00:01.500]<00:01.500>Hello<00:02.000>\n",
                generate(new LyricsLine(LyricsLine.NO_TIME, LyricsLine.NO_TIME, "Hello", words),
                        LyricsFileFormat.UNCHANGED));
    }

    @Test
    public void offsetMovesLinesAndWords() {
        List<Word> words = List.of(new Word(1000, 1500, "Hello", null, false, null));

        assertEquals("[00:01.940]<00:01.940>Hello<00:02.440>\n",
                generate(new LyricsLine(1000, 1500, "Hello", words), new LyricsFileFormat(
                        940, null, false, false, LyricsTextFormatter.HAN_NONE)));
    }
}
