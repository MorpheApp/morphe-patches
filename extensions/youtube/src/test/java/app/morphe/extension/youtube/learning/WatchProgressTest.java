package app.morphe.extension.youtube.learning;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * A video watched in several sittings is one lesson, not one lesson for each sitting.
 */
public class WatchProgressTest {

    private static final long DAY = LearningEngine.MILLISECONDS_PER_DAY;
    private static final long NOW = 100 * DAY;
    private static final long SECOND = 1000;
    private static final long MIN = 60 * SECOND;
    private static final long TEN_MIN = 10 * MIN;
    private static final String TITLE = "Rust ownership explained";
    private static final String CHANNEL = "uc rust";
    private static final int BUCKET = 2;

    private static void watch(LearningEngine engine, String videoId, long sitting, long watchedMs, long nowMs) {
        engine.learnFromWatch(videoId, TITLE, CHANNEL, BUCKET, sitting, watchedMs, TEN_MIN, nowMs);
    }

    private static double score(LearningEngine engine) {
        return engine.score("Rust lifetimes explained", CHANNEL, BUCKET, NOW);
    }

    @Test
    public void aVideoFinishedInTwoSittingsLearnsLikeOneFinishedWatch() {
        LearningEngine oneSitting = new LearningEngine();
        watch(oneSitting, "vid", 1, TEN_MIN, NOW);

        LearningEngine twoSittings = new LearningEngine();
        watch(twoSittings, "vid", 1, 143 * SECOND, NOW);
        // Same day, because weights fade with time and this test is about the counting.
        watch(twoSittings, "vid", 2, 457 * SECOND, NOW + 5 * 60 * MIN);

        assertEquals(score(oneSitting), score(twoSittings), 0.0001);
        assertEquals(1, twoSittings.getEventCount());
        assertEquals(1, twoSittings.taste(BUCKET, NOW).videos);
        assertEquals(TEN_MIN, twoSittings.taste(BUCKET, NOW).watchedMs);
    }

    @Test
    public void finishingAVideoUndoesTheMildDislikeOfTheFirstPart() {
        LearningEngine engine = new LearningEngine();
        watch(engine, "vid", 1, 143 * SECOND, NOW);
        assertTrue("24% watched is a mild dislike", score(engine) < 0);

        watch(engine, "vid", 2, 457 * SECOND, NOW + 3 * DAY);
        assertTrue("Finished later is a like", score(engine) > 0);
    }

    @Test
    public void progressSavedWhileWatchingIsNotCountedAgainAtTheEnd() {
        LearningEngine saved = new LearningEngine();
        for (long watched = 20 * SECOND; watched <= TEN_MIN; watched += 20 * SECOND) {
            watch(saved, "vid", 1, watched, NOW);
        }
        LearningEngine once = new LearningEngine();
        watch(once, "vid", 1, TEN_MIN, NOW);

        assertEquals(score(once), score(saved), 0.0001);
        assertEquals(1, saved.getEventCount());
        assertEquals(1, saved.taste(BUCKET, NOW).videos);
    }

    @Test
    public void aSkipSavedWhileWatchingIsOneSkip() {
        LearningEngine saved = new LearningEngine();
        watch(saved, "vid", 1, 3 * SECOND, NOW);
        watch(saved, "vid", 1, 6 * SECOND, NOW);
        watch(saved, "vid", 1, 9 * SECOND, NOW);

        LearningEngine once = new LearningEngine();
        watch(once, "vid", 1, 9 * SECOND, NOW);

        assertEquals(score(once), score(saved), 0.0001);
        assertEquals(1, saved.taste(BUCKET, NOW).skippedRate * saved.taste(BUCKET, NOW).videos, 0.0001);
    }

    @Test
    public void skippingTheSameVideoAgainOnAnotherDayStillCountsAsASkip() {
        LearningEngine engine = new LearningEngine();
        watch(engine, "vid", 1, 5 * SECOND, NOW);
        final double afterOneSkip = score(engine);
        watch(engine, "vid", 2, 4 * SECOND, NOW + DAY);

        assertTrue("A second skip must lower the score further", score(engine) < afterOneSkip);
        assertEquals("It is still one video", 1, engine.getEventCount());
        assertEquals(1, engine.taste(BUCKET, NOW).videos);
    }

    @Test
    public void finishingAfterRepeatedSkipsLeavesOnlyTheLike() {
        LearningEngine skippedTwice = new LearningEngine();
        watch(skippedTwice, "vid", 1, 5 * SECOND, NOW);
        watch(skippedTwice, "vid", 2, 4 * SECOND, NOW);
        watch(skippedTwice, "vid", 3, TEN_MIN, NOW);

        LearningEngine finishedOnce = new LearningEngine();
        watch(finishedOnce, "vid", 1, TEN_MIN, NOW);

        assertEquals(score(finishedOnce), score(skippedTwice), 0.0001);
    }

    @Test
    public void aSecondSkipIsNotRepeatedWhileThatSittingKeepsPlaying() {
        LearningEngine engine = new LearningEngine();
        watch(engine, "vid", 1, 5 * SECOND, NOW);
        watch(engine, "vid", 2, 2 * SECOND, NOW + DAY);
        final double afterTwoSkips = score(engine);
        watch(engine, "vid", 2, 4 * SECOND, NOW + DAY);
        watch(engine, "vid", 2, 6 * SECOND, NOW + DAY);

        assertEquals(afterTwoSkips, score(engine), 0.0001);
    }

