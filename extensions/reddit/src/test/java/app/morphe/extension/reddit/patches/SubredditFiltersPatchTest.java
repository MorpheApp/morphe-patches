/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.List;

import app.morphe.extension.reddit.patches.SubredditFiltersPatch.ClassicPostElement;
import app.morphe.extension.reddit.patches.SubredditFiltersPatch.FeedElement;
import app.morphe.extension.reddit.patches.SubredditFiltersPatch.MetadataHeaderElement;
import app.morphe.extension.reddit.patches.SubredditFiltersPatch.PostElement;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.TestEnvironment;

public class SubredditFiltersPatchTest {

    private enum FeedType {
        HOME,
        SUBREDDIT
    }

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    @Before
    public void setFilter() {
        Settings.SUBREDDIT_FILTERS.save("^r/hidden");
    }

    @After
    public void resetSettings() {
        Settings.SUBREDDIT_FILTERS.resetToDefault();
    }

    private static ClassicPostElement classicPost(String subredditName) {
        return () -> subredditName;
    }

    private static PostElement cardPost(String authorName, String details) {
        MetadataHeaderElement header = new MetadataHeaderElement() {
            @Override
            public String patch_getAuthorName() {
                return authorName;
            }

            @Override
            public String patch_getDetails() {
                return details;
            }
        };
        return () -> List.of("other element", header);
    }

    private static void assertHidden(Object post) {
        assertEquals(List.of("header"), SubredditFiltersPatch.filterFeedElements(FeedType.HOME, List.of("header", post)));
    }

    private static void assertShown(Object post) {
        List<?> feed = List.of("header", post);
        assertSame(feed, SubredditFiltersPatch.filterFeedElements(FeedType.HOME, feed));
    }

    @Test
    public void classicPosts() {
        assertHidden(classicPost("r/hidden"));
        assertHidden(classicPost("/r/Hidden_too"));
        assertHidden(classicPost("hidden"));
        assertShown(classicPost("r/not_hidden"));
        assertShown(classicPost("u/hidden"));
        assertShown(classicPost("u_hidden"));
        assertShown(classicPost(""));
        assertShown(classicPost(null));
    }

    @Test
    public void cardPosts() {
        assertHidden(cardPost("u/someone", "r/hidden • 5h"));
        // Some headers have the subreddit in place of the author.
        assertHidden(cardPost("r/hidden • 5h", null));
        assertHidden(cardPost("r/hidden", ""));
        assertHidden(cardPost(null, "hidden"));
        // The details are the author of a post of a user profile.
        assertShown(cardPost("u/hidden", "hidden • 5h"));
        assertShown(cardPost("u/someone", "r/other • 5h"));
        assertShown(cardPost(null, null));
    }

    @Test
    public void postsWithoutAHeaderUseThePostModel() {
        SubredditFiltersPatch.setLink(new FakeLink("sub1", "hidden", null, null, null));
        SubredditFiltersPatch.setLink(new FakeLink("sub2", "other", null, null, null));
        assertHidden((FeedElement) () -> "t3_sub1");
        assertHidden((FeedElement) () -> "sub1");
        assertShown((FeedElement) () -> "t3_sub2");
        assertShown((FeedElement) () -> "t3_unknown");
        assertShown((FeedElement) () -> null);
    }

    @Test
    public void feedOfASubredditIsNotFiltered() {
        List<?> feed = List.of(classicPost("r/hidden"));
        assertSame(feed, SubredditFiltersPatch.filterFeedElements(FeedType.SUBREDDIT, feed));
        assertSame(feed, SubredditFiltersPatch.filterFeedElements(null, feed));
    }

    @Test
    public void feedIsNotChangedWithoutFilters() {
        Settings.SUBREDDIT_FILTERS.resetToDefault();
        assertShown(classicPost("r/hidden"));
    }
}
