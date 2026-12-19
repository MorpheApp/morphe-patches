/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4376
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.TreeSet;

public class UploadedCaptionPairTest {
    private record NativeCue(String text, boolean visible) implements StableCaptionBlocks.Cue {
        NativeCue(String text) { this(text, true); }
        public boolean patch_isCaptionVisible() { return visible; }
        public int patch_getCaptionId() { return 0; }
        public CharSequence patch_getOriginalCaptionFull() { return text; }
        public CharSequence patch_getOriginalCaptionVisible() {
            return text;
        }
        public StableCaptionBlocks.Frame patch_getBlockFrame() {
            return null;
        }
        public Object patch_copyBlockFrame(StableCaptionBlocks.Frame frame) {
            throw new UnsupportedOperationException();
        }
    }
    private StableCaptionBlocks.Timeline timeline(List<StableCaptionBlockPolicy.Block> blocks) {
        return new StableCaptionBlocks.Timeline() {
            public List<?> patch_getOriginalCaptions(long time) {
                var block = StableCaptionBlockPolicy.at(blocks, time);
                return List.of(new NativeCue(block == null ? "" : block.text));
            }
            public void patch_setBlockState(StableCaptionBlocks.State state) { throw new UnsupportedOperationException(); }
            public StableCaptionBlocks.State patch_getBlockState() {
                return null;
            }
            public StableCaptionBlocks.Timeline patch_mergeWith(StableCaptionBlocks.Timeline other) {
                throw new UnsupportedOperationException();
            }
            public List<Long> patch_getCaptionEventTimes() {
                var events = new TreeSet<Long>();
                for (var block : blocks) {
                    events.add(block.start);
                    events.add(block.end);
                }
                return List.copyOf(events);
            }
        };
    }
    private static final String FIRST = """
            <?xml version="1.0" encoding="utf-8"?>
            <timedtext format="3">
              <body>
                <p t="40" d="4049">First original</p>
                <p t="5125" d="4285">First before gap</p>
                <p t="9460" d="5105">First after gap</p>
                <p t="14565" d="823">First last phrase</p>
                <p t="15501" d="1157">First question</p>
              </body>
            </timedtext>
            """;

    private static final String SECOND = """
            <?xml version="1.0" encoding="utf-8"?>
            <timedtext format="3">
              <body>
                <p t="40" d="4049">Second original</p>
                <p t="5099" d="4630">Second before gap</p>
                <p t="9730" d="4570">Second after gap</p>
                <p t="14300" d="1069">Second last phrase</p>
              </body>
            </timedtext>
            """;

    private List<StableCaptionBlockPolicy.Block> read(String xml) {
        var policy = StableCaptionBlockPolicy.parseManual(CaptionXml.read(xml.getBytes(StandardCharsets.UTF_8)));
        assertNotNull(policy);
        return policy.sourceBlocks("en");
    }
    private UploadedCaptionPair pair() {
        var tr = read(FIRST);
        var de = read(SECOND);
        assertEquals(5, tr.size());
        assertEquals(4, de.size());
        return new UploadedCaptionPair(timeline(tr), timeline(de));
    }
    @Test
    public void mixedUploadsKeepCompleteSourceCuesAndReadEachVisibleLaneAtItsOwnTime() {
        var document = StableCaptionBlockPolicyTest.automaticDocument(
                StableCaptionBlockPolicyTest.p(0, 1300, "One.") + StableCaptionBlockPolicyTest.p(1000, 1000, "Two."));
        var track = new CaptionTracks.Track("a.en", "en", "video", true, false, "");
        var original = timeline(List.of(new StableCaptionBlockPolicy.Block(0, 1000, "One.", true),
                new StableCaptionBlockPolicy.Block(1000, 2000, "Two.", true)));
        var upload = timeline(List.of(new StableCaptionBlockPolicy.Block(40, 2500, "Hallo", true)));
        for (boolean stable : List.of(true, false)) {
            var state = new StableCaptionBlocks.State(true);
            state.policy = stable ? StableCaptionBlockPolicy.parseForStableBlocks(document) : null;
            state.captured = CaptionTracks.Captured.fromXml(track, document, state.policy);
            assertTrue(state.captured.policy().nativeTiming);
            var groups = state.captured.intervals(true);
            assertEquals(1, groups.size());
            assertEquals("One. Two.", groups.getFirst().text());
            state.unmergedPrimary = original;
            state.mergedTracks = new UploadedCaptionPair(null, upload);
            var session = FakeTranslator.session(groups, "en", "en", "de", (from, to, texts) -> {
                throw new AssertionError("An uploaded translation must not trigger a request");
            }, Runnable::run, ignored -> {}, ignored -> {}, true, false);
            for (int time : List.of(100, 1100, 2100, 100)) {
                var frame = new StableCaptionBlocks.Frame(state, time, time);
                session.demand(time, 1);
                var sample = session.snapshot(time, true, time, frame.sourceText(new NativeCue("Hallo")));
                var shown = frame.lanes(time, sample);
                String expected = time < 1000 ? "One." : time < 2000 ? "Two." : "";
                assertEquals(expected, shown.primary());
                assertEquals("Hallo", shown.secondary());
                var current = frame.lanes(time, session.retainedAt(time));
                var reading = DualCaptionOverlay.Reading.visible(shown, current, true, true);
                assertEquals(expected, reading.primary());
                assertEquals("Hallo", reading.secondary());
                assertNull(DualCaptionOverlay.Reading.visible(shown, frame.lanes(2500, null), true, true));
            }
        }
    }

