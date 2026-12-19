/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.FakeTranslator.session;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

@SuppressWarnings("DataFlowIssue")
public class CaptionSessionTest {
    @Test
    public void completeNativeLaneAdvancesInsideOneProviderRequestInEitherOrder() {
        for (boolean nativeFirst : List.of(true, false)) {
            var sent = new ArrayList<String>();
            var session = session(List.of(new StableCaptionBlockPolicy.Block(100, 4100, "One. Two.", true)),
                    "en", nativeFirst ? "en" : "de", nativeFirst ? "de" : "en", (from, to, texts) -> {
                sent.addAll(texts);
                return List.of("Eins. Zwei.");
            }, Runnable::run, ignored -> {}, failed -> fail("unexpected failure"));
            session.demand(100, 1);
            for (int time : List.of(100, 2100, 3800, 100)) {
                String nativeRow = time < 2100 ? "One." : "Two.";
                var shown = session.snapshot(time, false, time, nativeRow);
                assertEquals(nativeRow, nativeFirst ? shown.primary : shown.secondary);
                assertEquals("Eins. Zwei.", nativeFirst ? shown.secondary : shown.primary);
                assertSame(shown, session.retainedAt(time));
                assertSame(shown, session.snapshot(time, false, time, nativeRow));
            }
            assertNull(session.snapshot(4100));
            assertEquals(List.of("One. Two."), sent);
        }
    }

    @Test
    public void nativeChangeDoesNotAdmitLateCompanionOrExposeEntireRequestOnFailure() {
        var source = List.of(new StableCaptionBlockPolicy.Block(100, 4100, "One. Two.", true));
        Queue<Runnable> jobs = new ArrayDeque<>();
        var session = session(source, "en", "en", "de", (from, to, texts) -> List.of("Eins. Zwei."),
                jobs::add, ignored -> {}, failed -> fail("unexpected failure"));
        session.demand(100, 1);
        assertEquals("One.", session.snapshot(100, false, 100, "One.").primary);
        jobs.remove().run();
        var last = session.snapshot(4000, false, 4000, "Two.");
        assertEquals("Two.", last.primary);
        assertEquals("", last.secondary);
        assertEquals("Eins. Zwei.", session.snapshot(4000, true, 4000, "Two.").secondary);
        var failure = session(source, "en", "de", null, (from, to, texts) -> {
            throw new CaptionSession.Failure("unsupported", 0, false);
        }, Runnable::run, ignored -> {}, ignored -> {});
        failure.demand(100, 1);
        assertEquals("One.", failure.snapshot(100, false, 100, "One.").primary);
    }

    @Test
    public void renditionStatusFollowsTheSampledOutputIncludingSourceFallback() {
        var source = List.of(new StableCaptionBlockPolicy.Block(0, 1000, "Paris", true));
        var translated = session(source, "en", "de", "fr", (from, to, texts) -> texts,
                Runnable::run, ignored -> {}, ignored -> {});
        translated.demand(100, 1);
        assertNull(translated.observe(-1).sample());
        translated.snapshot(100);
        // Identical proper names can still be confirmed translations.
        var shown = translated.observe(-1).sample();
        assertFalse(shown.sourceFallback);
        assertEquals("Paris", shown.primary);
        assertEquals("Paris", shown.secondary);
        translated.snapshot(2000);
        assertNull(translated.observe(-1).sample());

        var unavailable = session(source, "en", "de", null, (from, to, texts) -> List.of(""),
                Runnable::run, ignored -> {}, ignored -> {});
        unavailable.demand(100, 1);
        assertEquals("Paris", unavailable.snapshot(100).primary);
        assertTrue(unavailable.observe(-1).sample().sourceFallback);
        unavailable.invalidate();
        assertNull(unavailable.observe(-1).sample());
    }

    @Test
    public void genericChinesePrimaryMatchesSimplifiedSecondary() {
        AtomicInteger requests = new AtomicInteger();
        var session = session(List.of(new CaptionInterval.Text(0, 1000, "字幕")), "zh-hans", "zh-hans", "zh",
                (from, to, texts) -> {
                    requests.incrementAndGet();
                    return texts;
                }, Runnable::run, ignored -> {}, failed -> fail("unexpected failure"));
        assertNull(session.secondaryLanguage);
        assertTrue(session.matchesOutputs("zh-hans", "zh-CN", true, true));
        assertFalse(session.matchesOutputs("zh-hans", "zh-Hant", true, true));
        session.demand(0, 1);
        var shown = session.snapshot(0);
        assertNotNull(shown);
        assertEquals("字幕", shown.primary);
        assertEquals("", shown.secondary);
        assertEquals(0, requests.get());
    }

    @Test
    public void regionalCompanionStaysDistinctFromItsProviderPrimary() {
        // An uploaded en-GB companion of an en-US primary (provider key en) keeps its own tag.
        var session = session(SOURCE, "en", "en", "en-gb", (from, to, texts) -> texts,
                Runnable::run, ignored -> {}, ignored -> {}, true, false);
        assertEquals("en-gb", session.secondaryLanguage);
        assertTrue(session.matchesOutputs("en", "en-gb", true, false));
        assertFalse(session.matchesOutputs("en", null, true, false));
        assertEquals("sr-cyrl", session(SOURCE, "sr", "sr-latn", "sr-cyrl", (from, to, texts) -> texts,
                Runnable::run, ignored -> {}, ignored -> {}, true, false).secondaryLanguage);
    }

    @Test
    public void genericChineseDeliverySharesTargetWithSimplified() {
        var delivery = new CaptionTracks.Delivery("zh", "zh-hans", false, null, null, null);
        assertTrue(delivery.sharedTarget());
        assertNull(delivery.companion());
    }

    @Test
    public void usesEffectiveOutputsAndReportsItsOwnPublication() {
        var changed = new ArrayList<CaptionSession>();
        var session = session(List.of(new StableCaptionBlockPolicy.Block(0, 1000, "source", true)),
                "en", "de", "DE", (from, to, texts) -> List.of("Quelle"), Runnable::run,
                changed::add, failed -> fail("unexpected failure"), true, false);
        assertTrue(session.matchesOutputs("de", null, true, false));
        assertTrue(session.matchesOutputs("de", "de", true, false));
        assertFalse(session.matchesOutputs("de", "tr", true, false));
        assertFalse(session.matchesOutputs("de", null, false, false));
        assertFalse(session.matchesOutputs("tr", null, true, false));
        session.demand(0, 1);
        assertEquals(List.of(session), changed);
    }

    @Test
    public void pausedReloadExplainsOnlyAnUnstartedTranslationAtAnActiveCue() {
        var source = List.of(new CaptionInterval.Text(100, 2000, "source"));
        Queue<Runnable> jobs = new ArrayDeque<>();
        var waiting = session(source, "en", "en", "de", (from, to, texts) -> List.of("Quelle"),
                jobs::add, ignored -> {}, failed -> fail("unexpected failure"));
        assertEquals(CaptionSession.SecondaryStatus.NONE, waiting.observe(-1).status());
        assertEquals(CaptionSession.SecondaryStatus.NONE, waiting.observe(99).status());
        assertEquals(CaptionSession.SecondaryStatus.WAITING_FOR_PLAYBACK, waiting.observe(100).status());
        assertEquals(CaptionSession.SecondaryStatus.NONE, waiting.observe(2000).status());
        assertTrue(jobs.isEmpty());
        waiting.demand(100, 1);
        assertEquals(CaptionSession.SecondaryStatus.PREPARING, waiting.observe(100).status());
        jobs.remove().run();
        assertEquals("Quelle", waiting.snapshot(100).secondary);
        assertEquals(CaptionSession.SecondaryStatus.NONE, waiting.observe(100).status());

        var original = session(source, "en", "de", "en", (from, to, texts) -> texts,
                jobs::add, ignored -> {}, failed -> fail("unexpected failure"));
        assertEquals(CaptionSession.SecondaryStatus.NONE, original.observe(100).status());
        var retired = session(source, "en", "en", "de", (from, to, texts) -> texts,
                jobs::add, ignored -> {}, failed -> fail("unexpected failure"));
        retired.invalidate();
        assertEquals(CaptionSession.SecondaryStatus.NONE, retired.observe(100).status());
    }

