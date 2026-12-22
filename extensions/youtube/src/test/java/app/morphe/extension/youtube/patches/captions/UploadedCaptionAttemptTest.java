package app.morphe.extension.youtube.patches.captions;

import app.morphe.extension.youtube.patches.VideoInformation;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;

import static app.morphe.extension.youtube.patches.captions.FakeTranslator.session;
import static org.junit.Assert.*;

public class UploadedCaptionAttemptTest extends CaptionsEnabledTest {
    private static final String VIDEO = "26P1KyvrmjI";
    private final Map<Field, Object> saved = new LinkedHashMap<>();
    private final Object catalog = new Object();
    private Object liveCatalog = catalog;
    private String nonce = "one";
    private int reloads;
    private Runnable onCatalogRead;
    private BiConsumer<Object, CaptionTracks.UploadedCaptionCallback> fetch = (track, callback) -> {};
    private PreferredCaptionLanguagePatch.SubtitleManagerInterface manager;
    private CaptionTracks.CaptionTrackHandlerInterface handler;
    private final UploadedCaptionTracksTest.Track english = track("en", "one");
    private final UploadedCaptionTracksTest.Track german = track("de", "two");
    private final UploadedCaptionTracksTest.Track japanese = track("ja", "three");

    private static UploadedCaptionTracksTest.Track track(String tag, String name) {
        return new UploadedCaptionTracksTest.Track(tag, "." + tag + ".dialogue",
                "https://www.youtube.com/api/timedtext?v=" + VIDEO + "&lang=" + tag + "&name=" + name);
    }

    private static Field field(String key) throws Exception {
        Field f = CaptionTracks.class.getDeclaredField(key);
        f.setAccessible(true);
        return f;
    }

    @Before public void selectOwner() throws Exception {
        var type = PreferredCaptionLanguagePatch.SubtitleManagerInterface.class;
        manager = type.cast(Proxy.newProxyInstance(type.getClassLoader(),
                new Class<?>[]{type, KnownCaptionLanguages.Dispatcher.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "patch_getCaptionCatalogIdentity" -> {
                        var action = onCatalogRead;
                        onCatalogRead = null;
                        if (action != null) action.run();
                        yield liveCatalog;
                    }
                    case "patch_captionPlaybackNonce" -> nonce;
                    default -> null;
                }));
        handler = new CaptionTracks.CaptionTrackHandlerInterface() {
            public PreferredCaptionLanguagePatch.SubtitleManagerInterface patch_getCaptionManager() { return manager; }
            public void patch_fetchCaption(Object track, CaptionTracks.UploadedCaptionCallback callback) {
                fetch.accept(track, callback);
            }
            public void patch_reloadCaption() { reloads++; }
            public void patch_updateCaption(long time, float speed) { fail(); }
        };
        for (String key : List.of("installedSelection",
                "delivery", "acceptedSource", "nativeRequest", "latestCapture", "captureRunning")) {
            Field f = field(key);
            saved.put(f, f.get(null));
        }
        installOwner();
        field("delivery").set(null, null);
        field("acceptedSource").set(null, null);
        field("nativeRequest").set(null, null);
    }

    private void installOwner() throws Exception {
        var track = new CaptionTracks.Track(AutoTranslateCaptionsPatch.sourceIdentity(english), "en", VIDEO, false, false, "");
        field("installedSelection").set(null, new CaptionTracks.InstalledSelection(
                CaptionTracks.SelectionOwner.from(handler), track, null));
    }

    @After public void restore() throws Exception {
        for (var entry : saved.entrySet()) entry.getKey().set(null, entry.getValue());
    }

    @Test public void aMenuHintNeedsTheSameLiveInstallationEvenForMatchingLanguageAndVideo() {
        var current = CaptionTracks.PlaybackCatalog.from(manager);
        assertTrue(current.sameInstallation(CaptionTracks.PlaybackCatalog.from(manager)));
        nonce = "next";
        assertFalse(current.sameInstallation(CaptionTracks.PlaybackCatalog.from(manager)));
        nonce = "one";
        liveCatalog = new Object();
        assertFalse(current.sameInstallation(CaptionTracks.PlaybackCatalog.from(manager)));
        liveCatalog = catalog;
        current.identity().clear();
        assertFalse(current.sameInstallation(CaptionTracks.PlaybackCatalog.from(manager)));
    }

