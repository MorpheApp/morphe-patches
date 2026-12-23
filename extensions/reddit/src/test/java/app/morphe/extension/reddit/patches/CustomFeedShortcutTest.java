/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.After;
import org.junit.BeforeClass;
import org.junit.Test;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.TestEnvironment;

public class CustomFeedShortcutTest {

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    @After
    public void resetSettings() {
        Settings.NAVIGATION_BAR_CUSTOM_FEED.resetToDefault();
        Settings.NAVIGATION_BAR_CUSTOM_FEED_NAME.resetToDefault();
        Settings.CUSTOM_FEEDS_SIDEBAR_FEEDS.resetToDefault();
    }

    @Test
    public void pathsAndLinksAreNormalized() {
        String path = "user/Some-User/m/my_feed";
        assertEquals(path, CustomFeedShortcut.normalizePath("user/Some-User/m/my_feed"));
        assertEquals(path, CustomFeedShortcut.normalizePath(" /u/Some-User/m/my_feed/ "));
        assertEquals(path, CustomFeedShortcut.normalizePath("https://www.reddit.com/user/Some-User/m/my_feed/?share=1"));
        assertEquals(path, CustomFeedShortcut.normalizePath("old.reddit.com/u/Some-User/m/my_feed#top"));
        assertEquals("me/m/feed", CustomFeedShortcut.normalizePath("/ME/m/feed"));
    }

    @Test
    public void otherPathsAreNotACustomFeed() {
        assertNull(CustomFeedShortcut.normalizePath(null));
        assertNull(CustomFeedShortcut.normalizePath(""));
        assertNull(CustomFeedShortcut.normalizePath("r/aww"));
        assertNull(CustomFeedShortcut.normalizePath("user/ab/m/feed"));
        assertNull(CustomFeedShortcut.normalizePath("user/someone/m/"));
        assertNull(CustomFeedShortcut.normalizePath("https://example.com/user/someone/m/feed"));
    }

    @Test
    public void namesOfAPath() {
        assertEquals("feed", CustomFeedShortcut.nameFromPath("user/someone/m/feed"));
        assertEquals("u/someone/m/feed", CustomFeedShortcut.formatShortPath("user/someone/m/feed"));
        assertEquals("m/feed", CustomFeedShortcut.formatShortPath("me/m/feed"));
        assertEquals("reddit://reddit/me/m/feed", CustomFeedShortcut.getLink("me/m/feed"));
    }

    @Test
    public void chosenFeed() {
        CustomFeedShortcut.setChosen("/u/someone/m/feed", " My\tfeed\n");
        assertEquals("user/someone/m/feed", CustomFeedShortcut.getChosenPath());
        assertEquals("My feed", CustomFeedShortcut.getChosenName());

        CustomFeedShortcut.setChosen("me/m/feed", null);
        assertEquals("feed", CustomFeedShortcut.getChosenName());

        CustomFeedShortcut.setChosen("not a feed", "Name");
        assertNull(CustomFeedShortcut.getChosenPath());
        assertNull(CustomFeedShortcut.getChosenName());
    }

    @Test
    public void savedFeedsAreRead() {
        Settings.CUSTOM_FEEDS_SIDEBAR_FEEDS.save("me/m/one\tFirst\thttps://example.com/icon.png\n"
                + "not a feed\tName\nuser/someone/m/two");
        var feeds = CustomFeedShortcut.getSidebarFeeds();
        assertEquals(2, feeds.size());
        assertEquals("me/m/one", feeds.get(0).path);
        assertEquals("First", feeds.get(0).displayName);
        assertEquals("https://example.com/icon.png", feeds.get(0).iconUrl);
        assertEquals("two", feeds.get(1).displayName);
        assertNull(feeds.get(1).iconUrl);
    }
}