    @Test
    public void secondaryStatusDistinguishesPendingFailureAndStaleSession() {
        var source = List.of(new StableCaptionBlockPolicy.Block(100, 2000, "source", true));
        Queue<Runnable> work = new ArrayDeque<>();
        var transientFailure = session(source, "en", "en", "de", (from, to, texts) -> {
            throw new CaptionSession.Failure("limited", 1000, true);
        }, work::add, ignoredSession -> {}, ignoredSession -> {});
        assertEquals(CaptionSession.SecondaryStatus.NONE, transientFailure.observe(-1).status());
        transientFailure.demand(100, 1);
        assertEquals(CaptionSession.SecondaryStatus.PREPARING, transientFailure.observe(-1).status());
        work.remove().run();
        assertEquals(CaptionSession.SecondaryStatus.TEMPORARY_FAILURE, transientFailure.observe(-1).status());
        transientFailure.demand(2000, 1);
        assertEquals(CaptionSession.SecondaryStatus.NONE, transientFailure.observe(-1).status());
        transientFailure.invalidate();
        assertEquals(CaptionSession.SecondaryStatus.NONE, transientFailure.observe(-1).status());

        var permanentFailure = session(source, "en", "en", "de", (from, to, texts) -> {
            throw new CaptionSession.Failure("unsupported", 0, false);
        }, Runnable::run, ignoredSession -> {}, ignoredSession -> {});
        permanentFailure.demand(100, 1);
        assertEquals(CaptionSession.SecondaryStatus.UNAVAILABLE, permanentFailure.observe(-1).status());

        var ready = session(source, "en", "en", "de", (from, to, texts) -> List.of("bereit"),
                Runnable::run, ignoredSession -> {}, ignoredSession -> {});
        ready.demand(100, 1);
        assertEquals(CaptionSession.SecondaryStatus.NONE, ready.observe(-1).status());
    }

    @Test
    public void bilingualWidthUsesExistingPairSpaceWithoutRetimingOrTranslatingAgain() throws Exception {
        try (var fixture = getClass().getResourceAsStream("/captions/asr-native-wrap.srv3")) {
            assertNotNull(fixture);
            var policy = StableCaptionBlockPolicy.parseForStableBlocks(CaptionXml.read(fixture.readAllBytes()));
            assertNotNull(policy);
            String translation = "Eine kurze deutsche Übersetzung im Beispiel.";
            AtomicInteger requests = new AtomicInteger();
            var session = session(policy.sourceBlocks("en"), "en", "en", "de", (from, to, texts) -> {
                requests.incrementAndGet();
                return List.of(translation);
            }, Runnable::run, ignoredSession -> {}, ignoredSession -> {});
            session.demand(40, 1);
            var cue = session.snapshot(40);
            assertNotNull(cue);
            assertTrue(cue.complete);
            assertEquals(40L, cue.start);
            assertEquals(5879L, cue.end);
            assertEquals(policy.sourceBlocks("en").getFirst().text, cue.primary);
            assertEquals(translation, cue.secondary);

            // Line/height model for the fixture, with different primary and secondary metrics.
            int firstWidth = fixtureWidth(cue.primary, 50, 80);
            int secondWidth = fixtureWidth(cue.secondary, 40, 80);
            int groupWidth = Math.max(firstWidth, secondWidth);
            int firstLines = fixtureLines(cue.primary, firstWidth).count();
            int secondLines = fixtureLines(cue.secondary, secondWidth).count();
            int sharedWidth = CaptionViewportPolicy.pairedLineLimit(secondWidth, firstWidth, 0, 0);
            assertEquals(50, groupWidth);
            assertEquals(2, firstLines);
            assertEquals(2, secondLines);
            assertEquals(50, sharedWidth);
            assertEquals(1, fixtureLines(cue.secondary, sharedWidth).count());
            assertEquals(108, firstLines * 22 + secondLines * 28 + 8);
            assertEquals(80, firstLines * 22 + 28 + 8);
            assertSame(cue, session.snapshot(41));
            assertNull(session.snapshot(5879));
            assertEquals(1, requests.get());
        }
    }

    private static int fixtureWidth(String text, int preferred, int cap) {
        return StableCaptionBlockPolicy.automaticDisplayWidth(preferred, cap, width -> fixtureLines(text, width));
    }

    private static StableCaptionBlockPolicy.Lines fixtureLines(String text, int width) {
        return new StableCaptionBlockPolicy.Lines((text.length() + width - 1) / width,
                Math.min(width, text.length()));
    }

    @Test public void prefetchAtCueEndSkipsExpiredTextAndStartsAfterTheGap() {
        var source = List.of(new StableCaptionBlockPolicy.Block(0, 2000, "past", true),
                new StableCaptionBlockPolicy.Block(4500, 7000, "next", true));
        List<String> requests = new ArrayList<>();
        var session = session(source, "en", "de", null, (from, to, texts) -> {
            requests.addAll(texts);
            return texts.stream().map(text -> "de:" + text).toList();
        }, Runnable::run, ignoredSession -> {}, ignoredSession -> {});
        session.demand(2000, 1);
        assertEquals(List.of("next"), requests);
        assertNull(session.snapshot(2000));
        assertEquals("de:next", session.snapshot(4500).primary);
    }
    private static final List<StableCaptionBlockPolicy.Block> SOURCE = List.of(
            new StableCaptionBlockPolicy.Block(0, 3000, "first source", true),
            new StableCaptionBlockPolicy.Block(4000, 7000, "second source", true),
            new StableCaptionBlockPolicy.Block(31000, 34000, "far source", true));
    @Test public void naturalGapIsSilentWhileHeldAndPendingTranslationsHaveStatus() {
        Jobs jobs = new Jobs();
        var session = session(SOURCE, "en", "en", "de", (from, to, texts) -> texts,
                jobs, s -> {}, s -> fail());
        session.demand(2900, 1);
        var original = session.snapshot(2900);
        assertEquals(CaptionSession.SecondaryStatus.PREPARING, session.observe(-1).status());
        jobs.run();
        assertSame(original, session.snapshot(2900));
        assertEquals(CaptionSession.SecondaryStatus.HELD, session.observe(-1).status());
        assertEquals("", session.observe(-1).sample().secondary);
        assertTrue(session.snapshot(2900, true).complete);
        assertFalse(session.observe(-1).sample().secondary.isEmpty());
        session.demand(3500, 1);
        assertEquals(CaptionSession.SecondaryStatus.NONE, session.observe(-1).status());
        assertNull(session.observe(-1).retry());
        assertNull(session.observe(-1).sample());
        session.invalidate();
        assertEquals(CaptionSession.SecondaryStatus.NONE, session.observe(-1).status());
    }

    @Test public void speculativeFailureCannotConsumeLiveFailureOrPublishInGap() {
        Jobs jobs = new Jobs();
        AtomicInteger updates = new AtomicInteger(), failures = new AtomicInteger();
        var session = session(SOURCE, "en", "de", null,
                (from, to, texts) -> { throw new IOException(); }, jobs,
                s -> updates.incrementAndGet(), s -> failures.incrementAndGet());
        session.demand(3500, 1);
        jobs.run();
        assertEquals(0, updates.get());
        assertEquals(0, failures.get());
        session.demand(0, 1);
        jobs.run();
        assertEquals(1, updates.get());
        assertEquals(1, failures.get());
    }

