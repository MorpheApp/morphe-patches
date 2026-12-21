/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.NativeCaptionFormatting.*;
import static org.junit.Assert.*;

import android.graphics.drawable.ColorDrawable;
import android.text.style.ImageSpan;

import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.Test;
import org.w3c.dom.Element;
import org.xml.sax.helpers.AttributesImpl;

import java.text.BreakIterator;
import java.util.Locale;

public class NativeCaptionFormattingTest extends CaptionsEnabledTest {
    private static final int YELLOW_INDEX = 2;

    @Test
    public void recognizesOnlyDotDelimitedMonospaceAnimationPadding() {
        String fragment = "\u200b\u200b\u200b \u200b.\u00a0\u00a0\u00a0\u00a0ABCDE"
                + "\u00a0".repeat(21) + ".\u200b \u200b\u200b";
        assertTrue(isPaddedMonospaceFragment(fragment));
        assertTrue(isPaddedMonospaceFragment(".\u00a0\u00a0AB\u00a0\u00a0."));
        for (String ordinary : java.util.List.of("A\u00a0B", "A\u00a0\u00a0B",
                ".  ABC  .", ".\u00a0AB\u00a0\u00a0.",
                ".\u00a0\u00a0\u00a0\u00a0\u00a0.", ".\u00a0\u00a0AB\nCD\u00a0\u00a0.",
                ".\u00a0\u00a0日本語\u00a0\u00a0.", ".\u00a0\u00a0" + "A".repeat(256) + "\u00a0\u00a0.")) {
            assertFalse(ordinary, isPaddedMonospaceFragment(ordinary));
        }
    }

    private record Styles(Integer patch_getLineColor, Integer patch_getLineOpacity,
                          WindowStyle patch_getPublisherWindowStyle) implements Style {}

    private record NativeCue(Style patch_getCaptionStyle, CharSequence patch_getOriginalCaptionVisible,
                             CharSequence patch_getOriginalCaptionFull, int rowAnchor,
                             boolean scrolling, int publisherHorizontalPercent) implements Cue, StableCaptionBlocks.Cue {
        NativeCue(Style style, CharSequence visible, CharSequence full, int rowAnchor, boolean scrolling) {
            this(style, visible, full, rowAnchor, scrolling, -1);
        }
        NativeCue(Style style, CharSequence visible, CharSequence full) { this(style, visible, full, 2, false); }
        @Override public boolean patch_hasPublisherPlacement() { return publisherHorizontalPercent >= 0; }
        @Override public int patch_getPublisherHorizontalPercent() { return publisherHorizontalPercent; }
        NativeCue(Style style) { this(style, "", ""); }
        @Override public boolean patch_hasSameWindowRowPlacement(Object other) {
            return other instanceof NativeCue cue && (cue.rowAnchor & 7) == (rowAnchor & 7)
                    && cue.scrolling == scrolling;
        }
        @Override public int patch_getCaptionId() { return 0; }
        @Override public boolean patch_isCaptionVisible() { return true; }
        @Override public StableCaptionBlocks.Frame patch_getBlockFrame() { return null; }
        @Override public Object patch_copyBlockFrame(StableCaptionBlocks.Frame frame) {
            throw new UnsupportedOperationException();
        }
    }

    private static Window showing(Object cue) {
        return new Window() {
            @Override public Object patch_getStyledCue() { return cue; }
            @Override public int patch_getUserLineColor() { return 0; }
            @Override public int patch_getUserWindowColor() { return 0; }
            @Override public void patch_setUserWindowColor(int color) {}
        };
    }

    @Test
    public void richOutlineForegroundKeepsSourceAlphaAndHonorsExplicitUserColor() {
        var defaults = CaptionAppearanceStyle.DEFAULT;
        var profile = defaults.with(CaptionAppearanceStyle.Field.TEXT_OPACITY, 5);
        assertEquals(Integer.valueOf(0x00FF0000), resolveOutlineForeground(0x00FF0000, profile));
        assertEquals(Integer.valueOf(0x28FF0000), resolveOutlineForeground(0x28FF0000, profile));
        assertEquals(Integer.valueOf(0x80FF0000), resolveOutlineForeground(0xFEFF0000, profile));
        assertEquals(Integer.valueOf(0xFEFF0000), resolveOutlineForeground(0xFEFF0000, defaults));
        assertNull(resolveOutlineForeground(null, profile));
    }

    @Test
    public void publisherOutlineKeepsItsOwnFillUnlessTheViewerOverridesIt() {
        var nativeSpan = new ImageSpan(new ColorDrawable());
        var outline = new LegacyOutline(nativeSpan, 0x80FF0000, 255);
        var background = CaptionAppearanceStyle.DEFAULT.with(CaptionAppearanceStyle.Field.LINE_OPACITY, 0);
        assertSame(outline, outline.withAppearance(background));
        assertSame(outline, outline.withAppearance(background.with(CaptionAppearanceStyle.Field.TEXT_OPACITY,
                CaptionAppearanceStyle.Field.TEXT_OPACITY.max)));

        var yellow = background.with(CaptionAppearanceStyle.Field.TEXT_COLOR, YELLOW_INDEX);
        var recolored = outline.withAppearance(yellow);
        assertNotSame(outline, recolored);
        assertSame(recolored, recolored.withAppearance(yellow));
        var hidden = new LegacyOutline(nativeSpan, 0x00FF0000, 0);
        assertSame(hidden, hidden.withAppearance(yellow));
    }

