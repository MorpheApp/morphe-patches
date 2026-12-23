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

import app.morphe.extension.reddit.patches.HideInteractivePostsPatch.CustomPostLink;
import app.morphe.extension.reddit.patches.HideInteractivePostsPatch.FeedElement;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.TestEnvironment;

public class HideInteractivePostsPatchTest {

    private enum FeedType {
        HOME,
        SUBREDDIT
    }

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    @Before
    public void turnOn() {
        Settings.HIDE_INTERACTIVE_POSTS.save(true);
    }

    @After
    public void resetSettings() {
        Settings.HIDE_INTERACTIVE_POSTS.resetToDefault();
    }

    private static FeedElement customPost(String id) {
        FeedElement post = () -> id;
        HideInteractivePostsPatch.setCustomPost(post);
        return post;
    }

    private static CustomPostLink link(String id, boolean custom) {
        return new CustomPostLink() {
            @Override
            public String getKindWithId() {
                return "t3_" + id;
            }

            @Override
            public boolean patch_isDevPlatformCustomPost() {
                return custom;
            }
        };
    }

    @Test
    public void customPostsAreHiddenInTheHomeFeed() {
        FeedElement custom = customPost("custom1");
        FeedElement normal = () -> "normal1";
        assertEquals(List.of("header", normal),
                HideInteractivePostsPatch.filterFeedElements(FeedType.HOME, List.of("header", custom, normal)));
        assertEquals("Unknown feeds are filtered", List.of(normal),
                HideInteractivePostsPatch.filterFeedElements(null, List.of(custom, normal)));
    }

    @Test
    public void customPostsStayInTheirCommunityAndCanBeOpened() {
        List<?> feed = List.of(customPost("custom2"));
        assertSame(feed, HideInteractivePostsPatch.filterFeedElements(FeedType.SUBREDDIT, feed));

        List<?> links = List.of(link("custom2", true), link("normal2", false));
        assertSame(links, HideInteractivePostsPatch.filterLinks(links));
    }

    @Test
    public void linksOfOldFeedsAreFiltered() {
        CustomPostLink custom = link("custom3", true);
        CustomPostLink normal = link("normal3", false);
        assertEquals(List.of(normal), HideInteractivePostsPatch.filterLinks(List.of(custom, normal)));

        List<?> openedPost = List.of(custom);
        assertSame(openedPost, HideInteractivePostsPatch.filterLinks(openedPost));
    }

    @Test
    public void nothingIsHiddenIfTurnedOff() {
        Settings.HIDE_INTERACTIVE_POSTS.save(false);
        List<?> feed = List.of(customPost("custom4"));
        assertSame(feed, HideInteractivePostsPatch.filterFeedElements(FeedType.HOME, feed));
        List<?> links = List.of(link("custom5", true), link("normal5", false));
        assertSame(links, HideInteractivePostsPatch.filterLinks(links));
    }
}