    static final class Jobs implements Executor {
        final Queue<Runnable> queue = new ArrayDeque<>();
        public void execute(Runnable r) { queue.add(r); }
        void run() { while (!queue.isEmpty()) queue.remove().run(); }
    }

    @Test public void originalSecondaryWithoutDirectTrackTranslatesTheSourceOnItsExistingClock() {
        String video = "26P1KyvrmjI";
        try {
            var metadata = new CaptionOriginalLanguage.Resolution("pt-pt", CaptionOriginalLanguage.Evidence.VERIFIED);
            assertTrue(CaptionOriginalLanguage.Catalog.record(video, metadata));
            assertFalse(CaptionOriginalLanguage.Catalog.record(video, metadata));
            String original = CaptionOriginalLanguage.forVideo(video);
            String secondary = CaptionTracks.originalSecondaryTarget(original, "en", "en", true);
            assertEquals("pt-pt", secondary);
            var same = CaptionTracks.originalSecondaryTarget(original, "en", "pt-pt", true);
            var shared = new CaptionTracks.Delivery("pt-pt", same, false, null, null, null);
            assertTrue(shared.sharedTarget());
            assertNull(shared.companion());
            assertNull(CaptionTracks.originalSecondaryTarget(null, "en", "en", true));
            Jobs jobs = new Jobs();
            List<String> requests = new ArrayList<>();
            var session = session(SOURCE, "en", "en", secondary, (from, to, texts) -> {
                requests.add(from + ":" + to);
                return texts.stream().map(text -> to + ":" + text).toList();
            }, jobs, ignoredSession -> {}, ignoredSession -> {});
            session.demand(0, 1);
            jobs.run();
            var cue = session.snapshot(100);
            assertEquals(List.of("en:pt-pt"), requests);
            assertEquals("first source", cue.primary);
            assertEquals("pt-pt:first source", cue.secondary);
            assertEquals(0L, cue.start);
            assertNull(session.snapshot(3500));
        } finally {
            CaptionOriginalLanguage.Catalog.record(video, null);
        }
    }

    @Test public void audioLinkedEnglishAsrIsReusedWhenTurkishIsPrimary() {
        String secondary = CaptionTracks.originalSecondaryTarget("en", "en", "tr", false);
        Jobs jobs = new Jobs();
        List<String> requests = new ArrayList<>();
        var session = session(SOURCE, "en", "tr", secondary, (from, to, texts) -> {
            requests.add(from + ":" + to);
            return texts.stream().map(text -> to + ":" + text).toList();
        }, jobs, ignoredSession -> {}, ignoredSession -> {});
        session.demand(0, 1);
        jobs.run();
        var cue = session.snapshot(100);
        assertEquals(List.of("en:tr"), requests);
        assertEquals("tr:first source", cue.primary);
        assertEquals("first source", cue.secondary);
    }

    @Test public void pendingTranslationDoesNotTemporarilyShowSourceLanguage() {
        Jobs jobs = new Jobs();
        var session = session(SOURCE, "en", "de", "tr",
                (from, to, texts) -> texts.stream().map(text -> to + ":" + text).toList(),
                jobs, ignoredSession -> {}, ignoredSession -> {});
        session.demand(0, 1);
        assertEquals("", session.snapshot(100).primary);
        assertEquals("", session.snapshot(100).secondary);
        jobs.run();
        assertEquals("de:first source", session.snapshot(200).primary);
    }

    @Test public void warmTranslationsRemainVisibleWhileReplacementWorkerIsQueued() {
        Jobs jobs = new Jobs();
        FakeTranslator cached = new FakeTranslator() {
            public List<String> translate(String from, String to, List<String> texts) {
                fail("Snapshot must not start network work");
                return null;
            }
            public String cached(String from, String to, String text) {
                return to + ":" + text;
            }
        };
        var session = session(SOURCE, "en", "de", "tr", cached,
                jobs, ignoredSession -> {}, ignoredSession -> {});
        session.demand(0, 1);
        var cue = session.snapshot(100);
        assertEquals("de:first source", cue.primary);
        assertEquals("tr:first source", cue.secondary);
        assertTrue(cue.complete);
    }
    @Test public void secondaryFailureCannotExposeSourceOfAnotherPendingCue() {
        Jobs jobs = new Jobs();
        var session = session(SOURCE, "en", "de", "tr", (from, to, texts) -> {
            if (to.equals("tr")) throw new IOException("secondary unavailable");
            return texts.stream().map(text -> "de:" + text).toList();
        }, jobs, ignoredSession -> {}, ignoredSession -> {});
        session.demand(0, 1);
        jobs.run();
        session.demand(31000, 1);
        assertEquals("", session.snapshot(31000).primary);
    }

    @Test public void fastPrefetchCannotCycleThroughEvictedTranslations() {
        assertBoundedPrefetch(1500, 4);
    }
    @Test public void denseAuthoredCuesCannotCycleAtNormalSpeed() {
        assertBoundedPrefetch(300, 1);
    }
    private void assertBoundedPrefetch(int duration, float speed) {
        List<StableCaptionBlockPolicy.Block> cues = new ArrayList<>();
        for (int i = 0; i < 70; i++) cues.add(new StableCaptionBlockPolicy.Block(
                (long) i * duration, (long) (i + 1) * duration, "cue" + i, true));
        AtomicInteger calls = new AtomicInteger();
        var session = session(cues, "en", "de", null, (from, to, texts) -> {
            assertTrue("Prefetch must finish without revisiting evicted blocks", calls.incrementAndGet() < 30);
            return texts.stream().map(text -> "de:" + text).toList();
        }, Runnable::run, ignoredSession -> {}, ignoredSession -> {});
        session.demand(0, speed);
        assertTrue(session.isActive());
        assertEquals("de:cue0", session.snapshot(0).primary);
        session.demand(6L * duration, speed);
        assertEquals("de:cue69", session.snapshot(69L * duration).primary);
        assertTrue(calls.get() <= 15);
    }
    @Test public void nativeCueOutsidePlanningHintStillUsesSelectedLanguages() {
        String text = "on my phone okay so you might get this message as you can see we have a got";
        var source = List.of(new StableCaptionBlockPolicy.Block(116799, 122159, text, false));
        for (String secondary : new String[]{null, "fr"}) {
            var session = session(source, "en", "de", secondary,
                    (from, to, texts) -> texts.stream().map(value -> to + ":" + value).toList(),
                    Runnable::run, ignoredSession -> {}, ignoredSession -> fail("Valid native cue must be translated"));
            session.demand(116803, 1);
            var cue = session.snapshot(116803);
            assertEquals("de:" + text, cue.primary);
            assertEquals(secondary == null ? "" : "fr:" + text, cue.secondary);
            assertTrue(cue.complete);
            assertEquals(116799, cue.start);
            assertEquals(122159, cue.end);
        }
    }

    @Test public void oversizedActiveCueIsAlreadySettledAtFirstPausedSample() {
        Jobs jobs = new Jobs();
        String text = "😀".repeat(StableCaptionBlockPolicy.MAX_BLOCK_CHARS + 1);
        var session = session(List.of(new CaptionInterval.Text(0, 3000, text)),
                "en", "de", "fr", (from, to, texts) -> {
                    fail("Provider input limit must be enforced independently of layout hints");
                    return null;
                }, jobs, ignored -> {}, ignored -> {});
        session.demand(0, 1);
        var sample = session.snapshot(0, true);
        assertEquals(text, sample.primary);
        assertTrue(sample.sourceFallback);
        assertFalse(sample.complete);
        assertEquals(CaptionSession.SecondaryStatus.UNAVAILABLE, session.observe(-1).status());
        assertNull(session.observe(-1).retry());
        assertTrue(jobs.queue.isEmpty());
    }

