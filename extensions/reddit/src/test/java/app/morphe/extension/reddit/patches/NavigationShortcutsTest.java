/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.BeforeClass;
import org.junit.Test;

import app.morphe.extension.shared.TestEnvironment;

public class NavigationShortcutsTest {

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    @Test
    public void subredditHasNoPrefix() {
        assertEquals("aww", NavigationShortcuts.normalizeSubreddit("aww"));
        assertEquals("aww", NavigationShortcuts.normalizeSubreddit(" r/aww "));
        assertEquals("Ask_Reddit2", NavigationShortcuts.normalizeSubreddit("/R/Ask_Reddit2"));
    }

    @Test
    public void invalidSubreddits() {
        assertNull(NavigationShortcuts.normalizeSubreddit(null));
        assertNull(NavigationShortcuts.normalizeSubreddit(""));
        assertNull(NavigationShortcuts.normalizeSubreddit("r/a"));
        assertNull(NavigationShortcuts.normalizeSubreddit("r/two words"));
        assertNull(NavigationShortcuts.normalizeSubreddit("r/" + "a".repeat(22)));
        assertNull(NavigationShortcuts.normalizeSubreddit("u/someone"));
    }
}