    @Test public void manualChoiceFollowsOnlyTheSameContentSessionAcrossEpochs() {
        var type = VideoInformation.PlaybackController.class;
        var controller = type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> null));
        var player = new WeakReference<>(controller);
        Object session = new Object();
        var content = new WeakReference<>(session);
        var owner = new WeakReference<>(manager);
        Object account = new Object();
        Object epoch = new Object();
        var original = new CaptionTracks.PlaybackCatalog(owner, new WeakReference<>(catalog),
                content, player, epoch, account, nonce);
        var identity = new WeakReference<>(catalog);
        assertTrue(original.sameInstallation(new CaptionTracks.PlaybackCatalog(owner, identity, content, player, epoch, account, nonce)));
        assertFalse(original.sameInstallation(new CaptionTracks.PlaybackCatalog(owner, identity, content, player, new Object(), account, nonce)));
        assertFalse(original.sameInstallation(new CaptionTracks.PlaybackCatalog(owner, identity, content, player, epoch, new Object(), nonce)));
        assertFalse(original.sameInstallation(new CaptionTracks.PlaybackCatalog(owner, identity, null, player, epoch, account, nonce)));
        var next = new WeakReference<>(new Object());
        assertFalse(new CaptionTracks.PlaybackCatalog(owner, next, content, player, epoch, account, nonce).resumes(original));
        Object resumed = new Object();
        assertTrue(new CaptionTracks.PlaybackCatalog(owner, next, content, player, resumed, account, nonce).resumes(original));
        assertFalse(new CaptionTracks.PlaybackCatalog(owner, next, null, player, resumed, account, nonce).resumes(original));
        assertFalse(new CaptionTracks.PlaybackCatalog(owner, next, new WeakReference<>(new Object()),
                player, resumed, account, nonce).resumes(original));
        assertFalse(new CaptionTracks.PlaybackCatalog(owner, next, content, player, resumed, account, null).resumes(original));
        assertFalse(new CaptionTracks.PlaybackCatalog(owner, next, content, player, resumed, account, "ad").resumes(original));
        assertFalse(new CaptionTracks.PlaybackCatalog(owner, next, content, player, resumed, new Object(), nonce).resumes(original));
        java.lang.ref.Reference.reachabilityFence(session);
        content.clear();
        assertFalse(new CaptionTracks.PlaybackCatalog(owner, next, content, player, resumed, account, nonce).resumes(original));
        java.lang.ref.Reference.reachabilityFence(controller);
    }

    @Test public void manualCcFollowsOnlyTheCurrentPlaybackWhenTheManagerIsReused() {
        var current = CaptionTracks.PlaybackCatalog.from(manager);
        liveCatalog = new Object();
        assertTrue(current.matchesViewerChoice(manager));
        assertFalse(current.matches(manager)); // Track delivery still needs the exact catalog.
        nonce = "next";
        assertFalse(current.matchesViewerChoice(manager));
        liveCatalog = catalog;
        assertFalse(current.matchesViewerChoice(manager));
    }

    @Test public void withoutAPlaybackNonceManualCcCannotFollowAReplacementCatalog() {
        for (String missing : new String[]{null, ""}) {
            nonce = missing;
            var current = CaptionTracks.PlaybackCatalog.from(manager);
            assertTrue(current.matchesViewerChoice(manager));
            liveCatalog = new Object();
            assertFalse(current.matchesViewerChoice(manager));
        }
    }

    private static void invoke(CaptionTracks.UploadedCaptionCallback attempt, String name) throws Exception {
        var method = attempt.getClass().getDeclaredMethod(name);
        method.setAccessible(true);
        method.invoke(attempt);
    }

    private CaptionTracks.UploadedCandidate first, second;

    private CaptionTracks.UploadedCaptionCallback select(boolean primary, UploadedCaptionTracksTest.Track track) {
        var candidate = new CaptionTracks.UploadedCandidate(track, CaptionTracks.UploadSource.from(track));
        synchronized (CaptionTracks.class) {
            if (primary) first = candidate;
            else second = candidate;
            var plan = CaptionTracks.installDelivery("en", "de", false, first, second);
            return primary ? plan.first() : plan.second();
        }
    }

    private static TranslatedCaptionPensPatch.CaptionRequestInterface request(UploadedCaptionTracksTest.Track track) {
        return () -> track;
    }

    private static StableCaptionBlocks.Timeline timeline(AtomicInteger reads) {
        var type = StableCaptionBlocks.Timeline.class;
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> {
                    if (method.getName().equals("patch_getCaptionEventTimes")) {
                        reads.incrementAndGet();
                        return List.of(0L, 10L);
                    }
                    throw new AssertionError(method);
                }));
    }

    private static UploadedCaptionPair pair() throws Exception {
        return ((CaptionTracks.Delivery) field("delivery").get(null)).tracks();
    }

    private void start(CaptionTracks.UploadedCaptionCallback attempt, UploadedCaptionTracksTest.Track track)
            throws Exception {
        var method = attempt.getClass().getDeclaredMethod("start", CaptionTracks.CaptionTrackHandlerInterface.class);
        method.setAccessible(true);
        method.invoke(attempt, handler);
    }

    @Test public void changingPrimaryKeepsOnlyTheAcceptedCompanionAndRetiresTheOldReceipt() throws Exception {
        var primary = select(true, english);
        var companion = select(false, german);
        var sample = timeline(new AtomicInteger());
        companion.onResult(request(german), sample);
        var old = pair();
        synchronized (CaptionTracks.class) {
            var next = CaptionTracks.installDelivery("en", "de", true, null, second);
            assertSame(companion, next.second());
            assertTrue(next.completeNative());
            assertNotSame(old, next.tracks());
            assertSame(sample, next.tracks().second());
        }
        primary.onResult(request(english), timeline(new AtomicInteger()));
        assertNull(pair().first());
        assertSame(sample, pair().second());
    }

    @Test public void concurrentTerminalsCannotReviveARetiredCompanion() throws Exception {
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var random = new java.util.Random(6147);
            var reads = new AtomicInteger();
            for (int i = 0; i < 200; i++) {
                var attempt = select(false, german);
                var result = timeline(reads);
                var gate = new java.util.concurrent.CyclicBarrier(2);
                var success = pool.submit(() -> {
                    gate.await();
                    attempt.onResult(request(german), result);
                    return null;
                });
                var error = pool.submit(() -> {
                    gate.await();
                    attempt.onError(request(german), null);
                    return null;
                });
                boolean retired = random.nextBoolean();
                if (retired) {
                    select(false, japanese);
                }
                success.get();
                error.get();
                var terminal = pair();
                if (retired) assertNull(terminal);
                if (terminal != null) assertSame(result, terminal.second());
                attempt.onResult(request(german), timeline(reads));
                assertSame(terminal, pair());
                select(false, japanese);
                attempt.onResult(request(german), result);
                assertNull(pair());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test public void immediateNativeCompletionAndCompanionReselectionFetchOnlyChangedRoles() throws Exception {
        var loaded = new java.util.ArrayList<String>();
        var reads = new AtomicInteger();
        fetch = (track, callback) -> {
            var descriptor = (UploadedCaptionTracksTest.Track) track;
            loaded.add(descriptor.language());
            callback.onResult(request(descriptor), timeline(reads));
        };
        var first = select(true, english);
        var second = select(false, german);
        start(first, english);
        start(second, german);
        var previousPrimary = pair().first();
        start(select(true, english), english);
        start(select(false, japanese), japanese);
        assertEquals(List.of("en", "de", "ja"), loaded);
        assertEquals(3, reads.get());
        assertSame(previousPrimary, pair().first());
        assertNotNull(pair().second());
    }

    @Test public void companionReplacementPreservesPrimaryAndAcceptsOnlyMatchingLateResults() throws Exception {
        var first = select(true, english);
        var previousSecond = select(false, german);
        var reads = new AtomicInteger();
        var primary = timeline(reads);
        var secondary = timeline(reads);
        first.onResult(request(track("en", "one")), primary);
        assertSame(primary, pair().first());
        assertSame(first, select(true, english));
        var currentSecond = select(false, japanese);
        previousSecond.onResult(request(german), secondary);
        currentSecond.onError(request(track("ja", "other-name")), new Exception());
        currentSecond.onResult(request(track("ja-JP", "three")), secondary);
        currentSecond.onResult(request(new UploadedCaptionTracksTest.Track("ja", ".ja.dialogue",
                japanese.url() + "&variant=other")), secondary);
        currentSecond.onResult(request(new UploadedCaptionTracksTest.Track("ja", ".ja.dialogue",
                japanese.url().replace(VIDEO, "another0001"))), secondary);
        currentSecond.onResult(request(new UploadedCaptionTracksTest.Track("ja", "a.ja.dialogue",
                japanese.url() + "&kind=asr")), secondary);
        currentSecond.onError(request(new UploadedCaptionTracksTest.Track("ja", "t.ja.dialogue.ja",
                japanese.url() + "&tlang=ja")), new Exception());
        assertNull(pair().second());
        assertEquals(1, reads.get());
        invoke(currentSecond, "timeout");
        assertEquals(1, reloads);
        assertSame(primary, pair().first());
        currentSecond.onResult(request(japanese), secondary);
        currentSecond.onError(request(japanese), new Exception());
        currentSecond.onResult(request(japanese), timeline(reads));
        assertEquals(2, reads.get());
        assertSame(primary, pair().first());
        assertSame(secondary, pair().second());
    }

    @Test public void terminalFailureAndRetiredAttemptsCannotReadOrReloadANewerSelection() throws Exception {
        var original = select(false, german);
        var reads = new AtomicInteger();
        original.onError(request(german), new Exception());
        original.onResult(request(german), timeline(reads));
        assertNull(pair());
        var middle = select(false, japanese);
        var replacement = select(false, german);
        TranslatedCaptionPensPatch.CaptionRequestInterface inaccessible = () -> {
            throw new AssertionError("A retired native request must never be dereferenced");
        };
        original.onResult(inaccessible, timeline(reads));
        middle.onError(inaccessible, new Exception());
        middle.onResult(request(japanese), timeline(reads));
        Object installed = field("installedSelection").get(null);
        field("installedSelection").set(null, null);
        replacement.onResult(request(german), timeline(reads));
        invoke(replacement, "refresh");
        field("installedSelection").set(null, installed);
        liveCatalog = new Object();
        replacement.onResult(request(german), timeline(reads));
        liveCatalog = catalog;
        nonce = "other";
        replacement.onResult(request(german), timeline(reads));
        nonce = "one";
        installOwner();
        replacement.onResult(request(german), timeline(reads));
        invoke(replacement, "refresh");
        assertNull(pair());
        assertEquals(0, reads.get());
        assertEquals(0, reloads);
    }

    // The injected entry point is disabled on the JVM.
    private void reselect(Object track) throws Exception {
        var select = CaptionTracks.class.getDeclaredMethod("select",
                CaptionTracks.CaptionTrackHandlerInterface.class, Object.class);
        select.setAccessible(true);
        synchronized (CaptionTracks.class) {
            select.invoke(null, handler, track);
        }
    }

    @Test public void disabledCaptureLeavesNativeRequestsAndResultsUntouched() throws Exception {
        // With the patch absent, even a previously installed owner must not cause a native read.
        TranslatedCaptionPensPatch.CaptionRequestInterface input = () -> {
            throw new AssertionError("disabled capture read a native track");
        };
        var result = timeline(new AtomicInteger());
        CaptionTracks.onNativeRequest(handler, input);
        assertNull(field("nativeRequest").get(null));
        assertSame(result, CaptionTracks.mergeUploadedTracks(handler, input, result));
        CaptionTracks.onNativeResultReady(handler, input, result);
    }

    @Test public void lossDuringReselectionDoesNotWaitForAnotherFrameToRetireTranslation() throws Exception {
        var input = request(english);
        CaptionTracks.bindNativeRequest(handler, input);
        CaptionTracks.installDelivery("en", "de", true, null, null);
        var state = accept(input, english);
        var session = CaptionTracks.currentTranslation(state, state.nativeRequest);
        assertNotNull(session);
        manager = null;
        reselect(english);
        assertFalse(session.isActive());
    }

    @Test public void olderSelectionCannotOverwriteAReloadStartedDuringValidation() throws Exception {
        CaptionTracks.bindNativeRequest(handler, request(english));
        var replacement = request(english);
        onCatalogRead = () -> CaptionTracks.bindNativeRequest(handler, replacement);
        reselect(german);
        var current = CaptionTracks.mergedOutput().request();
        assertNotNull(current);
        assertSame(replacement, current.request().get());
    }

    @Test public void inlineRequestWinsOverAnOlderNativeGetter() {
        var current = request(english);
        TranslatedCaptionPensPatch.CaptionRequestInterface stale = () -> {
            CaptionTracks.bindNativeRequest(handler, current);
            return english;
        };
        CaptionTracks.bindNativeRequest(handler, stale);
        assertSame(current, CaptionTracks.mergedOutput().request().request().get());
    }

    private StableCaptionBlocks.State accept(TranslatedCaptionPensPatch.CaptionRequestInterface input,
                                             UploadedCaptionTracksTest.Track track) {
        var state = new StableCaptionBlocks.State(true);
        var source = CaptionTracks.track(track);
        assertNotNull(source);
        state.captured = new CaptionTracks.Captured(source, null,
                List.of(new CaptionInterval.Text(0, 2000, "speech")));
        var type = StableCaptionBlocks.Timeline.class;
        Object result = Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            if (method.getName().equals("patch_getBlockState")) return state;
            throw new AssertionError(method);
        });
        assertSame(result, CaptionTracks.bindNativeResult(handler, input, type.cast(result)));
        return state;
    }

    private static class Source implements StableCaptionBlocks.Timeline {
        private StableCaptionBlocks.State state;
        private final List<Long> events;
        Source(List<Long> events) { this.events = events; }
        public List<Long> patch_getCaptionEventTimes() { return events; }
        public List<?> patch_getOriginalCaptions(long time) {
            return List.of(new NativeCaptionPairTest.Cue(1, time < 1000 ? "One." : "Two.", null));
        }
        public StableCaptionBlocks.State patch_getBlockState() { return state; }
        public void patch_setBlockState(StableCaptionBlocks.State value) { state = value; }
        public StableCaptionBlocks.Timeline patch_mergeWith(StableCaptionBlocks.Timeline other) {
            return new Source(events);
        }
    }

    @Test public void styledCompanionWaitsForUsablePrimaryThroughCaptureAndReload() throws Exception {
        var input = request(english);
        CaptionTracks.bindNativeRequest(handler, input);
        var styled = new Source(List.of(0L, 1000L)) {
            @Override public List<?> patch_getOriginalCaptions(long time) {
                return time < 1000 ? List.of(new NativeCaptionPairTest.Cue(1, "Hallo", null)) : List.of();
            }
        };
        select(false, german).onResult(request(german), styled);
        assertSame(styled, pair().second());
        for (boolean oversized : List.of(true, false)) {
            var primary = new Source(oversized ? java.util.Collections.nCopies(80001, 0L) : List.of(0L, 1000L, 2000L));
            field("captureRunning").set(null, true); // Hold dispatch until the first draw.
            var pending = (StableCaptionBlocks.Timeline) CaptionTracks.bindNativeResult(handler, input, primary);
            assertSame(primary, pending);
            assertEquals(primary.patch_getOriginalCaptions(100), StableCaptionBlocks.present(pending, 100));
            assertEquals(primary.patch_getOriginalCaptions(1100), StableCaptionBlocks.present(pending, 1100));
            Object job = field("latestCapture").get(null);
            var result = NativeCaptionSource.read(primary, () -> true);
            assertEquals(oversized, result == null);
            int before = reloads;
            var finish = CaptionTracks.class.getDeclaredMethod("finishCapture", job.getClass(), List.class);
            finish.setAccessible(true);
            finish.invoke(null, job, result);
            assertNull(field("latestCapture").get(null));
            assertEquals(primary.patch_getOriginalCaptions(1100), StableCaptionBlocks.present(pending, 1100));
            assertEquals(before + (oversized ? 0 : 1), reloads);
            if (oversized) continue;
            var ready = (StableCaptionBlocks.Timeline) CaptionTracks.bindNativeResult(handler, input, primary);
            assertNotSame(primary, ready);
            assertEquals(2, StableCaptionBlocks.present(ready, 100).size());
            assertEquals(1, StableCaptionBlocks.present(ready, 1100).size());
            liveCatalog = new Object();
            assertEquals(primary.patch_getOriginalCaptions(100), StableCaptionBlocks.present(ready, 100));
        }
    }

    @Test public void aTranslatedNativeSourceMayPresentButCannotBeTranslatedAgain() throws Exception {
        var translated = new UploadedCaptionTracksTest.Track("fr", "t.en.dialogue.fr", english.url() + "&tlang=fr");
        field("installedSelection").set(null, new CaptionTracks.InstalledSelection(
                CaptionTracks.SelectionOwner.from(handler), CaptionTracks.track(translated), null));
        var input = request(translated);
        CaptionTracks.bindNativeRequest(handler, input);
        CaptionTracks.installDelivery("de", "ja", false, null, null);
        var state = accept(input, translated);
        assertNotNull(state.nativeRequest);
        assertTrue(CaptionTracks.isCurrentPresentation(state, state.nativeRequest));
        assertNull(CaptionTracks.currentTranslation(state, state.nativeRequest));
        state.mergedTracks = new UploadedCaptionPair(null, null);
        assertFalse(CaptionTracks.isCurrentPresentation(state, state.nativeRequest));
    }

    @Test public void duplicateTargetsLeaveOneTranslationWithWorkingControlsUntilRetired() {
        var input = request(english);
        CaptionTracks.bindNativeRequest(handler, input);
        // Both choices resolved to German. The shared target only needs a primary output.
        var result = CaptionTracks.installDelivery("de", "de", false, null, null);
        assertNull(result.companion());
        assertFalse(result.bilingual());
        var state = accept(input, english);
        var request = state.nativeRequest;
        var active = CaptionTracks.currentTranslation(state, request);
        assertNotNull(active);
        assertTrue(active.translatesPrimary());
        assertFalse(CaptionTracks.hasBilingualAppearance());
        assertSame(active, CaptionTracks.actionSession(request));

        CaptionTracks.installDelivery("en", null, false, null, null);
        assertFalse(active.isActive());
        assertNull(CaptionTracks.actionSession(request));
        assertNull(CaptionTracks.currentTranslation(state, request));
    }

    @Test public void regionalUploadedCompanionKeepsItsOwnSecondaryLane() {
        var input = request(english);
        CaptionTracks.bindNativeRequest(handler, input);
        // en-US and en-GB share a provider key, but an uploaded en-GB file is a distinct companion.
        var british = track("en-GB", "four");
        var companion = new CaptionTracks.UploadedCandidate(british, CaptionTracks.UploadSource.from(british));
        var plan = CaptionTracks.installDelivery("en-us", null, false, null, companion);
        assertEquals("en-gb", plan.companion());
        var state = accept(input, english);
        var active = CaptionTracks.currentTranslation(state, state.nativeRequest);
        assertNotNull(active);
        assertEquals("en", active.primaryLanguage);
        assertEquals("en-gb", active.secondaryLanguage);
    }

    @Test public void changingTargetDoesNotAuthorizeThePendingReplacement() {
        var input = request(english);
        CaptionTracks.bindNativeRequest(handler, input);
        CaptionTracks.installDelivery("en", null, false, null, null);
        var state = accept(input, english);
        var origin = state.nativeRequest;
        assertNotNull(origin);
        assertNull(accept(input, track("en", "alternate")).nativeRequest);
        assertTrue(CaptionTracks.isCurrentPresentation(state, origin));

        var next = request(english);
        CaptionTracks.bindNativeRequest(handler, next);
        var pending = CaptionTracks.mergedOutput().request();
        assertNotSame(origin, pending);
        CaptionTracks.installDelivery("de", "ja", false, null, null);
        assertFalse(CaptionTracks.isCurrentPresentation(state, origin));
        assertNull(CaptionTracks.actionSession(pending));
    }

    @Test public void observingCatalogReplacementRevokesQueuedProviderWorkBeforeNextRequest() throws Exception {
        var input = request(english);
        CaptionTracks.bindNativeRequest(handler, input);
        CaptionTracks.installDelivery("en", "de", true, null, null);
        var state = accept(input, english);
        var origin = state.nativeRequest;
        assertNotNull(CaptionTracks.currentTranslation(state, origin));
        var document = (CaptionTracks.AcceptedSource) field("acceptedSource").get(null);
        var queue = new java.util.ArrayDeque<Runnable>();
        var pending = session(state.captured.nativeIntervals(), "en", "en", "de",
                (from, to, texts) -> { throw new AssertionError("Retired provider dispatch"); },
                queue::add, ignored -> fail(), ignored -> fail());
        document.session = pending;
        pending.demand(0, 1);
        assertEquals(1, queue.size());

        var event = new KnownCaptionLanguages.Event() {
            public int patch_captionSelectionReason() { return 1; }
            public String patch_captionPlaybackNonce() { return nonce; }
        };
        PreferredCaptionLanguagePatch.restoreCaptionTrackForEvent(manager, null, event);
        assertSame(pending, CaptionTracks.currentTranslation(state, origin));
        liveCatalog = new Object();
        PreferredCaptionLanguagePatch.restoreCaptionTrackForEvent(manager, null, event);
        assertFalse(pending.isActive());
        assertFalse(document.translation.isCurrent());
        assertNull(CaptionTracks.mergedOutput().request());
        queue.remove().run();
        assertNull(pending.retainedAt(0));
        assertFalse(CaptionTracks.isCurrentPresentation(state, origin));
    }

    @Test public void aRejectedNativeResultMustRevokeItsOwnLiveWork() {
        var input = request(english);
        CaptionTracks.bindNativeRequest(handler, input);
        CaptionTracks.installDelivery("en", "de", true, null, null);
        var state = accept(input, english);
        var session = CaptionTracks.currentTranslation(state, state.nativeRequest);
        assertNotNull(session);
        liveCatalog = new Object();
        assertNull(accept(input, english).nativeRequest);
        assertFalse(session.isActive());
    }

    @Test public void losingTheSessionBetweenCuesAlsoStopsItsProvider() {
        var input = request(english);
        CaptionTracks.bindNativeRequest(handler, input);
        CaptionTracks.installDelivery("en", "de", true, null, null);
        var state = accept(input, english);
        var session = CaptionTracks.currentTranslation(state, state.nativeRequest);
        assertNotNull(session);
        nonce = "new";
        assertNull(CaptionTracks.currentTranslation(state, state.nativeRequest));
        assertFalse(session.isActive());
    }

    @Test public void priorRequestCannotSurviveFailureToBindItsReplacement() {
        var input = request(english);
        CaptionTracks.bindNativeRequest(handler, input);
        CaptionTracks.installDelivery("en", "de", true, null, null);
        var state = accept(input, english);
        var session = CaptionTracks.currentTranslation(state, state.nativeRequest);
        assertNotNull(session);
        liveCatalog = new Object();
        CaptionTracks.bindNativeRequest(handler, request(english));
        assertNull(CaptionTracks.mergedOutput().request());
        assertFalse(session.isActive());
    }

    @Test public void releasedCaptionSessionDoesNotOverrideMuteOrNativeVisibility() {
        var type = PreferredCaptionLanguagePatch.SubtitleManagerInterface.class;
        var released = (KnownCaptionLanguages.Dispatcher) Proxy.newProxyInstance(type.getClassLoader(),
                new Class<?>[]{type, KnownCaptionLanguages.Dispatcher.class}, (proxy, method, args) -> {
                    throw new IllegalStateException("released");
                });
        assertFalse(AutoCaptionsPatch.ignoreMuteSelection(released, CaptionVisibility.SELECTION_REASON_MUTE));
        for (boolean nativeChoice : List.of(true, false)) {
            assertEquals(nativeChoice, AutoCaptionsPatch.disableAutoCaptionsForTrack(released, () -> 1,
                    english, nativeChoice, false));
        }
    }

    @Test public void releasedCatalogCannotEscapeThroughAnExportLanguageHint() {
        var type = PreferredCaptionLanguagePatch.SubtitleManagerInterface.class;
        var observed = type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> switch (method.getName()) {
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "patch_getCaptionCatalogIdentity" -> liveCatalog;
                    case "patch_getSelectedCaptionTrack" -> throw new IllegalStateException("released");
                    default -> null;
                }));
        PreferredCaptionLanguagePatch.restoreCaptionTrackForEvent(observed, english, () -> 1);
        assertNull(CaptionTracks.transcriptLanguage(VIDEO));
        liveCatalog = null;
    }

    @Test public void missingExportHintDoesNotKeepAReplacedCatalogSending() {
        var input = request(english);
        CaptionTracks.bindNativeRequest(handler, input);
        CaptionTracks.installDelivery("en", "de", true, null, null);
        var state = accept(input, english);
        var session = CaptionTracks.currentTranslation(state, state.nativeRequest);
        assertNotNull(session);
        liveCatalog = new Object();
        assertNull(CaptionTracks.transcriptLanguage(VIDEO));
        assertFalse(session.isActive());
    }

    @Test public void brokenEventMetadataPreservesNativeSelection() {
        var event = new KnownCaptionLanguages.Event() {
            public int patch_captionSelectionReason() { throw new IllegalStateException("released"); }
            public String patch_captionPlaybackNonce() { return nonce; }
        };
        assertSame(english, PreferredCaptionLanguagePatch.restoreCaptionTrackForEvent(manager, english, event));
    }

    @Test public void releasedManagerCannotKeepProviderAuthorizationOrEscapeIntoDispatch() throws Exception {
        var input = request(english);
        CaptionTracks.bindNativeRequest(handler, input);
        CaptionTracks.installDelivery("en", "de", true, null, null);
        var state = accept(input, english);
        var session = CaptionTracks.currentTranslation(state, state.nativeRequest);
        assertNotNull(session);
        onCatalogRead = () -> { throw new IllegalStateException("released"); };
        var event = new KnownCaptionLanguages.Event() {
            public int patch_captionSelectionReason() { return 1; }
            public String patch_captionPlaybackNonce() { return "old"; }
        };
        assertSame(english, PreferredCaptionLanguagePatch.restoreCaptionTrackForEvent(manager, english, event));
        assertNull(CaptionTracks.mergedOutput().request());
        assertFalse(session.isActive());
    }

    @Test public void oldClearCannotRetireAnInlineSameRenditionReload() {
        var input = request(english);
        CaptionTracks.bindNativeRequest(handler, input);
        CaptionTracks.installDelivery("de", "ja", false, null, null);
        var newer = request(english);
        onCatalogRead = () -> CaptionTracks.bindNativeRequest(handler, newer);
        CaptionTracks.onSelectionCleared(manager);
        assertSame(newer, CaptionTracks.mergedOutput().request().request().get());
    }

    @Test public void anInlineReplacementCannotSupplyActionsToAnOldMenu() {
        var input = request(english);
        CaptionTracks.bindNativeRequest(handler, input);
        CaptionTracks.installDelivery("en", "de", true, null, null);
        var old = accept(input, english).nativeRequest;
        var newer = request(english);
        onCatalogRead = () -> {
            CaptionTracks.bindNativeRequest(handler, newer);
            accept(newer, english);
        };
        assertNull(CaptionTracks.actionSession(old));
        assertNotNull(CaptionTracks.actionSession(CaptionTracks.mergedOutput().request()));
    }

    @Test public void aControllerWithoutAnEpochCannotAuthorizeProviderDelivery() {
        var type = VideoInformation.PlaybackController.class;
        var controller = type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> null));
        var legacy = CaptionTracks.PlaybackCatalog.from(manager);
        assertTrue(legacy.authorized());
        var pending = new CaptionTracks.PlaybackCatalog(legacy.manager(), legacy.identity(), null,
                new WeakReference<>(controller), null, legacy.account(), nonce);
        assertTrue(pending.awaitingPlayer());
        assertFalse(pending.authorized());
        assertFalse(pending.matches(manager));
        assertSame(legacy, legacy.published(manager));
        liveCatalog = new Object();
        assertNull(legacy.published(manager));
        java.lang.ref.Reference.reachabilityFence(controller);
    }

    @Test public void inlineReloadDuringValidationKeepsTheReplacementRequest() throws Exception {
        var type = PreferredCaptionLanguagePatch.SubtitleManagerInterface.class;
        Runnable[] reload = {null};
        manager = type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> {
                    if (!method.getName().equals("patch_getCaptionCatalogIdentity")) return null;
                    if (reload[0] == null) return catalog;
                    var action = reload[0];
                    reload[0] = null;
                    action.run();
                    return new Object(); // Older read reports a mismatch after the replacement committed.
                }));
        installOwner();
        var original = request(english);
        CaptionTracks.bindNativeRequest(handler, original);
        var replacement = request(english);
        reload[0] = () -> CaptionTracks.bindNativeRequest(handler, replacement);
        CaptionTracks.retireIfReplaced(manager);
        assertSame(replacement, CaptionTracks.mergedOutput().request().request().get());
    }

    @Test public void anOldManagersNotificationCannotRevokeANewerInstallation() throws Exception {
        var input = request(english);
        CaptionTracks.bindNativeRequest(handler, input);
        var stale = manager;
        liveCatalog = new Object();
        var type = PreferredCaptionLanguagePatch.SubtitleManagerInterface.class;
        manager = type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> method.getName().equals("patch_getCaptionCatalogIdentity") ? liveCatalog : null));
        installOwner();
        var replacement = request(english);
        CaptionTracks.bindNativeRequest(handler, replacement);
        var current = CaptionTracks.mergedOutput().request();
        assertSame(replacement, current.request().get());
        CaptionTracks.retireIfReplaced(stale);
        assertSame(current, CaptionTracks.mergedOutput().request());
    }

    @Test public void acceptedUploadsKeepTheirEditionInBothOutputRoles() throws Exception {
        var unnamed = new UploadedCaptionTracksTest.Track("de", ".de",
                "https://www.youtube.com/api/timedtext?v=" + VIDEO + "&lang=de");
        assertEquals("", CaptionTracks.UploadSource.from(unnamed).name());
        var firstTrack = track("de", "Dialogue");
        var secondTrack = track("de", "SDH");
        var a = select(true, firstTrack);
        var b = select(false, secondTrack);
        var dialogue = timeline(new AtomicInteger());
        var sdh = timeline(new AtomicInteger());
        a.onResult(request(firstTrack), dialogue);
        b.onResult(request(secondTrack), sdh);
        assertSame(dialogue, pair().first());
        assertSame(sdh, pair().second());
        assertNotEquals(CaptionTracks.UploadSource.from(firstTrack), CaptionTracks.UploadSource.from(secondTrack));
    }
}