    @Test public void queuedSeekChecksOnlyTheRequestedTextAndPreservesTheCodePointLimit() {
        Jobs jobs = new Jobs();
        String exact = "😀".repeat(StableCaptionBlockPolicy.MAX_BLOCK_CHARS);
        var far = new CaptionInterval() {
            @Override public long start() { return 60000; }
            @Override public long end() { return 63000; }
            boolean reached;
            @Override public String text() {
                assertTrue("Untouched future text should not be scanned at startup", reached);
                return exact + "!";
            }
        };
        var session = session(List.of(new CaptionInterval.Text(0, 3000, exact), far),
                "en", "de", null, (from, to, texts) -> {
                    assertEquals(List.of(exact), texts);
                    return List.of("ready");
                }, jobs, ignored -> {}, ignored -> {});
        session.demand(0, 1);
        assertEquals(1, jobs.queue.size());
        far.reached = true;
        session.demand(61000, 1);
        assertEquals(exact + "!", session.snapshot(61000, true).primary);
        jobs.run();
        assertNull(session.observe(-1).retry());
        session.demand(0, 1);
        jobs.run();
        assertEquals("ready", session.snapshot(0, true).primary);
    }

    @Test public void failedTranslationCannotDuplicateTheOriginalAcrossBothRoles() {
        var session = session(SOURCE, "en", "de", "en", (from, to, texts) -> {
            throw new CaptionSession.Failure("unsupported", 0, false);
        }, Runnable::run, ignored -> {}, ignored -> {});
        session.demand(0, 1);
        for (String visible : List.of("First.", "Second.")) {
            var sample = session.snapshot(100, false, 100, visible);
            assertEquals(visible, sample.primary);
            assertEquals("", sample.secondary);
            assertSame(sample, session.observe(-1).sample());
            assertTrue(sample.sourceFallback);
        }
    }

    @Test public void urgentSourceRecoveryDoesNotAdmitALateCompanion() {
        Jobs jobs = new Jobs();
        var session = session(SOURCE, "en", "de", "fr", (from, to, texts) -> {
            if (to.equals("de")) throw new IOException();
            return texts.stream().map(text -> "fr:" + text).toList();
        }, jobs, ignored -> {}, ignored -> {});
        session.demand(0, 1);
        assertEquals("", session.snapshot(0).primary);
        jobs.run();
        var last = session.snapshot(2995);
        assertEquals("first source", last.primary);
        assertEquals("", last.secondary);
        assertEquals(CaptionSession.SecondaryStatus.HELD, session.observe(-1).status());
        assertEquals("fr:first source", session.snapshot(2995, true).secondary);
    }

    @Test public void outputsUseOneSourceClockAndOneBoundedDemand() {
        Jobs jobs = new Jobs(); List<String> requests = new ArrayList<>();
        var session = session(SOURCE, "en", "de", "tr",
                (from,to,texts) -> { requests.add(to+":"+texts.size()); return texts.stream().map(t -> to+":"+t).toList(); }, jobs, ignoredSession -> {}, ignoredSession -> {});
        session.demand(0, 1);session.demand(0, 1);assertEquals(1,jobs.queue.size());jobs.run();
        assertEquals(List.of("de:2","tr:2"),requests);
        var cue=session.snapshot(100);
        assertEquals(0,cue.start);assertEquals(3000,cue.end);
        assertEquals("de:first source",cue.primary);assertEquals("tr:first source",cue.secondary);
        assertSame(cue,session.snapshot(200));assertNull(session.snapshot(3500));
        session.demand(100, 1);
        assertTrue(jobs.queue.isEmpty());
    }
    @Test public void expiredNativeRebindCannotUndoTheCurrentLineButARealSeekCan() {
        var source = List.of(new CaptionInterval.Text(287880, 290320, "previous"),
                new CaptionInterval.Text(290320, 292160, "current"));
        Jobs jobs = new Jobs();
        var session = session(source, "en", "en", "ar",
                (f, t, texts) -> texts, jobs, s -> {}, s -> {});
        var state = new StableCaptionBlocks.State(false);
        var current = new StableCaptionBlocks.Frame(state, 290320, 290320);
        var delayed = new StableCaptionBlocks.Frame(state, 287880, 287880);
        var line = session.snapshot(current.providerTime(290591), false, 290591);
        assertEquals("current", line.primary);
        assertSame(line, session.snapshot(delayed.providerTime(290678), false, 290678));
        assertNull(session.snapshot(delayed.providerTime(292160), false, 292160));
        assertEquals("previous", session.snapshot(delayed.providerTime(288500), false, 288500).primary);
        assertEquals(290320, current.providerTime(290319)); // The host can issue the event just before onset.
        state.mergedTracks = new UploadedCaptionPair(null, null);
        assertEquals(287880, delayed.providerTime(290678));
    }

    @Test public void lateCompanionUsesThePlayerClockWithoutAdvancingTheNativeFrame() {
        Jobs jobs = new Jobs();
        var session = session(SOURCE, "en", "en", "de",
                (f, t, texts) -> texts.stream().map(x -> "de:" + x).toList(), jobs, s -> {}, s -> {});
        session.demand(0, 1);
        var original = session.snapshot(0, false, 1200);
        jobs.run();
        assertEquals("first source", original.primary);
        assertEquals("", original.secondary);
        assertTrue(original.awaitingPeer);
        assertSame(original, session.snapshot(0, false, 2995));
        assertSame(original, session.snapshot(0, true, 4000));
        var paused = session.snapshot(0, true, 2995);
        assertEquals("de:first source", paused.secondary);
        assertFalse(paused.awaitingPeer);
    }

    @Test public void alreadyShortOnEntryDoesNotReserveAnEmptyLaneOrHideACachedPair() {
        Jobs jobs = new Jobs();
        var session = session(SOURCE, "en", "en", "de",
                (f, t, texts) -> texts.stream().map(x -> "de:" + x).toList(), jobs, s -> {}, s -> {});
        session.demand(0, 1);
        assertFalse(session.snapshot(0, false, 2995).awaitingPeer);
        jobs.run();
        assertEquals("de:second source", session.snapshot(4000, false, 6995).secondary);
        assertFalse(session.snapshot(4000, false, 6995).awaitingPeer);
    }

    @Test public void sameEventReadmissionUsesWallExposureAtTheExactThreshold() {
        Jobs jobs = new Jobs();
        var session = session(SOURCE, "en", "de", null,
                (f, t, texts) -> texts.stream().map(x -> "de:" + x).toList(), jobs, s -> {}, s -> {});
        session.demand(0, 1.5f);
        var waiting = session.snapshot(0);
        jobs.run();
        assertSame(waiting, session.snapshot(0, false, 751));
        assertEquals("de:first source", session.snapshot(0, false, 750).primary);
    }

