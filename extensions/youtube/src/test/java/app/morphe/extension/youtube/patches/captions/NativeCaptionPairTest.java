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

import java.util.List;
import java.util.Objects;

public class NativeCaptionPairTest {
    record Cue(int id, CharSequence text, StableCaptionBlocks.Frame frame)
            implements StableCaptionBlocks.Cue {
        public boolean patch_isCaptionVisible() { return true; }
        public int patch_getCaptionId() { return id; }
        public CharSequence patch_getOriginalCaptionVisible() { return text; }
        public CharSequence patch_getOriginalCaptionFull() { return text; }
        public StableCaptionBlocks.Frame patch_getBlockFrame() { return frame; }
        public Object patch_copyBlockFrame(StableCaptionBlocks.Frame f) {
            return new Cue(f.captionId(id), text, f);
        }
    }
    private StableCaptionBlocks.Timeline track(List<?> early, List<?> late) {
        return new StableCaptionBlocks.Timeline() {
            public List<?> patch_getOriginalCaptions(long t) { return t < 1000 ? early : late; }
            public StableCaptionBlocks.State patch_getBlockState() { return null; }
            public void patch_setBlockState(StableCaptionBlocks.State s) { throw new UnsupportedOperationException(); }
            public StableCaptionBlocks.Timeline patch_mergeWith(StableCaptionBlocks.Timeline t) { throw new UnsupportedOperationException(); }
            public List<Long> patch_getCaptionEventTimes() { return List.of(0L,1000L,2000L); }
        };
    }
    @Test
    public void inactiveMergedTimelineReturnsOnlyItsOriginalPrimaryWindow() {
        var primary = new Cue(4, new StringBuilder("Native styled primary"), null);
        var stale = new Cue(6, "Old secondary", null);
        var state = new StableCaptionBlocks.State(false);
        var source = track(List.of(primary), List.of());
        var pair = new NativeCaptionPair(new UploadedCaptionPair(
                track(List.of(stale), List.of()), null), source);
        state.nativePair = pair;
        state.unmergedPrimary = source;
        state.mergedTracks = pair.tracks;
        var installed = installedTimeline(state, List.of(stale));

        for (boolean nativeWindows : List.of(true, false)) {
            state.nativePair = nativeWindows ? pair : null;
            var result = StableCaptionBlocks.present(installed, 100);
            assertEquals(1, result.size());
            assertSame(primary, result.get(0));
            assertTrue(StableCaptionBlocks.present(installed, 1500).isEmpty());
        }
    }

    @Test
    public void nativeCueWithoutStablePolicyKeepsItsOriginalPresentation() {
        var cue = new Cue(4, new StringBuilder("Native caption"), null);
        var original = List.of(cue);
        assertSame(original, StableCaptionBlocks.present(installedTimeline(null, original), 100));
        assertSame(original, StableCaptionBlocks.present(
                installedTimeline(new StableCaptionBlocks.State(true), original), 100));
        assertNull(cue.patch_getBlockFrame());
    }

    @Test
    public void invalidatedTranslationKeepsTheCurrentlyInstalledNativeCaption() {
        var primary = new Cue(4, new StringBuilder("Native styled primary"), null);
        var state = new StableCaptionBlocks.State(false);

        var result = StableCaptionBlocks.present(installedTimeline(state, List.of(primary)), 100);
        assertEquals(1, result.size());
        assertSame(primary, result.get(0));
    }

    private StableCaptionBlocks.Timeline installedTimeline(StableCaptionBlocks.State state, List<?> captions) {
        return new StableCaptionBlocks.Timeline() {
            public List<?> patch_getOriginalCaptions(long time) { return captions; }
            public StableCaptionBlocks.State patch_getBlockState() { return state; }
            public void patch_setBlockState(StableCaptionBlocks.State value) { throw new UnsupportedOperationException(); }
            public StableCaptionBlocks.Timeline patch_mergeWith(StableCaptionBlocks.Timeline other) { throw new UnsupportedOperationException(); }
            public List<Long> patch_getCaptionEventTimes() { return List.of(0L, 1000L, 2000L); }
        };
    }

