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
    public void secondaryStatusDistinguishesPendingFailureAndStaleSession() {
        var source = List.of(new StableCaptionBlockPolicy.Block(100, 2000, "source", true));
        Queue<Runnable> work = new ArrayDeque<>();
        var transientFailure = new CaptionSession(source, "en", "en", "de", (from, to, texts) -> {
            throw new CaptionBlockTranslator.Failure("limited", 1000, true);
        }, work::add, () -> {}, () -> {});
        assertEquals(CaptionSession.SecondaryStatus.NONE, transientFailure.secondaryStatus());
        transientFailure.demand(100);
        assertEquals(CaptionSession.SecondaryStatus.PREPARING, transientFailure.secondaryStatus());
        work.remove().run();
        assertEquals(CaptionSession.SecondaryStatus.TEMPORARY_FAILURE, transientFailure.secondaryStatus());
        transientFailure.demand(2000);
        assertEquals(CaptionSession.SecondaryStatus.NONE, transientFailure.secondaryStatus());
        transientFailure.invalidate();
        assertEquals(CaptionSession.SecondaryStatus.NONE, transientFailure.secondaryStatus());

        var permanentFailure = new CaptionSession(source, "en", "en", "de", (from, to, texts) -> {
            throw new CaptionBlockTranslator.Failure("unsupported", 0, false);
        }, Runnable::run, () -> {}, () -> {});
        permanentFailure.demand(100);
        assertEquals(CaptionSession.SecondaryStatus.UNAVAILABLE, permanentFailure.secondaryStatus());

        var ready = new CaptionSession(source, "en", "en", "de", (from, to, texts) -> List.of("bereit"),
                Runnable::run, () -> {}, () -> {});
        ready.demand(100);
        assertEquals(CaptionSession.SecondaryStatus.NONE, ready.secondaryStatus());
    }

    @Test
    public void bilingualWidthUsesExistingPairSpaceWithoutRetimingOrTranslatingAgain() throws Exception {
        try (var fixture = getClass().getResourceAsStream("/captions/asr-native-wrap.srv3")) {
            assertNotNull(fixture);
            var policy = StableCaptionBlockPolicy.parseForStableBlocks(CaptionXml.read(fixture.readAllBytes()));
            assertNotNull(policy);
            String translation = "Eine kurze deutsche Übersetzung im Beispiel.";
            AtomicInteger requests = new AtomicInteger();
            var session = new CaptionSession(policy.sourceBlocks("en"), "en", "en", "de", (from, to, texts) -> {
                requests.incrementAndGet();
                return List.of(translation);
            }, Runnable::run, () -> {}, () -> {});
            session.demand(40);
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
            int sharedWidth = CaptionViewportPolicy.sharedSingleLineWidth(secondWidth, secondLines, groupWidth);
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
        var session = new CaptionSession(source, "en", "de", null, (from, to, texts) -> {
            requests.addAll(texts);
            return texts.stream().map(text -> "de:" + text).toList();
        }, Runnable::run, () -> {}, () -> {});
        session.demand(2000);
        assertEquals(List.of("next"), requests);
        assertNull(session.snapshot(2000));
        assertEquals("de:next", session.snapshot(4500).primary);
    }
    private static final List<StableCaptionBlockPolicy.Block> SOURCE = List.of(
            new StableCaptionBlockPolicy.Block(0, 3000, "first source", true),
            new StableCaptionBlockPolicy.Block(4000, 7000, "second source", true),
            new StableCaptionBlockPolicy.Block(31000, 34000, "far source", true));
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
            String secondary = CaptionTracks.originalSecondaryOutput(original, "en", "en", false, true);
            assertEquals("pt-pt", secondary);
            assertNull(CaptionTracks.originalSecondaryOutput(original, "en", "pt-pt", false, true));
            assertNull(CaptionTracks.originalSecondaryOutput(null, "en", "en", false, true));
            Jobs jobs = new Jobs();
            List<String> requests = new ArrayList<>();
            var session = new CaptionSession(SOURCE, "en", "en", secondary, (from, to, texts) -> {
                requests.add(from + ":" + to);
                return texts.stream().map(text -> to + ":" + text).toList();
            }, jobs, () -> {}, () -> {});
            session.demand(0);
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
        String secondary = CaptionTracks.originalSecondaryOutput("en", "en", "tr", false, false);
        Jobs jobs = new Jobs();
        List<String> requests = new ArrayList<>();
        var session = new CaptionSession(SOURCE, "en", "tr", secondary, (from, to, texts) -> {
            requests.add(from + ":" + to);
            return texts.stream().map(text -> to + ":" + text).toList();
        }, jobs, () -> {}, () -> {});
        session.demand(0);
        jobs.run();
        var cue = session.snapshot(100);
        assertEquals(List.of("en:tr"), requests);
        assertEquals("tr:first source", cue.primary);
        assertEquals("first source", cue.secondary);
    }

    @Test public void pendingTranslationDoesNotTemporarilyShowSourceLanguage() {
        Jobs jobs = new Jobs();
        var session = new CaptionSession(SOURCE, "en", "de", "tr",
                (from, to, texts) -> texts.stream().map(text -> to + ":" + text).toList(),
                jobs, () -> {}, () -> {});
        session.demand(0);
        assertEquals("", session.snapshot(100).primary);
        assertEquals("", session.snapshot(100).secondary);
        jobs.run();
        assertEquals("de:first source", session.snapshot(200).primary);
    }

    @Test public void warmTranslationsRemainVisibleWhileReplacementWorkerIsQueued() {
        Jobs jobs = new Jobs();
        CaptionSession.Translator cached = new CaptionSession.Translator() {
            public List<String> translate(String from, String to, List<String> texts) {
                fail("Snapshot must not start network work");
                return null;
            }
            public String cached(String from, String to, String text) {
                return to + ":" + text;
            }
        };
        var session = new CaptionSession(SOURCE, "en", "de", "tr", cached,
                jobs, () -> {}, () -> {});
        session.demand(0);
        var cue = session.snapshot(100);
        assertEquals("de:first source", cue.primary);
        assertEquals("tr:first source", cue.secondary);
        assertTrue(cue.complete);
    }
    @Test public void secondaryFailureCannotExposeSourceOfAnotherPendingCue() {
        Jobs jobs = new Jobs();
        var session = new CaptionSession(SOURCE, "en", "de", "tr", (from, to, texts) -> {
            if (to.equals("tr")) throw new IOException("secondary unavailable");
            return texts.stream().map(text -> "de:" + text).toList();
        }, jobs, () -> {}, () -> {});
        session.demand(0);
        jobs.run();
        session.demand(31000);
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
        var session = new CaptionSession(cues, "en", "de", null, (from, to, texts) -> {
            assertTrue("Prefetch must finish without revisiting evicted blocks", calls.incrementAndGet() < 30);
            return texts.stream().map(text -> "de:" + text).toList();
        }, Runnable::run, () -> {}, () -> {});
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
            var session = new CaptionSession(source, "en", "de", secondary,
                    (from, to, texts) -> texts.stream().map(value -> to + ":" + value).toList(),
                    Runnable::run, () -> {}, () -> fail("Valid native cue must be translated"));
            session.demand(116803);
            var cue = session.snapshot(116803);
            assertEquals("de:" + text, cue.primary);
            assertEquals(secondary == null ? "" : "fr:" + text, cue.secondary);
            assertTrue(cue.complete);
            assertEquals(116799, cue.start);
            assertEquals(122159, cue.end);
        }
    }

    @Test public void oversizedNativeCueIsNotSentToProvider() {
        String text = "😀".repeat(StableCaptionBlockPolicy.MAX_BLOCK_CHARS + 1);
        var session = new CaptionSession(List.of(new StableCaptionBlockPolicy.Block(0, 3000, text, false)),
                "en", "de", "fr", (from, to, texts) -> {
                    fail("Provider input limit must be enforced independently of layout hints");
                    return null;
                }, Runnable::run, () -> {}, () -> {});
        session.demand(0);
        assertFalse(session.snapshot(100).complete);
    }

    @Test public void outputsUseOneSourceClockAndOneBoundedDemand() {
        Jobs jobs = new Jobs(); List<String> requests = new ArrayList<>();
        var session = new CaptionSession(SOURCE, "en", "de", "tr",
                (from,to,texts) -> { requests.add(to+":"+texts.size()); return texts.stream().map(t -> to+":"+t).toList(); }, jobs, () -> {}, () -> {});
        session.demand(0);session.demand(0);assertEquals(1,jobs.queue.size());jobs.run();
        assertEquals(List.of("de:2","tr:2"),requests);
        var cue=session.snapshot(100);
        assertEquals(0,cue.start);assertEquals(3000,cue.end);
        assertEquals("de:first source",cue.primary);assertEquals("tr:first source",cue.secondary);
        assertSame(cue,session.snapshot(200));assertNull(session.snapshot(3500));
        session.demand(100);jobs.run();assertEquals(2,requests.size());
    }
    @Test public void latePayloadDoesNotFlashWithTooLittleReadingTime() {
        Jobs jobs=new Jobs();var session=new CaptionSession(SOURCE,"en","de","tr",
                (f,t,texts)->texts.stream().map(x->t+":"+x).toList(),jobs,()->{},()->{});
        session.demand(2000);assertEquals("",session.snapshot(2000).primary);jobs.run();
        assertEquals("",session.snapshot(2100).primary);
        assertEquals("de:second source",session.snapshot(4100).primary);
        assertEquals("de:first source",session.snapshot(500).primary);
    }
    @Test public void cancellationStopsSecondTargetAndLateDelivery() {
        Jobs jobs=new Jobs();AtomicInteger calls=new AtomicInteger(),updates=new AtomicInteger();CaptionSession[] holder=new CaptionSession[1];
        holder[0]=new CaptionSession(SOURCE,"en","de","tr",(f,t,texts)->{
            calls.incrementAndGet();holder[0].invalidate();return texts;},jobs,updates::incrementAndGet,()->fail("Cancellation is not failure"));
        holder[0].demand(0);jobs.run();assertEquals(1,calls.get());assertEquals(0,updates.get());assertNull(holder[0].snapshot(0));
    }
    @Test public void sameLanguageNeedsNoProviderAndDuplicateOutputIsNotRequested() {
        Jobs jobs=new Jobs();var session=new CaptionSession(SOURCE,"en","en","en",
                (f,t,texts)->{fail("No network for same-language output");return null;},jobs,()->{},()->{});
        session.demand(0);jobs.run();var cue=session.snapshot(100);assertEquals("first source",cue.primary);assertEquals("",cue.secondary);
    }
    @Test public void failurePreservesAvailablePrimaryAndDoesNotRetryEachFrame() {
        Jobs jobs=new Jobs();AtomicInteger failures=new AtomicInteger(),calls=new AtomicInteger();
        var session=new CaptionSession(SOURCE,"en","de","tr",(f,t,texts)->{calls.incrementAndGet();if(t.equals("tr"))throw new IOException("unavailable");return texts.stream().map(x->"de:"+x).toList();},jobs,()->{},failures::incrementAndGet);
        session.demand(0);jobs.run();var cue=session.snapshot(100);assertEquals("de:first source",cue.primary);assertEquals("",cue.secondary);
        session.demand(100);jobs.run();assertEquals(2,calls.get());assertEquals(1,failures.get());
    }
    @Test public void partialProviderResultCannotShiftCaptions() {
        Jobs jobs=new Jobs();var session=new CaptionSession(SOURCE,"en","de",null,
                (f,t,texts)->List.of("wrong count"),jobs,()->{},()->{});
        session.demand(0);jobs.run();assertEquals("first source",session.snapshot(100).primary);
        assertEquals("second source",session.snapshot(4100).primary);
    }
    @Test public void primaryFailureDoesNotSuppressAvailableSecondary() {
        Jobs jobs = new Jobs();
        var session = new CaptionSession(SOURCE, "en", "de", "tr", (from, to, texts) -> {
            if (to.equals("de")) throw new IOException("unavailable");
            return texts.stream().map(text -> "tr:" + text).toList();
        }, jobs, () -> {}, () -> {});
        session.demand(0); jobs.run();
        var cue = session.snapshot(100);
        assertEquals("first source", cue.primary);
        assertEquals("tr:first source", cue.secondary);
    }
    @Test public void pausedCaptionCanAcceptLateTranslationWithoutAFlash() {
        Jobs jobs = new Jobs();
        var session = new CaptionSession(SOURCE, "en", "de", null,
                (from, to, texts) -> texts.stream().map(text -> "de:" + text).toList(), jobs, () -> {}, () -> {});
        session.demand(2900);
        assertEquals("", session.snapshot(2900, true).primary);
        jobs.run();
        assertEquals("de:first source", session.snapshot(2900, true).primary);
    }
    @Test public void originalAndTranslatedOutputsShareTheClockAcrossSeekAndClear() {
        Jobs jobs = new Jobs(); List<String> targets = new ArrayList<>();
        var session = new CaptionSession(SOURCE, "en", "en", "de", (from, to, texts) -> {
            targets.add(to); return texts.stream().map(text -> "de:" + text).toList();
        }, jobs, () -> {}, () -> {});
        session.demand(0); jobs.run();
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
        var session = new CaptionSession(SOURCE, "en", "ja", null, (from, to, texts) -> {
            assertEquals("ja", to); requests.incrementAndGet();
            return texts.stream().map(text -> "訳:" + text).toList();
        }, jobs, () -> {}, () -> {});
        session.demand(0); jobs.run(); var cue = session.snapshot(4100);
        assertEquals(1, requests.get()); assertTrue(cue.complete);
        assertEquals(4000, cue.start); assertEquals(7000, cue.end);
        assertEquals("訳:second source", cue.primary); assertEquals("", cue.secondary);
    }
    @Test public void failedCueRetriesOnExplicitBackwardSeekButNotEveryFrame() {
        Jobs jobs = new Jobs(); AtomicInteger calls = new AtomicInteger(); boolean[] unavailable = {true};
        var session = new CaptionSession(SOURCE, "en", "de", null, (from, to, texts) -> {
            calls.incrementAndGet(); if (unavailable[0]) throw new IOException("temporary failure");
            return texts.stream().map(text -> "de:" + text).toList();
        }, jobs, () -> {}, () -> {});
        session.demand(2000); jobs.run(); assertEquals(1, calls.get());
        session.demand(2100); jobs.run(); assertEquals(1, calls.get());
        unavailable[0] = false;
        session.demand(100); jobs.run(); assertEquals(2, calls.get());
        assertEquals("de:first source", session.snapshot(100).primary);
        session.demand(200); jobs.run(); assertEquals(2, calls.get());
    }
    @Test public void shortSourceIsStillTranslated() {
        Jobs jobs = new Jobs(); AtomicInteger requests = new AtomicInteger();
        var session = new CaptionSession(List.of(new StableCaptionBlockPolicy.Block(0, 1000, "short", true)), "en", "de", null,
                (f,t,texts) -> { requests.incrementAndGet(); return List.of("kurz"); }, jobs, () -> {}, () -> {});
        session.demand(0); jobs.run();
        assertEquals(1, requests.get()); assertEquals("kurz", session.snapshot(100).primary);
    }
    @Test public void alignedPartialResultsKeepSuccessfulSiblings() {
        Jobs jobs = new Jobs();
        var session = new CaptionSession(SOURCE, "en", "de", null,
                (f,t,texts) -> Arrays.asList("eins", null), jobs, () -> {}, () -> {});
        session.demand(0); jobs.run();
        assertEquals("eins", session.snapshot(100).primary);
        assertEquals("second source", session.snapshot(4100).primary);
    }
    @Test public void primaryPublishesBeforeSecondaryFinishes() {
        Jobs jobs = new Jobs(); CaptionSession[] holder = new CaptionSession[1]; AtomicInteger updates = new AtomicInteger();
        holder[0] = new CaptionSession(SOURCE, "en", "de", "tr", (f,t,texts) -> {
            if (t.equals("tr")) { assertTrue(updates.get() > 0); assertEquals("de:first source", holder[0].snapshot(100).primary); }
            return texts.stream().map(x -> t + ":" + x).toList();
        }, jobs, updates::incrementAndGet, () -> {});
        holder[0].demand(0); jobs.run();
        assertEquals("tr:first source", holder[0].snapshot(100).secondary);
    }

    @Test public void transientRetryIsBoundedAndKeepsSuccessfulLanguage() {
        Jobs jobs = new Jobs(); long[] now = {0}; AtomicInteger first = new AtomicInteger(), second = new AtomicInteger();
        var session = new CaptionSession(SOURCE, "en", "de", "tr", (f,t,texts) -> {
            if (t.equals("de")) { first.incrementAndGet(); return texts.stream().map(x -> "de:" + x).toList(); }
            second.incrementAndGet(); throw new IOException("temporary");
        }, jobs, () -> {}, () -> {}, () -> now[0]);
        session.demand(0); jobs.run(); now[0] = 999; session.demand(100); jobs.run();
        assertEquals(1, second.get());
        now[0] = 1000; session.demand(200); jobs.run();
        now[0] = 3000; session.demand(300); jobs.run();
        now[0] = 60000; session.demand(400); jobs.run();
        assertEquals(1, first.get()); assertEquals(3, second.get());
        assertEquals("de:first source", session.snapshot(400).primary);
    }
    @Test public void retryHonorsProviderDelayAndRecoversWithoutSeek() {
        Jobs jobs = new Jobs(); long[] now = {0}; AtomicInteger calls = new AtomicInteger();
        var session = new CaptionSession(SOURCE, "en", "de", null, (f,t,texts) -> {
            if (calls.incrementAndGet() == 1) throw new CaptionBlockTranslator.Failure("limited", 60000, true);
            return texts.stream().map(x -> "de:" + x).toList();
        }, jobs, () -> {}, () -> {}, () -> now[0]);
        session.demand(0); jobs.run(); now[0] = 59999; session.demand(100); jobs.run(); assertEquals(1, calls.get());
        now[0] = 60000; session.demand(200); jobs.run();
        assertEquals(2, calls.get()); assertEquals("de:first source", session.snapshot(200).primary);
    }

    @Test public void backSeekCannotRetryPermanentFailureAfterTheOutputCacheEvictsIt() {
        List<StableCaptionBlockPolicy.Block> source = new ArrayList<>();
        for (int i = 0; i < 66; i++) {
            long start = i * 31_000L;
            source.add(new StableCaptionBlockPolicy.Block(start, start + 2000, "cue " + i, true));
        }
        AtomicInteger terminalCalls = new AtomicInteger();
        var session = new CaptionSession(source, "en", "de", null, (from, to, texts) -> {
            if (texts.contains("cue 0")) {
                terminalCalls.incrementAndGet();
                throw new CaptionBlockTranslator.Failure("invalid", 0, false);
            }
            return texts.stream().map(text -> "de:" + text).toList();
        }, Runnable::run, () -> {}, () -> {});
        for (var block : source) session.demand(block.start);
        session.demand(0);
        assertEquals(1, terminalCalls.get());
        assertEquals("cue 0", session.snapshot(0).primary);
    }
    @Test public void fastPlaybackPreparesFurtherAheadAndPreservesSourceClock() {
        Jobs jobs = new Jobs(); List<Integer> sizes = new ArrayList<>();
        var session = new CaptionSession(SOURCE, "en", "de", null, (f,t,texts) -> {
            sizes.add(texts.size()); return texts.stream().map(x -> "de:" + x).toList();
        }, jobs, () -> {}, () -> {});
        session.demand(0, 2); jobs.run(); assertEquals(List.of(3), sizes);
        var cue = session.snapshot(32000); assertEquals(31000, cue.start); assertEquals(34000, cue.end);
    }
    @Test public void lateTranslationGuardUsesWallTimeAtPlaybackSpeed() {
        Jobs jobs = new Jobs(); var session = new CaptionSession(SOURCE, "en", "de", null,
                (f,t,texts) -> texts.stream().map(x -> "de:" + x).toList(), jobs, () -> {}, () -> {});
        session.demand(0, 2); assertEquals("", session.snapshot(0).primary); jobs.run();
        assertEquals("", session.snapshot(1000).primary);
        assertEquals("de:first source", session.snapshot(1000, true).primary);
    }

    @Test public void terminalMissingResultDoesNotEraseCachedPrimarySibling() {
        Jobs jobs = new Jobs(); long[] now = {0}; AtomicInteger calls = new AtomicInteger();
        var session = new CaptionSession(SOURCE, "en", "de", "tr", (f,t,texts) -> {
            if (!t.equals("de")) throw new IOException("secondary unavailable");
            if (calls.incrementAndGet() == 1) return Arrays.asList("eins", null);
            throw new CaptionBlockTranslator.Failure("unsupported", 0, false);
        }, jobs, () -> {}, () -> {}, () -> now[0]);
        session.demand(0); jobs.run(); now[0] = 1000; session.demand(100); jobs.run();
        assertEquals("eins", session.snapshot(200).primary);
    }


    @Test public void uploadedPrimaryTranslatesOnlyMissingSecondary() {
        Jobs jobs = new Jobs(); List<String> targets = new ArrayList<>(); AtomicInteger failures = new AtomicInteger();
        var session = new CaptionSession(SOURCE, "en", "tr", "de", (from, to, texts) -> {
            targets.add(to); return texts.stream().map(text -> to + ":" + text).toList();
        }, jobs, () -> {}, failures::incrementAndGet, false, true);
        session.demand(0); jobs.run();
        assertEquals(List.of("de"), targets);
        var cue = session.snapshot(100);
        assertEquals("", cue.primary); assertEquals("de:first source", cue.secondary);
        assertTrue(cue.complete); assertEquals(0, failures.get());
    }

    @Test public void uploadedSecondaryTranslatesOnlyMissingPrimary() {
        Jobs jobs = new Jobs(); List<String> targets = new ArrayList<>();
        var session = new CaptionSession(SOURCE, "en", "tr", "de", (from, to, texts) -> {
            targets.add(to); return texts.stream().map(text -> to + ":" + text).toList();
        }, jobs, () -> {}, () -> {}, true, false);
        session.demand(0); jobs.run();
        assertEquals(List.of("tr"), targets);
        var cue = session.snapshot(100);
        assertEquals("tr:first source", cue.primary); assertEquals("", cue.secondary);
        assertTrue(cue.complete);
    }

    @Test public void bothUploadedOutputsDoNotQueueOrReadTranslations() {
        Jobs jobs = new Jobs();
        CaptionSession.Translator translator = new CaptionSession.Translator() {
            public List<String> translate(String from, String to, List<String> texts) {
                throw new AssertionError("Both outputs are uploaded");
            }
            public String cached(String from, String to, String text) {
                throw new AssertionError("Uploaded slots do not need translation cache reads");
            }
        };
        var session = new CaptionSession(SOURCE, "en", "tr", "de", translator,
                jobs, () -> {}, () -> {}, false, false);
        session.demand(0); assertTrue(jobs.queue.isEmpty());
        var cue = session.snapshot(100);
        assertEquals("", cue.primary); assertEquals("", cue.secondary); assertTrue(cue.complete);
    }

    @Test public void missingOutputFailureDoesNotExposeSourceInUploadedSlot() {
        Jobs jobs = new Jobs(); List<String> targets = new ArrayList<>(); AtomicInteger failures = new AtomicInteger();
        var session = new CaptionSession(SOURCE, "en", "tr", "de", (from, to, texts) -> {
            targets.add(to); throw new IOException("Missing output unavailable");
        }, jobs, () -> {}, failures::incrementAndGet, false, true);
        session.demand(0); jobs.run();
        assertEquals(List.of("de"), targets); assertEquals(1, failures.get());
        var cue = session.snapshot(100);
        assertEquals("", cue.primary); assertEquals("", cue.secondary); assertFalse(cue.complete);
    }

    @Test public void replacementAfterUploadFailureRequestsTheFormerlyOwnedSlot() {
        Jobs jobs = new Jobs(); List<String> targets = new ArrayList<>();
        CaptionSession.Translator translator = (from, to, texts) -> {
            targets.add(to); return texts.stream().map(text -> to + ":" + text).toList();
        };
        var old = new CaptionSession(SOURCE, "en", "tr", "de", translator,
                jobs, () -> {}, () -> {}, false, true);
        old.demand(0); old.invalidate();
        var replacement = new CaptionSession(SOURCE, "en", "tr", "de", translator,
                jobs, () -> {}, () -> {}, true, true);
        replacement.demand(0); jobs.run();
        assertEquals(List.of("tr", "de"), targets);
        assertEquals("tr:first source", replacement.snapshot(100).primary);
        assertEquals("de:first source", replacement.snapshot(100).secondary);
        assertFalse(old.isActive());
    }
}
