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
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.List;

import app.morphe.extension.reddit.patches.ContentTypeFilterPatch.ClassicPostElement;
import app.morphe.extension.reddit.patches.ContentTypeFilterPatch.ContentType;
import app.morphe.extension.reddit.patches.ContentTypeFilterPatch.CrosspostElement;
import app.morphe.extension.reddit.patches.ContentTypeFilterPatch.ImageElement;
import app.morphe.extension.reddit.patches.ContentTypeFilterPatch.LinkElement;
import app.morphe.extension.reddit.patches.ContentTypeFilterPatch.PostElement;
import app.morphe.extension.reddit.patches.ContentTypeFilterPatch.VideoElement;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.TestEnvironment;

public class ContentTypeFilterPatchTest {

    private enum FeedType {
        HOME,
        SUBREDDIT
    }

    private static final PostElement TEXT = post("title");
    private static final PostElement VIDEO = post("title", new VideoElement() {
    });
    private static final PostElement IMAGE = post("title", new ImageElement() {
    });
    private static final PostElement LINK = post("title", new LinkElement() {
    });
    private static final CrosspostElement CROSSPOST_OF_VIDEO = () -> VIDEO;
    private static final PostElement CLASSIC = post(new ClassicPostElement() {
    });

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    @After
    public void resetSettings() {
        Settings.CONTENT_TYPE_FILTER.resetToDefault();
    }

    private static PostElement post(Object... children) {
        return () -> List.of(children);
    }

    private static List<?> filter(ContentType type, Object... elements) {
        Settings.CONTENT_TYPE_FILTER.save(type);
        return ContentTypeFilterPatch.filterFeedElements(FeedType.HOME, List.of(elements));
    }

    @Test
    public void onlyPostsOfTheTypeAreShown() {
        Object[] feed = {"header", TEXT, VIDEO, IMAGE, LINK, CROSSPOST_OF_VIDEO, CLASSIC, "footer"};
        assertEquals(List.of("header", TEXT, CLASSIC, "footer"), filter(ContentType.TEXT, feed));
        assertEquals(List.of("header", VIDEO, CROSSPOST_OF_VIDEO, CLASSIC, "footer"), filter(ContentType.VIDEOS, feed));
        assertEquals(List.of("header", IMAGE, CLASSIC, "footer"), filter(ContentType.IMAGES, feed));
        assertEquals(List.of("header", LINK, CLASSIC, "footer"), filter(ContentType.LINKS, feed));
        assertEquals(List.of(feed), filter(ContentType.ALL, feed));
    }

    @Test
    public void lastPostStaysIfAllPostsAreHidden() {
        assertEquals(List.of("header", "ad", IMAGE, "footer"),
                filter(ContentType.VIDEOS, "header", TEXT, "ad", IMAGE, "footer"));
        assertEquals(List.of("header"), filter(ContentType.VIDEOS, "header"));
    }

    @Test
    public void otherFeedsAreNotFiltered() {
        Settings.CONTENT_TYPE_FILTER.save(ContentType.VIDEOS);
        List<?> feed = List.of(TEXT, IMAGE);
        assertSame(feed, ContentTypeFilterPatch.filterFeedElements(FeedType.SUBREDDIT, feed));
        assertSame(feed, ContentTypeFilterPatch.filterFeedElements(null, feed));
    }
}