    @Test public void latePayloadDoesNotFlashWithTooLittleReadingTime() {
        Jobs jobs=new Jobs();var session=session(SOURCE,"en","de","tr",
                (f,t,texts)->texts.stream().map(x->t+":"+x).toList(),jobs,ignoredSession->{},ignoredSession->{});
        session.demand(2000, 1);assertEquals("",session.snapshot(2000).primary);jobs.run();
        assertEquals("",session.snapshot(2100).primary);
        assertEquals("de:second source",session.snapshot(4100).primary);
        assertEquals("de:first source",session.snapshot(500).primary);
    }
    @Test public void cancellationStopsSecondTargetAndLateDelivery() {
        Jobs jobs=new Jobs();AtomicInteger calls=new AtomicInteger(),updates=new AtomicInteger();CaptionSession[] holder=new CaptionSession[1];
        holder[0]=session(SOURCE,"en","de","tr",(f,t,texts)->{
            calls.incrementAndGet();holder[0].invalidate();return texts;},jobs,ignoredSession -> updates.incrementAndGet(),ignoredSession->fail("Cancellation is not failure"));
        holder[0].demand(0, 1);jobs.run();assertEquals(1,calls.get());assertEquals(0,updates.get());assertNull(holder[0].snapshot(0));
    }
    @Test public void sameLanguageNeedsNoProviderAndDuplicateOutputIsNotRequested() {
        Jobs jobs=new Jobs();var session=session(SOURCE,"en","en","en",
                (f,t,texts)->{fail("No network for same-language output");return null;},jobs,ignoredSession->{},ignoredSession->{});
        session.demand(0, 1);jobs.run();var cue=session.snapshot(100);assertEquals("first source",cue.primary);assertEquals("",cue.secondary);
    }
    @Test public void failurePreservesAvailablePrimaryAndDoesNotRetryEachFrame() {
        Jobs jobs=new Jobs();AtomicInteger failures=new AtomicInteger(),calls=new AtomicInteger();
        var session=session(SOURCE,"en","de","tr",(f,t,texts)->{calls.incrementAndGet();if(t.equals("tr"))throw new IOException("unavailable");return texts.stream().map(x->"de:"+x).toList();},jobs,ignoredSession->{},ignoredSession -> failures.incrementAndGet());
        session.demand(0, 1);jobs.run();var cue=session.snapshot(100);assertEquals("de:first source",cue.primary);assertEquals("",cue.secondary);
        session.demand(100, 1);jobs.run();assertEquals(2,calls.get());assertEquals(1,failures.get());
    }
    @Test public void partialProviderResultCannotShiftCaptions() {
        Jobs jobs=new Jobs();var session=session(SOURCE,"en","de",null,
                (f,t,texts)->List.of("wrong count"),jobs,ignoredSession->{},ignoredSession->{});
        session.demand(0, 1);jobs.run();assertEquals("first source",session.snapshot(100).primary);
        assertEquals("second source",session.snapshot(4100).primary);
    }
    @Test public void primaryFailureDoesNotSuppressAvailableSecondary() {
        Jobs jobs = new Jobs();
        var session = session(SOURCE, "en", "de", "tr", (from, to, texts) -> {
            if (to.equals("de")) throw new IOException("unavailable");
            return texts.stream().map(text -> "tr:" + text).toList();
        }, jobs, ignoredSession -> {}, ignoredSession -> {});
        session.demand(0, 1); jobs.run();
        var cue = session.snapshot(100);
        assertEquals("first source", cue.primary);
        assertEquals("tr:first source", cue.secondary);
    }
    @Test public void pausedCaptionCanAcceptLateTranslationWithoutAFlash() {
        Jobs jobs = new Jobs();
        var session = session(SOURCE, "en", "de", null,
                (from, to, texts) -> texts.stream().map(text -> "de:" + text).toList(), jobs, ignoredSession -> {}, ignoredSession -> {});
        session.demand(2900, 1);
        assertEquals("", session.snapshot(2900, true).primary);
        jobs.run();
        assertEquals("de:first source", session.snapshot(2900, true).primary);
    }
    @Test public void originalAndTranslatedOutputsShareTheClockAcrossSeekAndClear() {
        Jobs jobs = new Jobs(); List<String> targets = new ArrayList<>();
        var session = session(SOURCE, "en", "en", "de", (from, to, texts) -> {
            targets.add(to); return texts.stream().map(text -> "de:" + text).toList();
        }, jobs, ignoredSession -> {}, ignoredSession -> {});
        session.demand(0, 1); jobs.run();
        var cue = session.snapshot(100);
        assertEquals(List.of("de"), targets);
        assertEquals("first source", cue.primary); assertEquals("de:first source", cue.secondary);
        assertEquals(0, cue.start); assertEquals(3000, cue.end);
        assertNull(session.snapshot(3500));
        assertEquals("second source", session.snapshot(4100).primary);
        assertEquals("first source", session.snapshot(100).primary);
    }
    @Test public void singleTranslatedOutputUsesTheSameSessionWithoutASecondRequest() {
        Jobs jobs = new Jobs(); AtomicInteger requests = new AtomicInteger();
        var session = session(SOURCE, "en", "ja", null, (from, to, texts) -> {
            assertEquals("ja", to); requests.incrementAndGet();
            return texts.stream().map(text -> "訳:" + text).toList();
        }, jobs, ignoredSession -> {}, ignoredSession -> {});
        session.demand(0, 1); jobs.run(); var cue = session.snapshot(4100);
        assertEquals(1, requests.get()); assertTrue(cue.complete);
        assertEquals(4000, cue.start); assertEquals(7000, cue.end);
        assertEquals("訳:second source", cue.primary); assertEquals("", cue.secondary);
    }
    @Test public void failedCueRetriesOnExplicitBackwardSeekButNotEveryFrame() {
        Jobs jobs = new Jobs(); AtomicInteger calls = new AtomicInteger(); boolean[] unavailable = {true};
        var session = session(SOURCE, "en", "de", null, (from, to, texts) -> {
            calls.incrementAndGet(); if (unavailable[0]) throw new IOException("temporary failure");
            return texts.stream().map(text -> "de:" + text).toList();
        }, jobs, ignoredSession -> {}, ignoredSession -> {});
        session.demand(2000, 1); jobs.run(); assertEquals(1, calls.get());
        session.demand(2100, 1); jobs.run(); assertEquals(1, calls.get());
        unavailable[0] = false;
        session.demand(100, 1); jobs.run(); assertEquals(2, calls.get());
        assertEquals("de:first source", session.snapshot(100).primary);
        session.demand(200, 1); jobs.run(); assertEquals(2, calls.get());
    }
    @Test public void shortSourceIsStillTranslated() {
        Jobs jobs = new Jobs(); AtomicInteger requests = new AtomicInteger();
        var session = session(List.of(new StableCaptionBlockPolicy.Block(0, 1000, "short", true)), "en", "de", null,
                (f,t,texts) -> { requests.incrementAndGet(); return List.of("kurz"); }, jobs, ignoredSession -> {}, ignoredSession -> {});
        session.demand(0, 1); jobs.run();
        assertEquals(1, requests.get()); assertEquals("kurz", session.snapshot(100).primary);
    }
    @Test public void alignedPartialResultsKeepSuccessfulSiblings() {
        Jobs jobs = new Jobs();
        var session = session(SOURCE, "en", "de", null,
                (f,t,texts) -> Arrays.asList("eins", null), jobs, ignoredSession -> {}, ignoredSession -> {});
        session.demand(0, 1); jobs.run();
        assertEquals("eins", session.snapshot(100).primary);
        assertEquals("second source", session.snapshot(4100).primary);
    }
    @Test public void primaryPublishesBeforeSecondaryFinishes() {
        Jobs jobs = new Jobs(); CaptionSession[] holder = new CaptionSession[1]; AtomicInteger updates = new AtomicInteger();
        holder[0] = session(SOURCE, "en", "de", "tr", (f,t,texts) -> {
            if (t.equals("tr")) { assertTrue(updates.get() > 0); assertEquals("de:first source", holder[0].snapshot(100).primary); }
            return texts.stream().map(x -> t + ":" + x).toList();
        }, jobs, ignoredSession -> updates.incrementAndGet(), ignoredSession -> {});
        holder[0].demand(0, 1); jobs.run();
        assertEquals("tr:first source", holder[0].snapshot(100).secondary);
    }

