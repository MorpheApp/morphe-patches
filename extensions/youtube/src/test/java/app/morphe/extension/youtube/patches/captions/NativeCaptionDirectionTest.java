/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.NativeCaptionDirection.*;
import static app.morphe.extension.youtube.patches.captions.NativeCaptionFormatting.readHorizontalGroup;
import static app.morphe.extension.youtube.patches.captions.NativeCaptionFormatting.readWindowStyle;
import static org.junit.Assert.*;

import javax.xml.parsers.SAXParserFactory;
import org.junit.Test;
import org.xml.sax.Attributes;
import org.xml.sax.helpers.AttributesImpl;
import org.xml.sax.helpers.DefaultHandler;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

public class NativeCaptionDirectionTest {
    @org.junit.BeforeClass
    public static void captionsActive() {
        CaptionsActive.overrideForTest(true, true);
    }

    @Test public void terminalSpacerConsumesNoVerticalCell() {
        String full = "日".repeat(64);
        assertEquals(64, NativeCaptionDirection.groupedUnits(full + "\u200B", java.util.List.of()).size());
        assertNull(NativeCaptionDirection.groupedUnits(full + "日", java.util.List.of()));
    }

    @Test
    public void directionsMatchWindowStylesAndKeepHorizontalNative() throws Exception {
        var modes = new HashMap<String, NativeCaptionFormatting.WindowStyle>();
        var pens = new HashMap<String, Integer>();
        try (var fixture = getClass().getResourceAsStream("/captions/text-direction.ytt")) {
            assertNotNull(fixture);
            SAXParserFactory.newInstance().newSAXParser().parse(fixture, new DefaultHandler() {
                @Override public void startElement(String uri, String local, String name, Attributes attrs) {
                    if ("ws".equals(name)) modes.put(attrs.getValue("id"), readWindowStyle(attrs, null));
                    if ("pen".equals(name)) pens.put(attrs.getValue("id"), readHorizontalGroup(attrs, 0));
                }
            });
        }
        assertEquals(Direction.ROTATED_RTL, mode(modes.get("1")));
        assertEquals(Direction.ROTATED_LTR, mode(modes.get("2")));
        assertEquals(Direction.COLUMNS_RTL, mode(modes.get("3")));
        assertEquals(Direction.COLUMNS_LTR, mode(modes.get("4")));
        assertNull(mode(modes.get("6")));
        assertNull(mode(modes.get("7")));
        assertTrue(modes.get("7").rtl());
        assertEquals(Integer.valueOf(0), modes.get("5").fillOpacity());
        assertEquals(Integer.valueOf(1), pens.get("3"));
        assertEquals(Integer.valueOf(0), pens.get("2"));
        var horizontal = new ArrayList<CharSequence>(List.of("horizontal"));
        CharSequence before = horizontal.get(0);
        NativeCaptionDirection.markSingleRow(null, horizontal, horizontal, modes.get("6"));
        assertSame(before, horizontal.get(0));
    }

    private static Direction mode(NativeCaptionFormatting.WindowStyle style) {
        return direction(style.printDirection(), style.scrollDirection());
    }

    @Test
    public void columnOrderAndRotationRespectScrollDirection() {
        assertEquals(2, direction(2, 0).columnIndex(0, 3));
        assertEquals(0, direction(2, 0).columnIndex(2, 3));
        assertEquals(0, direction(2, 1).columnIndex(0, 3));
        assertEquals(2, direction(2, 1).columnIndex(2, 3));
        assertEquals(-90, direction(3, 0).rotation());
        assertEquals(0, direction(3, 0).columnIndex(0, 2));
        assertEquals(1, direction(3, 1).columnIndex(0, 2));
        assertEquals(-90, direction(3, 1).rotation());
        assertNull(direction(2, 3));
    }

    @Test
    public void packsDigitsAndDoesNotSplitUnicodeClusters() {
        assertEquals(List.of(new Unit(0, 4, true), new Unit(4, 5, false),
                        new Unit(5, 7, true), new Unit(7, 8, false),
                        new Unit(8, 10, true), new Unit(10, 11, false)),
                groupedUnits("2019年08月25日", List.of(new Unit(0, 4, true), new Unit(5, 7, true), new Unit(8, 10, true))));
        assertEquals(List.of(new Unit(0, 2, false), new Unit(2, 4, false),
                        new Unit(4, 6, false)),
                groupedUnits("A\u0301か\u3099𠀀", List.of()));
        assertNull(groupedUnits("上\n下", List.of()));
        assertEquals(List.of(new Unit(0, 2, true), new Unit(2, 3, false)),
                groupedUnits("A8月", List.of(new Unit(0, 2, true))));
        assertNull(groupedUnits("12345年", List.of(new Unit(0, 5, true))));
        assertNull(groupedUnits("字👩‍💻", List.of()));
    }

