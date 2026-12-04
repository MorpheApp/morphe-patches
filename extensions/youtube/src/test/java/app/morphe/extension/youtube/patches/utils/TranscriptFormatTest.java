/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5783
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.List;

import app.morphe.extension.youtube.patches.utils.TranscriptFormat.Chapter;
import app.morphe.extension.youtube.patches.utils.requests.CaptionTrackRequest.Line;

public class TranscriptFormatTest {

    private static Line line(long startMs, String text) {
        return new Line(startMs, 2_000, text);
    }

    private static final List<Line> LINES = List.of(
            line(0, "Hello"),
            line(4_000, "[Music]"),
            line(65_000, "again"),
            line(3_725_000, "much later")
    );

    @Test
    public void lines() {
        assertEquals("Hello\nagain\nmuch later", TranscriptFormat.format(LINES, List.of(), false));
    }

    @Test
    public void timestamps() {
        assertEquals("[00:00] Hello\n[01:05] again\n[1:02:05] much later",
                TranscriptFormat.format(LINES, List.of(), true));
    }

    @Test
    public void empty() {
        assertEquals("", TranscriptFormat.format(List.of(), List.of(new Chapter(0, "Intro")), true));
        assertEquals("", TranscriptFormat.format(List.of(line(0, "[Music]")), List.of(), false));
    }

    @Test
    public void soundDescriptions() {
        assertEquals("", TranscriptFormat.format(
                List.of(line(0, "[Music]"), line(1, "(laughs)"), line(2, "[Applause and cheering]"),
                        line(3, "[Music] [Applause]")),
                List.of(), false));

        // Lines with words are kept.
        assertEquals("(laughs) okay (laughs)\n[Music] and words\nwords (laughs)\n(a) b (c)",
                TranscriptFormat.format(List.of(
                        line(0, "(laughs) okay (laughs)"),
                        line(1, "[Music] and words"),
                        line(2, "words (laughs)"),
                        line(3, "(a) b (c)")), List.of(), false));
    }

    @Test
    public void chapters() {
        List<Chapter> chapters = List.of(new Chapter(0, "Intro"), new Chapter(60_000, "Second"));
        assertEquals("Intro\nHello\n\nSecond\nagain\nmuch later",
                TranscriptFormat.format(LINES, chapters, false));
    }

    @Test
    public void chaptersWithTimestamps() {
        List<Chapter> chapters = List.of(new Chapter(0, "Intro"), new Chapter(3_700_000, "Last"));
        assertEquals("[00:00] Intro\n[00:00] Hello\n[01:05] again\n\n[1:01:40] Last\n[1:02:05] much later",
                TranscriptFormat.format(LINES, chapters, true));
    }

    @Test
    public void chapterIsBeforeFirstLineAtOrAfterIt() {
        // Starts exactly at a line, and between two lines.
        List<Chapter> chapters = List.of(new Chapter(65_000, "At line"), new Chapter(70_000, "Between"));
        assertEquals("Hello\n\nAt line\nagain\n\nBetween\nmuch later",
                TranscriptFormat.format(LINES, chapters, false));
    }

    @Test
    public void chapterBeforeDroppedLine() {
        // The chapter is placed before the next line that is copied.
        assertEquals("Hello\n\nChapter\nagain\nmuch later",
                TranscriptFormat.format(LINES, List.of(new Chapter(3_000, "Chapter")), false));
    }

    @Test
    public void chaptersWithoutLines() {
        // Consecutive chapters before one line, and a chapter after the last line has no heading.
        List<Chapter> chapters = List.of(new Chapter(0, "A"), new Chapter(1_000, "B"), new Chapter(9_000_000, "End"));
        assertEquals("A\n\nB\nHello\nagain\nmuch later",
                TranscriptFormat.format(List.of(line(2_000, "Hello"), line(65_000, "again"),
                        line(3_725_000, "much later")), chapters, false));
    }
}