    @Test public void preservesAllEffectLayersAndAssignsStableDistinctIds() {
        CharSequence style = new StringBuilder("styled");
        var first = track(List.of(new Cue(0,style,null),new Cue(1,style,null)),List.of(new Cue(1,style,null)));
        var second = track(List.of(new Cue(0,"second",null)),List.of(new Cue(0,"later",null)));
        var pair = new NativeCaptionPair(new UploadedCaptionPair(first,second),null);
        var state = new StableCaptionBlocks.State(false); state.nativePair = pair;
        var early = pair.at(0, state, state.nativeRequest, null); var late = pair.at(1500, state, state.nativeRequest, null);
        assertEquals(3,early.size());
        Cue a=(Cue)early.get(0), b=(Cue)early.get(1), c=(Cue)early.get(2);
        assertSame(style,a.text()); assertSame(style,b.text());
        assertNotEquals(a.id(),b.id()); assertNotEquals(a.id(),c.id()); assertNotEquals(b.id(),c.id());
        assertEquals(b.id(),((Cue)late.get(0)).id()); assertEquals(c.id(),((Cue)late.get(1)).id());
        assertFalse(a.frame().usesBlockLayout()); assertFalse(b.frame().usesBlockLayout());
        assertFalse(a.frame().secondaryNativeCaption()); assertTrue(c.frame().secondaryNativeCaption());
        assertEquals(0,((Cue)first.patch_getOriginalCaptions(0).get(0)).id());
        assertNull(((Cue)first.patch_getOriginalCaptions(0).get(0)).frame());
    }
    @Test public void nativeGapsDoNotInsertFallbackOrDropOtherLanguage() {
        var first=track(List.of(new Cue(99,"",null)),List.of());
        var second=track(List.of(new Cue(-1,"second",null)),List.of(new Cue(-1,"still second",null)));
        var pair=new NativeCaptionPair(new UploadedCaptionPair(first,second),null);
        var state=new StableCaptionBlocks.State(false);state.nativePair=pair;
        assertEquals(2,pair.at(0, state, state.nativeRequest, null).size()); assertEquals(1,pair.at(1500, state, state.nativeRequest, null).size());
    }
    private CaptionSession fallback(boolean primary, boolean secondary) {
        return session(List.of(new StableCaptionBlockPolicy.Block(0,2000,"source",true)),
                "en","tr","de",(from,to,texts)->texts.stream().map(text->to+":"+text).toList(),
                Runnable::run,ignoredSession->{},ignoredSession->{},primary,secondary);
    }
    @Test public void missingSecondaryGetsOneDefaultStyledWindowWithoutFlatteningPrimary() {
        CharSequence nativeStyle=new StringBuilder("native primary");
        var first=track(List.of(new Cue(0,nativeStyle,null)),List.of(new Cue(0,nativeStyle,null)));
        var source=track(List.of(new Cue(0,"source",null)),List.of(new Cue(0,"source",null)));
        var pair=new NativeCaptionPair(new UploadedCaptionPair(first,null),source);
        var state=new StableCaptionBlocks.State(false);state.nativePair=pair;var session=fallback(false,true);
        var cues=pair.at(100, state, state.nativeRequest, session);assertEquals(2,cues.size());
        Cue nativeCue=(Cue)cues.get(0),translated=(Cue)cues.get(1);
        assertSame(nativeStyle,nativeCue.text());assertTrue(nativeCue.frame().nativeStyle);
        assertFalse(translated.frame().nativeStyle);assertTrue(translated.frame().secondaryNativeCaption());
        assertNotEquals(nativeCue.id(),translated.id());assertNotEquals(nativeCue.frame(),translated.frame());
        session.demand(100, 1);var snapshot= session.snapshot(100,true);
        var text=pair.fallback(Objects.requireNonNull(snapshot));assertEquals("",text.primary());assertEquals("de:source",text.secondary());
    }
    @Test public void missingPrimaryUsesPrimaryFallbackAndPreservesNativeSecondary() {
        var second=track(List.of(new Cue(0,"native second",null)),List.of());
        var source=track(List.of(new Cue(0,"source",null)),List.of());
        var pair=new NativeCaptionPair(new UploadedCaptionPair(null,second),source);
        var state=new StableCaptionBlocks.State(false);state.nativePair=pair;var session=fallback(true,false);
        var cues=pair.at(100, state, state.nativeRequest, session);assertEquals(2,cues.size());
        Cue nativeCue=(Cue)cues.get(0),translated=(Cue)cues.get(1);
        assertTrue(nativeCue.frame().secondaryNativeCaption());assertFalse(translated.frame().secondaryNativeCaption());
        assertFalse(translated.frame().nativeStyle);assertNotEquals(nativeCue.id(),translated.id());
        session.demand(100, 1);var text=pair.fallback(Objects.requireNonNull(session.snapshot(100, true)));
        assertEquals("tr:source",text.primary());assertEquals("",text.secondary());
    }
    @Test public void primaryDuringProviderGapUsesItsOwnNativeWindowAndDoesNotCollide() {
        var visible = new Cue(7, "primary", null);
        var source = track(List.of(), List.of(visible));
        var uploaded = track(List.of(), List.of(new Cue(7, "secondary", null)));
        var pair = new NativeCaptionPair(new UploadedCaptionPair(null, uploaded), source);
        var state = new StableCaptionBlocks.State(false);
        state.nativePair = pair;
        var session = session(List.of(new CaptionInterval.Text(0, 1000, "source")), "en", "en", "de",
                (from, to, texts) -> texts, Runnable::run, ignored -> {}, ignored -> {}, true, false);
        assertTrue(pair.at(500, state, null, session).isEmpty());
        var cues = pair.at(1100, state, null, session);
        assertEquals(2, cues.size());
        var first = (Cue) cues.get(0);
        var second = (Cue) cues.get(1);
        assertSame(visible.text(), first.text());
        assertTrue(first.frame().nativeStyle);
        assertEquals("secondary", second.text());
        assertNotEquals(first.id(), second.id());
    }