    @Test public void transientRetryIsBoundedAndKeepsSuccessfulLanguage() {
        Jobs jobs = new Jobs(); long[] now = {0}; AtomicInteger first = new AtomicInteger(), second = new AtomicInteger();
        var session = session(SOURCE, "en", "de", "tr", (f,t,texts) -> {
            if (t.equals("de")) { first.incrementAndGet(); return texts.stream().map(x -> "de:" + x).toList(); }
            second.incrementAndGet(); throw new IOException("temporary");
        }, jobs, ignoredSession -> {}, ignoredSession -> {}, () -> now[0]);
        session.demand(0, 1); jobs.run(); now[0] = 999; session.demand(100, 1); jobs.run();
        assertEquals(1, second.get());
        now[0] = 1000; session.demand(200, 1); jobs.run();
        now[0] = 3000; session.demand(300, 1); jobs.run();
        now[0] = 60000; session.demand(400, 1); jobs.run();
        assertEquals(1, first.get()); assertEquals(3, second.get());
        assertEquals("de:first source", session.snapshot(400).primary);
    }
    @Test public void explicitRetryIsScopedToCurrentCueAndPreservesReadyPrimary() {
        Jobs jobs = new Jobs();
        long[] now = {0};
        AtomicInteger primary = new AtomicInteger(), secondary = new AtomicInteger();
        List<CaptionSession.SecondaryStatus> notifications = new ArrayList<>();
        var session = session(SOURCE, "en", "de", "tr", (from, to, texts) -> {
            if (to.equals("de")) primary.incrementAndGet();
            else if (secondary.incrementAndGet() <= 3) throw new CaptionSession.Failure("limited", 10000, true);
            return texts.stream().map(text -> to + ":" + text).toList();
        }, jobs, owner -> notifications.add(owner.observe(-1).status()), ignored -> {}, () -> now[0]);
        for (int i = 0; i < 3; i++) {
            now[0] = 10000L * i;
            session.demand(100, 1);
            jobs.run();
        }
        var action = session.observe(-1).retry();
        assertNotNull(action);
        assertEquals(CaptionSession.SecondaryStatus.TEMPORARY_FAILURE, notifications.get(notifications.size()-1));
        assertFalse(session.retry(action));
        now[0] += 10000;
        session.demand(4100, 1);
        assertEquals(CaptionSession.Recovery.RETIRED, session.recovery(action));
        assertFalse(session.retry(action));
        session.demand(100, 1);
        jobs.run();
        assertFalse(session.retry(action));
        assertEquals(1, primary.get());
        assertEquals("de:first source", session.snapshot(100).primary);
        assertNull(session.observe(-1).retry());
        session.invalidate();
        assertEquals(CaptionSession.Recovery.RETIRED, session.recovery(action));
    }

    @Test public void repeatedTapsAdmitOneRetryAndRetirementSilencesTheResult() {
        Jobs jobs = new Jobs(); long[] now = {0};
        AtomicInteger calls = new AtomicInteger();
        var session = session(SOURCE, "en", "en", "tr", (from, to, texts) -> {
            if (calls.incrementAndGet() == 1) throw new IOException("transient");
            return texts;
        }, jobs, ignored -> {}, ignored -> {}, () -> now[0]);
        session.demand(100, 1); jobs.run();
        var action = session.observe(-1).retry();
        assertNotNull(action);
        now[0] = action.deadline();
        assertTrue(session.retry(action));
        assertFalse(session.retry(action));
        assertEquals(CaptionSession.Recovery.PENDING, session.recovery(action));
        jobs.run();
        assertEquals(2, calls.get());
        assertEquals(CaptionSession.Recovery.READY, session.recovery(action));
        assertEquals("first source", session.snapshot(100).secondary);
        session.invalidate();
        assertEquals(CaptionSession.Recovery.RETIRED, session.recovery(action));
    }

    @Test public void readingOnlyExposesCurrentSampleAndNeverDemandsWork() {
        Jobs jobs = new Jobs();
        var session = session(SOURCE, "en", "en", "tr", (from, to, texts) -> texts,
                jobs, ignored -> {}, ignored -> {});
        assertNull(session.retainedAt(100));
        var sample = session.snapshot(100, true);
        assertSame(sample, session.retainedAt(2999));
        assertNull(session.retainedAt(3000));
        assertNull(session.retainedAt(-1));
        assertTrue(jobs.queue.isEmpty());
        session.invalidate();
        assertNull(session.retainedAt(100));
    }

    @Test public void permanentCompanionWithReadyPrimaryCannotOfferRetry() {
        var session = session(SOURCE, "en", "de", "tr", (from, to, texts) -> {
            if (to.equals("tr")) throw new CaptionSession.Failure("unsupported", 0, false);
            return texts;
        }, Runnable::run, ignored -> {}, ignored -> {});
        session.demand(100, 1);
        assertEquals(CaptionSession.SecondaryStatus.UNAVAILABLE, session.observe(-1).status());
        assertNull(session.observe(-1).retry());
    }

    @Test public void retryHonorsProviderDelayAndRecoversWithoutSeek() {
        Jobs jobs = new Jobs(); long[] now = {0}; AtomicInteger calls = new AtomicInteger();
        var session = session(SOURCE, "en", "de", null, (f,t,texts) -> {
            if (calls.incrementAndGet() == 1) throw new CaptionSession.Failure("limited", 60000, true);
            return texts.stream().map(x -> "de:" + x).toList();
        }, jobs, ignoredSession -> {}, ignoredSession -> {}, () -> now[0]);
        session.demand(0, 1); jobs.run(); now[0] = 59999; session.demand(100, 1); jobs.run(); assertEquals(1, calls.get());
        now[0] = 60000; session.demand(200, 1); jobs.run();
        assertEquals(2, calls.get()); assertEquals("de:first source", session.snapshot(200).primary);
    }

    @Test public void backSeekCannotRetryPermanentFailureAfterTheOutputCacheEvictsIt() {
        List<StableCaptionBlockPolicy.Block> source = new ArrayList<>();
        for (int i = 0; i < 66; i++) {
            long start = i * 31_000L;
            source.add(new StableCaptionBlockPolicy.Block(start, start + 2000, "cue " + i, true));
        }
        AtomicInteger terminalCalls = new AtomicInteger();
        var session = session(source, "en", "de", null, (from, to, texts) -> {
            if (texts.contains("cue 0")) {
                terminalCalls.incrementAndGet();
                throw new CaptionSession.Failure("invalid", 0, false);
            }
            return texts.stream().map(text -> "de:" + text).toList();
        }, Runnable::run, ignoredSession -> {}, ignoredSession -> {});
        for (var block : source) session.demand(block.start, 1);
        session.demand(0, 1);
        assertEquals(1, terminalCalls.get());
        assertEquals("cue 0", session.snapshot(0).primary);
    }
    @Test public void fastPlaybackPreparesFurtherAheadAndPreservesSourceClock() {
        Jobs jobs = new Jobs(); List<Integer> sizes = new ArrayList<>();
        var session = session(SOURCE, "en", "de", null, (f,t,texts) -> {
            sizes.add(texts.size()); return texts.stream().map(x -> "de:" + x).toList();
        }, jobs, ignoredSession -> {}, ignoredSession -> {});
        session.demand(0, 2); jobs.run(); assertEquals(List.of(3), sizes);
        var cue = session.snapshot(32000); assertEquals(31000, cue.start); assertEquals(34000, cue.end);
    }
    @Test public void lateTranslationGuardUsesWallTimeAtPlaybackSpeed() {
        Jobs jobs = new Jobs(); var session = session(SOURCE, "en", "de", null,
                (f,t,texts) -> texts.stream().map(x -> "de:" + x).toList(), jobs, ignoredSession -> {}, ignoredSession -> {});
        session.demand(0, 2); assertEquals("", session.snapshot(0).primary); jobs.run();
        assertEquals("", session.snapshot(1000).primary);
        assertEquals("de:first source", session.snapshot(1000, true).primary);
    }

