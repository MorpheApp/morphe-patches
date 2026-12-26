/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.text.BreakIterator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

public class StableCaptionBlockPolicyTest {
    @Test
    public void completePrefixDoesNotDisablePlanningForLaterRevealsOrLinkedRows() {
        String start = p(100, 5000, "Opening\nwords");
        for (String tail : List.of(
                p(2000, 4000, s(0, "we") + s(500, " continue")),
                p(2000, 4000, s(20, "later")),
                p(2000, 4000, s(0, "today") + s(700, " ")),
                p(2000, 4000, "<s p='1'>pen</s>"),
                p(2000, 4000, "."),
                p(2000, 4000, " "),
                p(2000, 200, "nested"),
                "<p t='2000' d='1000' w='1' a='1'>\n</p>")) {
            var mixed = automatic(start + tail);
            assertNotNull(tail, mixed);
            assertFalse(tail, mixed.nativeTiming);
            assertFalse(tail, display(mixed, 80).isEmpty());
        }
    }

    @Test
    public void nativeWrapsProtectSpeakersAndOnlyRepairBadBreaks() {
        var policy = automatic(p(100, 3000, "with the\nteam"));
        assertEquals("with the team", policy.reflow("with the\nteam", false));
        assertNull(policy.reflow("we came\nback home", false));
        assertEquals("we came back home", policy.reflow("we came\nback home", true));
        assertEquals("come home.", policy.reflow("come home\n.", false));
        for (String protectedText : List.of("first\n>> next", "first\n  >> next", ">> A\n>> B",
                "- One\n- Two", "Hello\n— Other", "with the\n[music]", "Name:\nYes", ">>   \nHi",
                ",\n>> new turn", "first.\nSecond.", "extra\n\nspace", "a\nb\nc", "a\n", "\nb")) {
            assertNull(protectedText, policy.reflow(protectedText, true));
        }
    }

    private static StableCaptionBlockPolicy automatic(String paragraphs) {
        return StableCaptionBlockPolicy.parseForStableBlocks(automaticDocument(paragraphs), CaptionPhrasing.EN);
    }

    static org.w3c.dom.Document automaticDocument(String paragraphs) {
        var input = ("<timedtext format='3'><head><ws id='1' mh='2' ju='0' sd='3'/>"
                + "<wp id='1' ap='6' ah='20' av='100' rc='2' cc='40'/></head>"
                + "<body><w id='1' t='0' wp='1' ws='1'/>" + paragraphs + "</body></timedtext>")
                .getBytes(StandardCharsets.UTF_8);
        return CaptionXml.read(input);
    }

    @Test
    public void completeAutomaticRowsBypassPlanningEvenWithOverlappingExpiries() {
        var rows = p(100, 5999, "Okay uncle, look. The thing is.\nWe're gathering.")
                + p(4050, 4161, "<s ac='240'>Is Şahin coming</s><s t='0'> with us?</s>");
        var complete = automatic(rows);
        assertNotNull(complete);
        assertTrue(complete.nativeTiming);
        assertTrue(complete.planDisplay(80, 60, true, (text, width) -> {
            throw new AssertionError("Native-complete rows must bypass temporal planning");
        }).isEmpty());
        var requests = complete.sourceBlocks("en", true);
        assertEquals(2, requests.size());
        assertEquals(100, requests.getFirst().start);
        assertEquals(4050, requests.getFirst().end);
        assertEquals("Is Şahin coming with us?", requests.getLast().text);
        assertEquals(8211, requests.getLast().end);
    }

    @Test public void bilingualSourceCanUseTwoCompleteTimedRepliesInsteadOfOneLongPair() {
        var source = StableCaptionBlockPolicy.parseSource(CaptionXml.read(xml(
                p(15000, 2299, ">> Şahin mi bize geliyor? >> Aynen.")
                + p(17000, 2200, ">> He. >> Tamam, gel."))));
        assertNotNull(source);
        var single = source.sourceBlocks("tr", false);
        assertEquals(1, single.size());
        var pair = source.sourceBlocks("tr", true);
        assertEquals(2, pair.size());
        assertEquals(">> Şahin mi bize geliyor? >> Aynen.", pair.getFirst().text);
        assertEquals(15000, pair.getFirst().start);
        assertEquals(17000, pair.getFirst().end);
        assertEquals(17000, pair.getLast().start);
        assertEquals(19200, pair.getLast().end);
        assertEquals(">> He. >> Tamam, gel.", pair.getLast().text);
        assertSame(pair, source.sourceBlocks("tr", true));
        assertEquals(single.getFirst().text, source.sourceBlocks("tr", false).getFirst().text);
    }

    @Test public void bilingualSentenceChangeRequiresBothTimingAndReadingRoom() {
        String first = "We found a quiet path through the woods.";
        String second = "The bridge is still closed.";
        var timed = policy(p(0, 5600, s(0, first) + s(2800, " " + second)));
        assertEquals(1, timed.sourceBlocks("en", false).size());
        var pair = timed.sourceBlocks("en", true);
        assertEquals(2, pair.size());
        assertEquals(first, pair.getFirst().text);
        assertEquals(second, pair.getLast().text);
        assertEquals(2800, pair.getFirst().end);
        assertEquals(2800, pair.getLast().start);

        var tight = policy(p(0, 3200, s(0, first) + s(1600, " " + second)));
        var coarse = policy(p(0, 5600, s(0, first + " " + second)));
        for (var source : List.of(tight, coarse)) {
            var held = source.sourceBlocks("en", true);
            assertEquals(1, held.size());
            assertEquals(first + " " + second, held.getFirst().text);
        }
    }

    @Test public void aWideSourceAloneDoesNotJustifySplittingAnUnfinishedPhrase() {
        var source = policy(p(0, 5200, s(0, "Everyone in the village makes")
                + s(2600, " the same decision independently.")));
        assertEquals(1, source.sourceBlocks("en", true).size());
    }

    @Test public void aSplitCannotLeaveTwoRushedChangesAcrossTheNextGroup() {
        var source = policy(p(0, 6599, s(0, "ceviz, yabani tohum, ot falan topluyordu.")
                + s(2680, " Ayrıca avlanarak proteince daha zengin")
                + s(4640, " bir beslenme tarzı yakalayabiliyorlardı.")));
        var blocks = source.sourceBlocks("tr", true);
        assertEquals(2, blocks.size());
        assertEquals(4640, blocks.getFirst().end);
        assertEquals(4640, blocks.getLast().start);
    }

    @Test public void aLaterSentenceCanOnlySubdivideItsOwnTranslationContext() {
        var source = policy(p(0, 10980, s(0, "hier Bergen auf")
                + s(801, " Rügen. Ähm und eine Fahrt ist also die Sequenz aller")
                + s(4280, " Stopps, die der Zug von")
                + s(5641, " Anfang bis Ende macht.")
                + s(6560, " Danach ist das eine neue Fahrt.")
                + s(8761, " Hier sind die Verspätungen pro Stopp.")));
        var single = source.sourceBlocks("de", false);
        var pair = source.sourceBlocks("de", true);
        for (var block : single) {
            assertTrue(pair.stream().anyMatch(b -> b.start == block.start));
            assertTrue(pair.stream().anyMatch(b -> b.end == block.end));
        }
        assertTrue(pair.getFirst().text.contains("Bergen auf Rügen"));
        assertTrue(pair.stream().anyMatch(b -> b.start == 8761));
    }

    @Test public void providerDoesNotForceAShortFlashToSeparateSpeakers() {
        var document = CaptionXml.read(xml(p(0, 3600, s(0, "Yes.") + s(1100, " &gt;&gt;") + s(1350, " Really?"))));
        var policy = StableCaptionBlockPolicy.parseForStableBlocks(document, CaptionPhrasing.EN);
        var turns = policy.sourceBlocks("en");
        assertEquals(1, turns.size());
        assertEquals("Yes. >> Really?", turns.getFirst().text);
    }

    @Test public void providerKeepsBothTimedTurnsWhenThereIsTimeToReadThem() {
        var document = CaptionXml.read(xml(p(0, 3600, s(0, "Yes.") + s(1700, " &gt;&gt;") + s(1950, " Really?"))));
        var policy = StableCaptionBlockPolicy.parseForStableBlocks(document, CaptionPhrasing.EN);
        var turns = policy.sourceBlocks("en");
        assertEquals(2, turns.size());
        assertEquals("Yes.", turns.get(0).text);
        assertEquals(1700, turns.get(0).end);
        assertEquals(1700, turns.get(1).start);
        assertEquals(">> Really?", turns.get(1).text);
    }

    @Test public void aLaterTurnDoesNotRewardRevealingTheNextPhraseFourSecondsEarly() {
        var document = CaptionXml.read(xml(p(0, 7501, s(0, ">> Vezirci doymadın mı daha? >> Kanka mide gel de mide oynayalım")
                + s(4001, " seninle. >> Oy.") + s(5601, " >> Kanka mide çar var. >> Sen ki ama."))));
        var policy = StableCaptionBlockPolicy.parseForStableBlocks(document, CaptionPhrasing.forLanguage("tr"));
        var turns = policy.sourceBlocks("tr");
        assertEquals(2, turns.size());
        assertEquals(4001, turns.getFirst().end);
    }

    @Test public void providerCannotDetachAnIndividuallyTimedSpeakerMarker() {
        var document = CaptionXml.read(xml(p(0, 4800, s(0, "&gt;&gt;") + s(1800, " Hold on."))));
        var policy = StableCaptionBlockPolicy.parseForStableBlocks(document, CaptionPhrasing.EN);
        var turns = policy.plan(text -> !text.contains(">> "));
        assertEquals(1, turns.size());
        assertEquals(">> Hold on.", turns.getFirst().text);
        assertFalse(turns.getFirst().fits);
    }

