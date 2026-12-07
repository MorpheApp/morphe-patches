/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.*;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class DarkTextCaptionPairTest {
    // Same shape as the captured authored event, with independent text and identifiers.
    private static final String HEAD = """
            <timedtext format="3"><head>
            <pen id="1" fc="#A0AAB4" fo="0" bo="0" sz="43"/>
            <pen id="2" fc="#343434" fo="254" bc="#F6F5F6" bo="254" sz="43" fs="3"/>
            <pen id="3" fc="#FFFFFF" fo="0" bo="0" sz="43" fs="3"/>
            <wp id="8" ap="7" ah="50" av="98"/><ws id="1" ju="2" pd="0" sd="0"/>
            </head><body>
            """;
    private static final String ORIGINAL = """
            <p t="100" d="300" wp="8" ws="1"><s p="1">&#8203;</s><s>&#8203;</s><s p="2">Dark text</s><s p="1">&#8203;</s></p>
            """;
    private static final String COPY = ORIGINAL.replace("p=\"2\"", "p=\"3\"");

    private static org.w3c.dom.Document document(String head, String events) {
        return CaptionXml.read((head + events + "</body></timedtext>").getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void onlyTheSamplerReadsTheVisibleRecordInBothSeekDirections() {
        var visible = new String("identical cue characters");
        var transparent = new String("identical cue characters");
        var text = new ArrayList<>(List.of(visible, transparent));
        var starts = List.of(100L, 100L);
        var ends = List.of(400L, 400L);
        assertEquals(Map.of(8, List.of(new DarkTextCaptionPair.Interval(100, 400))),
                DarkTextCaptionPair.read(document(HEAD, ORIGINAL + COPY)));
        try {
            DarkTextCaptionPair.capture(document(HEAD, ORIGINAL + COPY));
            DarkTextCaptionPair.bind(8, starts, ends, text);
            DarkTextCaptionPair.finish();
            for (int sampledIndex : new int[] {0, 1, 1, 0, 1}) {
                assertSame(visible, DarkTextCaptionPair.sampleText(text, sampledIndex));
            }
            assertSame(transparent, text.get(1));
            assertSame(transparent, DarkTextCaptionPair.sampleText(new ArrayList<>(text), 1));
        } finally {
            DarkTextCaptionPair.finish();
        }
    }

    @Test
    public void acceptsOnlyIdenticalBareZeroWidthWriterPadding() {
        String original = ORIGINAL.replace("<s>&#8203;</s>", "&#8203;");
        String copy = COPY.replace("<s>&#8203;</s>", "&#8203;");
        assertEquals(Map.of(8, List.of(new DarkTextCaptionPair.Interval(100, 400))),
                DarkTextCaptionPair.read(document(HEAD, original + copy)));
        assertTrue(DarkTextCaptionPair.read(document(HEAD, original + copy.replace(
                "</s>&#8203;<s", "</s>visible<s"))).isEmpty());
        assertTrue(DarkTextCaptionPair.read(document(HEAD,
                original.replace("</s>&#8203;<s", "</s> <s")
                        + copy.replace("</s>&#8203;<s", "</s> <s"))).isEmpty());
    }

    @Test
    public void rejectsStandaloneTransparencyAndAmbiguousOperations() {
        for (String events : List.of(COPY, COPY + ORIGINAL, ORIGINAL + COPY + COPY,
                ORIGINAL + COPY.replace(" t=", " a=\"1\" t="),
                ORIGINAL + COPY.replace(" wp=", " w=\"4\" wp="),
                ORIGINAL + COPY.replace("100", "101"),
                ORIGINAL + COPY.replace("Dark", "Other"),
                ORIGINAL + COPY.replace("Dark text", "Dark</s><s p=\"3\"> text"),
                ORIGINAL + COPY.replace("<s p=\"3\">", "<s p=\"3\" t=\"2\">"),
                ORIGINAL + COPY.replace("wp=\"8\"", "wp=\"9\""),
                ORIGINAL + COPY.replace("ws=\"1\"", "ws=\"2\""))) {
            assertTrue(DarkTextCaptionPair.read(document(HEAD, events)).isEmpty());
        }
    }

    @Test
    public void requiresTheWriterTransformationIncludingBrightening() {
        for (String copyPen : List.of("fc=\"#FFFFFE\" fo=\"0\"", "fc=\"#FFFFFF\" fo=\"1\"",
                "fc=\"#FFFFFF\" fo=\"0\" et=\"3\"", "fc=\"#FFFFFF\" fo=\"0\" bc=\"#FFFFFF\"")) {
            assertTrue(DarkTextCaptionPair.read(document(
                    HEAD.replace("fc=\"#FFFFFF\" fo=\"0\"", copyPen), ORIGINAL + COPY)).isEmpty());
        }
        String differentFont = HEAD.replace("fc=\"#FFFFFF\" fo=\"0\" bo=\"0\" sz=\"43\" fs=\"3\"",
                "fc=\"#FFFFFF\" fo=\"0\" bo=\"0\" sz=\"43\" fs=\"4\"");
        assertTrue(DarkTextCaptionPair.read(document(differentFont, ORIGINAL + COPY)).isEmpty());
    }

    @Test
    public void rejectsUnexpectedNativeBoundariesOrCompetingRecords() {
        var intervals = List.of(new DarkTextCaptionPair.Interval(100, 400));
        assertEquals(Map.of(1, 0), DarkTextCaptionPair.indexes(intervals, List.of(100L, 100L), List.of(400L, 400L)));
        assertTrue(DarkTextCaptionPair.indexes(intervals, List.of(100L), List.of(400L)).isEmpty());
        assertTrue(DarkTextCaptionPair.indexes(intervals, List.of(100L, 100L), List.of(399L, 400L)).isEmpty());
        assertTrue(DarkTextCaptionPair.indexes(intervals, List.of(99L, 100L, 100L), List.of(101L, 400L, 400L)).isEmpty());
        assertTrue(DarkTextCaptionPair.indexes(intervals, List.of(100L, 100L, 101L), List.of(400L, 400L, 401L)).isEmpty());
    }
}
