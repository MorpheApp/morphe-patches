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
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

import app.morphe.extension.reddit.patches.PostDetailsPatch.FeedLinkRepository;
import app.morphe.extension.reddit.patches.PostDetailsPatch.LinkRepository;
import app.morphe.extension.reddit.patches.PostDetailsPatch.PostsCompletion;
import app.morphe.extension.reddit.patches.PostDetailsPatch.SuccessResult;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.TestEnvironment;

public class PostDetailsPatchTest {

    /**
     * Creates the links of the requested posts, and resumes the completion on another thread.
     */
    private static final class FakeRepository implements FeedLinkRepository, LinkRepository {
        final List<List<String>> requests = Collections.synchronizedList(new ArrayList<>());
        private final Consumer<String> createLink;
        private final Object result;

        FakeRepository(Consumer<String> createLink, Object result) {
            this.createLink = createLink;
            this.result = result;
        }

        @Override
        public LinkRepository patch_getLinkRepository() {
            return this;
        }

        @Override
        public Object patch_fetchPosts(List<String> postIds, PostsCompletion completion) {
            requests.add(List.copyOf(postIds));
            new Thread(() -> {
                postIds.forEach(createLink);
                completion.resumeWith(result);
            }).start();
            return null;
        }
    }

    private static final SuccessResult SUCCESS = new SuccessResult() {
    };

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    @After
    public void reset() {
        PostDetailsPatch.setFeedLinkRepository(null);
        Settings.KEYWORD_FILTERS.resetToDefault();
        Settings.FLAIR_FILTERS.resetToDefault();
    }

    @Test
    public void textThatTheFeedDoesNotShowHidesThePostAtOnce() {
        Settings.KEYWORD_FILTERS.save("spoiler");
        FakeRepository repository = new FakeRepository(id -> KeywordFiltersPatch.setLink(new FakeLink(
                id.substring(3), "movies", "Title", id.equals("t3_body1") ? "A spoiler" : "", null)), SUCCESS);
        PostDetailsPatch.setFeedLinkRepository(repository);

        KeywordFiltersPatch.FeedElement hidden = () -> "body1";
        KeywordFiltersPatch.FeedElement shown = () -> "body2";
        KeywordFiltersPatch.FeedElement notAPost = () -> "";
        List<?> feed = List.of(hidden, shown, notAPost);

        assertEquals(List.of(shown, notAPost), KeywordFiltersPatch.filterFeedElements(feed));
        KeywordFiltersPatch.filterFeedElements(feed);

        assertEquals("Posts are only requested once",
                List.of(List.of("t3_body1", "t3_body2")), repository.requests);
    }

    @Test
    public void flairOfAHomeFeedPostHidesThePostAtOnce() {
        Settings.FLAIR_FILTERS.save("gaming::Discussion");
        PostDetailsPatch.setFeedLinkRepository(new FakeRepository(id -> FlairFiltersPatch.setLinkFlair(
                new FakeLink(id.substring(3), "gaming", null, null, "Discussion")), SUCCESS));

        FlairFiltersPatch.FeedElement hidden = () -> "home1";
        assertEquals(List.of(), FlairFiltersPatch.filterFeedElements(null, List.of(hidden)));
    }

    @Test
    public void failedRequestIsNotRepeatedForTheSameFeedPage() {
        Settings.KEYWORD_FILTERS.save("spoiler");
        Settings.FLAIR_FILTERS.save("gaming::Discussion");
        FakeRepository repository = new FakeRepository(id -> { }, "No network connection");
        PostDetailsPatch.setFeedLinkRepository(repository);

        KeywordFiltersPatch.FeedElement keywordElement = () -> "failed1";
        FlairFiltersPatch.FeedElement flairElement = () -> "failed1";
        KeywordFiltersPatch.filterFeedElements(List.of(keywordElement));
        FlairFiltersPatch.filterFeedElements(null, List.of(flairElement));

        assertEquals(List.of(List.of("t3_failed1")), repository.requests);
    }

    @Test
    public void shownPostWithAFilteredFlairCanBeOpened() {
        Settings.FLAIR_FILTERS.save("gaming::Discussion");

        FlairFiltersPatch.FeedElement post = () -> "late1";
        assertEquals(List.of(post), FlairFiltersPatch.filterFeedElements(null, List.of(post)));

        // The flair is only known after the post is shown.
        FakeLink link = new FakeLink("late1", "gaming", null, null, "Discussion");
        List<?> links = List.of(link, "other");
        assertSame(links, FlairFiltersPatch.filterLinks(links));
    }
}
