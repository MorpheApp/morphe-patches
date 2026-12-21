/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */
package app.morphe.extension.youtube.patches.captions;

import org.junit.Test;
import org.w3c.dom.Element;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.Assert.*;

public class PublisherCaptionLayersTest {
    private static final String HEAD = """
            <timedtext format="3"><head>
            <wp id="7" ap="4" ah="20" av="40"/>
            <wp id="18" ap="7" ah="50" av="90"/>
            <ws id="1" ju="2" pd="0" sd="0" wfo="0"/>
            <pen id="1" fc="#FEFEFE" fo="254" bo="155" bc="#000000" et="4" ec="#FF0000"/>
            <pen id="2" fc="#FEFEFE" fo="254" bo="0" et="3" ec="#00FF00"/>
            <pen id="3" fc="#FEFEFE" fo="254" bo="0" et="1" ec="#0000FF"/>
            <pen id="4" fc="#FFFFFF" fo="0" bo="0"/>
            <pen id="5" fc="#00FFFF" fo="127" bo="0"/>
            <pen id="6" fc="#FF00FF" fo="127" bo="0"/>
            <pen id="9" fc="#A0AAB4" fo="0" bo="0"/>
            </head><body>
            """;

    private static byte[] input(String body) {
        return (HEAD + body + "</body></timedtext>").getBytes(StandardCharsets.UTF_8);
    }

    private static String layer(int time, int pen) {
        return "<p t=\"" + time + "\" d=\"100\" wp=\"7\" ws=\"1\"><s p=\"9\">&#8203;</s>&#8203;<s p=\""
                + pen + "\">Layered text</s><s p=\"9\">&#8203;</s></p>";
    }

    private static byte[] repair(byte[] bytes) {
        return PublisherCaptionLayers.repair(bytes, CaptionXml.read(bytes));
    }

    @Test
    public void separateTimedShadowAndOutlineOnlyWhenTheRevealsMatch() {
        String header = """
                <timedtext format="3"><head>
                <wp id="7" ap="7" ah="50" av="98"/><ws id="1" ju="2" pd="0" sd="0"/>
                <pen id="9" fo="0" bo="0"/>
                <pen id="1" b="1" fc="#00BCE7" fo="254" bo="0" et="4"/>
                <pen id="2" b="1" fc="#00BCE7" fo="254" bo="0" et="3"/>
                </head><body>
                """;
        String shadow = """
                <p t="67" d="4600" wp="7" ws="1"><s p="9">&#8203;</s><s>&#8203;</s>\
                <s p="1">like </s><s p="1" t="3770">Minecraft,</s><s p="1" t="3771">&#8203; &#8203;</s></p>""";
        String outline = shadow.replace("p=\"1\"", "p=\"2\"");
        String source = header + shadow + outline + "</body></timedtext>";
        byte[] bytes = source.getBytes(StandardCharsets.UTF_8);
        var result = CaptionXml.read(repair(bytes));
        var upper = (Element) result.getElementsByTagName("p").item(1);
        assertEquals("8", upper.getAttribute("wp"));
        upper.setAttribute("wp", "7");
        assertTrue(CaptionXml.read(bytes).getElementsByTagName("body").item(0)
                .isEqualNode(result.getElementsByTagName("body").item(0)));

        for (String invalid : List.of(
                source.replace(outline, outline.replace("3770", "3771")),
                source.replace(outline, outline.replace("like ", "like").replace("Minecraft", " Minecraft")),
                source.replace("3771", "3769"),
                source.replace("3771", "4600"),
                source.replace("3771", "-1"),
                source.replace("p=\"2\" t=\"3771\"", "p=\"2\""),
                source.replace("bo=\"0\" et=\"3\"", "bo=\"155\" et=\"3\""),
                source.replace("b=\"1\" fc=\"#00BCE7\" fo=\"254\" bo=\"0\" et=\"3\"", "b=\"0\" fo=\"254\" bo=\"0\" et=\"3\""),
                source.replace("et=\"3\"", "et=\"1\""),
                source.replace("sd=\"0\"", "sd=\"0\" wfo=\"128\""))) {
            byte[] original = invalid.getBytes(StandardCharsets.UTF_8);
            assertSame(original, repair(original));
        }
    }

