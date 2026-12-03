/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.List;

import app.morphe.extension.youtube.patches.captions.CaptionTrackRequest.Line;

public class TranscriptExportFormatTest {
    @Test
    public void txtRetainsUnicodeAndMultipleLinesIncludingSoundDescriptions() {
        assertEquals("日本語\nTürkçe 👋\n[Music]", TranscriptExportFormat.TXT.format(List.of(
                new Line(100, 0, "日本語\r\nTürkçe 👋"), new Line(250, 100, "[Music]"))));
    }

    @Test
    public void srtUsesSourceTimesAndSequentialIndicesWithoutInventingEndTimes() {
        assertEquals("""
                1
                00:00:00,005 --> 00:00:00,025
                First

                2
                100:00:59,999 --> 100:01:00,001
                second
                line

                """, TranscriptExportFormat.SRT.format(List.of(
                new Line(360059999, 2, "second\rline"), new Line(5, 20, "First"),
                new Line(100, 0, "unknown end"), new Line(Long.MAX_VALUE, 2, "overflow"))));
    }

    @Test
    public void webVttEscapesLiteralMarkupAndKeepsBlankCueLines() {
        assertEquals("WEBVTT\n\n00:01:00.002 --> 00:01:00.005\na &amp; &lt;b&gt;\n\u200B\nc\n\n",
                TranscriptExportFormat.WEBVTT.format(List.of(new Line(60002, 3, "a & <b>\n\nc"))));
        assertEquals("", TranscriptExportFormat.WEBVTT.format(List.of(new Line(0, 0, "No end"))));
    }
}
