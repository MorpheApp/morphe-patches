/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4376
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.FakeTranslator.session;
import static org.junit.Assert.*;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongFunction;
import java.util.stream.LongStream;

public class NativeCaptionSourceTest {
    record Cue(String visible, String full, boolean shown) implements StableCaptionBlocks.Cue {
        Cue(String visible, String full) { this(visible, full, true); }
        public boolean patch_isCaptionVisible() { return shown; }
        public int patch_getCaptionId() { return 0; }
        public CharSequence patch_getOriginalCaptionVisible() { return visible; }
        public CharSequence patch_getOriginalCaptionFull() { return full; }
        public StableCaptionBlocks.Frame patch_getBlockFrame() { return null; }
        public Object patch_copyBlockFrame(StableCaptionBlocks.Frame f) { throw new UnsupportedOperationException(); }
    }
    static StableCaptionBlocks.Timeline timeline(List<Long> times, LongFunction<List<?>> sample) {
        return new StableCaptionBlocks.Timeline() {
            public List<?> patch_getOriginalCaptions(long t) { return sample.apply(t); }
            public StableCaptionBlocks.State patch_getBlockState() { return null; }
            public void patch_setBlockState(StableCaptionBlocks.State s) { throw new UnsupportedOperationException(); }
            public StableCaptionBlocks.Timeline patch_mergeWith(StableCaptionBlocks.Timeline t) { throw new UnsupportedOperationException(); }
            public List<Long> patch_getCaptionEventTimes() { return times; }
        };
    }
    private List<CaptionInterval.Text> read(StableCaptionBlocks.Timeline timeline) {
        return NativeCaptionSource.read(timeline, () -> true);
    }
    @Test public void translatesWholeNativePhraseInsteadOfWordRevealFragments() {
        var t=timeline(List.of(0L,100L,500L,2000L),time->List.of(new Cue(time<500?"Hello":"Hello world", "Hello world")));
        var p=read(t);assertNotNull(p);
        var blocks=p;assertEquals(1,blocks.size());
        assertEquals("Hello world",blocks.get(0).text());assertEquals(0,blocks.get(0).start());assertEquals(2000,blocks.get(0).end());
    }
    @Test public void keepsGapsAndDeduplicatesOnlySimultaneousNativeEffectText() {
        var t=timeline(List.of(0L,1000L,1100L,2100L),time->time==1000?List.of():List.of(new Cue("yes","yes"),new Cue("yes","yes")));
        var p=read(t);assertNotNull(p);
        var blocks=p;assertEquals(2,blocks.size());assertEquals("yes",blocks.get(0).text());
        assertEquals(-1, CaptionInterval.indexAt(blocks,1050));assertEquals(1100,blocks.get(1).start());
    }
    @Test public void keepsConcurrentWindowsAndUnicodeWithoutRemovingJoiners() {
        String arabic="می\u200cروم";String emoji="👩\u200d💻";
        var t=timeline(List.of(10L,1500L),time->List.of(new Cue("","\u200b"+arabic+" "+emoji+"\u200b"),new Cue("","日本語")));
        var p=read(t);assertNotNull(p);
        assertEquals(arabic+" "+emoji+" 日本語",p.get(0).text());
    }
    @Test public void preservesEmbeddedZeroWidthWordBoundariesInPublisherText() {
        String text = "ภาษาไทย\u200bภาษาไทย";
        var timeline = timeline(List.of(0L, 1000L), time -> List.of(
                new Cue("", "\u200b " + text + " \ufeff\u200b")));
        var policy = read(timeline);
        assertNotNull(policy);
        assertEquals(text, policy.get(0).text());
    }

    @Test public void emptyOrInvalidNativeEventsStayUnsupported() {
        assertNull(read(timeline(List.of(),t->List.of())));
        assertNull(read(timeline(List.of(1000L,0L),t->List.of(new Cue("x","x")))));
        assertNull(read(timeline(List.of(0L,1000L),t->List.of(new Cue("","\u200b")))));
    }
    private static List<Long> longCaptionEvents(int count) {
        return LongStream.range(0, count).map(index -> index * 1500).boxed().toList();
    }

    @Test public void nativeAtomOverflowDiscardsTheWholePolicy() {
        int atomLimit = StableCaptionBlockPolicy.MAX_ATOMS;
        var even = List.of(new Cue("first", "first"));
        var odd = List.of(new Cue("second", "second"));
        LongFunction<List<?>> sample = time -> time % 3000 == 0 ? even : odd;
        var accepted = read(timeline(longCaptionEvents(atomLimit + 1), sample));
        assertNotNull(accepted);
        assertEquals(atomLimit, accepted.size());
        assertNull(read(timeline(longCaptionEvents(atomLimit + 2), sample)));
    }