    @Test public void expiredFallbackOrSourceGapDoesNotRemoveNativeLanguage() {
        var first=track(List.of(new Cue(0,"native",null)),List.of(new Cue(0,"native",null)));
        var source=track(List.of(new Cue(0,"source",null)),List.of());
        var pair=new NativeCaptionPair(new UploadedCaptionPair(first,null),source);
        var state=new StableCaptionBlocks.State(false);state.nativePair=pair;var session=fallback(false,true);
        assertEquals(1,pair.at(1500, state, state.nativeRequest, session).size());
        session.invalidate();assertEquals(1,pair.at(100, state, state.nativeRequest, session).size());
    }
    @Test public void persistentTemplateChangesItsFrameAtSourceBlockBoundariesButKeepsWindowId() {
        var first=track(List.of(new Cue(0,"native",null)),List.of(new Cue(0,"native",null)));
        var source=track(List.of(new Cue(0,"persistent template",null)),List.of(new Cue(0,"persistent template",null)));
        var pair=new NativeCaptionPair(new UploadedCaptionPair(first,null),source);
        var state=new StableCaptionBlocks.State(false);state.nativePair=pair;
        var session=session(List.of(new StableCaptionBlockPolicy.Block(0,1000,"a",true),
                new StableCaptionBlockPolicy.Block(1000,2000,"b",true)),"en","tr","de",
                (from,to,texts)->texts,Runnable::run,ignoredSession->{},ignoredSession->{},false,true);
        Cue a=(Cue)pair.at(100, state, state.nativeRequest, session).get(1), b=(Cue)pair.at(1500, state, state.nativeRequest, session).get(1);
        assertEquals(a.id(),b.id());assertNotEquals(a.frame(),b.frame());
        assertEquals(0,a.frame().key);assertEquals(1000,b.frame().key);
    }
    @Test public void hiddenSourceWindowDoesNotBecomeAVisibleFallbackTemplate() {
        StableCaptionBlocks.Cue hidden=new StableCaptionBlocks.Cue() {
            public boolean patch_isCaptionVisible(){return false;}
            public int patch_getCaptionId(){return 2;}
            public CharSequence patch_getOriginalCaptionVisible(){return "hidden";}
            public CharSequence patch_getOriginalCaptionFull(){return "hidden";}
            public StableCaptionBlocks.Frame patch_getBlockFrame(){return null;}
            public Object patch_copyBlockFrame(StableCaptionBlocks.Frame frame){throw new AssertionError("hidden window resurrected");}
        };
        var first=track(List.of(new Cue(0,"native",null)),List.of());
        var source=track(List.of(hidden,new Cue(3,"visible",null)),List.of());
        var pair=new NativeCaptionPair(new UploadedCaptionPair(first,null),source);
        var state=new StableCaptionBlocks.State(false);state.nativePair=pair;var session=fallback(false,true);
        var cues=pair.at(100, state, state.nativeRequest, session);assertEquals(2,cues.size());assertEquals("visible",((Cue)cues.get(1)).text());
    }

    @Test public void extremeIdsRemainDistinctThroughSeekAndExhaustionRestoresTheWholePrimary() {
        var ids = List.of(0, 1, -1, -2, Integer.MIN_VALUE, Integer.MAX_VALUE, (1 << 30) - 1);
        var cues = new java.util.ArrayList<Cue>();
        for (int id : ids) cues.add(new Cue(id, "native", null));
        var track = track(cues, List.of());
        var pair = new NativeCaptionPair(new UploadedCaptionPair(track, track), null);
        var state = new StableCaptionBlocks.State(false);
        var primary = List.of(new Cue(42, "original", null));
        state.unmergedPrimary = track(primary, List.of());
        state.nativePair = pair;
        var seen = new java.util.HashSet<Integer>();
        var initial = pair.at(0, state, null, null);
        for (Object item : initial) {
            int id = ((Cue) item).id();
            assertTrue(id >= 0);
            assertTrue(seen.add(id));
        }
        assertEquals(2 * ids.size(), seen.size());
        assertTrue(pair.at(1200, state, null, null).isEmpty());
        assertEquals(initial, pair.at(0, state, null, null));
        for (int i = 3; i <= 20_010; i++) cues.add(new Cue(-i, "many", null));
        assertSame(primary, pair.at(0, state, null, null));
        cues.subList(ids.size(), cues.size()).clear();
        assertEquals(initial, pair.at(0, state, null, null));
    }
}
