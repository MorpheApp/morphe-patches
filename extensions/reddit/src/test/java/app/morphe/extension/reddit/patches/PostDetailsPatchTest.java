/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7236
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import org.junit.After;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.TestEnvironment;

public class PostDetailsPatchTest {


    /**
     * Creates the links of the requested posts, and resumes the continuation later.
     */
    private static final class FakeSource implements PostDetailsPatch.PostSource {
        final List<List<String>> requests = new ArrayList<>();
        private final Consumer<String> createLink;

        FakeSource(Consumer<String> createLink) {
            this.createLink = createLink;
        }

        @Override
        public boolean patch_fetchPosts(ArrayList<String> ids, PostDetailsPatch.PostCompletion completion) {
            requests.add(ids);
            ids.forEach(createLink);
            new Thread(() -> completion.resumeWith(null)).start();
            return true;
        }
    }

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    @After
    public void resetSettings() {
        Settings.KEYWORD_FILTERS.resetToDefault();
        Settings.FLAIR_FILTERS.resetToDefault();
    }

    @Test
    public void textThatTheFeedDoesNotShowHidesThePostAtOnce() {
        Settings.KEYWORD_FILTERS.save("spoiler");
        FakeSource source = new FakeSource(id -> KeywordFiltersPatch.setLink(new FakeLink(
                id.substring(3), "movies", "Title", id.equals("t3_body1") ? "A spoiler" : "", null)));
        PostDetailsPatch.setPostSource(source);

        KeywordFiltersPatch.FeedElement hidden = () -> "body1";
        KeywordFiltersPatch.FeedElement shown = () -> "body2";
        KeywordFiltersPatch.FeedElement notAPost = () -> "";
        List<?> feed = List.of(hidden, shown, notAPost);

        assertEquals(List.of(shown, notAPost), KeywordFiltersPatch.filterFeedElements(feed));
        KeywordFiltersPatch.filterFeedElements(feed);

        assertEquals("Posts are only requested once",
                List.of(List.of("t3_body1", "t3_body2")), source.requests);
    }

    @Test
    public void flairOfAHomeFeedPostHidesThePostAtOnce() {
        Settings.FLAIR_FILTERS.save("gaming::Discussion");
        PostDetailsPatch.setPostSource(new FakeSource(id -> FlairFiltersPatch.setLinkFlair(
                new FakeLink(id.substring(3), "gaming", null, null, "Discussion"))));

        FlairFiltersPatch.FeedElement hidden = () -> "home1";
        assertEquals(List.of(), FlairFiltersPatch.filterFeedElements(List.of(hidden)));
    }

    @Test
    public void shownPostWithAFilteredFlairCanBeOpened() {
        Settings.FLAIR_FILTERS.save("gaming::Discussion");
        PostDetailsPatch.setPostSource(new FakeSource(id -> { }));

        FlairFiltersPatch.FeedElement post = () -> "late1";
        assertEquals(List.of(post), FlairFiltersPatch.filterFeedElements(List.of(post)));

        // The flair is only known after the post is shown.
        FakeLink link = new FakeLink("late1", "gaming", null, null, "Discussion");
        List<?> links = List.of(link, "other");
        assertSame(links, FlairFiltersPatch.filterLinks(links));
    }
}