    @Test public void terminalMissingResultDoesNotEraseCachedPrimarySibling() {
        Jobs jobs = new Jobs(); long[] now = {0}; AtomicInteger calls = new AtomicInteger();
        var session = session(SOURCE, "en", "de", "tr", (f,t,texts) -> {
            if (!t.equals("de")) throw new IOException("secondary unavailable");
            if (calls.incrementAndGet() == 1) return Arrays.asList("eins", null);
            throw new CaptionSession.Failure("unsupported", 0, false);
        }, jobs, ignoredSession -> {}, ignoredSession -> {}, () -> now[0]);
        session.demand(0, 1); jobs.run(); now[0] = 1000; session.demand(100, 1); jobs.run();
        assertEquals("eins", session.snapshot(200).primary);
    }


    @Test public void uploadedPrimaryTranslatesOnlyMissingSecondary() {
        Jobs jobs = new Jobs(); List<String> targets = new ArrayList<>(); AtomicInteger failures = new AtomicInteger();
        var session = session(SOURCE, "en", "tr", "de", (from, to, texts) -> {
            targets.add(to); return texts.stream().map(text -> to + ":" + text).toList();
        }, jobs, ignoredSession -> {}, ignoredSession -> failures.incrementAndGet(), false, true);
        session.demand(0, 1); jobs.run();
        assertEquals(List.of("de"), targets);
        var cue = session.snapshot(100);
        assertEquals("", cue.primary); assertEquals("de:first source", cue.secondary);
        assertTrue(cue.complete); assertEquals(0, failures.get());
    }

    @Test public void uploadedSecondaryTranslatesOnlyMissingPrimary() {
        Jobs jobs = new Jobs(); List<String> targets = new ArrayList<>();
        var session = session(SOURCE, "en", "tr", "de", (from, to, texts) -> {
            targets.add(to); return texts.stream().map(text -> to + ":" + text).toList();
        }, jobs, ignoredSession -> {}, ignoredSession -> {}, true, false);
        session.demand(0, 1); jobs.run();
        assertEquals(List.of("tr"), targets);
        var cue = session.snapshot(100);
        assertEquals("tr:first source", cue.primary); assertEquals("", cue.secondary);
        assertTrue(cue.complete);
    }

    @Test public void bothUploadedOutputsDoNotQueueOrReadTranslations() {
        Jobs jobs = new Jobs();
        FakeTranslator translator = new FakeTranslator() {
            public List<String> translate(String from, String to, List<String> texts) {
                throw new AssertionError("Both outputs are uploaded");
            }
            public String cached(String from, String to, String text) {
                throw new AssertionError("Uploaded slots do not need translation cache reads");
            }
        };
        var session = session(SOURCE, "en", "tr", "de", translator,
                jobs, ignoredSession -> {}, ignoredSession -> {}, false, false);
        session.demand(0, 1); assertTrue(jobs.queue.isEmpty());
        var cue = session.snapshot(100);
        assertEquals("", cue.primary); assertEquals("", cue.secondary); assertTrue(cue.complete);
    }

    @Test public void missingOutputFailureDoesNotExposeSourceInUploadedSlot() {
        Jobs jobs = new Jobs(); List<String> targets = new ArrayList<>(); AtomicInteger failures = new AtomicInteger();
        var session = session(SOURCE, "en", "tr", "de", (from, to, texts) -> {
            targets.add(to); throw new IOException("Missing output unavailable");
        }, jobs, ignoredSession -> {}, ignoredSession -> failures.incrementAndGet(), false, true);
        session.demand(0, 1); jobs.run();
        assertEquals(List.of("de"), targets); assertEquals(1, failures.get());
        var cue = session.snapshot(100);
        assertEquals("", cue.primary); assertEquals("", cue.secondary); assertFalse(cue.complete);
    }

    @Test public void replacementAfterUploadFailureRequestsTheFormerlyOwnedSlot() {
        Jobs jobs = new Jobs(); List<String> targets = new ArrayList<>();
        FakeTranslator translator = (from, to, texts) -> {
            targets.add(to); return texts.stream().map(text -> to + ":" + text).toList();
        };
        var old = session(SOURCE, "en", "tr", "de", translator,
                jobs, ignoredSession -> {}, ignoredSession -> {}, false, true);
        old.demand(0, 1); old.invalidate();
        var replacement = session(SOURCE, "en", "tr", "de", translator,
                jobs, ignoredSession -> {}, ignoredSession -> {}, true, true);
        replacement.demand(0, 1); jobs.run();
        assertEquals(List.of("tr", "de"), targets);
        assertEquals("tr:first source", replacement.snapshot(100).primary);
        assertEquals("de:first source", replacement.snapshot(100).secondary);
        assertFalse(old.isActive());
    }

    @Test public void warmDemandSleepsUntilTheHorizonOrRateChanges() {
        Jobs jobs = new Jobs();
        List<String> sent = new ArrayList<>();
        var session = session(SOURCE, "en", "en", "de", (from, to, texts) -> {
            sent.addAll(texts);
            return texts;
        }, jobs, s -> {}, s -> fail());
        session.demand(0, 1);
        jobs.run();
        for (int i = 0; i < 1000; i++) session.demand(i, 1);
        assertTrue(jobs.queue.isEmpty());
        session.demand(999, 2);
        assertEquals(1, jobs.queue.size());
        jobs.run();
        assertEquals(List.of("first source", "second source", "far source"), sent);
        session.demand(31000, 1);
        session.demand(0, 1);
        assertTrue(jobs.queue.isEmpty());
    }

    @Test public void backwardSeekCannotCancelProviderCooldownEvenWhenPaused() {
        Jobs jobs = new Jobs();
        long[] now = {0};
        var session = session(SOURCE, "en", "de", null, (from, to, texts) -> {
            throw new CaptionSession.Failure("limited", 60000, true);
        }, jobs, s -> {}, s -> {}, () -> now[0]);
        session.demand(2000, 1);
        jobs.run();
        now[0] = 59999;
        session.demand(100, 2);
        assertTrue(jobs.queue.isEmpty());
        now[0]++;
        session.demand(100, 2);
        assertEquals(1, jobs.queue.size());
    }

    @Test public void seekDuringPrimarySkipsTheObsoleteCompanionWithoutLosingPrimary() {
        Jobs jobs = new Jobs();
        List<String> sent = new ArrayList<>();
        CaptionSession[] holder = new CaptionSession[1];
        var session = holder[0] = session(SOURCE, "en", "de", "fr", (from, to, texts) -> {
            sent.add(to + texts);
            if (sent.size() == 1) holder[0].demand(31000, 1);
            return texts;
        }, jobs, s -> {}, s -> fail());
        session.demand(0, 1);
        jobs.run();
        assertEquals(List.of("de[first source, second source]", "de[far source]", "fr[far source]"), sent);
        session.demand(0, 1);
        jobs.run();
        assertEquals("fr[first source, second source]", sent.get(3));
        assertEquals(4, sent.size());
    }

    @Test public void sourceRoleDoesNotPublishAnIntermediateProviderUpdate() {
        AtomicInteger updates = new AtomicInteger();
        var session = session(SOURCE, "en", "en", "tr", (from, to, texts) -> texts,
                Runnable::run, s -> updates.incrementAndGet(), s -> fail());
        session.demand(0, 1);
        assertEquals(1, updates.get());
        assertTrue(session.snapshot(100).complete);
    }

