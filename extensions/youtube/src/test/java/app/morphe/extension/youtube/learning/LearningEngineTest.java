package app.morphe.extension.youtube.learning;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class LearningEngineTest {

    private static final long DAY = LearningEngine.MILLISECONDS_PER_DAY;
    private static final long NOW = 100 * DAY;
    private static final long TEN_MIN = 10 * 60 * 1000;

    @Test
    public void tokenizeDropsStopWordsAndStems() {
        assertEquals(Arrays.asList("cook", "pasta", "recip"),
                LearningEngine.tokenize("The BEST Cooking Pastas Recipes, 2026"));
    }

    @Test
    public void tokenizeSplitsNoSpaceScriptsIntoPairs() {
        assertEquals(Arrays.asList("料理", "理教", "教室"), LearningEngine.tokenize("料理教室"));
    }

    @Test
    public void signalBuckets() {
        assertEquals(0.0, LearningEngine.signalForWatch(1000, 30_000), 0); // Too short to judge.
        assertEquals(LearningEngine.SKIP_SIGNAL, LearningEngine.signalForWatch(5_000, TEN_MIN), 0);
        assertEquals(1.0, LearningEngine.signalForWatch(TEN_MIN, TEN_MIN), 0);
        assertEquals(0.8, LearningEngine.signalForWatch(TEN_MIN * 7 / 10, TEN_MIN), 0);
    }

    @Test
    public void repeatedSkipsLowerScoreOfSimilarVideos() {
        LearningEngine engine = new LearningEngine();
        final double before = engine.score("Reacting to celebrity drama", "UCdrama", 0, NOW);
        assertEquals(0.0, before, 0);
        for (int i = 0; i < 10; i++) {
            engine.learn("Celebrity drama reaction " + i, "UCdrama", LearningEngine.SKIP_SIGNAL, 0, NOW);
        }
        final double after = engine.score("Celebrity drama explained", "UCdrama", 0, NOW);
        assertTrue(after < -0.7);
        assertTrue(engine.shouldHide(after, 3, 5));
    }

    @Test
    public void finishedVideosRaiseScore() {
        LearningEngine engine = new LearningEngine();
        for (int i = 0; i < 4; i++) {
            engine.learn("Rust ownership tutorial", "UCrust", 1.0, 1, NOW);
        }
        assertTrue(engine.score("Rust lifetimes tutorial", "UCrust", 1, NOW) > 0.8);
    }

    @Test
    public void channelIsFoundInBylineText() {
        LearningEngine engine = new LearningEngine();
        for (int i = 0; i < 10; i++) {
            engine.learn("Gossip roundup " + i, LearningEngine.cleanKey("Daily Gossip"), LearningEngine.SKIP_SIGNAL, 0, NOW);
        }
        // New title with no shared words. Only the channel in the byline matches.
        final double score = engine.score("Totally different words here", "Daily Gossip  1.2M views  3 days ago", 0, NOW);
        assertTrue(score < -0.4);
        assertEquals(0.0, engine.score("Totally different words here", "Other Channel  1M views", 0, NOW), 0.01);
        // A channel name inside a longer word must not match.
        assertEquals(0.0, engine.score("Totally different words here", "Not Daily Gossipy  1M views", 0, NOW), 0.01);
    }

    @Test
    public void mixedTasteChannelIsNotHidden() {
        LearningEngine engine = new LearningEngine();
        // 70% finished, 30% skipped, repeated.
        for (int i = 0; i < 30; i++) {
            final boolean skipped = i % 10 < 3;
            engine.learn("Tech review gadget " + i, "techchannel",
                    skipped ? LearningEngine.SKIP_SIGNAL : 1.0, 1, NOW);
        }
        final double score = engine.score("Tech review gadget new", "TechChannel 1M views", 1, NOW);
        assertTrue(score > 0);
        assertFalse(engine.shouldHide(score, 5, 25));
    }

    @Test
    public void fewSkipsDoNotHideAChannel() {
        LearningEngine engine = new LearningEngine();
        for (int i = 0; i < 25; i++) {
            engine.learn("Filler video number " + i, "other", 1.0, 1, NOW); // Reach the event minimum.
        }
        for (int i = 0; i < 2; i++) {
            engine.learn("Clickbait thing " + i, "clickchannel", LearningEngine.SKIP_SIGNAL, 1, NOW);
        }
        final double score = engine.score("Brand new unrelated title", "ClickChannel 1M views", 1, NOW);
        assertFalse(engine.shouldHide(score, 3, 25));
    }

    @Test
    public void unrelatedVideosAreNotAffected() {
        LearningEngine engine = new LearningEngine();
        for (int i = 0; i < 20; i++) {
            engine.learn("Celebrity drama reaction", "UCdrama", LearningEngine.SKIP_SIGNAL, 0, NOW);
        }
        assertEquals(0.0, engine.score("Rust ownership tutorial", "UCrust", 0, NOW), 0.01);
    }

    @Test
    public void neverHidesBeforeEnoughEvents() {
        LearningEngine engine = new LearningEngine();
        engine.learn("Celebrity drama", "UCdrama", LearningEngine.SKIP_SIGNAL, 0, NOW);
        final double score = engine.score("Celebrity drama", "UCdrama", 0, NOW);
        assertFalse(engine.shouldHide(-1.0, 5, 25));
        assertTrue(score < 0);
    }

    @Test
    public void weightsDecayOverTime() {
        LearningEngine engine = new LearningEngine();
        for (int i = 0; i < 5; i++) {
            engine.learn("Celebrity drama", "UCdrama", LearningEngine.SKIP_SIGNAL, 0, NOW);
        }
        final double fresh = engine.score("Celebrity drama", "UCdrama", 0, NOW);
        final double old = engine.score("Celebrity drama", "UCdrama", 0, NOW + 180 * DAY);
        assertTrue(Math.abs(old) < Math.abs(fresh) * 0.5);
    }

    @Test
    public void serializeRoundTrip() {
        LearningEngine engine = new LearningEngine();
        for (int i = 0; i < 5; i++) {
            engine.learn("Celebrity drama", "UCdrama", LearningEngine.SKIP_SIGNAL, 2, NOW);
        }
        LearningEngine copy = new LearningEngine();
        assertTrue(copy.deserialize(engine.serialize()));
        assertEquals(engine.getEventCount(), copy.getEventCount());
        assertEquals(engine.score("Celebrity drama", "UCdrama", 2, NOW),
                copy.score("Celebrity drama", "UCdrama", 2, NOW), 0.001);
    }

    @Test
    public void corruptDataClearsProfile() {
        LearningEngine engine = new LearningEngine();
        assertFalse(engine.deserialize("garbage"));
        assertEquals(0, engine.getEntryCount());
    }

    @Test
    public void profileStaysBounded() {
        LearningEngine engine = new LearningEngine();
        for (int i = 0; i < 4000; i++) {
            engine.learn("alpha" + i + " beta" + i + " gamma" + i, "ch" + i, 1.0, 0, NOW);
        }
        assertTrue(engine.getEntryCount() <= LearningEngine.MAX_ENTRIES);
    }

    @Test
    public void deserializeClampsAnOutOfRangeWeight() {
        LearningEngine engine = new LearningEngine();
        assertTrue(engine.deserialize("morphe-learning-v3\n3\nt:huge\t1000000000.0000\t100\n"));
        // The clamped weight cannot be written back unbounded.
        assertFalse(engine.serialize().contains("1000000000"));
        assertTrue(engine.serialize().contains("3.0000"));
    }

    @Test
    public void deserializeRejectsANonFiniteWeight() {
        LearningEngine engine = new LearningEngine();
        assertFalse(engine.deserialize("morphe-learning-v3\n3\nt:nan\tNaN\t100\n"));
        assertFalse(engine.deserialize("morphe-learning-v3\n3\nt:inf\tInfinity\t100\n"));
    }

    @Test
    public void deserializeRejectsAnOutOfRangeEventCount() {
        LearningEngine engine = new LearningEngine();
        assertFalse(engine.deserialize("morphe-learning-v3\n999999999\n"));
        assertFalse(engine.deserialize("morphe-learning-v3\n-1\n"));
    }

    @Test
    public void deserializeRejectsAnOversizedProfile() {
        StringBuilder sb = new StringBuilder("morphe-learning-v3\n1\n");
        for (int i = 0; i <= LearningEngine.MAX_ENTRIES; i++) {
            sb.append("t:w").append(i).append("\t1.0000\t1\n");
        }
        LearningEngine engine = new LearningEngine();
        assertFalse(engine.deserialize(sb.toString()));
    }

    @Test
    public void profileFormatUsesOneVersionedLineGrammar() {
        LearningEngine engine = new LearningEngine();
        engine.learn("cook pasta", "chan", -1.0, 2, NOW);          // t: / c: entries
        engine.observe("some title words");                        // n (titles seen) and d (frequency)
        engine.recordWatch(2, 5_000, TEN_MIN);                     // s (tally)
        engine.learnFromWatch("dQw4w9WgXcQ", "watch title", "ch",  // v (ledger)
                2, 1L, 120_000, TEN_MIN, NOW);
        engine.blockChannel("Sports TV");                          // x (blocked)

        final String[] lines = engine.serialize().split("\n");
        assertEquals("morphe-learning-v3", lines[0]);

        for (int i = 2; i < lines.length; i++) {
            final String first = lines[i].split("\t")[0];
            final boolean known = first.equals("n") || first.equals("s") || first.equals("v")
                    || first.equals("x") || first.equals("d")
                    || first.startsWith("t:") || first.startsWith("c:")
                    // Time bucket entries are written as b<bucket><prefix>, for example b2t:word.
                    || first.matches("b[0-7][tc]:.+");
            assertTrue("Unexpected profile record: " + lines[i], known);
        }
    }

    @Test
    public void timeBuckets() {
        assertEquals(0, LearningEngine.timeBucket(8, false));
        assertEquals(6, LearningEngine.timeBucket(20, true));
        assertEquals(3, LearningEngine.timeBucket(2, false));
    }

    @Test
    public void wordInEveryTitleCountsLessOnceEnoughTitlesWereSeen() {
        LearningEngine engine = new LearningEngine();
        assertEquals(1.0, engine.commonnessWeight("vlog"), 0.0001);
        for (int i = 0; i < 100; i++) {
            engine.observe("vlog number" + i + " trip");
        }
        assertEquals(LearningEngine.COMMON_MIN_WEIGHT, engine.commonnessWeight("vlog"), 0.0001);
        assertEquals(1.0, engine.commonnessWeight("neverseen"), 0.0001);
    }

    @Test
    public void commonWordsAreNotMistakenForInterestInAnyLanguage() {
        LearningEngine engine = new LearningEngine();
        // "समाचार" starts in every title, like a function word that no list knows about.
        for (int i = 0; i < 100; i++) {
            engine.observe("समाचार विषय" + i + " अलग" + i);
        }
        for (int i = 0; i < 12; i++) {
            engine.learn("समाचार क्रिकेट" + i, "", -1.0, 0, 1_000_000L * (i + 1));
        }
        double common = engine.score("समाचार खेती", "", 0, 20_000_000L);
        double topic = engine.score("तालाब क्रिकेट" + 3, "", 0, 20_000_000L);
        assertTrue("A word in every title must not decide the score", Math.abs(common) < 0.2);
        assertTrue(topic <= 0);
    }

    @Test
    public void frequenciesSurviveSerialization() {
        LearningEngine engine = new LearningEngine();
        for (int i = 0; i < 100; i++) {
            engine.observe("vlog number" + i + " trip");
        }
        LearningEngine copy = new LearningEngine();
        assertTrue(copy.deserialize(engine.serialize()));
        assertEquals(LearningEngine.COMMON_MIN_WEIGHT, copy.commonnessWeight("vlog"), 0.0001);
    }

    @Test
    public void profileFromTheFirstVersionStillLoads() {
        LearningEngine engine = new LearningEngine();
        assertTrue(engine.deserialize("morphe-learning-v1\n3\nt:cook\t0.5000\t100\n"));
        assertEquals(3, engine.getEventCount());
        assertEquals(1, engine.getEntryCount());
    }

    @Test
    public void topLearnedSeparatesSkippedFromLikedAndHidesTimeCopies() {
        LearningEngine engine = new LearningEngine();
        for (int i = 0; i < 4; i++) {
            engine.learn("cricket highlights", "sports tv", -1.0, 2, 1_000_000L);
            engine.learn("garden pruning", "green thumb", 1.0, 2, 1_000_000L);
        }
        List<LearningEngine.Learned> skipped = engine.topLearned(true, 10, 1_000_000L);
        List<LearningEngine.Learned> liked = engine.topLearned(false, 10, 1_000_000L);
        assertTrue(skipped.size() >= 3);
        assertTrue(skipped.stream().allMatch(l -> l.weight < 0));
        assertTrue(liked.stream().allMatch(l -> l.weight > 0));
        assertTrue(skipped.stream().anyMatch(l -> l.isChannel && l.label.equals("sports tv")));
        assertTrue(skipped.stream().noneMatch(l -> l.key.startsWith("b")));
        assertEquals(1, engine.topLearned(true, 1, 1_000_000L).size());
    }

    @Test
    public void forgetRemovesAWordAndItsTimeOfWeekCopies() {
        LearningEngine engine = new LearningEngine();
        for (int i = 0; i < 4; i++) {
            engine.learn("cricket highlights", "", -1.0, 2, 1_000_000L);
        }
        double before = engine.score("cricket", "", 2, 1_000_000L);
        assertTrue(before < -0.5);
        engine.forget("t:cricket");
        assertEquals(0.0, engine.score("cricket", "", 2, 1_000_000L), 0.0001);
    }

    @Test
    public void blockedChannelIsFoundInTheCardText() {
        LearningEngine engine = new LearningEngine();
        engine.blockChannel("  Sports TV ");
        assertTrue(engine.isBlocked("Sports TV 1.2M views 3 days ago"));
        assertFalse(engine.isBlocked("Esports TVs 1.2M views"));
        assertFalse(engine.isBlocked(""));
        engine.unblockChannel("sports tv");
        assertFalse(engine.isBlocked("Sports TV 1.2M views"));
    }

    @Test
    public void blockedChannelsSurviveSerializationAndClear() {
        LearningEngine engine = new LearningEngine();
        engine.blockChannel("Sports TV");
        LearningEngine copy = new LearningEngine();
        assertTrue(copy.deserialize(engine.serialize()));
        assertEquals(Arrays.asList("sports tv"), copy.getBlockedChannels());
        copy.clear();
        assertTrue(copy.getBlockedChannels().isEmpty());
    }

    private static final long MIN = 60_000L;

    @Test
    public void tallyCountsOutcomesAndLengthClasses() {
        WatchTally t = new WatchTally();
        t.record(5_000, 10 * MIN);        // skipped, 5-15 min
        t.record(10 * MIN, 10 * MIN);     // finished, 5-15 min
        t.record(20 * MIN, 40 * MIN);     // half, 30-60 min
        t.record(1_000, 10_000);          // too short, ignored
        assertEquals(3, t.videos);
        assertEquals(1, t.skipped);
        assertEquals(1, t.finished);
        assertEquals(2, t.lengthAll[1]);
        assertEquals(1, t.lengthAll[3]);
        assertEquals(1, t.lengthEngaged[1]);
        assertEquals(1, t.lengthEngaged[3]);
    }

    @Test
    public void tallySurvivesSerializationAndRejectsGarbage() {
        WatchTally t = new WatchTally();
        t.record(10 * MIN, 10 * MIN);
        t.record(20 * MIN, 90 * MIN);
        WatchTally copy = new WatchTally();
        assertTrue(copy.deserialize(t.serialize()));
        assertEquals(t.serialize(), copy.serialize());
        assertFalse(copy.deserialize("1,2,3"));
        assertFalse(copy.deserialize("a,b,c,d,e,f,g,h,i,j,k,l,m,n,o"));
        assertFalse(copy.deserialize("-1,0,0,0,0,0,0,0,0,0,0,0,0,0,0"));
    }

    @Test
    public void tasteIsNewcomerUntilEnoughVideosWereWatched() {
        LearningEngine engine = new LearningEngine();
        for (int i = 0; i < 4; i++) engine.recordWatch(2, 10 * MIN, 10 * MIN);
        TasteProfile.Snapshot snap = engine.taste(2, 1_000_000L);
        assertEquals(4, snap.videos);
        assertEquals(TasteProfile.Persona.NEWCOMER, snap.persona);
        assertEquals(0.04, snap.maturity, 0.0001);
        assertNull(snap.nowAxes);
    }

    @Test
    public void completionistFinishesMostVideos() {
        LearningEngine engine = new LearningEngine();
        for (int i = 0; i < 30; i++) engine.recordWatch(2, 9 * MIN, 10 * MIN);
        TasteProfile.Snapshot snap = engine.taste(2, 1_000_000L);
        assertEquals(TasteProfile.Persona.COMPLETIONIST, snap.persona);
        assertEquals(1.0, snap.finishedRate, 0.0001);
        assertEquals(0.9, snap.averageWatched, 0.001);
        assertEquals(0.0, snap.skippedRate, 0.0001);
        assertEquals(1.0, snap.lengthShare[1], 0.0001);
    }

    @Test
    public void skimmerSkipsOften() {
        LearningEngine engine = new LearningEngine();
        for (int i = 0; i < 20; i++) engine.recordWatch(2, 5_000, 10 * MIN);
        for (int i = 0; i < 10; i++) engine.recordWatch(2, 2 * MIN, 10 * MIN);
        TasteProfile.Snapshot snap = engine.taste(2, 1_000_000L);
        assertEquals(TasteProfile.Persona.SKIMMER, snap.persona);
        assertTrue(snap.profileAxes[TasteProfile.AXIS_PICKY] > 0.6);
    }

    @Test
    public void nowIsOnlyComparedWhenTheCurrentPartOfTheWeekHasEnoughVideos() {
        LearningEngine engine = new LearningEngine();
        for (int i = 0; i < 6; i++) engine.recordWatch(1, 10 * MIN, 10 * MIN);
        for (int i = 0; i < 6; i++) engine.recordWatch(2, 3_000, 10 * MIN);
        TasteProfile.Snapshot evening = engine.taste(2, 1_000_000L);
        assertTrue(evening.nowAxes != null);
        assertEquals(1.0, evening.profileAxes[TasteProfile.AXIS_FINISHING] * 2, 0.0001);
        assertEquals(0.0, evening.nowAxes[TasteProfile.AXIS_FINISHING], 0.0001);
        assertNull(engine.taste(5, 1_000_000L).nowAxes);
        assertEquals(6, evening.videosByBucket[1]);
    }

    @Test
    public void varietyGrowsWithTheNumberOfEvenlyLikedInterests() {
        assertEquals(0.0, TasteProfile.variety(Arrays.asList(1.0)), 0.0001);
        double few = TasteProfile.variety(Arrays.asList(1.0, 1.0, 1.0));
        double many = TasteProfile.variety(Collections.nCopies(40, 1.0));
        assertTrue(few > 0 && many > few && many <= 1.0);
        double lopsided = TasteProfile.variety(Arrays.asList(3.0, 0.15, 0.15, 0.15, 0.15));
        assertTrue(lopsided < TasteProfile.variety(Collections.nCopies(5, 1.0)));
    }

    @Test
    public void tallyIsPartOfTheProfileAndClearedWithIt() {
        LearningEngine engine = new LearningEngine();
        for (int i = 0; i < 12; i++) engine.recordWatch(3, 10 * MIN, 10 * MIN);
        LearningEngine copy = new LearningEngine();
        assertTrue(copy.deserialize(engine.serialize()));
        assertEquals(12, copy.taste(3, 1_000_000L).videos);
        copy.clear();
        assertEquals(0, copy.taste(3, 1_000_000L).videos);
    }

    @Test
    public void profileFromTheSecondVersionStillLoadsWithAnEmptyTally() {
        LearningEngine engine = new LearningEngine();
        assertTrue(engine.deserialize("morphe-learning-v2\n3\nt:cook\t0.5000\t100\nn\t10\t0\n"));
        assertEquals(0, engine.taste(0, 1_000_000L).videos);
        assertEquals(1, engine.taste(0, 1_000_000L).words);
    }
}
