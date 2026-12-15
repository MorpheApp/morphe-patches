/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */
package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.*;
import java.nio.charset.StandardCharsets;
import org.junit.After;
import org.junit.Test;
import org.w3c.dom.Document;

public class PublisherCaptionPolicyTest {
    private static Document document(String definitions, String cues) {
        return CaptionXml.read(("<timedtext format=\"3\"><head>" + definitions + "</head><body>" + cues
                + "</body></timedtext>").getBytes(StandardCharsets.UTF_8));
    }

    private static String cue(String attrs, String text) {
        return "<p t=\"0\" d=\"1000\" " + attrs + ">" + text + "</p>";
    }

    @After public void clearParser() {
        PublisherCaptionPolicy.resetParsing();
    }

    private static boolean styled(String definitions, String cue) {
        var result = PublisherCaptionPolicy.capture(document(definitions, cue), false);
        assertNotEquals(PublisherCaptionPolicy.Authority.UNRESOLVED, result);
        boolean authored = result == PublisherCaptionPolicy.Authority.AUTHORED;
        assertEquals(authored, PublisherCaptionPolicy.isParsingProtectedTrack());
        return authored;
    }

    @Test public void plainSrv3AndUnusedStylesRemainCustomizable() {
        String definitions = "<pen id=\"1\" fc=\"#FEFEFE\" fo=\"254\" sz=\"100\" bo=\"0\"/>"
                + "<pen id=\"2\" fc=\"#FF0000\"/>"
                + "<wp id=\"1\" ap=\"7\" ah=\"50\" av=\"90\"/><ws id=\"1\" ju=\"2\" pd=\"0\" wfo=\"0\"/>";
        assertFalse(styled(definitions, cue("wp=\"1\" ws=\"1\"", "<s p=\"1\">Plain</s>")));
        assertFalse(styled("<pen id=\"1\" fc=\"#FFFFFF\" bc=\"#000000\" bo=\"192\" et=\"4\"/>", cue("p=\"1\"", "Plain")));
        assertFalse(styled("<pen id=\"1\" fc=\"#FF0000\"/><pen id=\"2\" p=\"1\" fc=\"#FFFFFF\"/>", cue("p=\"2\"", "Plain")));
    }

    @Test public void referencedPublisherStylesProtectTheWholeTrack() {
        for (String attr : java.util.List.of("fs=\"1\"", "fc=\"#FF0000\"", "fo=\"0\"", "sz=\"150\"",
                "b=\"1\"", "i=\"1\"", "u=\"1\"", "of=\"2\"", "rb=\"1\"", "hg=\"1\"",
                "bo=\"127\"", "bc=\"#0000FF\"", "et=\"3\"", "ec=\"#FF0000\"")) {
            String definitions = "<pen id=\"1\" " + attr + "/>";
            String cues = cue("", "Ordinary frame") + cue("p=\"1\"", "Styled frame");
            assertTrue(attr, styled(definitions, cues));
            assertEquals(attr, PublisherCaptionPolicy.Authority.PLAIN,
                    PublisherCaptionPolicy.capture(document(definitions, cues), true));
        }
        assertTrue(styled("<pen id=\"1\" fs=\"1\"/><pen id=\"2\" p=\"1\"/>", cue("p=\"2\"", "Inherited")));
    }

    @Test public void placementAndTimingAreIndependentOfPenStyles() {
        assertTrue(styled("<wp id=\"1\" ap=\"4\" ah=\"50\" av=\"50\"/>", cue("wp=\"1\"", "Placed")));
        assertTrue(styled("<ws id=\"1\" pd=\"2\"/>", cue("ws=\"1\"", "Vertical")));
        assertTrue(styled("<ws id=\"1\" wfo=\"127\"/>", cue("ws=\"1\"", "Window")));
        assertTrue(styled("", cue("", "<s t=\"25\">Timed</s>")));
        assertTrue(styled("<wp id=\"1\" av=\"90\"/><wp id=\"2\" av=\"100\"/>",
                cue("wp=\"1\"", "Move") + cue("wp=\"2\"", "Move")));
        assertFalse(styled("<wp id=\"1\" av=\"90\"/><wp id=\"2\" av=\"90\"/>",
                cue("wp=\"1\"", "Plain") + cue("wp=\"2\"", "Plain")));
    }

    @Test public void onlyEffectiveSegmentAndWindowReferencesCount() {
        String pens = "<pen id=\"1\" fc=\"#FF0000\"/><pen id=\"2\" fc=\"#FFFFFF\"/>";
        assertFalse(styled(pens, cue("p=\"1\"", "<s p=\"2\">Plain</s>")));
        assertTrue(styled(pens, cue("p=\"1\"", "<s p=\"2\">Plain</s><s>Red</s>")));
        assertTrue(styled(pens, cue("p=\"1\"", "Red<s p=\"2\">Plain</s>")));
        assertTrue(styled("<pen id=\"0\" fc=\"#FF0000\"/>", cue("", "Implicit")));
        assertTrue(styled(pens, "<w id=\"3\" p=\"1\"/>" + cue("w=\"3\"", "Inherited")));
        assertFalse(styled(pens, "<w id=\"3\" p=\"1\"/>" + cue("w=\"3\" p=\"2\"", "Overridden")));
        assertTrue(styled("<wp id=\"1\" ah=\"30\"/>", "<w id=\"3\" wp=\"1\"/>" + cue("w=\"3\"", "Placed")));
        assertTrue(styled("<ws id=\"1\" wfo=\"128\"/><ws id=\"2\" ws=\"1\"/>", cue("ws=\"2\"", "Inherited")));
    }