    @Test
    public void aLittleMoreWatchingAfterAGoodWatchIsNotASkip() {
        LearningEngine engine = new LearningEngine();
        watch(engine, "vid", 1, 4 * MIN, NOW); // 40%.
        final double before = score(engine);
        assertTrue(before > 0);

        watch(engine, "vid", 2, 5 * SECOND, NOW + DAY);
        assertEquals(before, score(engine), 0.0001);
    }

    @Test
    public void watchingTheFinishedVideoAgainCountsAgain() {
        LearningEngine engine = new LearningEngine();
        watch(engine, "vid", 1, TEN_MIN, NOW);
        final double afterOne = score(engine);
        watch(engine, "vid", 2, TEN_MIN, NOW + DAY);

        assertTrue(score(engine) > afterOne);
        assertEquals(2, engine.getEventCount());
        assertEquals(2, engine.taste(BUCKET, NOW).videos);
    }

    @Test
    public void progressIsForgottenAfterTwoWeeks() {
        LearningEngine engine = new LearningEngine();
        watch(engine, "vid", 1, 143 * SECOND, NOW);
        watch(engine, "vid", 2, 457 * SECOND, NOW + (LearningEngine.LEDGER_DAYS + 1) * DAY);

        assertEquals("Too late to be the same watch", 2, engine.getEventCount());
    }

    @Test
    public void progressIsKeptJustInsideTwoWeeks() {
        LearningEngine engine = new LearningEngine();
        watch(engine, "vid", 1, 143 * SECOND, NOW);
        watch(engine, "vid", 2, 457 * SECOND, NOW + LearningEngine.LEDGER_DAYS * DAY);

        assertEquals(1, engine.getEventCount());
    }

    @Test
    public void differentVideosAreSeparateLessons() {
        LearningEngine engine = new LearningEngine();
        watch(engine, "a", 1, TEN_MIN, NOW);
        watch(engine, "b", 1, TEN_MIN, NOW);

        assertEquals(2, engine.getEventCount());
    }

    @Test
    public void videosTooShortToJudgeAreIgnored() {
        LearningEngine engine = new LearningEngine();
        engine.learnFromWatch("short", TITLE, CHANNEL, BUCKET, 1, 20 * SECOND, 30 * SECOND, NOW);

        assertEquals(0, engine.getEventCount());
        assertEquals(0, engine.getLedgerSize());
    }

    @Test
    public void thePartOfTheWeekOfTheFirstSittingIsKept() {
        LearningEngine engine = new LearningEngine();
        engine.learnFromWatch("vid", TITLE, CHANNEL, 1, 1, 143 * SECOND, TEN_MIN, NOW);
        engine.learnFromWatch("vid", TITLE, CHANNEL, 6, 2, 457 * SECOND, TEN_MIN, NOW + DAY);

        assertEquals(1, engine.taste(1, NOW).videosByBucket[1]);
        assertEquals(0, engine.taste(6, NOW).videosByBucket[6]);
    }

    @Test
    public void progressIsPartOfTheProfile() {
        LearningEngine engine = new LearningEngine();
        watch(engine, "vid", 1, 143 * SECOND, NOW);

        LearningEngine restored = new LearningEngine();
        assertTrue(restored.deserialize(engine.serialize()));
        assertEquals(1, restored.getLedgerSize());
        watch(restored, "vid", 2, 457 * SECOND, NOW + DAY);

        assertEquals(1, restored.getEventCount());
        assertTrue(score(restored) > 0);
    }

    @Test
    public void clearForgetsProgress() {
        LearningEngine engine = new LearningEngine();
        watch(engine, "vid", 1, 143 * SECOND, NOW);
        engine.clear();
        assertEquals(0, engine.getLedgerSize());
    }

    @Test
    public void aBrokenProgressLineRejectsTheWholeProfile() {
        LearningEngine engine = new LearningEngine();
        assertTrue(!engine.deserialize("morphe-learning-v3\n1\nv\tvid\tnot,a,number\n"));
        assertEquals(0, engine.getLedgerSize());
    }

    @Test
    public void onlyTheNewestVideosAreRemembered() {
        LearningEngine engine = new LearningEngine();
        for (int i = 0; i < LearningEngine.MAX_LEDGER_ENTRIES + 10; i++) {
            watch(engine, "video" + i, 1, 143 * SECOND, NOW);
        }
        assertEquals(LearningEngine.MAX_LEDGER_ENTRIES, engine.getLedgerSize());

        // The first video fell out, so finishing it now is a new lesson. The last one is still remembered.
        final int events = engine.getEventCount();
        watch(engine, "video" + (LearningEngine.MAX_LEDGER_ENTRIES + 9), 2, 457 * SECOND, NOW);
        assertEquals(events, engine.getEventCount());
        watch(engine, "video0", 2, 457 * SECOND, NOW);
        assertEquals(events + 1, engine.getEventCount());
    }

    @Test
    public void unrecordingAWatchRestoresTheTally() {
        WatchTally tally = new WatchTally();
        tally.record(5 * SECOND, TEN_MIN);
        final String before = tally.serialize();

        tally.record(8 * MIN, TEN_MIN);
        tally.unrecord(8 * MIN, TEN_MIN);

        assertEquals(before, tally.serialize());
    }

    @Test
    public void unrecordingFromAnEmptyTallyNeverGoesNegative() {
        WatchTally tally = new WatchTally();
        tally.unrecord(8 * MIN, TEN_MIN);
        assertEquals(new WatchTally().serialize(), tally.serialize());
    }
}
