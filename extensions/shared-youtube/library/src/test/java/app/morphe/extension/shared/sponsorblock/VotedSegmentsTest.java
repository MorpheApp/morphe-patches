/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7186
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.sponsorblock;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.shared.TestEnvironment;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.sponsorblock.SponsorBlockApi.Configuration;
import app.morphe.extension.shared.sponsorblock.SponsorBlockApi.SettingsAdapter;
import app.morphe.extension.shared.sponsorblock.objects.SponsorSegment.SegmentVote;

public class VotedSegmentsTest {

    private static StringSetting upvotedSetting;
    private static StringSetting downvotedSetting;

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
        upvotedSetting = new StringSetting("test_sb_upvoted_segments", "");
        downvotedSetting = new StringSetting("test_sb_downvoted_segments", "");
    }

    @Before
    public void setUp() {
        upvotedSetting.resetToDefault();
        downvotedSetting.resetToDefault();
        configure(upvotedSetting, downvotedSetting);
    }

    private static void configure(StringSetting upvoted, StringSetting downvoted) {
        Map<String, Object> settings = new HashMap<>();
        settings.put("upvotedSegments", upvoted);
        settings.put("downvotedSegments", downvoted);
        SponsorBlockApi.configure(proxy(Configuration.class,
                Map.of("settings", proxy(SettingsAdapter.class, settings))));
    }

    /**
     * @return An implementation of the interface that supports only the methods with a result.
     */
    private static <T> T proxy(Class<T> type, Map<String, Object> results) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (instance, method, args) -> {
                    if (results.containsKey(method.getName())) return results.get(method.getName());
                    throw new UnsupportedOperationException(method.getName());
                }));
    }

    private static void assertVotes(Set<String> upvoted, Set<String> downvoted) {
        assertEquals(upvoted, VotedSegments.load(SegmentVote.UPVOTE));
        assertEquals(downvoted, VotedSegments.load(SegmentVote.DOWNVOTE));

        Map<String, SegmentVote> all = new HashMap<>();
        upvoted.forEach(uuid -> all.put(uuid, SegmentVote.UPVOTE));
        downvoted.forEach(uuid -> all.put(uuid, SegmentVote.DOWNVOTE));
        assertEquals(all, VotedSegments.loadAll());
    }

    @Test
    public void nothingIsVotedByDefault() {
        assertVotes(Set.of(), Set.of());
        // Unsubmitted segments have no UUID.
        assertFalse(VotedSegments.load(SegmentVote.DOWNVOTE).contains(null));
    }

    @Test
    public void oppositeVoteReplacesTheEarlierVote() {
        assertTrue(VotedSegments.save("a", SegmentVote.DOWNVOTE));
        assertTrue(VotedSegments.save("b", SegmentVote.DOWNVOTE));
        assertTrue(VotedSegments.save("a", SegmentVote.UPVOTE));
        assertVotes(Set.of("a"), Set.of("b"));

        assertTrue(VotedSegments.save("a", SegmentVote.DOWNVOTE));
        assertVotes(Set.of(), Set.of("a", "b"));
    }

    @Test
    public void undoRemovesOnlyTheVoteOfTheSegment() {
        VotedSegments.save("a", SegmentVote.UPVOTE);
        VotedSegments.save("b", SegmentVote.UPVOTE);
        VotedSegments.save("c", SegmentVote.DOWNVOTE);

        assertFalse(VotedSegments.save("a", SegmentVote.UNDO));
        assertVotes(Set.of("b"), Set.of("c"));
        assertTrue(VotedSegments.save("c", SegmentVote.UNDO));
        assertVotes(Set.of("b"), Set.of());
    }

    @Test
    public void onlyChangedDownvotesAreReported() {
        assertFalse(VotedSegments.save("a", SegmentVote.UPVOTE));
        assertTrue(VotedSegments.save("a", SegmentVote.DOWNVOTE));
        assertFalse(VotedSegments.save("a", SegmentVote.DOWNVOTE));
        assertFalse(VotedSegments.save("b", SegmentVote.UNDO));
        assertVotes(Set.of(), Set.of("a"));
    }

    @Test
    public void oldestVoteIsForgottenFirst() {
        for (int i = 0; i <= VotedSegments.MAX_SAVED; i++) {
            VotedSegments.save("uuid" + i, SegmentVote.DOWNVOTE);
        }
        List<String> saved = List.copyOf(VotedSegments.load(SegmentVote.DOWNVOTE));
        assertEquals(VotedSegments.MAX_SAVED, saved.size());
        assertFalse(saved.contains("uuid0"));
        assertTrue(saved.contains("uuid1"));
        assertTrue(saved.contains("uuid" + VotedSegments.MAX_SAVED));
    }

    @Test
    public void appWithoutVotingSavesNothing() {
        configure(null, null);
        assertFalse(VotedSegments.save("a", SegmentVote.DOWNVOTE));
        assertVotes(Set.of(), Set.of());
    }
}