    @Test public void gapBoundaryUsesCurrentSpeedAndNeverQueuesPastTheEnd() {
        Jobs jobs = new Jobs();
        var source = List.of(new CaptionInterval.Text(45000, 48000, "future"));
        var session = session(source, "en", "de", null, (f, t, text) -> text,
                jobs, s -> {}, s -> fail());
        for (float invalid : new float[]{0, -1, Float.NaN, Float.POSITIVE_INFINITY}) session.demand(0, invalid);
        session.demand(14999, 1);
        assertTrue(jobs.queue.isEmpty());
        session.demand(15000, 1);
        assertEquals(1, jobs.queue.size());
        session.demand(48000, 2);
        jobs.run();
        session.demand(0, 1);
        assertTrue(jobs.queue.isEmpty());
        session.demand(0, 2);
        assertEquals(1, jobs.queue.size());
        jobs.run();
        assertNotNull(session.snapshot(45000));
    }

    @Test public void changedRateAtSamePositionUpdatesHoldWithoutNewWork() {
        Jobs jobs = new Jobs();
        var session = session(SOURCE, "en", "de", null, (f, t, text) -> text,
                jobs, s -> {}, s -> fail());
        session.demand(1000, 2);
        assertEquals("", session.snapshot(1000).primary);
        jobs.run();
        assertEquals("", session.snapshot(1000).primary);
        session.demand(1000, 0.5f);
        assertTrue(jobs.queue.isEmpty());
        assertEquals("first source", session.snapshot(1000).primary);
    }

    @Test public void seekDuringRateLimitedPrimaryPreservesTheDeadline() {
        Jobs jobs = new Jobs();
        long[] now = {0};
        CaptionSession[] holder = new CaptionSession[1];
        var session = holder[0] = session(SOURCE, "en", "de", "fr", (f, t, texts) -> {
            if (texts.contains("first source")) {
                holder[0].demand(31000, 1);
                throw new CaptionSession.Failure("limited", 60000, true);
            }
            return texts;
        }, jobs, s -> {}, s -> {}, () -> now[0]);
        session.demand(0, 1);
        jobs.run();
        session.demand(0, 1);
        assertTrue(jobs.queue.isEmpty());
        now[0] = 60000;
        session.demand(0, 1);
        assertEquals(1, jobs.queue.size());
    }

    @Test public void rejectedWorkerDoesNotWedgeTheSession() {
        AtomicInteger submits = new AtomicInteger();
        var session = session(SOURCE, "en", "de", null, (f, t, text) -> text,
                task -> {
                    if (submits.incrementAndGet() == 1) throw new java.util.concurrent.RejectedExecutionException();
                    task.run();
                }, s -> {}, s -> fail());
        try {
            session.demand(0, 1);
        } catch (java.util.concurrent.RejectedExecutionException expected) {
            // The native caller retains its original timeline.
        }
        session.demand(0, 1);
        assertEquals("first source", session.snapshot(0).primary);
        assertEquals(2, submits.get());
    }

    @Test public void permanentlyFailedSlotDoesNotExhaustItsEvictedSibling() {
        List<CaptionInterval.Text> cues = new java.util.ArrayList<>();
        for (int i = 0; i < 400; i++) cues.add(new CaptionInterval.Text(i * 4000, i * 4000 + 4000, "q" + i));
        for (String failed : List.of("de", "fr")) {
            AtomicInteger terminal = new AtomicInteger();
            var session = session(cues, "en", "de", "fr", (from, to, texts) -> {
                if (to.equals(failed) && texts.contains("q20")) {
                    terminal.incrementAndGet();
                    throw new CaptionSession.Failure("unsupported", 0, false);
                }
                return texts.stream().map(text -> to + text).toList();
            }, Runnable::run, ignored -> {}, ignored -> {}, () -> 10000L);
            for (int i = 0; i < 400; i++) session.demand(i * 4000, 1);
            for (int i = 0; i <= 20; i++) session.demand(i * 4000, 1);
            var result = session.snapshot(80000);
            assertEquals(failed.equals("de") ? "q20" : "deq20", result.primary);
            assertEquals(failed.equals("fr") ? "" : "frq20", result.secondary);
            assertEquals(1, terminal.get());
            assertNull(session.observe(-1).retry());
        }
    }

    @Test public void lateFailureRestoresSourceEvenWhenLateTranslationWouldFlash() {
        Jobs jobs = new Jobs();
        var session = session(SOURCE, "en", "de", null, (from, to, texts) -> {
            throw new IOException("temporarily unavailable");
        }, jobs, ignored -> {}, ignored -> {});
        session.demand(0, 2);
        assertEquals("", session.snapshot(0).primary);
        jobs.run();
        assertEquals("first source", session.snapshot(SOURCE.get(0).end() - 1).primary);
    }

    @Test public void exhaustedTransientCompanionCannotSuppressPrimaryAfterEviction() {
        var cues = new java.util.ArrayList<CaptionInterval.Text>();
        for (int i = 0; i < 400; i++) cues.add(new CaptionInterval.Text(i * 4000, i * 4000 + 4000, "q" + i));
        int[] requests = {0, 0};
        long[] now = {0};
        var session = session(cues, "en", "de", "fr", (from, to, texts) -> {
            boolean secondary = "fr".equals(to);
            if (texts.contains("q20")) requests[secondary ? 1 : 0]++;
            return texts.stream().map(text -> secondary && "q20".equals(text) ? null : to + text).toList();
        }, Runnable::run, ignored -> {}, ignored -> {}, () -> now[0]);
        for (int i = 0; i < 421; i++) {
            now[0] += 5000;
            session.demand((i % 400) * 4000L, 1);
        }
        assertEquals("deq20", session.snapshot(80000).primary);
        assertEquals(2, requests[0]);
        assertEquals(3, requests[1]);
        var retry = session.observe(-1).retry();
        assertNotNull(retry);
        assertTrue(session.retry(retry));
        assertEquals(4, requests[1]);
        assertEquals(2, requests[0]);
    }

    @Test public void skippedCompanionKeepsItsBudgetAcrossRateLimitedPrimarySeeks() {
        var cues = List.of(new CaptionInterval.Text(0, 2000, "first"),
                new CaptionInterval.Text(60000, 62000, "next"));
        long[] now = {0};
        int[] requests = {0, 0};
        CaptionSession[] holder = new CaptionSession[1];
        var session = holder[0] = session(cues, "en", "de", "fr", (from, to, texts) -> {
            if (texts.contains("first")) {
                if (to.equals("de")) {
                    requests[0]++;
                    holder[0].demand(60000, 1);
                    throw new CaptionSession.Failure("limited", 60000, true);
                }
                requests[1]++;
            }
            return texts.stream().map(text -> to + text).toList();
        }, Runnable::run, ignored -> {}, ignored -> {}, () -> now[0]);
        for (int i = 1; i <= 3; i++) {
            session.demand(0, 1);
            session.demand(0, 1); // Return before Retry-After expires.
            assertEquals(i, requests[0]);
            assertEquals(0, requests[1]);
            now[0] += 60000;
        }
        session.demand(0, 1);
        assertEquals(3, requests[0]);
        assertEquals(1, requests[1]);
        assertEquals("first", session.snapshot(0).primary);
        assertEquals("frfirst", session.snapshot(0).secondary);
    }

    @Test public void gapAfterSeekDoesNotAdvertiseThePreviousProviderOutput() {
        var session = session(SOURCE, "en", "de", "fr", (from, to, text) -> text,
                Runnable::run, ignored -> {}, ignored -> {});
        session.demand(100, 1);
        assertSame(session.snapshot(100), session.observe(-1).sample());
        assertEquals("first source", session.observe(-1).sample().secondary);
        // No visible native cue means no second snapshot or view preparation callback.
        session.demand(3000, 1);
        assertNull(session.retainedAt(3000));
        assertNull(session.observe(-1).sample());
        assertEquals(CaptionSession.SecondaryStatus.NONE, session.observe(-1).status());
        session.demand(4100, 1);
        assertNull(session.observe(-1).sample());
        assertSame(session.snapshot(4100), session.observe(-1).sample());
        assertEquals("second source", session.observe(-1).sample().secondary);
    }
}