    @Test
    public void equalTextRebindsOnAuthoredStyleChangesAndResets() {
        Cue defaultStyle = new NativeCue(null);
        Cue color = new NativeCue(new Styles(0xB08D2743, null, null));
        Cue sameColor = new NativeCue(new Styles(0xB08D2743, null, null));
        Cue alpha = new NativeCue(new Styles(null, 72, null));
        WindowStyle left = readWindowStyle(attributes("ju", "0", "wfo", "160"), null);
        Cue window = new NativeCue(new Styles(null, null, left));

        assertFalse(canReuseCue(true, showing(defaultStyle), color));
        assertTrue(canReuseCue(true, showing(color), sameColor));
        assertFalse(canReuseCue(true, showing(color), alpha));
        assertFalse(canReuseCue(true, showing(alpha), defaultStyle));
        assertFalse(canReuseCue(true, showing(defaultStyle), window));
        assertFalse(canReuseCue(false, showing(color), sameColor));
        assertEquals(0xB08D2743, resolveLineBackground(0xCC151515, color));
        assertEquals(0x48151515, resolveLineBackground(0xCC151515, alpha));
        assertEquals(0xCC151515, resolveLineBackground(0xCC151515, defaultStyle));
    }

    @Test
    public void timedCueRebindsWhenItsReservedTextChanges() throws Exception {
        try (var source = getClass().getResourceAsStream("/captions/karaoke-timed-excerpt.ytt")) {
            var document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(source);
            Element paragraph = (Element) document.getElementsByTagName("p").item(0);
            var segments = paragraph.getElementsByTagName("s");
            long start = Long.parseLong(paragraph.getAttribute("t"));
            long reveal = start + Long.parseLong(((Element) segments.item(2)).getAttribute("t"));
            assertEquals(1151L, reveal);
            long end = start + Long.parseLong(paragraph.getAttribute("d"));

            String before = revealText(paragraph, reveal - 1);
            String after = revealText(paragraph, reveal);
            String full = paragraph.getTextContent();
            assertTrue(after.equals(before + "rora"));
            assertEquals(full, revealText(paragraph, end - 1));
            assertEquals("", revealText(paragraph, end));
            Cue early = new NativeCue(null, before, full);
            Cue late = new NativeCue(null, after, full);
            assertFalse(canReuseCue(before.equals(after), showing(early), late));
            assertFalse(canReuseCue(after.equals(before), showing(late), early)); // Seek backwards.
            assertTrue(canReuseCue(true, showing(early), new NativeCue(null, before, full)));
            assertFalse(canReuseCue(true, showing(early), new NativeCue(null, before, before)));
            assertFalse(canReuseCue(true, showing(new NativeCue(null, before, before)), early));
            assertFalse(canReuseCue(true, showing(early), new NativeCue(null, before, full.replace("rora", "rola"))));
        }
    }

    // Model span-sensitive CharSequence equality without calling Android framework stubs in JVM tests.
    private record StyledMeasurementText(String text, int style) implements CharSequence {
        @Override public int length() { return text.length(); }
        @Override public char charAt(int index) { return text.charAt(index); }
        @Override public CharSequence subSequence(int start, int end) {
            return new StyledMeasurementText(text.substring(start, end), style);
        }
        @Override public String toString() { return text; }
    }

    @Test
    public void equalLengthReservedStyleChangesRebindInBothDirections() {
        var visible = new StyledMeasurementText("same", 100);
        var before = new NativeCue(null, visible, new StyledMeasurementText("same", 100));
        var after = new NativeCue(null, visible, new StyledMeasurementText("same", 300));
        assertEquals(before.patch_getOriginalCaptionFull().length(), after.patch_getOriginalCaptionFull().length());
        assertEquals(before.patch_getOriginalCaptionFull().toString(), after.patch_getOriginalCaptionFull().toString());
        assertFalse(canReuseCue(true, showing(before), after));
        assertFalse(canReuseCue(true, showing(after), before));
        assertTrue(canReuseCue(true, showing(after),
                new NativeCue(null, visible, new StyledMeasurementText("same", 300))));
        assertTrue(canReuseCue(true, showing(after), after));
    }