    @Test
    public void aRecordedReplyStartsItsOwnBlockWhenBothTurnsHaveEnoughExposure() {
        var document = CaptionXml.read(xml(p(0, 4900, s(0, "Are you ready?") + s(2200, " &gt;&gt; Yes."))));
        var policy = StableCaptionBlockPolicy.parseForStableBlocks(document, CaptionPhrasing.EN);
        var blocks = display(policy, 100);
        assertEquals(2, blocks.size());
        assertEquals("Are you ready?", blocks.get(0).text);
        assertEquals(2200, blocks.get(0).end);
        assertEquals(2200, blocks.get(1).start);
        assertEquals(">> Yes.", blocks.get(1).text);
    }

    @Test
    public void aSpeakerMarkerAloneDoesNotForceAFlash() {
        var document = CaptionXml.read(xml(p(0, 2500, s(0, "Yes.") + s(100, " &gt;&gt; Really?"))));
        var policy = StableCaptionBlockPolicy.parseForStableBlocks(document, CaptionPhrasing.EN);
        var blocks = display(policy, 100);
        assertEquals(1, blocks.size());
        assertTrue(blocks.getFirst().fits);
        assertEquals("Yes. >> Really?", blocks.getFirst().text);
        assertEquals(2500, blocks.getFirst().end);
    }

    @Test
    public void onlyUnspacedJapaneseScriptNeighborsLoseTheInferredSeparator() {
        assertTrue(CaptionPhrasing.forLanguage("ja-JP").unspacedJoin("本日", "の"));
        assertFalse(CaptionPhrasing.CJK.unspacedJoin("本日 ", "の"));
        assertFalse(CaptionPhrasing.CJK.unspacedJoin("AI", "の"));
        assertFalse(CaptionPhrasing.forLanguage("ko").unspacedJoin("漢", "字"));
        var doc = CaptionXml.read(xml(p(0, 3000, s(0, "本日")) + p(1800, 3000, s(0, "の研究"))));
        var result = display(StableCaptionBlockPolicy.parseForStableBlocks(doc, CaptionPhrasing.CJK), 100);
        assertEquals("本日の研究", result.stream().map(b -> b.text).collect(Collectors.joining()));
    }

    @Test
    public void weakBoundariesUseTheRenditionLanguageAndWholeWords() {
        assertTrue(CaptionPhrasing.forLanguage("de-DE").binds("mit ihnen", 4));
        assertTrue(CaptionPhrasing.TR.binds("onun GİBİ düşün", 5));
        assertFalse(CaptionPhrasing.EN.binds("onun gibi düşün", 5));
        assertFalse(CaptionPhrasing.TR.binds("onun gibisi", 5));
        assertFalse(CaptionPhrasing.TR.binds("test mi2", 5));
        assertTrue(CaptionPhrasing.HI.binds("सहायता से", 7));
        assertTrue(CaptionPhrasing.AR.binds("في العالم", 3));
        assertFalse(CaptionPhrasing.UNKNOWN.binds("the answer", 4));
        assertTrue(CaptionPhrasing.UNKNOWN.binds(">> hello", 3));
    }

    @Test
    public void cachedTimelineFramesKeepTheirSampledRequestWhenRebound() {
        var state = new StableCaptionBlocks.State(false);
        state.nativeRequest = new CaptionTracks.NativeRequest(null, new WeakReference<>(new Object()));
        var first = new StableCaptionBlocks.Frame(state, 120100, 8);
        assertEquals(first, new StableCaptionBlocks.Frame(state, 120150, 8));

        state.nativeRequest = new CaptionTracks.NativeRequest(null, new WeakReference<>(new Object()));
        var rebound = new StableCaptionBlocks.Frame(state, 100, 8);
        assertFalse(first.equals(rebound));
        assertFalse(first.usesBlockLayout());
        assertSame(state.nativeRequest, rebound.origin);
    }

