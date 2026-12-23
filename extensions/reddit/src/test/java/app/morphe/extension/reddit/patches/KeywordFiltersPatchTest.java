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

import app.morphe.extension.reddit.patches.KeywordFiltersPatch.FeedElement;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.TestEnvironment;

public class KeywordFiltersPatchTest {

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    @After
    public void resetSettings() {
        Settings.KEYWORD_FILTERS.resetToDefault();
    }

    private static FeedElement post(String id) {
        return () -> id;
    }

    @Test
    public void feedIsNotChangedWithoutFilters() {
        FeedElement post = post("off1");
        KeywordFiltersPatch.setTitle(post, "spoiler");
        List<?> feed = List.of(post, "header");
        assertSame(feed, KeywordFiltersPatch.filterFeedElements(feed));
    }

    @Test
    public void everyTextOfAPostIsFiltered() {
        Settings.KEYWORD_FILTERS.save("spoiler");
        FeedElement title = post("text1");
        FeedElement translatedTitle = post("text2");
        FeedElement preview = post("text3");
        FeedElement translatedPreview = post("text4");
        FeedElement richText = post("text5");
        FeedElement link = post("text6");
        FeedElement other = post("text7");
        FeedElement unknown = post("text8");

        KeywordFiltersPatch.setTitle(title, "A spoiler");
        KeywordFiltersPatch.setTranslatedTitle(translatedTitle, "A spoiler");
        KeywordFiltersPatch.setPreviewText(preview, "A spoiler");
        KeywordFiltersPatch.setTranslatedPreviewText(translatedPreview, "A spoiler");
        KeywordFiltersPatch.setRichText(richText,
                "{\"document\":[{\"e\":\"par\",\"c\":[{\"e\":\"text\",\"t\":\"A spoi\"},{\"t\":\"ler\"}]}]}");
        KeywordFiltersPatch.setLink(new FakeLink("text6", "movies", "Title", "A spoiler", null));
        KeywordFiltersPatch.setTitle(other, "A title");

        // Elements that are not a post stay.
        assertEquals(List.of("header", other, unknown), KeywordFiltersPatch.filterFeedElements(List.of("header",
                title, translatedTitle, preview, translatedPreview, richText, link, other, unknown)));
    }

    @Test
    public void onlyTheVisibleRichTextIsFiltered() {
        Settings.KEYWORD_FILTERS.save("^https\ndocument\n^cell$");
        FeedElement link = post("rich1");
        FeedElement table = post("rich2");
        KeywordFiltersPatch.setRichText(link,
                "{\"document\":[{\"e\":\"link\",\"u\":\"https://example.com\",\"t\":\"text\"}]}");
        KeywordFiltersPatch.setRichText(table,
                "{\"document\":[{\"e\":\"table\",\"h\":[],\"rows\":[{\"c\":[{\"t\":\"cell\"}]}]}]}");
        assertEquals(List.of(link), KeywordFiltersPatch.filterFeedElements(List.of(link, table)));
    }

    @Test
    public void editedTextReplacesTheOldText() {
        Settings.KEYWORD_FILTERS.save("spoiler");
        FeedElement post = post("edit1");
        KeywordFiltersPatch.setPreviewText(post, "A spoiler");
        KeywordFiltersPatch.setPreviewText(post, null);
        assertEquals(List.of(), KeywordFiltersPatch.filterFeedElements(List.of(post)));

        KeywordFiltersPatch.setPreviewText(post, "");
        assertEquals(List.of(post), KeywordFiltersPatch.filterFeedElements(List.of(post)));
    }

    @Test
    public void linksOfOldFeedsAreFiltered() {
        Settings.KEYWORD_FILTERS.save("spoiler");
        FakeLink title = new FakeLink("link1", "movies", "A spoiler", "", null);
        FakeLink text = new FakeLink("link2", "movies", "Title", "A spoiler", null);
        FakeLink other = new FakeLink("link3", "movies", "Title", null, null);
        assertEquals(List.of(other), KeywordFiltersPatch.filterLinks(List.of(title, text, other)));

        List<?> openedPost = List.of(title);
        assertSame("A post that is opened is always shown",
                openedPost, KeywordFiltersPatch.filterLinks(openedPost));
    }

    @Test
    public void postShownInTheFeedCanBeOpened() {
        Settings.KEYWORD_FILTERS.save("spoiler");
        FeedElement post = post("shown1");
        assertEquals(List.of(post), KeywordFiltersPatch.filterFeedElements(List.of(post)));

        List<?> links = List.of(new FakeLink("shown1", "movies", "A spoiler", "", null), "other");
        assertSame(links, KeywordFiltersPatch.filterLinks(links));
    }
}