    @Test
    public void steppedKaraokePreservesTextAndOpacityWhileMovingTheColorBoundary() throws Exception {
        try (var source = getClass().getResourceAsStream("/captions/karaoke-timed-excerpt.ytt")) {
            assertNotNull(source);
            var document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(source);
            var paragraphs = document.getElementsByTagName("p");
            Element before = (Element) paragraphs.item(1);
            Element after = (Element) paragraphs.item(2);
            long boundary = Long.parseLong(after.getAttribute("t"));
            assertEquals(1151L, boundary);
            assertEquals(boundary, Long.parseLong(before.getAttribute("t"))
                    + Long.parseLong(before.getAttribute("d")));
            assertEquals("6", before.getAttribute("wp"));
            assertEquals(before.getAttribute("wp"), after.getAttribute("wp"));
            assertEquals(revealText(before, boundary - 1), revealText(after, boundary));
            assertEquals("", revealText(before, boundary));

            Element firstHighlight = (Element) before.getElementsByTagName("s").item(1);
            Element nextHighlight = (Element) after.getElementsByTagName("s").item(1);
            assertTrue(firstHighlight.getTextContent().endsWith("Gl"));
            assertTrue(nextHighlight.getTextContent().endsWith("Glow "));
            assertEquals("3", firstHighlight.getAttribute("p"));
            assertEquals("3", nextHighlight.getAttribute("p"));
            assertEquals("5", ((Element) after.getElementsByTagName("s").item(2)).getAttribute("p"));
            var pens = document.getElementsByTagName("pen");
            Element highlight = (Element) pens.item(1);
            Element pending = (Element) pens.item(3);
            assertEquals("3", highlight.getAttribute("id"));
            assertEquals("5", pending.getAttribute("id"));
            assertEquals("#FEFEFE", highlight.getAttribute("fc"));
            assertEquals("#C0C0C0", pending.getAttribute("fc"));
            assertEquals("254", highlight.getAttribute("fo"));
            assertEquals(highlight.getAttribute("fo"), pending.getAttribute("fo"));
        }
    }