    @Test public void neutralPenTransitionsAndNondefaultGridProtectTrack() {
        for (String attr : java.util.List.of("bo", "et")) {
            String end = attr.equals("bo") ? "192" : "4";
            String defs = "<pen id=\"1\" " + attr + "=\"0\"/><pen id=\"2\" " + attr + "=\"" + end + "\"/>";
            assertFalse(styled(defs, cue("p=\"1\"", "Plain")));
            assertTrue(styled(defs, cue("p=\"1\"", "First") + cue("p=\"2\"", "Second")));
        }
        assertFalse(styled("<pen id=\"1\" bo=\"192\"/><pen id=\"2\" bo=\"192\" fc=\"#FEFEFE\"/>",
                cue("p=\"1\"", "First") + cue("p=\"2\"", "Second")));
        assertTrue(styled("<wp id=\"1\" rc=\"3\" cc=\"12\"/>", cue("wp=\"1\"", "Grid")));
        assertFalse(styled("<wp id=\"1\" rc=\"2\" cc=\"40\"/><ws id=\"1\" sd=\"3\"/>", cue("wp=\"1\" ws=\"1\"", "Plain")));
    }

    @Test public void deepReferencedAncestryPreservesEffectiveChildValues() {
        for (String kind : java.util.List.of("p", "wp", "ws")) {
            String tag = kind.equals("p") ? "pen" : kind;
            String field = kind.equals("p") ? "fo" : kind.equals("wp") ? "ah" : "wfo";
            String neutral = kind.equals("p") ? "255" : kind.equals("wp") ? "50" : "0";
            StringBuilder definitions = new StringBuilder("<" + tag + " id='0' " + field + "='25'/>");
            for (int i = 1; i < 256; i++) definitions.append("<").append(tag).append(" id='").append(i)
                    .append("' ").append(kind).append("='").append(i - 1).append("'/>");
            assertTrue(kind, styled(definitions.toString(), cue(kind + "='255'", "Inherited")));
            definitions.append("<").append(tag).append(" id='256' ").append(kind)
                    .append("='255' ").append(field).append("='").append(neutral).append("'/>");
            assertFalse(kind, styled(definitions.toString(), cue(kind + "='256'", "Neutral child")));
        }
    }

    @Test public void onlyReferencedAmbiguousDefinitionsKeepTheNativeTrack() {
        for (String kind : java.util.List.of("p", "wp", "ws")) {
            String tag = kind.equals("p") ? "pen" : kind;
            String use = cue(kind + "='9'", "Keep native");
            for (String defs : java.util.List.of("",
                    "<" + tag + " id='9' " + kind + "='0'/>",
                    "<" + tag + " id='9' " + kind + "='3'/><" + tag + " id='3'/>",
                    "<" + tag + " id='9' " + kind + "='3'/><" + tag + " id='3' " + kind + "='9'/>",
                    "<" + tag + " id='9'/><" + tag + " id='9'/>",
                    "<" + tag + " id='3'/><" + tag + " id='9' " + kind + "='3'/><" + tag + " id='3'/>")) {
                assertEquals(kind + defs, PublisherCaptionPolicy.Authority.UNRESOLVED,
                        PublisherCaptionPolicy.capture(document(defs, use), false));
                assertTrue(PublisherCaptionPolicy.isParsingProtectedTrack());
                assertFalse(kind + defs, styled(defs, cue("", "Implicit default")));
                assertEquals(PublisherCaptionPolicy.Authority.PLAIN,
                        PublisherCaptionPolicy.capture(document(defs, use), true));
                assertFalse(PublisherCaptionPolicy.isParsingProtectedTrack());
            }
        }
    }

    @Test public void parserResetAndAutomaticTracksDoNotLeakProtection() throws InterruptedException {
        Document styled = document("<pen id=\"1\" fs=\"1\"/>", cue("p=\"1\"", "Styled"));
        PublisherCaptionPolicy.capture(styled, false);
        assertTrue(PublisherCaptionPolicy.isParsingProtectedTrack());
        var other = new java.util.concurrent.atomic.AtomicBoolean(true);
        Thread worker = new Thread(() -> other.set(PublisherCaptionPolicy.isParsingProtectedTrack()));
        worker.start(); worker.join();
        assertFalse(other.get());
        PublisherCaptionPolicy.capture(styled, true);
        assertFalse(PublisherCaptionPolicy.isParsingProtectedTrack());
        PublisherCaptionPolicy.capture(styled, false);
        PublisherCaptionPolicy.capture(null, false);
        assertFalse(PublisherCaptionPolicy.isParsingProtectedTrack());
    }

    @Test public void nativeScaleAndAppearanceUseBoundCuePolicy() {
        NativeCaptionFormatting.Cue protectedCue = new NativeCaptionFormatting.Cue() {
            public NativeCaptionFormatting.Style patch_getCaptionStyle() { return null; }
            public boolean patch_hasSameWindowRowPlacement(Object other) { return true; }
            public boolean patch_hasProtectedPublisherTrack() { return true; }
        };
        assertTrue(NativeCaptionFormatting.protects(protectedCue));
        assertFalse(NativeCaptionFormatting.protects(null));
        assertFalse(NativeCaptionFormatting.protects(new Object()));
        assertSame(CaptionAppearanceStyle.DEFAULT, NativeCaptionFormatting.forCue(protectedCue));
        for (int percentage : new int[]{50, 100, 150, 200}) {
            assertEquals(40f, PublisherCaptionPolicy.scale(40, percentage, true), 0f);
            assertEquals(40f * percentage / 100f, PublisherCaptionPolicy.scale(40, percentage, false), 0f);
        }
    }
}