    @Test
    public void oversizedWordsStayNativeAndLeaveTheFollowingRowEligible() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 50; i++) text.append(s(100 * i, "x".repeat(86) + " "));
        var policy = StableCaptionBlockPolicy.parseForStableBlocks(CaptionXml.read(xml(
                p(0, 5000, text.toString()) + p(9000, 1500, "last"))));
        var pages = policy.planDisplay(60, 60, false, (value, width) -> {
            assertTrue(value.length() <= StableCaptionBlockPolicy.MAX_BLOCK_CHARS);
            return measureDisplayText(value, width);
        });
        for (int i = 0; i < 50; i++) assertFalse(StableCaptionBlockPolicy.at(pages, i * 100).fits);
        assertNull(StableCaptionBlockPolicy.at(pages, 5000));
        assertEquals("last", StableCaptionBlockPolicy.at(pages, 9000).text);
        assertTrue(StableCaptionBlockPolicy.at(pages, 9000).fits);
    }

    static byte[] xml(String body) {
        return ("<timedtext format='3'><head><ws id='1' sd='3'/></head><body><w t='0' id='1'/>"
                        + body
                        + "</body></timedtext>")
                .getBytes(StandardCharsets.UTF_8);
    }

    static String p(int t, int d, String s) {
        return "<p t='" + t + "' d='" + d + "' w='1'>" + s + "</p>";
    }

    static String s(int t, String text) {
        return "<s t='" + t + "'>" + text + "</s>";
    }

    private static StableCaptionBlockPolicy parse(byte[] input) {
        return StableCaptionBlockPolicy.parseSource(CaptionXml.read(input));
    }

    static StableCaptionBlockPolicy policy(String body) {
        StableCaptionBlockPolicy p = parse(xml(body));
        assertNotNull(p);
        return p;
    }

    @Test
    public void ordinaryAsrWithUntimedWrappingGetsAStablePlan() {
        var document = CaptionXml.read(("""
                <timedtext format='3'><body><w t='0' id='1'/>
                <p w='1' t='1000' d='2500'><s t='0'>One</s><s>\n line</s><s t='1200'> today.</s></p>
                </body></timedtext>
                """).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var policy = StableCaptionBlockPolicy.parseForStableBlocks(document);
        assertNotNull(policy);
        assertEquals("One line today.", policy.sourceBlocks("en").get(0).text);
        var blocks = display(policy, 30);
        assertEquals("One line today.", blocks.getFirst().text);
        assertEquals(1000, blocks.getFirst().start);
    }

    @Test
    public void longWrappedAsrSchemaLosesBothPoliciesOnlyAboveAtomLimit() throws Exception {
        try (var fixture = getClass().getResourceAsStream("/captions/asr-native-wrap.srv3")) {
            assertNotNull(fixture);
            String xml = new String(fixture.readAllBytes(), StandardCharsets.UTF_8);
            int start = xml.indexOf("<p ");
            int end = xml.indexOf("</p>", start) + "</p>".length();
            String paragraph = xml.substring(start, end);
            int atomLimit = StableCaptionBlockPolicy.MAX_ATOMS;
            StringBuilder longXml = new StringBuilder(xml.substring(0, start));
            // One atom per paragraph. Keep the original 5839 ms duration, schema and line wrap.
            for (int i = 0; i <= atomLimit; i++) {
                longXml.append(paragraph.replace("t=\"40\"", "t=\"" + (40L + 6000L * i) + "\""));
            }
            byte[] input = longXml.append(xml.substring(end)).toString().getBytes(StandardCharsets.UTF_8);
            assertTrue(input.length < CaptionXml.MAX_BYTES);
            var document = CaptionXml.read(input);
            assertNotNull(document);
            var paragraphs = document.getElementsByTagName("p");
            assertEquals(atomLimit + 1, paragraphs.getLength());

            assertNull(StableCaptionBlockPolicy.parseForStableBlocks(document));
            assertNull(StableCaptionBlockPolicy.parseSource(document));

            var extra = paragraphs.item(atomLimit);
            extra.getParentNode().removeChild(extra);
            var stable = StableCaptionBlockPolicy.parseForStableBlocks(document);
            var source = StableCaptionBlockPolicy.parseSource(document);
            assertNotNull(stable);
            assertTrue(stable.nativeTiming);
            assertTrue(display(stable, 40).isEmpty());
            assertEquals(40L + 6000L * (atomLimit - 1), stable.sourceBlocks("en", false).getLast().start);
            assertNotNull(source);
            assertTrue(stable.traceSource().startsWith("atoms=" + atomLimit + " "));
            assertTrue(source.traceSource().startsWith("atoms=" + atomLimit + " "));
        }
    }

    @Test
    public void wrappedAsrKeepsTheNativeWindow() throws Exception {
        try (var fixture = getClass().getResourceAsStream("/captions/asr-native-wrap.srv3")) {
            assertNotNull(fixture);
            byte[] input = fixture.readAllBytes();
            var document = CaptionXml.read(input);
            String original = document.getElementsByTagName("s").item(0).getTextContent();
            assertTrue(original.contains("\n"));
            assertEquals(original.replace('\n', ' '),
                    StableCaptionBlockPolicy.parseSource(document).sourceBlocks("en", false).getFirst().text);
            var policy = StableCaptionBlockPolicy.parseForStableBlocks(document);
            assertNotNull("Safe native ASR window must produce a Stable policy", policy);
            assertTrue(policy.nativeTiming);
            assertTrue(display(policy, 40).isEmpty());
            var block = policy.sourceBlocks("en", false).getFirst();
            assertEquals(40L, block.start);
            assertEquals(5879L, block.end);
            assertEquals(original.replace('\n', ' '), block.text);
            assertEquals(original, document.getElementsByTagName("s").item(0).getTextContent());
        }
    }

    @Test
    public void automaticRightJustificationWorksForRollingAndCompleteTracksOnlyInTheAsrGrid() {
        String header = "<timedtext format='3'><head><ws id='1' mh='2' ju='1' sd='3'/>"
                + "<wp id='1' ap='6' ah='20' av='100' rc='2' cc='40'/></head>"
                + "<body><w id='1' t='0' wp='1' ws='1'/>";
        String end = "</body></timedtext>";
        String text = "في عام 1988";
        var complete = CaptionXml.read((header + p(40, 2600, text) + end).getBytes(StandardCharsets.UTF_8));
        var direct = StableCaptionBlockPolicy.parseForStableBlocks(complete);
        assertNotNull(direct);
        assertTrue(direct.nativeTiming);
        assertTrue(display(direct, 40).isEmpty());
        assertNull(StableCaptionBlockPolicy.parseManual(complete));

        String timed = p(40, 2600, s(0, "في عام") + s(1100, " 1988")) + end;
        var document = CaptionXml.read((header + timed).getBytes(StandardCharsets.UTF_8));
        var rolling = StableCaptionBlockPolicy.parseForStableBlocks(document, CaptionPhrasing.AR);
        assertNotNull(rolling);
        var page = display(rolling, 800).getFirst();
        assertEquals(text, page.text);
        assertEquals(40, page.start);
        assertEquals(2640, page.end);
        assertEquals("1", document.getElementsByTagName("ws").item(0).getAttributes()
                .getNamedItem("ju").getNodeValue());

        for (String other : List.of(header.replace("ap='6' ah='20'", "ap='7' ah='50'"),
                header.replace(" rc='2'", ""), header.replace("cc='40'", "cc='29'"),
                header.replace("mh='2'", "mh='0'"), header.replace("sd='3'", "pd='2'"),
                header.replace("sd='3'", "wfc='1'"), header.replace("wp='1' ", ""))) {
            var protectedWindow = CaptionXml.read((other + timed).getBytes(StandardCharsets.UTF_8));
            assertNotNull(protectedWindow);
            assertNull(other, StableCaptionBlockPolicy.parseForStableBlocks(protectedWindow));
        }
    }

    @Test
    public void wrappedAsrWithUnsupportedWindowSettingsStaysNative() {
        String header = "<wp id='1' ap='6' ah='20' rc='2' cc='40'/><ws id='1' mh='2' ju='0' sd='3'/>";
        String body = "<body><w id='1' t='0' wp='1' ws='1'/>"
                + p(40, 5839, "<s ac='0'>one&#10;two</s>") + "</body></timedtext>";
        for (String unsupported : List.of(
                header.replace("ah='20'", "ah='19'"),
                header.replace("cc='40'", "cc='12'"),
                header.replace("rc='2'", "rc='2' other='2'"),
                header.replace("mh='2'", "mh='1'"),
                header.replace("sd='3'", "sd='2'"),
                header.replace("ju='0'", "ju='0' pd='1'"),
                header.replace("ju='0'", "ju='0' wfo='0'"),
                header.replace("ju='0'", "ju='0' wbt='1'"),
                header.replace("ju='0'", "ju='0' ws='2'"),
                header.replace("<ws id='1'", "<ws id='2'"),
                header + "<wp id='1'/>",
                header + "<wp id='01'/>",
                header + "<pen id='1' b='1'/>")) {
            var document = CaptionXml.read(("<timedtext format='3'><head>" + unsupported + "</head>" + body)
                    .getBytes(StandardCharsets.UTF_8));
            assertNotNull(document);
            assertNull(unsupported, StableCaptionBlockPolicy.parseForStableBlocks(document));
        }
        var standard = CaptionXml.read(("<timedtext format='3'><head>" + header + "</head>" + body)
                .getBytes(StandardCharsets.UTF_8));
        assertNotNull(StableCaptionBlockPolicy.parseForStableBlocks(standard));
    }

    @Test public void sharedSourceFallbackDoesNotJoinPunctuationAcrossClear() {
        var blocks = policy(p(0, 5000, "Hello") + p(1000, 1000, "")
                + p(4000, 1000, ".") + p(5000, 3000, " Next sentence")).sourceBlocks("en");
        assertEquals("Hello", blocks.get(0).text);
        assertEquals(1000, blocks.get(0).end);
        assertEquals(4000, blocks.get(1).start);
    }
    @Test public void sharedSourceBoundsLongWordTimedPhrasesButKeepsUntimedParagraphs() {
        StringBuilder words = new StringBuilder();
        for (int i = 0; i < 24; i++) words.append(s(i * 250, " lengthyword"));
        for (var block : policy(p(0, 6000, words.toString())).sourceBlocks("en"))
            assertTrue(block.text.codePointCount(0, block.text.length()) <= 80);
        String paragraph = "A native paragraph has no internal word times and must remain intact even when its text is fairly long.";
        var blocks = policy(p(0, 6000, paragraph)).sourceBlocks("en");
        assertEquals(1, blocks.size());
        assertEquals(paragraph, blocks.get(0).text);
    }

    @Test public void sharedSourceBalancesShortPunctuationTailsWithoutOversizedMerges() {
        StringBuilder words = new StringBuilder();
        for (int i = 0; i < 40; i++) words.append(s(i * 200, " word" + i + (i == 9 || i == 17 ? "." : "")));
        var blocks = policy(p(0, 8000, words.toString())).sourceBlocks("en");
        for (var block : blocks) {
            assertTrue(block.text.split("\\s+").length <= 15);
            assertTrue(block.end - block.start >= 1500);
        }
    }

    @Test public void sharedSourceKeepsClearAfterNormalizingNativeWraps() {
        var source = StableCaptionBlockPolicy.parseSource(CaptionXml.read(xml(
                p(0, 5000, "Hello\nthere.") + p(1000, 1000, "\n")
                + p(5000, 3000, "Another\nphrase."))));
        assertNotNull(source);
        var blocks = source.sourceBlocks("en");
        assertEquals(2, blocks.size());
        assertEquals("Hello there.", blocks.get(0).text);
        assertEquals(1000, blocks.get(0).end);
        assertEquals(5000, blocks.get(1).start);
        assertEquals("Another phrase.", blocks.get(1).text);
    }

    @Test public void sharedSourceAcceptsNativeGroupedAsrWithoutInventingWordTimes() {
        byte[] input = xml(p(0, 5880, "Everyone's final straw with Windows is a\nlittle bit different. Maybe it's a")
                + p(4080, 6840, "headline about yet another privacy\nissue. Maybe it's an update at a really"));
        var source = parse(input);
        var display = StableCaptionBlockPolicy.parseForStableBlocks(CaptionXml.read(input));
        assertNotNull(display);
        assertEquals(4080, display.sourceBlocks("en", false).getFirst().end);
        assertNotNull(source);
        var blocks = source.sourceBlocks("en");
        assertEquals(2, blocks.size());
        assertEquals(0, blocks.get(0).start);
        assertEquals(4080, blocks.get(0).end);
        assertEquals(4080, blocks.get(1).start);
        assertEquals(10920, blocks.get(1).end);
        assertFalse(blocks.get(0).text.contains("\n"));
        assertTrue(blocks.get(0).text.contains("a little"));
    }

    @Test public void providerLimitCountsWordsAfterHostWrapsAndPreservesAnOversizedAtom() {
        for (String space : List.of(" ", "   ", "\t", "\r\n", " \n\n ")) {
            String exact = String.join(space, java.util.Collections.nCopies(15, "word"));
            var blocks = policy(p(0, 4000, s(0, exact)) + p(4100, 4000, s(0, exact + " extra")))
                    .sourceBlocks("en", false);
            assertEquals(2, blocks.size());
            assertTrue(blocks.getFirst().fits);
            assertFalse(blocks.getLast().fits);
            assertEquals("word ".repeat(15) + "extra", blocks.getLast().text);
            assertEquals(4100, blocks.getLast().start);
        }
    }

    @Test
    public void sharedSourceScheduleUsesNativeWordBoundariesAndKeepsAllText() {
        StringBuilder words = new StringBuilder();
        for (int i = 0; i < 40; i++) words.append(s(i * 200, (i == 0 ? "" : " ") + "word" + i));
        var policy = policy(p(0, 8000, words.toString()));
        var blocks = policy.sourceBlocks("en");
        assertFalse(blocks.isEmpty());
        assertEquals(0, blocks.get(0).start);
        assertEquals(8000, blocks.get(blocks.size() - 1).end);
        for (var block : blocks) {
            assertTrue(block.end - block.start >= 1500);
            assertTrue(block.text.split("\\s+").length <= 15);
        }
        assertEquals(policy.plan(t -> true).stream().map(b -> b.text).collect(Collectors.joining()).replaceAll("\\s+", ""),
                blocks.stream().map(b -> b.text).collect(Collectors.joining()).replaceAll("\\s+", ""));
    }

    @Test
    public void sharedSourceScheduleBalancesShortTailWithoutInventingTime() {
        StringBuilder words = new StringBuilder();
        for (int i = 0; i < 31; i++) words.append(s(i * 200, "你"));
        var blocks = policy(p(0, 6200, words.toString())).sourceBlocks("zh-Hans");
        assertEquals(2, blocks.size());
        assertEquals(0, blocks.get(0).start);
        assertEquals(6200, blocks.get(1).end);
        assertEquals(31, blocks.stream().mapToInt(b -> b.text.codePointCount(0, b.text.length())).sum());
        for (var block : blocks) assertTrue(block.end - block.start >= 1500);
    }

    @Test
    public void sharedSourceScheduleNeverMergesAcrossClear() {
        var blocks = policy(p(0, 5000, "Hello there.") + p(1000, 1000, "")
                + p(5000, 3000, "Another sentence.")).sourceBlocks("en");
        assertEquals(2, blocks.size());
        assertEquals(1000, blocks.get(0).end);
        assertNull(StableCaptionBlockPolicy.at(blocks, 3000));
        assertEquals(5000, blocks.get(1).start);
    }

    @Test
    public void sharedSourceScheduleDoesNotCutWordFragmentsOrUnicode() {
        var blocks = policy(p(0, 6000, s(0, "trans") + s(1000, "lation")
                + s(2000, " stays") + s(3000, " intact 🐸."))).sourceBlocks("en");
        assertEquals(1, blocks.size());
        assertEquals("translation stays intact 🐸.", blocks.get(0).text);
        assertTrue(blocks.get(0).fits);
    }

    @Test
    public void alreadyCenteredFrameRetainsItsNativeList() {
        var frame = new StableCaptionBlocks.Frame(new StableCaptionBlocks.State(false), 0, 0);
        var cue = new StableCaptionBlocks.Cue() {
            @Override public CharSequence patch_getOriginalCaptionFull() { return "native"; }
            @Override public boolean patch_isCaptionVisible() { return true; }
            @Override public int patch_getCaptionId() { return 0; }
            @Override public CharSequence patch_getOriginalCaptionVisible() { return "native"; }
            @Override public StableCaptionBlocks.Frame patch_getBlockFrame() { return frame; }
            @Override public Object patch_copyBlockFrame(StableCaptionBlocks.Frame requested) {
                assertSame(frame, requested);
                return this;
            }
        };
        List<?> original = List.of(cue);
        assertSame(original, StableCaptionBlocks.centerBlocks(original));
    }

    @Test
    public void sharedDocumentKeepsSourcePlanWhenRepairRemovesOrphanEvents() {
        byte[] source =
                ("<timedtext format='3'><head><ws id='1' mh='2'/></head>"
                                + "<body><w t='0' id='1' ws='1'/>"
                                + p(0, 2000, "one")
                                + "<p t='1000' d='1000' w='1' a='1'>\n</p>"
                                + "<p t='1500' d='2000' w='1' a='1'>\n</p>"
                                + p(2000, 4000, "two")
                                + "</body></timedtext>")
                        .getBytes(StandardCharsets.UTF_8);
        var document = CaptionXml.read(source);
        assertNotNull(document);
        var policy = StableCaptionBlockPolicy.parseSource(document);
        assertNotNull(policy);
        var before = policy.plan(text -> true);
        byte[] repaired = TranslatedRollingCaptionPolicy.repair(source, document);
        assertNotSame(source, repaired);
        assertEquals(2, document.getElementsByTagName("p").getLength());
        assertEquals(4, CaptionXml.read(source).getElementsByTagName("p").getLength());
        var after = policy.plan(text -> true);
        assertEquals(before.size(), after.size());
        for (int i = 0; i < before.size(); i++) {
            assertEquals(before.get(i).start, after.get(i).start);
            assertEquals(before.get(i).end, after.get(i).end);
            assertEquals(before.get(i).text, after.get(i).text);
        }
        assertSame(repaired, TranslatedRollingCaptionPolicy.repair(repaired, CaptionXml.read(repaired)));
        assertSame(source, TranslatedRollingCaptionPolicy.repair(source, null));
    }

    @Test
    public void preservesSeparatelyTimedWhitespaceWithoutInventingWordTimes() {
        var policy = policy(p(0, 4000, s(0, "hello") + s(500, " ") + s(1000, "world")));
        var blocks = policy.plan(text -> true);
        assertEquals("hello world", blocks.get(0).text);
        assertEquals(0, blocks.get(0).start);
        assertEquals(1000, policy.templateTime(1100));

        var spaced = policy(p(0, 4000, s(0, "  one  ") + s(500, "\t two") + s(1000, "  three\t ")));
        assertEquals("one two three", display(spaced, 48).getFirst().text);
        assertEquals("one two three", spaced.sourceBlocks("en", false).getFirst().text);
    }

    @Test
    public void joinsAdjacentSourceParagraphsIntoOneReadableBlock() {
        var p =
                policy(
                        p(0, 4000, s(0, "one ") + s(1000, "two"))
                                + p(2000, 5000, s(0, "three ") + s(1000, "four")));
        var b = p.plan(text -> text.length() <= 24);
        assertEquals(1, b.size());
        assertEquals("one two three four", b.get(0).text);
        assertEquals(0, b.get(0).start);
        assertEquals(7000, b.get(0).end);
    }

    private static List<StableCaptionBlockPolicy.Block> display(StableCaptionBlockPolicy policy, int width) {
        return policy.planDisplay(width, width, true, StableCaptionBlockPolicyTest::measureDisplayText);
    }

    private static StableCaptionBlockPolicy.Lines measureDisplayText(String text, int limit) {
        BreakIterator boundaries = BreakIterator.getLineInstance(Locale.ROOT);
        boundaries.setText(text);
        int lines = 1, widest = 0, start = boundaries.first(), lineStart = start;
        for (int end = boundaries.next(); end != BreakIterator.DONE; end = boundaries.next()) {
            String candidate = text.substring(lineStart, end).stripTrailing();
            if (candidate.codePointCount(0, candidate.length()) > limit && start > lineStart) {
                String completed = text.substring(lineStart, start).stripTrailing();
                widest = Math.max(widest, completed.codePointCount(0, completed.length()));
                lineStart = start;
                lines++;
            }
            start = end;
        }
        String last = text.substring(lineStart).stripTrailing();
        return new StableCaptionBlockPolicy.Lines(lines, Math.max(widest, last.codePointCount(0, last.length())));
    }

    @Test
    public void automaticWidthPreservesTimedUnicodeAcrossGeometryChanges() {
        var policy = policy(p(0, 6800, s(0, "النص ") + s(1600, "التجريبي. ")
                + s(3200, "今日は晴れ。 ") + s(4900, "emoji 👩‍💻.")));
        var provider = policy.sourceBlocks("ar");
        for (int cap : new int[]{32, 16, 32}) {
            var blocks = display(policy, cap);
            assertEquals("النص التجريبي. 今日は晴れ。 emoji 👩‍💻.",
                    String.join(" ", blocks.stream().map(block -> block.text).toList()));
            long end = 0;
            for (var block : blocks) {
                assertEquals(end, block.start);
                assertTrue(block.fits);
                assertTrue(block.layoutWidth <= cap);
                assertTrue(measureDisplayText(block.text, block.layoutWidth).fits(block.layoutWidth));
                assertSame(block, StableCaptionBlockPolicy.at(blocks, block.start));
                end = block.end;
            }
            assertEquals(6800, end);
            assertSame(provider, policy.sourceBlocks("ar"));
        }
    }

    @Test
    public void automaticWidthSplitsAWidePageOnlyWithReadingTimeOnBothSides() {
        StableCaptionBlockPolicy.Measure measure = StableCaptionBlockPolicyTest::measureDisplayText;
        String first = s(0, "Turn left here.");
        var policy = policy(p(1000, 6000, first + s(3000, " Then turn back.")));
        var pages = policy.planDisplay(20, 8, true, measure);
        assertEquals(List.of("Turn left here.", "Then turn back."), pages.stream().map(b -> b.text).toList());
        assertEquals(4000, pages.getFirst().end);
        assertEquals(pages.getFirst().end, pages.getLast().start);
        assertTrue(pages.stream().allMatch(b -> b.fits && b.layoutWidth <= 10));

        var early = policy(p(1000, 6000, first + s(2999, " Then turn back.")));
        assertEquals(1, early.planDisplay(20, 8, true, measure).size());
    }

    @Test
    public void automaticWidthKeepsShortTextOnOneLineAndUsesBoundedWidthBands() {
        assertEquals(20, StableCaptionBlockPolicy.automaticDisplayWidth(40, 80,
                width -> measureDisplayText("short", width)));
        assertEquals(40, StableCaptionBlockPolicy.automaticDisplayWidth(40, 80,
                width -> new StableCaptionBlockPolicy.Lines(2, 35)));
        assertEquals(50, StableCaptionBlockPolicy.automaticDisplayWidth(40, 80,
                width -> new StableCaptionBlockPolicy.Lines(width >= 50 ? 2 : 3, width)));
        assertEquals(80, StableCaptionBlockPolicy.automaticDisplayWidth(40, 80,
                width -> new StableCaptionBlockPolicy.Lines(3, width)));
        assertEquals(32, CaptionViewportPolicy.preferredReadingWidth(36, 2f));
        assertEquals(20, CaptionViewportPolicy.preferredReadingWidth(36, 0.5f));
    }

    @Test
    public void automaticWidthReservesFontScaledRoomNearTheViewportLimit() {
        assertEquals(1, CaptionViewportPolicy.preferredReadingWidth(1, 4f));
        assertEquals(30, CaptionViewportPolicy.preferredReadingWidth(32, 1f));
        assertEquals(50, CaptionViewportPolicy.preferredReadingWidth(54, 2f));
        assertEquals(40, CaptionViewportPolicy.preferredReadingWidth(80, 1f));
    }

    @Test
    public void automaticWidthTriesOneIntermediateBandBeforeTheLimit() {
        var widths = new java.util.ArrayList<Integer>();
        assertEquals(57, StableCaptionBlockPolicy.automaticDisplayWidth(40, 65, width -> {
            widths.add(width);
            return new StableCaptionBlockPolicy.Lines(width >= 55 ? 2 : 3, width);
        }));
        assertEquals(List.of(40, 50, 57), widths);
        assertEquals(65, StableCaptionBlockPolicy.automaticDisplayWidth(40, 65,
                width -> new StableCaptionBlockPolicy.Lines(3, width)));
    }

    @Test
    public void automaticWidthKeepsSavedManualDefaultsAndExplicitMode() {
        assertTrue(CaptionViewportPolicy.automaticWidthEnabled(-1, false, false));
        assertFalse(CaptionViewportPolicy.automaticWidthEnabled(-1, true, false));
        assertFalse(CaptionViewportPolicy.automaticWidthEnabled(-1, false, true));
        assertTrue(CaptionViewportPolicy.automaticWidthEnabled(1, true, true));
        assertFalse(CaptionViewportPolicy.automaticWidthEnabled(0, false, false));
    }

    @Test
    public void keepsAnIndivisibleLongDisplayBlockWholeOnNativeFallback() {
        String phrase = "several words but only one trustworthy timestamp";
        var source = policy(p(1000, 3000, s(0, phrase)));
        var blocks = display(source, 10);
        assertEquals(1, blocks.size());
        var block = blocks.getFirst();
        assertFalse(block.fits);
        assertTrue(block.text.isEmpty());
        assertEquals(phrase, source.sourceBlocks("en").getFirst().text);
        assertEquals(1000, block.start);
        assertEquals(4000, block.end);
    }

    @Test
    public void usesSourceBoundariesAndKeepsWholeBlockStable() {
        var p =
                policy(
                        p(
                                0,
                                6000,
                                s(0, "one ")
                                        + s(1000, "two ")
                                        + s(2000, "three ")
                                        + s(3000, "four ")
                                        + s(4000, "five")));
        var b = p.plan(text -> text.length() <= 14);
        assertTrue(b.size() > 1);
        for (var block : b) {
            assertEquals(0, block.start % 1000);
            assertTrue(block.fits);
            assertTrue(block.text.length() <= 14);
            assertTrue(block.end > block.start);
        }
        assertEquals(
                "one two three four five",
                String.join(" ", b.stream().map(x -> x.text).toArray(String[]::new)));
    }

    @Test
    public void redistributesShortTailWhenBothPiecesStillFit() {
        var p =
                policy(
                        p(
                                0,
                                6500,
                                s(0, "a ")
                                        + s(1500, "b ")
                                        + s(3000, "c ")
                                        + s(4500, "d ")
                                        + s(6000, "e")));
        var b = p.plan(text -> text.length() <= 7);
        assertEquals(2, b.size());
        assertTrue(b.get(0).end - b.get(0).start >= 1500);
        assertTrue(b.get(1).end - b.get(1).start >= 1500);
    }

    @Test
    public void sameTimeAtomsCannotBecomeTwoDifferentBlocks() {
        var p = policy(p(0, 4000, s(0, "one ") + s(0, "two ") + s(2000, "three")));
        var b = p.plan(text -> text.length() <= 5);
        assertEquals("one two", b.get(0).text);
        assertFalse(b.get(0).fits);
        assertEquals(2000, b.get(1).start);
    }

    @Test
    public void sourceGapsStayEmptyAndPreviewIsBounded() {
        var p =
                policy(
                        p(0, 1000, s(0, "first"))
                                + p(4000, 2000, s(0, "second"))
                                + p(20000, 1000, s(0, "third")));
        var b = p.plan(text -> true);
        assertEquals(3, b.size());
        assertEquals(1000, b.get(0).end);
        assertEquals(4000, b.get(1).start);
        var slow = policy(p(0, 14000, s(0, "first ") + s(10000, "second"))).plan(text -> true);
        assertEquals(2, slow.size());
        assertEquals(10000, slow.get(0).end);
    }

    @Test
    public void preservesUnicodeWithoutSplittingAtomicText() {
        for (String text : List.of("שלום עולם", "مرحبا بالعالم", "日本語字幕", "👩🏽‍💻 merhaba")) {
            var b = policy(p(0, 3000, s(0, text))).plan(value -> true);
            assertEquals(text, b.get(0).text);
        }
    }

    @Test
    public void unsupportedStructureFallsBackBeforePresentation() {
        assertNull(parse(xml("<w t='1' id='2'/>" + p(0, 1000, "hello"))));
        assertNull(parse(xml(p(0, 1000, "<b>styled</b>"))));
        assertNull(parse(xml(p(0, 1000, s(500, "a ") + s(100, "b")))));
    }

    @Test
    public void recognizesOnlyVerifiedAutomaticTracks() {
        assertTrue(
                AutoTranslateCaptionsPatch.isAutomaticCaption(
                        "a.en", "https://www.youtube.com/api/timedtext?kind=asr"));
        assertTrue(
                AutoTranslateCaptionsPatch.isAutomaticCaption(
                        "ta.en.tr", "https://www.youtube.com/api/timedtext?kind=asr&tlang=tr"));
        assertFalse(
                AutoTranslateCaptionsPatch.isAutomaticCaption(
                        ".en", "https://www.youtube.com/api/timedtext?kind=asr"));
        assertFalse(
                AutoTranslateCaptionsPatch.isAutomaticCaption(
                        "a.en", "https://evil.example/api/timedtext?kind=asr"));
    }

    @Test
    public void planIsSeekableAndDoesNotInventSubspanTimes() {
        var p = policy(p(0, 16000, s(0, "a ") + s(4000, "b ") + s(8000, "c ") + s(12000, "d")));
        var plan = p.plan(text -> true);
        assertEquals(2, plan.size());
        assertSame(plan.get(0), StableCaptionBlockPolicy.at(plan, 100));
        assertSame(plan.get(1), StableCaptionBlockPolicy.at(plan, 12500));
        assertSame(plan.get(0), StableCaptionBlockPolicy.at(plan, 100));
        assertNull(StableCaptionBlockPolicy.at(plan, 16000));
        assertEquals(
                "a b c d", String.join(" ", plan.stream().map(b -> b.text).toArray(String[]::new)));
    }

    @Test
    public void longUnbreakableSegmentIsMarkedForNativeFallback() {
        var plan = policy(p(0, 4000, s(0, "unbreakable"))).plan(text -> false);
        assertEquals(1, plan.size());
        assertFalse(plan.get(0).fits);
        assertEquals("unbreakable", plan.get(0).text);
    }

    @Test
    public void styledAndOversizedAtomicSourcesRemainNative() {
        String styled =
                "<timedtext format='3'><head><pen id='1' b='1'/></head><body><w t='0' id='1'/>"
                        + p(0, 1000, "style")
                        + "</body></timedtext>";
        assertNull(parse(styled.getBytes(StandardCharsets.UTF_8)));
        assertNull(
                parse(
                        xml(p(0, 1000, s(0, "x".repeat(3000)) + s(0, "y".repeat(3000))))));
    }

    @Test
    public void sourcePunctuationIsNotSeparatedIntoAnOrphanToken() {
        var plan =
                policy(p(0, 3000, "hello") + p(1000, 3000, ".") + p(2000, 3000, "world"))
                        .plan(text -> true);
        assertEquals("hello. world", plan.get(0).text);
    }

    @Test
    public void emptySourceParagraphCreatesAnActualGap() {
        var p =
                policy(
                        p(0, 5000, s(0, "first"))
                                + p(1000, 2000, "")
                                + p(3000, 2000, s(0, "second")));
        var blocks = p.plan(text -> true);
        assertEquals(2, blocks.size());
        assertEquals(1000, blocks.get(0).end);
        assertNull(StableCaptionBlockPolicy.at(blocks, 2000));
    }

    @Test
    public void balancesReadingLoadBeforeDenseTranslationAfterShortGap() {
        String first =
                s(0, "Aksi ")
                        + s(320, "takdirde, ")
                        + s(640, "geri ")
                        + s(960, "kalanını ")
                        + s(1280, "olduğu ")
                        + s(1600, "gibi ")
                        + s(1920, "bırakın");
        String[] words =
                "bunu yapmanıza izin vermeden önce Windows'taki yönetici erişimine kabaca eşdeğer olan sudo'yu gerektirerek size bunu hatırlatacaktır."
                        .split(" ");
        StringBuilder dense = new StringBuilder();
        for (int i = 0; i < words.length; i++) dense.append(s(i * 101, words[i] + " "));
        var p =
                policy(
                        p(505359, 4400, first)
                                + p(507440, 4959, s(0, "ve ") + s(2159, "Linux,"))
                                + p(514159, 3281, dense.toString()));
        for (var blocks : List.of(p.plan(text -> text.length() <= 110), display(p, 55))) {
            double worst = 0;
            for (var b : blocks) {
                assertTrue(b.fits);
                worst = Math.max(worst, b.text.length() * 1000.0 / (b.end - b.start));
            }
            assertTrue("dense translation must borrow reading time, worst=" + worst, worst < 40);
        }
    }

    @Test
    public void borrowsShortUnclearedGapButNeverRevivesExplicitClear() {
        var p = policy(p(0, 1000, "first") + p(2500, 1000, "second"));
        var blocks = p.plan(text -> text.length() <= 6);
        assertEquals(2500, blocks.get(0).end);
        assertEquals(0, p.templateTime(2000));
        assertEquals(-1, p.templateTime(999, true));
        assertEquals(0, p.templateTime(1000, true));
        assertEquals(0, p.templateTime(2499, true));
        assertEquals(-1, p.templateTime(2500, true));
        assertNotNull(StableCaptionBlockPolicy.at(blocks, 2000));
        var cleared = policy(p(0, 3000, "first") + p(1000, 1000, "") + p(2500, 1000, "second"));
        assertEquals(-1, cleared.templateTime(2000));
        assertNull(StableCaptionBlockPolicy.at(cleared.plan(text -> true), 2000));
        assertEquals(-1, cleared.templateTime(-1));
        assertEquals(-1, cleared.templateTime(4000));
    }

    @Test
    public void neverCutsTimedPartsInsideOneWord() {
        var blocks =
                policy(p(0, 3000, s(0, "win") + s(1000, "dows") + s(2000, ".")))
                        .plan(text -> text.length() <= 4);
        assertEquals(1, blocks.size());
        assertEquals("windows.", blocks.get(0).text);
        assertFalse(blocks.get(0).fits);
    }
    @Test
    public void japaneseTimedPhrasesCanBreakWithoutAsciiSpaces() {
        var source = policy(p(0, 6000,
                s(0, "今日は日本語を勉強します。") + s(3000, "明日は友達と学校に行きます。")));
        var blocks = source.plan(text -> text.codePointCount(0, text.length()) <= 26);
        assertEquals(2, blocks.size());
        assertEquals("今日は日本語を勉強します。", blocks.get(0).text);
        assertEquals("明日は友達と学校に行きます。", blocks.get(1).text);
        assertTrue(blocks.get(0).fits && blocks.get(1).fits);
        assertEquals(3000, blocks.get(0).end);
        assertEquals(3000, blocks.get(1).start);
    }

    @Test
    public void chineseTimedPhrasesPreserveTextAndSourceTimes() {
        var source = policy(p(0, 6000,
                s(0, "今天我们一起学习中文。") + s(3000, "明天我们一起去学校。")));
        var blocks = source.plan(text -> text.length() <= 14);
        assertEquals(2, blocks.size());
        assertEquals("今天我们一起学习中文。", blocks.get(0).text);
        assertEquals("明天我们一起去学校。", blocks.get(1).text);
        assertTrue(blocks.get(0).fits && blocks.get(1).fits);
        assertEquals(0, blocks.get(0).start);
        assertEquals(6000, blocks.get(1).end);
    }

    @Test
    public void timedLatinFragmentsDoNotCreateWordBreaks() {
        var source = policy(p(0, 6000,
                s(0, "inter") + s(1000, "national") + s(3000, " words")));
        var blocks = source.plan(text -> text.length() <= 9);
        assertEquals("international", blocks.get(0).text);
        assertFalse(blocks.get(0).fits);
        assertEquals("words", blocks.get(1).text);
    }

    private static org.w3c.dom.Document doc(String body) {
        return CaptionXml.read(("<timedtext format='3'><head/><body><w t='0' id='1'/>"
                + body + "</body></timedtext>").getBytes(StandardCharsets.UTF_8));
    }

    @Test public void sourceSnapshotIsImmutable() {
        var document = doc(p(0, 4000, "original"));
        var source = StableCaptionBlockPolicy.parseSource(document);
        document.getElementsByTagName("p").item(0).setTextContent("changed");
        assertEquals("original", source.sourceBlocks("en").get(0).text);
    }
    @Test
    public void manualPositionsAreNotEligibleForDualReflow() {
        var positioned = doc(p(0, 4000, "hello"));
        var head = positioned.getElementsByTagName("head").item(0);
        var position = positioned.createElement("wp");
        position.setAttribute("id", "1");
        position.setAttribute("ah", "10");
        position.setAttribute("av", "10");
        head.appendChild(position);
        assertNotNull(StableCaptionBlockPolicy.parseSource(positioned));
        assertNull(StableCaptionBlockPolicy.parseManual(positioned));
        var inline = doc(p(0, 4000, "hello"));
        ((org.w3c.dom.Element) inline.getElementsByTagName("w").item(0)).setAttribute("wp", "1");
        assertNull(StableCaptionBlockPolicy.parseManual(inline));
    }

    @Test
    public void plainManualAndAutomaticWindowStylesRemainEligible() {
        assertNotNull(StableCaptionBlockPolicy.parseManual(doc(p(0, 4000, "hello"))));
        var automatic = doc(p(0, 4000, "hello"));
        automatic.getElementsByTagName("head").item(0).appendChild(automatic.createElement("ws"));
        assertNotNull(StableCaptionBlockPolicy.parseSource(automatic));
        assertNotNull(StableCaptionBlockPolicy.parseManual(automatic));
    }
    @Test public void manualCuesKeepTheirOwnClockAndDoNotMergeAcrossShortGaps() {
        var document = CaptionXml.read(("<timedtext format='3'><head/><body>"
                + "<p t='1000' d='1000'>First\nphrase.</p>"
                + "<p t='2200' d='1800'>Next phrase.</p></body></timedtext>").getBytes(StandardCharsets.UTF_8));
        var manual = StableCaptionBlockPolicy.parseManual(document);
        assertNotNull(manual);
        for (var blocks : List.of(manual.sourceBlocks("en"), manual.plan(text -> true))) {
            assertEquals(2, blocks.size());
            assertEquals("First phrase.", blocks.get(0).text);
            assertEquals(1000, blocks.get(0).start);
            assertEquals(2000, blocks.get(0).end);
            assertEquals(2200, blocks.get(1).start);
            assertEquals(4000, blocks.get(1).end);
        }
        assertEquals("First\nphrase.", document.getElementsByTagName("p").item(0).getTextContent());
    }
    @Test public void punctuationLeadingManualCueCannotMergeAcrossAuthorBoundary() {
        var manual = StableCaptionBlockPolicy.parseManual(doc(p(1000, 1000, "First") + p(2200, 1800, ", continued.")));
        assertNotNull(manual);
        for (var blocks : List.of(manual.sourceBlocks("en"), manual.plan(text -> true))) {
            assertEquals(2, blocks.size());
            assertEquals("First", blocks.get(0).text);
            assertEquals(2000, blocks.get(0).end);
            assertEquals(2200, blocks.get(1).start);
        }
    }
    @Test public void standardBottomCenterManualWindowIsEligible() {
        String xml = "<timedtext format='3'><head><ws id='0'/><ws id='1' ju='2'/>"
                + "<wp id='0'/><wp id='1' ap='7' ah='50' av='100' rc='2' cc='40'/></head>"
                + "<body><w t='0' id='1' wp='1' ws='1'/>"
                + p(1000, 3000, "Normal caption.") + "</body></timedtext>";
        assertNotNull(StableCaptionBlockPolicy.parseManual(CaptionXml.read(xml.getBytes(StandardCharsets.UTF_8))));
        assertNull(StableCaptionBlockPolicy.parseManual(CaptionXml.read(xml.replace("ah='50'", "ah='10'").getBytes(StandardCharsets.UTF_8))));
        assertNull(StableCaptionBlockPolicy.parseManual(CaptionXml.read(xml.replace("ju='2'", "ju='0'").getBytes(StandardCharsets.UTF_8))));
        assertNull(StableCaptionBlockPolicy.parseManual(CaptionXml.read(xml.replace("ws='1'", "ws='9'").getBytes(StandardCharsets.UTF_8))));
    }
    @Test public void manualWindowWithNonstandardGridStaysNative() {
        String xml = "<timedtext format='3'><head><wp id='1' ap='7' ah='50' av='100' rc='2' cc='40'/>"
                + "</head><body><w t='0' id='1' wp='1'/>"
                + p(1000, 1000, "One.") + "</body></timedtext>";
        for (String grid : List.of("rc='2' cc='40'", "rc='0' cc='0'", "")) {
            assertNotNull(grid, StableCaptionBlockPolicy.parseManual(CaptionXml.read(
                    xml.replace("rc='2' cc='40'", grid).getBytes(StandardCharsets.UTF_8))));
        }
        for (String grid : List.of("rc='1' cc='40'", "rc='3' cc='40'", "rc='2' cc='12'",
                "rc='2' cc='80'", "rc='-1' cc='40'", "rc='2' cc='bad'")) {
            assertNull(grid, StableCaptionBlockPolicy.parseManual(CaptionXml.read(
                    xml.replace("rc='2' cc='40'", grid).getBytes(StandardCharsets.UTF_8))));
        }
    }

    @Test public void manualAppendNewlineIsNotSilentlyDropped() {
        String body = p(1000, 1000, "One.")
                + "<p t='1500' d='500' w='1' a='1'>&#10;</p>"
                + p(2200, 1000, "Two.");
        assertNull(StableCaptionBlockPolicy.parseManual(doc(body)));
        // Keep the existing automatic source-wrap policy.
        assertNotNull(StableCaptionBlockPolicy.parseSource(doc(body)));
    }

    @Test public void manualOverlapsAndTimedKaraokeStayNative() {
        assertNull(StableCaptionBlockPolicy.parseManual(doc(p(1000, 3000, "one") + p(2000, 3000, "two"))));
        assertNull(StableCaptionBlockPolicy.parseManual(doc(p(1000, 3000, s(0, "one") + s(500, " two")))));
    }

    @Test public void longVideoCaptionClockDoesNotDiscardEarlierCues() {
        var document = doc(p(264000, 3000, "Earlier phrase.") + p(9000000, 3000, "Later phrase."));
        for (var policy : new StableCaptionBlockPolicy[]{StableCaptionBlockPolicy.parseManual(document), StableCaptionBlockPolicy.parseSource(document)}) {
            assertNotNull(policy);
            var blocks = policy.sourceBlocks("en");
            //noinspection DataFlowIssue
            assertEquals("Earlier phrase.", StableCaptionBlockPolicy.at(blocks, 265000).text);
            //noinspection DataFlowIssue
            assertEquals("Later phrase.", StableCaptionBlockPolicy.at(blocks, 9001000).text);
            assertEquals(9003000, blocks.get(1).end);
        }
    }
    @Test public void overflowingCaptionClockStaysNative() {
        String body = "<p t='9223372036854775000' d='3000' w='1'>Overflow.</p>";
        assertNull(StableCaptionBlockPolicy.parseManual(doc(body)));
        assertNull(StableCaptionBlockPolicy.parseSource(doc(body)));
    }


    @Test
    public void replansTimedWordsAcrossWidthAndMetricChangesWithoutChangingSourceClock() {
        String[] words = {"alpha ", "bravo ", "charlie ", "delta ", "echo ", "foxtrot."};
        StringBuilder segments = new StringBuilder();
        for (int i = 0; i < words.length; i++) segments.append(s(i * 1200, words[i]));
        var source = policy(p(0, 8400, segments.toString()));
        var providerSource = source.sourceBlocks("en");
        for (int glyphWidth : new int[]{1, 2, 3}) {
            int widestBlockCount = 0;
            for (int percent : new int[]{100, 80, 65, 50, 100}) {
                int limit = CaptionViewportPolicy.limitWindowWidth(68, 68, 8, percent) - 8;
                StableCaptionBlockPolicy.Measure metrics = (text, width) -> {
                    int capacity = Math.max(1, width / glyphWidth);
                    return new StableCaptionBlockPolicy.Lines(
                            (text.length() + capacity - 1) / capacity,
                            Math.min(capacity, text.length()) * glyphWidth);
                };
                var blocks = source.planDisplay(limit, limit, false, metrics);
                assertEquals(String.join("", words), String.join(" ", blocks.stream().map(b -> b.text).toList()));
                if (percent == 100) {
                    if (widestBlockCount == 0) widestBlockCount = blocks.size();
                    else assertEquals(widestBlockCount, blocks.size());
                } else if (percent == 50 && glyphWidth == 3) {
                    assertTrue(blocks.size() > widestBlockCount);
                }
                long end = 0;
                for (var block : blocks) {
                    assertTrue(block.fits);
                    assertTrue(block.layoutWidth > 0 && block.layoutWidth <= limit);
                    assertTrue(metrics.measure(block.text, block.layoutWidth).fits(block.layoutWidth));
                    assertEquals(0, block.start % 1200);
                    assertEquals(end, block.start);
                    end = block.end;
                }
                assertEquals(8400, end);
                for (var block : blocks.reversed()) {
                    assertSame(block, StableCaptionBlockPolicy.at(blocks, block.start));
                }
                assertSame(providerSource, source.sourceBlocks("en"));
            }
        }
    }

    @Test
    public void displayPlanPrefersCompletePhrasesAtRealSegmentBoundaries() {
        String sentence = "One short example is enough. Then we can compare the next result carefully.";
        String[] words = sentence.split("(?= )");
        StringBuilder segments = new StringBuilder();
        for (int i = 0; i < words.length; i++) segments.append(s(i * 360, words[i]));
        int duration = words.length * 360 + 280;
        int secondStart = 1000 + words.length * 360 + 650;
        var policy = policy(p(1000, duration, segments.toString())
                + p(secondStart, duration, segments.toString()));
        var providerPlan = policy.sourceBlocks("en");
        var display = policy.planDisplay(60, 33, true, StableCaptionBlockPolicyTest::measureDisplayText);
        assertEquals(List.of("One short example is enough.", "Then we can compare the next result carefully.",
                        "One short example is enough.", "Then we can compare the next result carefully."),
                display.stream().map(block -> block.text).toList());
        assertEquals(List.of(1000L, 2800L, (long) secondStart, secondStart + 1800L),
                display.stream().map(block -> block.start).toList());
        for (var block : display) {
            assertTrue(block.fits);
            assertTrue(block.end - block.start >= 1500);
            assertTrue(measureDisplayText(block.text, block.layoutWidth).fits(block.layoutWidth));
        }
        assertSame(providerPlan, policy.sourceBlocks("en"));
    }

    @Test
    public void displayPlanDistributesReadingTimeWhenNoAllLongPlanFits() {
        var policy = policy(p(0, 6400, s(0, "one") + s(511, " makes") + s(920, " a")
                + s(1059, " second") + s(1309, " example") + s(1768, " for") + s(2308, " testing")
                + s(2576, " the") + s(2770, " caption") + s(2886, " line") + s(3052, " timing.")));
        var blocks = policy.planDisplay(16, 16, true, StableCaptionBlockPolicyTest::measureDisplayText);
        assertEquals(List.of(0L, 1309L, 2770L), blocks.stream().map(block -> block.start).toList());
        assertEquals("one makes a second example for testing the caption line timing.",
                String.join(" ", blocks.stream().map(block -> block.text).toList()));
        assertEquals(6400L, blocks.getLast().end);
        assertTrue(blocks.stream().allMatch(block -> block.fits));
    }

    @Test
    public void denseTranslatedRowCanBorrowTimeFromItsNeighbors() {
        // A sparse row followed by 19 tokens in 1.8 s, then another sparse row.
        StringBuilder dense = new StringBuilder();
        for (int i = 0; i < 19; i++) dense.append(s(i * 100, " token" + i));
        var input = xml(p(6800, 4520, s(0, "One") + s(920, " more") + s(1840, " thought"))
                + p(9080, 4320, dense.toString())
                + p(11320, 5120, s(0, " near") + s(800, " the") + s(1600, " end.")));
        var policy = StableCaptionBlockPolicy.parseForStableBlocks(CaptionXml.read(input));
        var blocks = display(policy, 50);
        assertEquals("One more thought " + String.join(" ", java.util.stream.IntStream.range(0, 19)
                        .mapToObj(i -> "token" + i).toList()) + " near the end.",
                String.join(" ", blocks.stream().map(block -> block.text).toList()));
        assertEquals(6800, blocks.getFirst().start);
        assertEquals(16440, blocks.getLast().end);
        assertTrue(blocks.getFirst().text.contains("token0"));
        for (var block : blocks) {
            assertTrue(block.fits);
            assertTrue(block.end - block.start >= 1500);
            assertTrue(block.text.length() * 1000.0 / (block.end - block.start) < 40);
        }
    }

    @Test
    public void previewBoundsSourceOnsetsWithoutTruncatingExposure() {
        for (int onset : List.of(8000, 8001)) {
            var pages = display(policy(p(0, 12000, s(0, "first") + s(onset, " second"))), 60);
            assertEquals(onset == 8000 ? 1 : 2, pages.size());
            assertEquals(12000, pages.getLast().end);
            assertEquals("first second", String.join(" ", pages.stream().map(b -> b.text).toList()));
        }
    }

    @Test
    public void adjacentFragmentsAndShortEndingsSurviveSeeks() {
        var policy = policy(p(6099, 2112, "Er")
                + p(6370, 2378, s(0, " hat") + s(208, " da") + s(416, " eine") + s(624, " dumme")
                        + s(832, " Idee") + s(1040, " im") + s(1248, " Kopf,") + s(1456, " Onkel.")
                        + s(1664, " Lass"))
                + p(8211, 2879, s(0, " ihn") + s(446, " kommen."))
                + p(8748, 2342, " Er soll zu mir kommen."));
        var pages = display(policy, 23);
        assertEquals("Er hat da eine dumme Idee im Kopf, Onkel. Lass ihn kommen. Er soll zu mir kommen.",
                String.join(" ", pages.stream().map(b -> b.text).toList()));
        for (long time : List.of(8657L, 6099L, 6410L, 8211L, 8747L)) {
            var active = StableCaptionBlockPolicy.at(pages, time);
            assertTrue(active.fits);
            assertTrue(active.start <= time && time < active.end);
        }
        assertNull(StableCaptionBlockPolicy.at(pages, 11090));
    }

    @Test
    public void adjacentThoughtsCanUseTheRecordedTimeAcrossSourceRows() {
        var policy = policy(p(0, 1079, "Okay.")
                + p(770, 1510, s(0, " Ich") + s(29, " sage,") + s(58, " ich")
                        + s(87, " gehe") + s(116, " in") + s(145, " den"))
                + p(1079, 2472, " Dschungel.")
                + p(2280, 1600, " Okay."));
        var pages = display(policy, 40);
        assertEquals("Okay. Ich sage, ich gehe in den Dschungel. Okay.", pages.getFirst().text);
        for (long time : List.of(1079L, 770L, 2279L, 1078L, 800L)) {
            assertSame(pages.getFirst(), StableCaptionBlockPolicy.at(pages, time));
        }
    }

    @Test
    public void aShortAnswerCanContinueAtItsOwnRecordedOnset() {
        var answer = policy(p(0, 1453, "Ja,")
                + p(714, 2078, s(0, " ich") + s(145, " habe") + s(290, " es") + s(435, " geschrieben."))
                + p(1453, 2242, " Was sollten wir verbieten?"));
        var result = display(answer, 15);
        assertEquals(List.of("Ja, ich habe es geschrieben.", "Was sollten wir verbieten?"),
                result.stream().map(b -> b.text).toList());
        assertEquals(1453, result.getLast().start);
        assertSame(result.getLast(), StableCaptionBlockPolicy.at(result, 1453));
    }

    @Test
    public void narrowLayoutCanEndInsideAnOverlappingRow() {
        var policy = policy(p(0, 1000, s(0, "Look") + s(500, " over"))
                + p(700, 2100, s(0, " here.") + s(500, " Now") + s(1100, " listen.")));
        assertEquals("Look over here. Now listen.", display(policy, 32).getFirst().text);
        var blocks = display(policy, 9);
        assertEquals(List.of("Look over here.", "Now listen."), blocks.stream().map(b -> b.text).toList());
        assertEquals(1200, blocks.getLast().start);
        assertEquals(2800, blocks.getLast().end);
        assertNull(StableCaptionBlockPolicy.at(blocks, 2800));
    }

    @Test
    public void aSentenceInsideOneTransportRowCanLeaveTwoFullPagesOnItsOtherSide() {
        var policy = policy(p(0, 6200, s(0, "One") + s(700, " sentence.") + s(1400, " Start") + s(2200, " again"))
                + p(2800, 2600, s(0, " from") + s(700, " here") + s(1800, " tomorrow.")));
        var blocks = policy.planDisplay(16, 16, true, (text, width) ->
                new StableCaptionBlockPolicy.Lines(1, text.length()));
        assertEquals(3, blocks.size());
        assertEquals("One sentence.", blocks.getFirst().text);
        assertEquals(1400, blocks.get(1).start);
        for (var block : blocks) {
            assertTrue(block.fits);
            assertTrue(block.end - block.start >= 1000);
        }
    }

    @Test
    public void anIsolatedSpeakerMarkerCannotEndAGeneratedPage() {
        var blocks = display(policy(p(0, 4200, s(0, "Ready?") + s(1600, " &gt;&gt;") + s(3200, " Absolutely."))), 80);
        assertEquals(List.of("Ready?", ">> Absolutely."), blocks.stream().map(b -> b.text).toList());
        var narrow = display(policy(p(0, 3200, s(0, "&gt;&gt;") + s(1400, " long reply"))), 5);
        assertFalse(narrow.getFirst().fits);
    }

    @Test
    public void onlyShortUnclearedGapsCanExtendExposure() {
        var policy = policy(p(0, 1400, "Yes.") + p(2500, 3000, "Next") + p(4000, 900, " ")
                + p(4900, 1200, "Last.") + p(8101, 1000, "Later."));
        for (int cap : List.of(20, 200, 20)) {
            var pages = display(policy, cap);
            assertNotNull(StableCaptionBlockPolicy.at(pages, 1500));
            assertNull(StableCaptionBlockPolicy.at(pages, 4000));
            assertEquals("Last.", StableCaptionBlockPolicy.at(pages, 5000).text);
            assertNull(StableCaptionBlockPolicy.at(pages, 6100));
        }
    }

    @Test
    public void aRejectedLayoutCanBackUpToAShorterMeasuredPrefix() {
        var policy = policy(p(0, 4000, s(0, "aaa") + s(1000, " b") + s(2000, " ccc") + s(3000, " d")));
        var pages = policy.planDisplay(90, 90, true, (text, width) ->
                new StableCaptionBlockPolicy.Lines(text.contains("aaa b") ? 3 : 1, text.length()));
        assertEquals(List.of("aaa", "b ccc d"), pages.stream().map(b -> b.text).toList());
        assertEquals(1000, pages.getLast().start);
        assertTrue(pages.stream().allMatch(b -> b.fits));
    }

    @Test
    public void rapidFragmentsRetainEveryWordOnSeeksAndWhenTheLayoutFails() {
        var policy = policy(p(0, 490, "one") + p(490, 530, " two") + p(1020, 610, " three")
                + p(1630, 640, " four") + p(2270, 640, " five") + p(2910, 1220, " six."));
        var at = List.of(0L, 490L, 1020L, 1630L, 2270L, 2910L, 4130L);
        var words = List.of("one", "two", "three", "four", "five", "six.");
        for (int cap : List.of(1, 10, 30)) {
            var pages = display(policy, cap);
            for (int row : List.of(5, 0, 4, 2, 1, 3)) {
                long start = at.get(row), end = at.get(row + 1);
                var active = StableCaptionBlockPolicy.at(pages, end - 1);
                assertNotNull(active);
                assertSame(active, StableCaptionBlockPolicy.at(pages, start));
                assertEquals(cap > 1, active.fits);
                if (active.fits) {
                    assertEquals(String.join(" ", words.subList(at.indexOf(active.start),
                            at.indexOf(active.end))), active.text);
                } else {
                    assertTrue(active.text.isEmpty());
                    assertEquals(start, policy.templateTime(end - 1));
                }
            }
        }
    }

    @Test
    public void rejectingEveryLayoutLeavesContinuousNativeCoverage() {
        StringBuilder row = new StringBuilder();
        for (int i = 0; i < 16; i++) row.append(s(i * 225, " w" + i));
        var policy = policy(p(0, 3600, row.toString()) + p(3600, 3600, row.toString()));
        var pages = policy.planDisplay(30, 30, true, (text, width) ->
                new StableCaptionBlockPolicy.Lines(3, width));
        long end = 0;
        for (var page : pages) {
            assertFalse(page.fits);
            assertEquals(end, page.start);
            end = page.end;
        }
        assertEquals(7200, end);
    }

    @Test
    public void displayPlanMinimizesExposureShortfallAcrossAllSmallPartitions() {
        String[] words = {"I", "know", "the", "way", "home"};
        for (int spacing : List.of(575, 800, 1150)) {
            StringBuilder row = new StringBuilder();
            for (int i = 0; i < words.length; i++) row.append(s(i * spacing, " " + words[i]));
            var source = policy(p(0, words.length * spacing, row.toString()));
            for (int cap = 4; cap <= 15; cap++) {
                long best = Long.MAX_VALUE;
                for (int mask = 0; mask < 1 << (words.length - 1); mask++) {
                    int from = 0;
                    long total = 0;
                    for (int j = 1; j <= words.length; j++) {
                        if (j != words.length && (mask & 1 << (j - 1)) == 0) continue;
                        String text = String.join(" ", java.util.Arrays.copyOfRange(words, from, j));
                        if (text.length() > cap) { total = Long.MAX_VALUE; break; }
                        long deficit = Math.max(0, 1500 - (j - from) * spacing);
                        total += deficit * deficit;
                        from = j;
                    }
                    best = Math.min(best, total);
                }
                var result = source.planDisplay(cap, cap, true, (text, width) ->
                        new StableCaptionBlockPolicy.Lines(1, text.length()));
                assertTrue(result.stream().allMatch(b -> b.fits));
                assertEquals(String.join(" ", words),
                        result.stream().map(b -> b.text).collect(Collectors.joining(" ")));
                long actual = 0;
                for (var page : result) {
                    long deficit = Math.max(0, 1500 - (page.end - page.start));
                    actual += deficit * deficit;
                }
                assertEquals(best, actual);
            }
        }
    }

    @Test
    public void automaticStableWidthIsLimitedByTheVisiblePicturePaintAndHost() {
        assertEquals(734, CaptionViewportPolicy.stableReadingWidth(1010, 1080, 790));
        assertEquals(600, CaptionViewportPolicy.stableReadingWidth(1010, 1080, 600));
        assertEquals(350, CaptionViewportPolicy.stableReadingWidth(350, 1080, 600));
        assertEquals(340, CaptionViewportPolicy.stableReadingWidth(500, 0, 450));
    }

    @Test
    public void timedClosingMarksStayWithTheirWordsRegardlessOfSeekDirection() {
        var policy = policy(p(0, 3000, "Previous.") + p(1800, 3000, "Wait")
                + p(2800, 3500, s(0, ", ") + s(500, "let's go")) + p(4600, 2000, ".")
                + p(5800, 2500, "Next."));
        var source = policy.sourceBlocks("en", true);
        var blocks = policy.planDisplay(9, 9, true, (text, width) ->
                new StableCaptionBlockPolicy.Lines(1, text.length()));
        assertEquals(List.of("Previous.", "Wait,", "let's go.", "Next."),
                blocks.stream().map(b -> b.text).toList());
        for (long at : List.of(2800L, 5799L, 1800L, 3300L, 4599L)) {
            assertEquals(at < 3300 ? "Wait," : "let's go.", StableCaptionBlockPolicy.at(blocks, at).text);
        }
        assertSame(source, policy.sourceBlocks("en", true));
        assertEquals(4600, policy.templateTime(4650));
        assertEquals("Previous.", StableCaptionBlockPolicy.at(blocks, 1799).text);
        assertEquals("Next.", StableCaptionBlockPolicy.at(blocks, 5800).text);
    }

    @Test
    public void punctuationDoesNotBridgeClearGapOrTimedSpeaker() {
        var clear = policy(p(0, 2000, "Before") + p(1200, 200, " ") + p(1500, 1800, "."));
        assertNull(StableCaptionBlockPolicy.at(display(clear, 100), 1300));
        var gap = policy(p(0, 1000, "Before") + p(3500, 1800, "."));
        assertEquals(-1, gap.templateTime(1300));
        var pages = display(gap, 100);
        assertEquals("Before", pages.getFirst().text);
        assertNull(StableCaptionBlockPolicy.at(pages, 1300));
        assertEquals(".", StableCaptionBlockPolicy.at(pages, 3500).text);
        var speaker = policy(p(0, 2500, "Ready") + p(1100, 3200,
                s(0, "? ") + s(500, "&gt;&gt; Yes.")));
        var blocks = display(speaker, 100);
        assertEquals(List.of("Ready?", ">> Yes."), blocks.stream().map(b -> b.text).toList());
        assertEquals(1600, blocks.getLast().start);
    }

    @Test
    public void oneUnmeasurableWordCannotHandBackAPartlyRetiredRow() {
        var policy = policy(p(0, 4700, s(0, "Start ") + s(1500, "overflow ") + s(3100, "end"))
                + p(4700, 2400, "Next."));
        var pages = policy.planDisplay(60, 60, true, (text, width) ->
                new StableCaptionBlockPolicy.Lines(text.contains("overflow") ? 3 : 1, text.length()));
        assertEquals(2, pages.size());
        for (long time : List.of(4699L, 0L, 3100L, 1499L, 1500L)) {
            assertFalse(StableCaptionBlockPolicy.at(pages, time).fits);
        }
        assertEquals("Next.", StableCaptionBlockPolicy.at(pages, 4700).text);
    }

    @Test
    public void nativeHandoffDoesNotRestoreARetiredPeriod() {
        var policy = policy(p(366335, 3680, "kullanır")
                + p(367815, 4280, s(0, ".  ") + s(960, "Aşağıdaki ") + s(1920, "bağlantıdan"))
                + p(370015, 3880, s(0, "gelişmiş ") + s(1638, "başlatın"))
                + p(372095, 3640, s(0, ".  ") + s(1680, "Bu,"))
                + p(373895, 5120, "Kod Raporu'ydu."));
        // Reject both timed pieces in the following row so handback must survive
        // a native update at 371653, even when it is a separate fallback step.
        var pages = policy.planDisplay(22, 22, true, (text, width) ->
                new StableCaptionBlockPolicy.Lines(
                        text.contains("gelişmiş") || text.contains("başlatın") ? 3 : 1, text.length()));
        var previous = pages.subList(0, 2);
        assertEquals(List.of("kullanır.", "Aşağıdaki bağlantıdan"), previous.stream().map(b -> b.text).toList());
        var fallback = StableCaptionBlockPolicy.at(pages, 370015);
        assertFalse(fallback.fits);
        String line = ".  Aşağıdaki bağlantıdan";
        var last = previous.getLast();
        for (long time : List.of(370015L, 371653L, 372094L, 370249L)) {
            var current = StableCaptionBlockPolicy.at(pages, time);
            assertFalse(current.fits);
            int keep = policy.nativeSuffix(last, current, time, line);
            assertEquals("at " + time, last.text, line.substring(keep));
        }
        // Earlier pages, stale native windows and modified source rows cannot claim this prefix.
        assertEquals(0, policy.nativeSuffix(previous.getFirst(), fallback, 370015, line));
        assertEquals(0, policy.nativeSuffix(last, fallback, 370014, line));
        assertEquals(0, policy.nativeSuffix(last, StableCaptionBlockPolicy.at(pages, 372095), 372095, line));
        assertEquals(0, policy.nativeSuffix(last, fallback, 370015, last.text));
        assertEquals(0, policy.nativeSuffix(last, fallback, 370015, ",  " + last.text));
        assertEquals(0, policy.nativeSuffix(last, fallback, 370015, line + " devam"));
    }

    @Test
    public void nativeHandoffRetainsTheSecondOccurrenceOfRepeatedWords() {
        var source = policy(p(0, 6200, s(0, "Go ") + s(1500, "Go"))
                + p(3000, 4200, "Continuation"));
        var pages = source.planDisplay(2, 2, true, (text, width) ->
                new StableCaptionBlockPolicy.Lines(1, text.length()));
        assertEquals(3, pages.size());
        var last = pages.get(1);
        var fallback = pages.getLast();
        assertTrue(last.fits);
        assertFalse(fallback.fits);
        String row = " Go Go ";
        assertEquals("Go ", row.substring(source.nativeSuffix(last, fallback, 3000, row)));
        assertEquals(0, source.nativeSuffix(last, fallback, 6200, row));
        assertEquals(0, source.nativeSuffix(fallback, last, 3000, row));
        assertEquals(0, source.nativeSuffix(last, fallback, 3000, "Go! Go"));
    }
}