    @Test public void nativeEventOverflowDiscardsPolicyBeforeSampling() {
        var cue = List.of(new Cue("first", "first"));
        LongFunction<List<?>> sample = time -> time == 0 ? cue : List.of();
        assertNotNull(read(timeline(longCaptionEvents(80000), sample)));
        assertNull(read(timeline(longCaptionEvents(80001), time -> {
            throw new AssertionError("Over-limit event list must not be sampled");
        })));
    }

    @Test public void oneDenseIntervalDoesNotExhaustALongSparseTimeline() {
        var times = longCaptionEvents(80000);
        var cue = new Cue("first", "first");
        var dense = Collections.nCopies(15, cue);
        // The former estimate rejected this track at event zero (15 * 80000),
        // even though only 15 cues are visited.
        var policy = read(timeline(times, time -> time == 0 ? dense : List.of()));
        assertNotNull(policy);
        assertEquals("first", policy.get(0).text());
    }

    @Test public void nativeCueBudgetStillRejectsBeforeScanningAnOverBudgetInterval() {
        var times = longCaptionEvents(1001);
        var hidden = new Cue("hidden", "hidden", false);
        var full = Collections.nCopies(1000, hidden);
        var first = new ArrayList<>(full);
        first.set(0, new Cue("first", "first"));
        assertNotNull(read(timeline(times, time -> time == 0 ? first : full)));
        var overBudget = Collections.nCopies(1001, hidden);
        assertNull(read(timeline(times, time -> {
            if (time == times.get(999)) return overBudget;
            return time == 0 ? first : full;
        })));
    }

    @Test public void laterWholePhrasesAlsoCoalesceAcrossRevealEvents() {
        var t=timeline(List.of(0L,1000L,1200L,1500L,2500L),time->List.of(new Cue("word",time<1000?"first phrase":"second phrase")));
        var p=read(t);assertNotNull(p);var blocks=p;
        assertEquals(2,blocks.size());assertEquals("second phrase",blocks.get(1).text());
        assertEquals(1000,blocks.get(1).start());assertEquals(2500,blocks.get(1).end());
    }
    @Test public void neitherUploadedLanguageUsesTheExistingSessionForBothOutputs() {
        var policy=read(timeline(List.of(0L,2000L),t->List.of(new Cue("word","complete phrase"))));
        List<String> requested=new ArrayList<>();
        var session=session(policy,"en","tr","de",(from,to,texts)->{
            requested.add(to);assertEquals(List.of("complete phrase"),texts);
            return texts.stream().map(text->to+":"+text).toList();
        },Runnable::run,ignoredSession->{},ignoredSession->{},true,true);
        session.demand(100, 1);var frame=session.snapshot(100,true);
        assertEquals(List.of("tr","de"),requested);assertEquals("tr:complete phrase", Objects.requireNonNull(frame).primary);
        assertEquals("de:complete phrase",frame.secondary);assertTrue(frame.complete);
    }
    @Test public void staleSourceStopsSamplingWithoutPublishingAPartialPlan() {
        var samples=new AtomicInteger();
        var t=timeline(LongStream.range(0,130).boxed().toList(),time->{samples.incrementAndGet();return List.of(new Cue("word","phrase"));});
        assertNull(NativeCaptionSource.read(t,()->samples.get()<64));
        assertEquals(64,samples.get());
    }
    @Test public void alreadyCancelledSourceIsNeverSampled() {
        var t=timeline(List.of(0L,2000L),time->{throw new AssertionError("stale source sampled");});
        assertNull(NativeCaptionSource.read(t,()->false));
    }
    @Test public void oversizedNativeTextStaysBoundedBeforeConversion() {
        var t=timeline(List.of(0L,2000L),time->List.of(new Cue("x","x".repeat(4097))));
        assertNull(read(t));
    }
    @Test public void hiddenNativeWindowsAreNotTranslationSources() {
        var t=timeline(List.of(0L,2000L),time->List.of(new Cue("hidden","hidden",false),new Cue("visible","visible",true)));
        assertEquals("visible",read(t).get(0).text());
    }

    @Test public void aggregateTextLimitsRejectWholeCaptureWithoutTruncatingNormalLongTracks() {
        var times = longCaptionEvents(20001);
        var a = List.of(new Cue("", "漢".repeat(4095) + "a"));
        var b = List.of(new Cue("", "漢".repeat(4095) + "b"));
        assertNull(read(timeline(times, time -> time % 3000 == 0 ? a : b)));
        assertNull(read(timeline(times, time -> a)));
        assertEquals(1, read(timeline(longCaptionEvents(2001), time -> a)).size());
        var shortA = List.of(new Cue("", "a".repeat(128)));
        var shortB = List.of(new Cue("", "b".repeat(128)));
        assertEquals(20000, read(timeline(times, time -> time % 3000 == 0 ? shortA : shortB)).size());
    }
}
