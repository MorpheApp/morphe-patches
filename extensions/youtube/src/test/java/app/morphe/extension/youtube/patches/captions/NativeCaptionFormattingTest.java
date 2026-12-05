/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.NativeCaptionFormatting.*;
import static org.junit.Assert.*;

import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.Test;
import org.w3c.dom.Element;
import org.xml.sax.helpers.AttributesImpl;

import java.text.BreakIterator;
import java.util.Locale;

public class NativeCaptionFormattingTest {
    private record Styles(Integer patch_getLineColor, Integer patch_getLineOpacity,
                          WindowStyle patch_getPublisherWindowStyle) implements Style {}

    private record NativeCue(Style patch_getCaptionStyle, CharSequence patch_getOriginalCaptionVisible,
                             CharSequence patch_getOriginalCaptionFull, int rowAnchor,
                             boolean scrolling) implements Cue, StableCaptionBlocks.Cue {
        NativeCue(Style style, CharSequence visible, CharSequence full) { this(style, visible, full, 2, false); }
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
        assertEquals(Integer.valueOf(0x0000FF00),
                NativeCaptionFormatting.resolveOutlineForeground(0x00FF0000, 0xFF00FF00, defaults));
        assertEquals(Integer.valueOf(0x2800FF00),
                NativeCaptionFormatting.resolveOutlineForeground(0x28FF0000, 0x7F00FF00, defaults));
        assertEquals(Integer.valueOf(0x7F00FF00),
                NativeCaptionFormatting.resolveOutlineForeground(0xFEFF0000, 0x7F00FF00, defaults));
        assertEquals(Integer.valueOf(0xFEFF0000),
                NativeCaptionFormatting.resolveOutlineForeground(0xFEFF0000, null, defaults));
        assertNull(NativeCaptionFormatting.resolveOutlineForeground(null, 0xFF00FF00, defaults));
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
    public void authoredWindowAlphaAndBorderStepsRebindAndRestoreTheNativeStyle() {
        WindowStyle visible = readWindowStyle(attributes("wfc", "0", "wfo", "127",
                "wbt", "1", "wbc", "1122867"), null);
        WindowStyle faded = readWindowStyle(attributes("wfo", "0", "wbt", "0"), visible);
        var before = new NativeCue(new Styles(null, null, visible), "same", "same");
        var after = new NativeCue(new Styles(null, null, faded), "same", "same");

        assertEquals(0x7F000000, resolveWindowFill(visible, 0x44556677, false));
        assertEquals(0x00000000, resolveWindowFill(faded, 0x44556677, false));
        assertEquals(0x44556677, resolveWindowFill(faded, 0x44556677, true));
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
    public void legacyOutlineLeavesLeadingZeroWidthBreakOutsideTheSpan() {
        String text = " \u200bhello world";
        int start = legacyOutlineWordStart(text, 1, 7);
        assertEquals(2, start);
        assertTrue(isWholeLegacyOutlineWord(text, start, 7, BreakIterator.getLineInstance(Locale.ROOT)));
        assertEquals(3, legacyOutlineWordStart("\u200b\u200b\u200b", 0, 3));
        assertEquals(0, legacyOutlineWordStart("a\u200bb", 0, 3));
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
            applyLegacyPen(text, 0, 2, new LegacyCaptionPen.Style(null, -1, 0, offset, 0, 0, 0, 0, 300));
            assertEquals(java.util.List.of("LegacySize", offset == 0 ? "SubscriptSpan" : "SuperscriptSpan"), spans);
        }
    }

    @Test
    public void legacySizeMarkerRoundTripsAndMatchesRichScale() {
        for (int packed : new int[]{0, 1}) {
            for (int size : new int[]{0, 30, 100, 300, Integer.MAX_VALUE}) {
                var style = new LegacyCaptionPen.Style(null, 0, 3, 2, 3, 0xFFABCDEF, 1, packed, size);
                assertEquals(style, LegacyCaptionPen.parse(LegacyCaptionPen.tag(style)));
            }
        }
        assertEquals(0f, legacySizeScale(0), 0f);
        assertEquals(0.30f, legacySizeScale(30), 0f);
        assertEquals(1f, legacySizeScale(100), 0f);
        assertEquals(1.50f, legacySizeScale(300), 0f);
        var small = new LegacyCaptionPen.Style(null, -1, 0, 1, 3, 0, 0, 0, 30);
        var large = new LegacyCaptionPen.Style(null, -1, 0, 1, 3, 0, 0, 0, 300);
        assertFalse(LegacyCaptionPen.canJoinOutline(small, 5, large, 5));
        assertTrue(LegacyCaptionPen.canJoinOutline(small, 5, small, 5));
    }

    @Test
    public void androidForegroundKeepsSourceTransparencyAndUsesExactSystemRgb() {
        for (int alpha : new int[]{0, 40, 127, 254, 255}) {
            int authored = alpha << 24 | 0xCC3311;
            assertEquals(alpha << 24 | 0x43B713, CaptionForegroundStyle.resolve(authored, 0xFF43B713));
            assertEquals(Math.min(alpha, 127) << 24 | 0x43B713,
                    CaptionForegroundStyle.resolve(authored, 0x7F43B713));
            assertEquals(0x0043B713, CaptionForegroundStyle.resolve(authored, 0x0043B713));
        }
    }

    @Test
    public void captionBackgroundPreferenceDistinguishesUnsetPresetAndCustomField() {
        assertFalse(CaptionAppearanceStyle.hasDeclaredStylePreference(Integer.MIN_VALUE, false));
        assertFalse(CaptionAppearanceStyle.hasDeclaredStylePreference(Integer.MIN_VALUE, true));
        assertTrue(CaptionAppearanceStyle.hasDeclaredStylePreference(0, false));
        assertFalse(CaptionAppearanceStyle.hasDeclaredStylePreference(-1, false));
        assertTrue(CaptionAppearanceStyle.hasDeclaredStylePreference(-1, true));
    }

    @Test
    public void explicitUserWindowFillTakesPrecedenceOverPublisherFill() {
        WindowStyle publisher = readWindowStyle(attributes("wfc", "1122867", "wfo", "96", "wbt", "1"), null);
        assertEquals(0x60112233, resolveWindowFill(publisher, 0, false));
        assertEquals(0x99224466, resolveWindowFill(publisher, 0x99224466, true));
        assertEquals(0, resolveWindowFill(publisher, 0, true));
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