    @Test
    public void separateThreeShadowLayersAndReuseTheSameNativeIdsForLaterFrames() {
        byte[] source = input(layer(100, 1) + layer(100, 2) + layer(100, 3)
                + layer(200, 1) + layer(200, 2) + layer(200, 3));
        var parsed = CaptionXml.read(repair(source));
        var paragraphs = parsed.getElementsByTagName("p");
        var positions = parsed.getElementsByTagName("wp");
        assertEquals(4, positions.getLength());
        assertEquals(6, paragraphs.getLength());
        String[] ids = {"7", "19", "20", "7", "19", "20"};
        for (int i = 0; i < ids.length; i++) {
            Element event = (Element) paragraphs.item(i);
            assertEquals(ids[i], event.getAttribute("wp"));
            assertEquals(Integer.toString(i < 3 ? 100 : 200), event.getAttribute("t"));
            assertEquals("100", event.getAttribute("d"));
            assertEquals("1", event.getAttribute("ws"));
            assertEquals(Integer.toString(i % 3 + 1), ((Element) event.getElementsByTagName("s").item(1)).getAttribute("p"));
        }
        for (int i : new int[]{2, 3}) {
            Element clone = (Element) positions.item(i);
            assertEquals("4", clone.getAttribute("ap"));
            assertEquals("20", clone.getAttribute("ah"));
            assertEquals("40", clone.getAttribute("av"));
        }
    }

    @Test
    public void separatesChromaticLayersWithoutChangingTextOrPenDefinitions() {
        byte[] source = input(layer(100, 5) + layer(100, 6));
        byte[] result = repair(source);
        assertNotSame(source, result);
        var original = CaptionXml.read(source);
        var parsed = CaptionXml.read(result);
        assertEquals(original.getElementsByTagName("pen").getLength(), parsed.getElementsByTagName("pen").getLength());
        var paragraphs = parsed.getElementsByTagName("p");
        for (int i = 0; i < 2; i++)
            assertEquals(original.getElementsByTagName("p").item(i).getTextContent(), paragraphs.item(i).getTextContent());
        assertEquals("19", ((Element) paragraphs.item(1)).getAttribute("wp"));
    }

    @Test
    public void leavesAmbiguousDarkPairsAndNativeWindowOperationsUnchanged() {
        String base = layer(100, 1), upper = layer(100, 2);
        for (String events : List.of(
                base,
                base + layer(100, 4), // Invisible companion, not a second painted layer.
                base + upper + layer(100, 4),
                base + base,
                upper + base, // Background on upper layer.
                base + upper.replace("Layered text", "Other text"),
                base + layer(150, 2),
                base + upper + layer(150, 3),
                base + upper.replace(" wp=", " a=\"1\" wp="),
                base + upper.replace(" wp=", " w=\"7\" wp="),
                base + upper.replace("<s p=\"2\">", "<s p=\"2\" t=\"10\">"),
                "<w id=\"2\" wp=\"7\" ws=\"1\"/>" + base + upper)) {
            byte[] source = input(events);
            assertSame(source, repair(source));
        }
    }

    @Test
    public void parserPreservesOriginalBytesWhenAnotherUsedDefinitionIsUnresolved() throws Exception {
        String layers = layer(100, 1) + layer(100, 2);
        for (String use : List.of("", "wp='18' ws='1' p='99'", "wp='99' ws='1' p='1'",
                "wp='18' ws='99' p='1'")) {
            byte[] original = input(layers + (use.isEmpty() ? "" : "<p t='400' d='100' " + use + ">Keep</p>"));
            try (var stream = TranslatedCaptionPensPatch.repairInput(
                    new java.io.ByteArrayInputStream(original), false, true)) {
                assertEquals(use, !use.isEmpty(), java.util.Arrays.equals(original, stream.readAllBytes()));
                assertTrue(PublisherCaptionPolicy.isParsingProtectedTrack());
            } finally { PublisherCaptionPolicy.resetParsing(); }
        }
    }