    @Test
    public void converterPaddingDoesNotConsumeVerticalCells() {
        // ASS TextDirection.ytt inserts an unstyled ZWSP after the packed year.
        String source = "2019\u200B年08月25日";
        assertEquals(List.of(new Unit(0, 4, true), new Unit(5, 6, false),
                        new Unit(6, 8, true), new Unit(8, 9, false),
                        new Unit(9, 11, true), new Unit(11, 12, false)),
                groupedUnits(source, List.of(new Unit(0, 4, true), new Unit(6, 8, true), new Unit(9, 11, true))));
        assertNull(groupedUnits("\u200B\u200B", List.of()));
        assertNull(groupedUnits("12\u200B", List.of(new Unit(0, 3, true))));
    }

    @Test
    public void uprightPunctuationUsesExistingCellsWithoutRelaxingPackedOrClusterGuards() {
        assertEquals(List.of(new Unit(0, 1, false), new Unit(1, 2, false),
                        new Unit(2, 3, false), new Unit(3, 5, true), new Unit(5, 6, false)),
                groupedUnits("\\A、12。", List.of(new Unit(3, 5, true))));
        assertNull(groupedUnits("1-2年", List.of(new Unit(0, 3, true))));
        assertNull(groupedUnits("字👩‍💻", List.of()));
    }

    @Test
    public void sourceLineBreaksKeepPackedDigitsAndGraphemesInTheirOwnColumns() {
        String source = "2019年\nA\u0301か\u309908月";
        var lines = sourceLines(source);
        assertEquals(List.of(new Range(0, 5), new Range(6, 13)), lines);
        assertEquals(List.of(
                List.of(new Unit(0, 4, true), new Unit(4, 5, false)),
                List.of(new Unit(6, 8, false), new Unit(8, 10, false),
                        new Unit(10, 12, true), new Unit(12, 13, false))),
                groupedRows(source, lines, List.of(new Unit(0, 4, true), new Unit(10, 12, true))));
        assertNull(groupedRows(source, lines, List.of(new Unit(4, 7, true))));
        assertNull(groupedRows(source, lines, List.of(new Unit(5, 6, true))));
        assertNull(groupedRows("A".repeat(33) + "\n" + "字".repeat(32),
                List.of(new Range(0, 33), new Range(34, 66)), List.of()));
    }

    @Test
    public void rotatedFixtureHasTwoExplicitNonemptySourceLinesInBothDirections() throws Exception {
        try (var fixture = getClass().getResourceAsStream("/captions/text-direction.ytt")) {
            assertNotNull(fixture);
            var document = javax.xml.parsers.DocumentBuilderFactory.newInstance()
                    .newDocumentBuilder().parse(fixture);
            var cues = document.getElementsByTagName("p");
            var verified = new java.util.HashSet<String>();
            for (int i = 0; i < cues.getLength(); i++) {
                var cue = (org.w3c.dom.Element) cues.item(i);
                String style = cue.getAttribute("ws");
                if (!style.equals("1") && !style.equals("2")) continue;
                String text = cue.getTextContent();
                var lines = sourceLines(text);
                assertNotNull(lines);
                assertEquals(2, lines.size());
                assertEquals('\n', text.charAt(lines.get(0).end()));
                verified.add(style);
            }
            assertEquals(java.util.Set.of("1", "2"), verified);
        }
        for (String text : List.of("\n字", "字\n", "字\n\nA", "字\r\nA", "字\u2028A")) {
            assertNull(sourceLines(text));
        }
    }

    @Test
    public void completeMultilineSourceMustMatchEveryNativeSplitRow() {
        assertTrue(matchesSplitRows("日本語\n字幕", List.of("日本語", "字幕")));
        assertFalse(matchesSplitRows("日本語\n字幕", List.of("日本語", "字")));
        assertFalse(matchesSplitRows("日本語\n字幕", List.of("字幕", "日本語")));
        assertFalse(matchesSplitRows("日本語\n\n字幕", List.of("日本語", "", "字幕")));
        assertFalse(matchesSplitRows("日本語\n", List.of("日本語")));
        assertFalse(matchesSplitRows("字幕", List.of("字幕")));
    }

    @Test
    public void completeRubyAndPackedGroupsRemainIndivisibleAcrossColumns() {
        String source = "漢(かん)字\n12月";
        assertEquals(List.of(
                List.of(new Unit(0, 5, false), new Unit(5, 6, false)),
                List.of(new Unit(7, 9, true), new Unit(9, 10, false))),
                groupedRows(source, sourceLines(source),
                        List.of(new Unit(0, 5, false), new Unit(7, 9, true))));
        assertNull(groupedRows(source, sourceLines(source), List.of(new Unit(0, 8, false))));
        assertNull(groupedRows(source, sourceLines(source),
                List.of(new Unit(0, 5, false), new Unit(2, 4, true))));
    }

    @Test
    public void legacyPenAndInheritedWindowKeepDirectionMetadata() {
        var style = new LegacyCaptionPen.Style(null, 254, 0, 1, 0, 0, 0, 1);
        assertEquals(style, LegacyCaptionPen.parse(LegacyCaptionPen.tag(style)));
        var attrs = new AttributesImpl();
        attrs.addAttribute("", "pd", "pd", "CDATA", "2");
        attrs.addAttribute("", "sd", "sd", "CDATA", "1");
        var parent = readWindowStyle(attrs, null);
        assertEquals(Direction.COLUMNS_LTR, mode(readWindowStyle(new AttributesImpl(), parent)));
    }
}
