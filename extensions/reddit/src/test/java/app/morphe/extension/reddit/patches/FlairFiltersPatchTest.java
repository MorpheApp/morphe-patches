/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.List;

import app.morphe.extension.reddit.patches.FlairFiltersPatch.FeedElement;
import app.morphe.extension.reddit.patches.FlairFiltersPatch.Flair;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.TestEnvironment;

public class FlairFiltersPatchTest {

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    @After
    public void resetSettings() {
        Settings.FLAIR_FILTERS.resetToDefault();
        Settings.FLAIR_FILTERS_REMEMBER_SEEN.resetToDefault();
    }

    private static FeedElement post(String id) {
        return () -> id;
    }

    private static Flair flair(String community, String text) {
        return new Flair() {
            @Override
            public String patch_getText() {
                return text;
            }

            @Override
            public String patch_getCommunity() {
                return community;
            }
        };
    }

    @Test
    public void ruleIsACommunityAndAFlair() {
        assertEquals("gaming::discussion", FlairFiltersPatch.parseRule("gaming::Discussion"));
        assertEquals("gaming::big discussion", FlairFiltersPatch.parseRule(" R/Gaming ::  Big   Discussion "));
        assertEquals("gaming::a::b", FlairFiltersPatch.parseRule("gaming::A::B"));
        assertNull(FlairFiltersPatch.parseRule("Discussion"));
        assertNull(FlairFiltersPatch.parseRule("::Discussion"));
        assertNull(FlairFiltersPatch.parseRule("r/::Discussion"));
        assertNull(FlairFiltersPatch.parseRule("gaming:: "));
    }

    @Test
    public void postsWithTheFlairAreHidden() {
        Settings.FLAIR_FILTERS.save("not a rule\ngaming::Discussion");
        FeedElement elementFlair = post("flair1");
        FeedElement linkFlair = post("t3_flair2");
        FeedElement otherCommunity = post("flair3");
        FeedElement noFlair = post("flair4");

        FlairFiltersPatch.setFlairs(elementFlair, List.of(flair("r/gaming", "News"), flair("r/gaming", "DISCUSSION")));
        FlairFiltersPatch.setLinkFlair(new FakeLink("flair2", "Gaming", null, null, "Discussion"));
        FlairFiltersPatch.setFlairs(otherCommunity, List.of(flair("r/movies", "Discussion")));

        assertEquals(List.of(otherCommunity, noFlair), FlairFiltersPatch.filterFeedElements(null,
                List.of(elementFlair, linkFlair, otherCommunity, noFlair)));
    }

    @Test
    public void linksOfOldFeedsAreFiltered() {
        Settings.FLAIR_FILTERS.save("gaming::Discussion");
        FakeLink hidden = new FakeLink("flair5", "gaming", null, null, "Discussion");
        FakeLink shown = new FakeLink("flair6", "gaming", null, null, null);
        assertEquals(List.of(shown, "other"), FlairFiltersPatch.filterLinks(List.of(hidden, shown, "other")));
    }

    @Test
    public void feedIsNotChangedWithoutFilters() {
        List<?> feed = List.of(new FakeLink("flair7", "gaming", null, null, "Discussion"));
        assertSame(feed, FlairFiltersPatch.filterLinks(feed));
        assertSame(feed, FlairFiltersPatch.filterFeedElements(null, feed));
    }

    @Test
    public void fullPostsAreLoadedWhileThereAreFilters() {
        assertTrue(FlairFiltersPatch.isPostPreviewSecondaryFetchRemoved(true));
        assertFalse(FlairFiltersPatch.isPostPreviewSecondaryFetchRemoved(false));
        Settings.FLAIR_FILTERS.save("gaming::Discussion");
        assertFalse(FlairFiltersPatch.isPostPreviewSecondaryFetchRemoved(true));
    }

    @Test
    public void seenFlairsAreOnlyRememberedIfTurnedOn() {
        FlairFiltersPatch.setLinkFlair(new FakeLink("flair8", "Seen", null, null, "Off"));
        Settings.FLAIR_FILTERS_REMEMBER_SEEN.save(true);
        FlairFiltersPatch.setLinkFlair(new FakeLink("flair9", "Seen", null, null, "On"));
        FlairFiltersPatch.setLinkFlair(new FakeLink("flair10", "Seen", null, null, "On"));

        List<String> seen = FlairFiltersPatch.getSeenFlairs().stream().filter(rule -> rule.startsWith("seen::")).toList();
        assertEquals(List.of("seen::On"), seen);
    }
}