    @Test
    public void completeNativeTextComesFromTheSourceWindowEvenWithoutAStablePlan() {
        var document = StableCaptionBlockPolicyTest.automaticDocument(
                StableCaptionBlockPolicyTest.p(0, 1000, "One.") + StableCaptionBlockPolicyTest.p(1100, 900, "Two."));
        var state = new StableCaptionBlocks.State(false);
        var track = new CaptionTracks.Track("a.en", "en", "video", true, false, "");
        state.captured = CaptionTracks.Captured.fromXml(track, document, null);
        var frame = new StableCaptionBlocks.Frame(state, 1150, 1100);
        assertEquals("Two.", frame.sourceText(new NativeCue("Two.")));
        state.unmergedPrimary = timeline(List.of(new StableCaptionBlockPolicy.Block(0, 1000, "One.", true),
                new StableCaptionBlockPolicy.Block(1100, 2000, "Two.", true)));
        state.mergedTracks = new UploadedCaptionPair(timeline(read(SECOND)), null);
        var gap = new StableCaptionBlocks.Frame(state, 1050, 1050);
        assertEquals("", gap.sourceText(new NativeCue("Second original")));
        var session = FakeTranslator.session(state.captured.intervals(true), "en", "de", "en",
                (from, to, texts) -> List.of(), Runnable::run, ignored -> {}, ignored -> {}, false, true);
        var sample = session.snapshot(1150, true, 1150, frame.sourceText(new NativeCue("Second original")));
        var shown = frame.lanes(1150, sample);
        assertEquals("Second original", shown.primary());
        assertEquals("Two.", shown.secondary());
        state.nativePair = new NativeCaptionPair(state.mergedTracks, state.unmergedPrimary);
        assertEquals("Two.", frame.sourceText(new NativeCue("Two.")));
        assertEquals("", frame.lanes(1150, sample).primary());
        assertEquals("Two.", frame.lanes(1150, sample).secondary());
        var progressive = StableCaptionBlockPolicyTest.automaticDocument(
                StableCaptionBlockPolicyTest.p(0, 1000, "<s>One.</s><s t='500'> Two.</s>"));
        state.captured = CaptionTracks.Captured.fromXml(track, progressive, null);
        assertNull(frame.sourceText(new NativeCue("One.")));
    }

    @Test
    public void usesUploadedTextInsteadOfTranslatedFallback() {
        var f = pair().at(100, "machine Turkish", "machine German", 0);
        assertEquals("First original", f.primary());
        assertEquals("Second original", f.secondary());
    }
    @Test
    public void secondSurvivesFirstTrackGap() {
        var f = pair().at(9430, "machine Turkish", "machine German", 0);
        assertEquals("", f.primary());
        assertTrue(f.secondary().startsWith("Second before gap"));
        assertEquals(5099, f.secondKey());
    }
    @Test
    public void eachLanguageChangesAtItsOwnBoundary() {
        var p = pair();
        var before = p.at(9728, "", "", 0);
        var gap = p.at(9729, "", "", 0);
        var after = p.at(9730, "", "", 0);
        assertEquals(before.primary(), after.primary());
        assertEquals(before.firstKey(), after.firstKey());
        assertEquals("", gap.secondary());
        assertTrue(after.secondary().startsWith("Second after gap"));
        assertEquals(9730, after.secondKey());
    }
    @Test
    public void doesNotTranslateARealGapInAnExistingTrack() {
        var f = pair().at(15501, "fake question", "invented German", 0);
        assertEquals("First question", f.primary());
        assertEquals("", f.secondary());
    }
    @Test
    public void missingTrackUsesOnlyThatSlotsFallback() {
        var f = new UploadedCaptionPair(timeline(read(FIRST)), null).at(100, "fake", "fallback German", 42);
        assertTrue(f.primary().startsWith("First original"));
        assertEquals("fallback German", f.secondary());
        assertEquals(42, f.secondKey());
        f = new UploadedCaptionPair(null, timeline(read(SECOND))).at(100, "fallback Turkish", "fake", 42);
        assertEquals("fallback Turkish", f.primary());
        assertTrue(f.secondary().startsWith("Second original"));
    }
    @Test
    public void seekBackDoesNotRetainAnotherCuesText() {
        var p = pair();
        p.at(1_000_000, "", "", 0);
        assertTrue(p.at(5125, "", "", 0).primary().startsWith("First before gap"));
        assertEquals("", p.at(0, "fake", "fake", 0).primary());
    }
    @Test public void visibleWindowsKeepTheirLineBreaksAndHiddenTextDoesNotLeak() {
        var track = new StableCaptionBlocks.Timeline() {
            public List<?> patch_getOriginalCaptions(long time) {
                return List.of(new NativeCue("first  speaker\n[music]"), new NativeCue("retired", false),
                        new NativeCue("second speaker"));
            }
            public StableCaptionBlocks.State patch_getBlockState() { return null; }
            public StableCaptionBlocks.Timeline patch_mergeWith(StableCaptionBlocks.Timeline other) {
                throw new UnsupportedOperationException();
            }
            public void patch_setBlockState(StableCaptionBlocks.State state) {}
            public List<Long> patch_getCaptionEventTimes() { return List.of(0L); }
        };
        var frame = new UploadedCaptionPair(null, track).at(0, "primary", "", 0);
        assertEquals("first  speaker\n[music]\nsecond speaker", frame.secondary());
        assertEquals("primary", frame.primary());
    }

}