    @Test
    public void doesNotDuplicateAnAuthoredWindowBorder() {
        String layers = layer(100, 1) + layer(100, 2);
        for (String border : List.of("1", "2", "invalid")) {
            byte[] source = (HEAD.replace("wfo=\"0\"", "wfo=\"0\" wbt=\"" + border + "\" wbc=\"#FF0000\"")
                    + layers + "</body></timedtext>").getBytes(StandardCharsets.UTF_8);
            assertSame(source, repair(source));
        }
        byte[] source = (HEAD.replace("wfo=\"0\"", "wfo=\"0\" wbt=\"0\"")
                + layers + "</body></timedtext>").getBytes(StandardCharsets.UTF_8);
        assertNotSame(source, repair(source));
    }

    @Test
    public void onlyChangesRecognizedPositionGroupsAndKeepsDarkPairHistory() {
        String darkPair = layer(300, 1).replace("wp=\"7\"", "wp=\"18\"")
                + layer(300, 4).replace("wp=\"7\"", "wp=\"18\"");
        var parsed = CaptionXml.read(repair(input(layer(100, 1) + layer(100, 2) + darkPair)));
        var events = parsed.getElementsByTagName("p");
        assertEquals("19", ((Element) events.item(1)).getAttribute("wp"));
        assertEquals("18", ((Element) events.item(2)).getAttribute("wp"));
        assertEquals("18", ((Element) events.item(3)).getAttribute("wp"));
    }

    private static String fragment(int start, int duration, int pen, String text) {
        return layer(start, pen).replace("d=\"100\"", "d=\"" + duration + "\"")
                .replace("Layered text", text);
    }

    private static String denseEffect() {
        return fragment(100, 100, 2, "A    ") + fragment(110, 100, 2, " B   ")
                + fragment(120, 100, 2, "  C  ") + fragment(130, 100, 2, "   D ")
                + fragment(140, 100, 2, "    E") + fragment(200, 100, 4, "A    ")
                + fragment(300, 100, 1, "Later") + fragment(300, 100, 4, "Later");
    }

    @Test
    public void preservesDenseIndependentAnimationFragmentsAndReusesLanes() {
        byte[] source = input(denseEffect());
        byte[] repaired = repair(source);
        assertNotSame(source, repaired);
        var before = CaptionXml.read(source);
        var after = CaptionXml.read(repaired);
        var events = after.getElementsByTagName("p");
        assertEquals(6, after.getElementsByTagName("wp").getLength());
        assertEquals(8, events.getLength());
        String[] ids = {"7", "19", "20", "21", "22", "7", "7", "19"};
        for (int i = 0; i < events.getLength(); i++) {
            Element e = (Element) events.item(i);
            assertEquals(ids[i], e.getAttribute("wp"));
            e.setAttribute("wp", "7");
            assertTrue(before.getElementsByTagName("p").item(i).isEqualNode(e));
        }
        assertSame(repaired, repair(repaired));
    }

    @Test
    public void denseAnimationRequiresExplicitSafeWriterEvidence() {
        String effect = denseEffect();
        for (String events : List.of(
                effect.replace("&#8203;", "x"),
                effect.replace(" wp=", " a=\"1\" wp="),
                effect.replace("<s p=\"2\">", "<s p=\"2\" t=\"1\">"),
                effect + fragment(400, 100, 2, "Unmarked").replace("<s p=\"9\">&#8203;</s>", ""),
                effect + fragment(100, 100, 2, "A    "),
                effect + fragment(400, 100, 2, "Unknown").replace("ws=\"1\"", "ws=\"99\""))) {
            byte[] source = input(events);
            assertSame(source, repair(source));
        }
        byte[] noMarker = new String(input(effect), StandardCharsets.UTF_8)
                .replace("#A0AAB4", "#A0AAB5").getBytes(StandardCharsets.UTF_8);
        assertSame(noMarker, repair(noMarker));
        byte[] implicitTransparentWindow = new String(input(effect), StandardCharsets.UTF_8)
                .replace(" wfo=\"0\"", "").getBytes(StandardCharsets.UTF_8);
        assertNotSame(implicitTransparentWindow, repair(implicitTransparentWindow));
    }

    @Test
    public void denseAnimationHonorsConcurrentLaneLimit() {
        StringBuilder events = new StringBuilder();
        for (int i = 0; i < 33; i++) events.append(fragment(100, 100, 2, "Fragment " + i));
        byte[] source = input(events.toString());
        assertSame(source, repair(source));
    }
}