    // Sample the original markup at the fixture's boundary. In production YouTube supplies
    // the visible and full strings from its native sampler.
    private static String revealText(Element paragraph, long mediaTime) {
        long start = Long.parseLong(paragraph.getAttribute("t"));
        if (mediaTime < start || mediaTime >= start + Long.parseLong(paragraph.getAttribute("d"))) return "";
        var text = new StringBuilder();
        for (var node = paragraph.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element segment && segment.hasAttribute("t")
                    && mediaTime < start + Long.parseLong(segment.getAttribute("t"))) break;
            text.append(node.getTextContent());
        }
        return text.toString();
    }

    @Test
    public void untimedCaptionStillReusesTheNativePresentation() {
        var cue = new NativeCue(null, "horizontal", "horizontal");
        assertTrue(canReuseCue(true, showing(cue), new NativeCue(null, "horizontal", "horizontal")));
    }

    @Test
    public void authoredAnimationStepsKeepTheirSourceBoundariesAndPenAttributes() throws Exception {
        for (String name : new String[]{"Move", "Shake", "Fade", "Transform"}) {
            try (var input = getClass().getResourceAsStream("/captions/animation/" + name + ".ytt")) {
                assertNotNull(name, input);
                var document = CaptionXml.read(input.readAllBytes());
                assertNotNull(name, document);
                var paragraphs = document.getElementsByTagName("p");
                for (int i = 0; i < paragraphs.getLength(); i += 2) {
                    Element before = (Element) paragraphs.item(i);
                    Element after = (Element) paragraphs.item(i + 1);
                    long boundary = Long.parseLong(after.getAttribute("t"));
                    assertEquals(name, boundary, Long.parseLong(before.getAttribute("t"))
                            + Long.parseLong(before.getAttribute("d")));
                    assertEquals(name, before.getTextContent(), after.getTextContent());
                    assertEquals(name, before.getAttribute("ws"), after.getAttribute("ws"));
                    assertEquals(name, before.getTextContent(), revealText(before, boundary - 1));
                    assertEquals(name, "", revealText(before, boundary));
                    assertEquals(name, after.getTextContent(), revealText(after, boundary));

                    var first = (Element) before.getElementsByTagName("s").item(1);
                    var next = (Element) after.getElementsByTagName("s").item(1);
                    boolean move = name.equals("Move") || name.equals("Shake");
                    if (move) {
                        assertEquals(name, 117L, boundary);
                        assertNotEquals(name, before.getAttribute("wp"), after.getAttribute("wp"));
                        assertEquals(name, first.getAttribute("p"), next.getAttribute("p"));
                    } else {
                        assertEquals(name, before.getAttribute("wp"), after.getAttribute("wp"));
                        assertNotEquals(name, first.getAttribute("p"), next.getAttribute("p"));
                        String attribute = name.equals("Fade") ? "fo" : i == 0 ? "fc" : "sz";
                        assertEquals(name, name.equals("Fade") ? 117L : i == 0 ? 50L : 10127L, boundary);
                        assertEquals(name, name.equals("Fade") ? "21" : i == 0 ? "#FEFEFE" : "114",
                                penAttribute(document.getDocumentElement(), first, attribute));
                        assertEquals(name, name.equals("Fade") ? "38" : i == 0 ? "#FFFBFB" : "124",
                                penAttribute(document.getDocumentElement(), next, attribute));
                    }
                }
            }
        }
    }

    private static String penAttribute(Element document, Element segment, String attribute) {
        var pens = document.getElementsByTagName("pen");
        for (int i = 0; i < pens.getLength(); i++) {
            Element pen = (Element) pens.item(i);
            if (pen.getAttribute("id").equals(segment.getAttribute("p"))) return pen.getAttribute(attribute);
        }
        throw new AssertionError("Missing pen " + segment.getAttribute("p"));
    }

    @Test
    public void identicalTextRebindsAtNativeRowPlacementBoundariesInEitherDirection() {
        var centered = new NativeCue(null, "same", "same", 2, false);
        var translatedVertically = new NativeCue(null, "same", "same", 34, false);
        var right = new NativeCue(null, "same", "same", 4, false);
        var scrolling = new NativeCue(null, "same", "same", 2, true);

        assertTrue(canReuseCue(true, showing(centered), translatedVertically));
        assertFalse(canReuseCue(true, showing(centered), right));
        assertFalse(canReuseCue(true, showing(right), centered));
        assertFalse(canReuseCue(true, showing(centered), scrolling));
        assertFalse(canReuseCue(true, showing(scrolling), centered));
    }

    @Test
    public void authoredHorizontalAnchorChangesRebindTheNativeWidthInBothDirections() {
        var before = new NativeCue(null, "same", "same", 34, false, 9);
        var after = new NativeCue(null, "same", "same", 34, false, 23);
        var same = new NativeCue(null, "same", "same", 34, false, 9);

        assertFalse(canReuseCue(true, showing(before), after));
        assertFalse(canReuseCue(true, showing(after), before));
        assertTrue(canReuseCue(true, showing(before), same));
    }

    @Test
    public void authoredWindowAlphaAndBorderStepsRebindAndRestoreTheNativeStyle() {
        WindowStyle visible = readWindowStyle(attributes("wfc", "0", "wfo", "127",
                "wbt", "1", "wbc", "1122867"), null);
        WindowStyle faded = readWindowStyle(attributes("wfo", "0", "wbt", "0"), visible);
        var before = new NativeCue(new Styles(null, null, visible), "same", "same");
        var after = new NativeCue(new Styles(null, null, faded), "same", "same");

        assertEquals(0x7F000000, resolveWindowFill(visible, 0x44556677));
        assertEquals(0x00000000, resolveWindowFill(faded, 0x44556677));
        assertFalse(canReuseCue(true, showing(before), after));
        assertFalse(canReuseCue(true, showing(after), before));
        for (int type = 2; type <= 7; type++) {
            assertEquals(faded, readWindowStyle(attributes("wfo", "0", "wbt", Integer.toString(type)), visible));
        }
    }

    @Test
    public void readsExplicitWindowAttributesAndKeepsInheritedValues() {
        assertNull(readWindowStyle(attributes(), null));
        WindowStyle inherited = readWindowStyle(attributes(
                "ju", "1", "pd", "1", "wfc", "1122867", "wfo", "96", "wbt", "1", "wbc", "16711935"), null);
        WindowStyle override = readWindowStyle(attributes("ju", "0", "pd", "0", "wfo", "0"), inherited);
        assertEquals(new WindowStyle(1, true, 0x112233, 96, 1, 0xFF00FF), inherited);
        assertEquals(new WindowStyle(0, false, 0x112233, 0, 1, 0xFF00FF), override);
        assertEquals(3, rowAlignment(inherited));
        assertEquals(1, rowAlignment(override));
        assertEquals(2, rowAlignment(readWindowStyle(attributes("ju", "2"), null)));
        assertEquals(0, rowAlignment(readWindowStyle(attributes("pd", "2"), null)));
        assertNull(readWindowStyle(attributes("ju", "9", "wfc", "-1", "wfo", "256", "wbt", "7"), null));
    }

    @Test
    public void resolvesDefaultAndExplicitPublisherEdgeAlphaSeparately() {
        for (int opacity : new int[]{0, 1, 40, 127, 254, 255}) {
            assertEquals((opacity << 24) | 0x222222, publisherEdgeColor(null, opacity));
            assertEquals((opacity == 0 ? 0 : 0xFF000000) | 0x123456,
                    publisherEdgeColor(0x123456, opacity));
            for (int edge = 1; edge <= 4; edge++) {
                String type = Integer.toString(edge), alpha = Integer.toString(opacity);
                assertEquals(String.format(Locale.ROOT, "#%08X", (opacity << 24) | 0x222222),
                        readPublisherEdgeColor(attributes("et", type, "fo", alpha)));
                assertEquals(String.format(Locale.ROOT, "#%08X",
                                (opacity == 0 ? 0 : 0xFF000000) | 0x123456),
                        readPublisherEdgeColor(attributes("et", type, "ec", "#123456", "fo", alpha)));
            }
        }
        assertEquals("#FF222222", readPublisherEdgeColor(attributes("et", "1")));
        assertEquals("#FF000000", readPublisherEdgeColor(attributes("et", "3", "ec", "#000000", "fo", "127")));
        assertNull(readPublisherEdgeColor(attributes("et", "0", "ec", "#000000")));
        assertNull(readPublisherEdgeColor(attributes("et", "5")));
        assertNull(readPublisherEdgeColor(attributes("et", "4", "ec", "#GGGGGG")));
        assertNull(readPublisherEdgeColor(attributes("et", "4", "fo", "256")));
        assertNull(readPublisherEdgeColor(attributes("et", "4", "fo", "-1")));
        assertNull(readPublisherEdgeColor(attributes("et", "4", "p", "2")));
    }

    @Test
    public void legacyTagsKeepResolvedEdgeAlphaWithoutLosingOtherStyleFields() {
        for (int edge = 1; edge <= 4; edge++) {
            for (int packed = 0; packed <= 1; packed++) {
                for (int size : new int[]{30, 100, 300}) {
                    var resolved = new LegacyCaptionPen.Style(null, 127, 3, 2, edge,
                            0x7F222222, 1, packed, size, true);
                    var nativeStyle = new LegacyCaptionPen.Style(null, 127, 3, 2, edge,
                            0x7F222222, 1, packed, size, false);
                    assertEquals(resolved, LegacyCaptionPen.parse(LegacyCaptionPen.tag(resolved)));
                    assertEquals(nativeStyle, LegacyCaptionPen.parse(LegacyCaptionPen.tag(nativeStyle)));
                    assertNotEquals(LegacyCaptionPen.tag(resolved), LegacyCaptionPen.tag(nativeStyle));
                    assertFalse(LegacyCaptionPen.canJoinOutline(resolved, 4, nativeStyle, 4));
                }
            }
        }
    }

    @Test
    public void readsHexWindowColorsWithoutLosingInheritance() {
        WindowStyle base = readWindowStyle(attributes("wfc", "#123aBC", "wfo", "127",
                "wbt", "1", "wbc", "#000000"), null);
        assertEquals(Integer.valueOf(0x123ABC), base.fillColor());
        assertEquals(Integer.valueOf(0), base.borderColor());
        assertEquals(0x7F123ABC, resolveWindowFill(base, 0));
        for (String invalid : new String[] {"#abc", "#+12345", "#12345678", "#GG1234", "-1"}) {
            WindowStyle inherited = readWindowStyle(attributes("wfc", invalid, "wbc", invalid), base);
            assertEquals(base.fillColor(), inherited.fillColor());
            assertEquals(base.borderColor(), inherited.borderColor());
        }
        assertNull(readWindowStyle(attributes("wfc", "#invalid"), null));
        WindowStyle override = readWindowStyle(attributes("wfc", "#000000", "wfo", "0"), base);
        assertEquals(0, resolveWindowFill(override, 0));
        assertEquals(Integer.valueOf(0x123ABC), readWindowStyle(
                attributes("wfc", "1194684"), null).fillColor());
    }

    @Test
    public void authoredJustificationUsesPhysicalSidesInBothDirections() {
        var center = android.text.Layout.Alignment.ALIGN_CENTER;
        var normal = android.text.Layout.Alignment.ALIGN_NORMAL;
        var opposite = android.text.Layout.Alignment.ALIGN_OPPOSITE;
        assertEquals(normal, publisherLayoutAlignment(readWindowStyle(attributes("ju", "0"), null), center));
        assertEquals(opposite, publisherLayoutAlignment(readWindowStyle(attributes("ju", "1"), null), center));
        assertEquals(opposite, publisherLayoutAlignment(readWindowStyle(attributes("ju", "0", "pd", "1"), null), center));
        assertEquals(normal, publisherLayoutAlignment(readWindowStyle(attributes("ju", "1", "pd", "1"), null), center));
        assertEquals(center, publisherLayoutAlignment(readWindowStyle(attributes("ju", "2"), null), normal));
        assertEquals(opposite, publisherLayoutAlignment(readWindowStyle(attributes("pd", "1"), null), opposite));
    }

    @Test
    public void legacyRestorePreservesPlainCharSequences() {
        String immutable = "Unstyled captions";
        CharSequence mutable = new StringBuilder(immutable);
        assertSame(immutable, LegacyCaptionPen.restore(immutable));
        assertSame(mutable, LegacyCaptionPen.restore(mutable));
    }

    @Test
    public void legacyEmphasisClosesTagsInReverseOrder() {
        assertEquals("<b><u>", legacyEmphasis(true, true, false));
        assertEquals("</u></b>", legacyEmphasis(true, true, true));
        assertEquals("", legacyEmphasis(false, false, false));
        assertEquals("</u>", legacyEmphasis(false, true, true));
    }

    @Test
    public void legacyPenMarkupPreservesForegroundOpacityAndOtherStyles() {
        for (LegacyCaptionPen.Style style : new LegacyCaptionPen.Style[]{
                new LegacyCaptionPen.Style(null, -1, 2, 0, 0, 0, 0),
                new LegacyCaptionPen.Style(new SegmentBackground(-1, 0), 0, 0, 1, 0, 0, 0),
                new LegacyCaptionPen.Style(new SegmentBackground(0x123456, -1),
                        128, 7, 2, 4, 0x80445566, 0)}) {
            String tag = LegacyCaptionPen.tag(style);
            assertEquals(style, LegacyCaptionPen.parse(tag));
            assertNull(LegacyCaptionPen.parse(tag + "0"));
        }
        assertNull(LegacyCaptionPen.parse("font"));
        assertEquals(0, readLegacyForegroundOpacity(attributes()));
        assertEquals(1, readLegacyForegroundOpacity(attributes("fo", "0")));
        assertEquals(256, readLegacyForegroundOpacity(attributes("fo", "255")));
        assertEquals(0, readLegacyForegroundOpacity(attributes("fo", "256")));
    }

    @Test
    public void onlyEquivalentAdjacentOutlinePensCanFormAnUnbrokenWord() {
        for (int offset : new int[]{0, 1, 2}) {
            var outline = new LegacyCaptionPen.Style(null, 128, 2, offset, 3, 0x80556677, 0);
            var adjacent = LegacyCaptionPen.parse(LegacyCaptionPen.tag(outline));
            assertTrue(LegacyCaptionPen.canJoinOutline(outline, 2, adjacent, 2));
            assertFalse(LegacyCaptionPen.canJoinOutline(outline, 2, adjacent, 3));
            assertFalse(LegacyCaptionPen.canJoinOutline(outline, 2, adjacent, 1));
            assertFalse(LegacyCaptionPen.canJoinOutline(outline, 2,
                    new LegacyCaptionPen.Style(null, 128, 2, (offset + 1) % 3, 3, 0x80556677, 0), 2));
            assertFalse(LegacyCaptionPen.canJoinOutline(outline, 2,
                    new LegacyCaptionPen.Style(null, 0, 2, offset, 3, 0x80556677, 0), 2));
            assertFalse(LegacyCaptionPen.canJoinOutline(outline, 2,
                    new LegacyCaptionPen.Style(null, 128, 2, offset, 3, 0x80556688, 0), 2));
            // Shadows and bevel remain character spans even when the adjacent pen is identical.
            for (int edge : new int[]{1, 2, 4}) {
                var other = new LegacyCaptionPen.Style(null, 128, 2, offset, edge, 0x80556677, 0);
                assertFalse(LegacyCaptionPen.canJoinOutline(outline, 2, other, 2));
                assertFalse(LegacyCaptionPen.canJoinOutline(other, 2, other, 2));
            }
        }
    }

    @Test
    public void legacyOutlineNeedsAWholeWordWithCompatibleDirection() {
        var breaks = BreakIterator.getLineInstance(Locale.ROOT);
        assertTrue(isWholeLegacyOutlineWord("x AβЖ2\ny", 2, 6, breaks));
        assertFalse(isWholeLegacyOutlineWord("x AβЖ2\ny", 2, 4, breaks));
        assertFalse(isWholeLegacyOutlineWord("x AβЖ2\ny", 4, 6, breaks));
        assertFalse(isWholeLegacyOutlineWord("x Aא2\ny", 2, 5, breaks));
        assertFalse(isWholeLegacyOutlineWord("x A\u2067B\u2069\ny", 2, 6, breaks));
        assertFalse(isWholeLegacyOutlineWord("x A東京\ny", 2, 5, breaks));
    }

    @Test
    public void directionalOutlineDoesNotRequireHorizontalWordBoundaries() {
        assertTrue(isSafeLegacyOutlineRun("日本語", 0, 3));
        assertTrue(isSafeLegacyOutlineRun("A東京", 1, 3));
        assertFalse(isWholeLegacyOutlineWord("A東京", 1, 3, BreakIterator.getLineInstance(Locale.ROOT)));
        assertFalse(isSafeLegacyOutlineRun("Aא2", 0, 3));
        assertFalse(isSafeLegacyOutlineRun("A\u2067B\u2069", 0, 4));
    }

    @Test
    public void legacyOutlineKeepsZeroWidthBreaksOutsideTheWords() {
        String text = " \u200bhello\u200bworld\u200b \u200b";
        var breaks = BreakIterator.getLineInstance(Locale.ROOT);
        assertTrue(isWholeLegacyOutlineWord("like Minecraft,\u200b \u200b", 5, 15, breaks));
        assertFalse(isWholeLegacyOutlineWord("like Minecraft,\u200b \u200b", 5, 14, breaks));
        var words = OUTLINE_WORDS.matcher(text);
        for (String word : new String[]{"hello", "world"}) {
            assertTrue(words.find());
            assertEquals(word, words.group());
            assertTrue(isWholeLegacyOutlineWord(text, words.start(), words.end(), breaks));
        }
        assertFalse(words.find());
        assertFalse(isWholeLegacyOutlineWord("x \u200bA東京\ny", 3, 6,
                BreakIterator.getLineInstance(Locale.ROOT)));
    }

    @Test
    public void segmentBackgroundKeepsExplicitTransparencyAndInheritedColor() {
        SegmentBackground red = readSegmentBackground(attributes("bc", "#FF0000", "bo", "128"), null);
        SegmentBackground inherited = readSegmentBackground(attributes("bo", "64"), red);
        SegmentBackground clear = readSegmentBackground(attributes("bo", "0"), inherited);
        SegmentBackground alphaOnly = readSegmentBackground(attributes("bo", "80"), null);
        int defaultColor = 0xFF151515;

        assertEquals(0x80FF0000, red.resolve(defaultColor));
        assertEquals(0x40FF0000, inherited.resolve(defaultColor));
        assertEquals(0x00FF0000, clear.resolve(defaultColor));
        assertEquals(0x50151515, alphaOnly.resolve(defaultColor));
        assertEquals(0xFF0000FF, readSegmentBackground(attributes("bc", "#0000FF"), null).resolve(defaultColor));
        assertSame(red, readSegmentBackground(attributes("bc", "bogus", "bo", "256"), red));
        assertNull(readSegmentBackground(attributes(), null));
    }

    @Test
    public void explicitDefaultCoordinatesStillBelongToPublisher() {
        assertFalse(readPublisherPlacement(attributes("id", "1"), false));
        assertTrue(readPublisherPlacement(attributes("ap", "7", "ah", "50", "av", "95"), false));
        assertTrue(readPublisherPlacement(attributes("id", "2"), true));
        assertFalse(readPublisherPlacement(attributes("ah", "101", "ap", "9", "av", "-1"), false));
    }

    @Test
    public void legacyRelativeSizePrecedesScriptBaselineMeasurement() {
        var spans = new java.util.ArrayList<String>();
        var text = (android.text.Spannable) java.lang.reflect.Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{android.text.Spannable.class},
                (proxy, method, args) -> {
                    assertEquals("setSpan", method.getName());
                    spans.add(args[0].getClass().getSimpleName());
                    return null;
                });
        for (int offset : new int[]{0, 2}) {
            spans.clear();
            applyLegacyPen(text, 0, 2, new LegacyCaptionPen.Style(null, -1, 0, offset, 0, 0, 0, 0, 300, false));
            assertEquals(java.util.List.of("LegacySize", offset == 0 ? "SubscriptSpan" : "SuperscriptSpan"), spans);
        }
    }

    @Test
    public void publisherSmallSizesMatchWebWithoutChangingNormalOrLargeText() {
        assertEquals(0.75f, publisherSizeScale(0), 0f);
        assertEquals(0.8f, publisherSizeScale(20), 0f);
        assertEquals(54f, 67.5f * publisherSizeScale(20), 0f);
        assertEquals(0.825f, publisherSizeScale(30), 0.000001f);
        assertEquals(0.9975f, publisherSizeScale(99), 0.000001f);
        assertEquals(1f, publisherSizeScale(100), 0f);
        assertEquals(1.2f, publisherSizeScale(180), 0f);
        assertEquals(1.5f, publisherSizeScale(300), 0f);
    }

    @Test
    public void legacySizeMarkerRoundTripsAndMatchesWebScale() {
        for (int packed : new int[]{0, 1}) {
            for (int size : new int[]{0, 30, 100, 300, Integer.MAX_VALUE}) {
                var style = new LegacyCaptionPen.Style(null, 0, 3, 2, 3, 0xFFABCDEF, 1, packed, size, false);
                assertEquals(style, LegacyCaptionPen.parse(LegacyCaptionPen.tag(style)));
            }
        }
        assertEquals(0.75f, publisherSizeScale(0), 0f);
        assertEquals(0.825f, publisherSizeScale(30), 0f);
        assertEquals(1f, publisherSizeScale(100), 0f);
        assertEquals(1.50f, publisherSizeScale(300), 0f);
        var small = new LegacyCaptionPen.Style(null, -1, 0, 1, 3, 0, 0, 0, 30, false);
        var large = new LegacyCaptionPen.Style(null, -1, 0, 1, 3, 0, 0, 0, 300, false);
        assertFalse(LegacyCaptionPen.canJoinOutline(small, 5, large, 5));
        assertTrue(LegacyCaptionPen.canJoinOutline(small, 5, small, 5));
    }

    @Test
    public void profileForegroundKeepsSourceTransparencyAndUsesRequestedRgb() {
        for (int alpha : new int[]{0, 40, 127, 254, 255}) {
            int authored = alpha << 24 | 0xCC3311;
            assertEquals(alpha << 24 | 0x43B713, CaptionAppearanceStyle.preserveTransparency(authored, 0xFF43B713));
            assertEquals(Math.min(alpha, 127) << 24 | 0x43B713,
                    CaptionAppearanceStyle.preserveTransparency(authored, 0x7F43B713));
            assertEquals(0x0043B713, CaptionAppearanceStyle.preserveTransparency(authored, 0x0043B713));
        }
    }


    @Test
    public void opacityAloneCannotExposeHiddenRgbOrOverrideAnExplicitFill() {
        WindowStyle opacity = readWindowStyle(attributes("wfo", "254"), null);
        assertEquals(0xFE000000, resolveWindowFill(opacity, 0x000000FF));
        assertEquals(0xFE112233, resolveWindowFill(opacity, 0x80112233));
        WindowStyle blue = readWindowStyle(attributes("wfc", "#0000FF", "wfo", "0"), null);
        WindowStyle reveal = readWindowStyle(attributes("wfo", "254"), blue);
        assertEquals(0xFE0000FF, resolveWindowFill(reveal, 0x000000FF));
    }

    @Test
    public void changingOnlyOpacityKeepsExplicitTransparentPublisherColors() {
        final int halfOpacity = 5;
        var profile = CaptionAppearanceStyle.DEFAULT
                .with(CaptionAppearanceStyle.Field.LINE_OPACITY, halfOpacity)
                .with(CaptionAppearanceStyle.Field.WINDOW_OPACITY, halfOpacity);
        var red = readSegmentBackground(attributes("bc", "#FF0000", "bo", "0"), null);
        var window = readWindowStyle(attributes("wfc", "#FF0000", "wfo", "0"), null);
        assertEquals(0x80FF0000, red.resolve(0, profile));
        assertEquals(0x80FF0000, resolveWindowFill(window, 0, profile));
        assertEquals(0x80FFFF00, red.resolve(0, profile.with(CaptionAppearanceStyle.Field.LINE_COLOR, YELLOW_INDEX)));
        assertEquals(0x00FF0000, red.resolve(0, CaptionAppearanceStyle.DEFAULT));

        var inherited = readSegmentBackground(attributes("bo", "0"), null);
        assertEquals(0x80000000, inherited.resolve(0x000000FF, profile));
        assertEquals(0x80000000, profile.windowColor(0x000000FF));
    }

    @Test
    public void backgroundsNeverPromoteUndeclaredTransparentRgb() {
        var random = new java.util.Random(45763354L);
        for (int i = 1; i <= 255; i++) {
            int hidden = 1 + random.nextInt(0xFFFFFF);
            int visible = hidden | 0x01000000;
            var alpha = new NativeCue(new Styles(null, i, null));
            int paint = hidden | (i << 24);
            assertEquals(i << 24, resolveLineBackground(hidden, alpha));
            assertEquals(i << 24, correctSolidLine(paint, hidden, alpha));
            assertEquals(paint, correctSolidLine(paint, hidden, new NativeCue(new Styles(paint, i, null))));
            assertEquals(paint, correctSolidLine(paint, hidden, new NativeCue(new Styles(null, i - 1, null))));
            assertEquals(i << 24, new SegmentBackground(-1, i).resolve(hidden));
            assertEquals(i << 24 | hidden, new SegmentBackground(hidden, i).resolve(0));
            assertEquals(i << 24 | hidden, resolveLineBackground(visible, alpha));
            var style = CaptionAppearanceStyle.DEFAULT.with(CaptionAppearanceStyle.Field.WINDOW_OPACITY, 5);
            assertEquals(0x80000000, style.windowColor(hidden));
            assertEquals(0x80000000 | hidden, style.windowColor(visible));
            assertEquals(hidden, style.foregroundColor(hidden));
        }
    }

    @Test
    public void explicitUserWindowFillTakesPrecedenceOverPublisherFill() {
        WindowStyle publisher = readWindowStyle(attributes("wfc", "1122867", "wfo", "96", "wbt", "1"), null);
        int authored = resolveWindowFill(publisher, 0);
        assertEquals(0x60112233, authored);
        var transparent = CaptionAppearanceStyle.DEFAULT.with(CaptionAppearanceStyle.Field.WINDOW_OPACITY, 0);
        assertEquals(0x00112233, transparent.windowColor(authored));
    }

    @Test
    public void unsupportedWindowBordersKeepFillAndSuppressTheInheritedStroke() {
        WindowStyle inherited = readWindowStyle(attributes(
                "wbt", "1", "wbc", "2814700", "wfc", "13379691", "wfo", "96"), null);
        WindowStyle noBorder = readWindowStyle(attributes("wbt", "0"), inherited);

        assertEquals(1, inherited.border());
        assertEquals(0, noBorder.border());
        assertEquals(inherited.fillColor(), noBorder.fillColor());
        assertEquals(inherited.fillOpacity(), noBorder.fillOpacity());
        assertEquals(inherited, readWindowStyle(attributes(), inherited));
        for (String type : new String[]{"2", "3", "4", "5", "6", "7", "2147483647"}) {
            assertNull(type, readWindowStyle(attributes("wbt", type), null));
            assertEquals(type, noBorder, readWindowStyle(attributes("wbt", type), inherited));
        }
    }

    private static AttributesImpl attributes(String... values) {
        AttributesImpl attrs = new AttributesImpl();
        for (int i = 0; i < values.length; i += 2) {
            String name = values[i];
            attrs.addAttribute("", name, name, "CDATA", values[i + 1]);
        }
        return attrs;
    }
}
