/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7173
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import app.morphe.extension.music.patches.lyrics.LyricsManager.ScoredCandidate;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.requests.LyricsProvider;

/** Word timings are not given up without need, and what the user picked is not replaced. */
public class LyricsManagerRefreshSyncTest {

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
    }

    private static Lyrics wordSynced(String provider) {
        return new Lyrics(List.of(LyricsFixtures.wordTimedLine(0, 2000, "Look up")),
                provider, true, null, null, null, null, null, "ttml", null);
    }

    private static Lyrics lineSynced(String provider) {
        return new Lyrics(List.of(new LyricsLine(1000, 2000, "Look up", List.of())),
                provider, true, null, null, null, null, null, "lrc", null);
    }

    @Test
    public void refreshTakesWordSyncedCandidatesFirst() {
        ScoredCandidate line = new ScoredCandidate(91, 1, lineSynced("LRCLIB"));
        ScoredCandidate word = new ScoredCandidate(82, 2, wordSynced("QQ"));
        ScoredCandidate betterWord = new ScoredCandidate(92, 2, wordSynced("Apple"));
        PriorityQueue<ScoredCandidate> queue = new PriorityQueue<>(List.of(word, line, betterWord));

        assertEquals(betterWord, LyricsManager.pollWordSynced(queue));
        assertEquals(word, LyricsManager.pollWordSynced(queue));
        assertNull(LyricsManager.pollWordSynced(queue));
        // Still there for when there are no others left.
        assertEquals(line, queue.poll());
    }

    @Test
    public void wordSyncedLyricsReplaceWhatAnEarlierLookupFound() {
        assertTrue(LyricsManager.replacesRemembered(
                wordSynced("Apple"), lineSynced("LRCLIB"), false, true));
        assertFalse(LyricsManager.replacesRemembered(
                lineSynced("QQ"), lineSynced("LRCLIB"), false, true));
        assertFalse(LyricsManager.replacesRemembered(
                wordSynced("Apple"), wordSynced("QQ"), false, true));
        assertFalse(LyricsManager.replacesRemembered(
                wordSynced("Apple"), lineSynced("LRCLIB"), false, false));
        assertFalse(LyricsManager.replacesRemembered(null, lineSynced("LRCLIB"), false, true));
    }

    @Test
    public void nothingReplacesWhatTheUserPicked() {
        assertFalse(LyricsManager.replacesRemembered(
                wordSynced("Apple"), lineSynced("LRCLIB"), true, true));
    }

    @Test
    public void aProviderThatDoesNotAnswerInTimeIsNotAMiss() throws Exception {
        LyricsManager manager = LyricsManager.getInstance();
        Field requestId = LyricsManager.class.getDeclaredField("requestId");
        requestId.setAccessible(true);
        LyricsManager.FetchRound round = manager.new FetchRound(((AtomicInteger) requestId.get(manager)).get());
        LyricsManager.VariantQuery query = new LyricsManager.VariantQuery(
                new TrackInfo("Look up", "Singer", "", 100), 0, true);

        CountDownLatch answer = new CountDownLatch(1);
        round.submit(query, provider("Slow", answer));
        round.submit(query, provider("Quick", new CountDownLatch(0)));
        round.futures.get(1).get(5, TimeUnit.SECONDS);
        round.markUnansweredAsFailed();
        answer.countDown();

        assertEquals(Set.of("Slow"), round.failed);
    }

    /** Finds nothing, but only says so after the signal. */
    private static LyricsProvider provider(String name, CountDownLatch answer) {
        return new LyricsProvider() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public FetchResult fetch(TrackInfo track) throws InterruptedException {
                answer.await();
                return null;
            }
        };
    }
}
