/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4415
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.shared;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import app.morphe.extension.youtube.shared.NavigationBar.NavigationButton;

/**
 * Tab identification must not depend solely on an enum invoke firing right before
 * the tab view is created: the 'You' tab never fires one, and the Subscriptions
 * button added by the classic layout takes the same no-enum creation path.
 * Regression test for MorpheApp/morphe-patches#6424.
 */
public class NavigationButtonResolveTabTest {

    @Test
    public void enumNameWinsOverViewSignals() {
        assertEquals(NavigationButton.SUBSCRIPTIONS,
                NavigationButton.resolveTab("PIVOT_SUBSCRIPTIONS", true, true));
        assertEquals(NavigationButton.HOME,
                NavigationButton.resolveTab("PIVOT_HOME", false, true));
        assertEquals(NavigationButton.LIBRARY,
                NavigationButton.resolveTab("PIVOT_LIBRARY", false, true));
    }

    @Test
    public void subscriptionsIconResolvesWithoutEnum() {
        assertEquals(NavigationButton.SUBSCRIPTIONS,
                NavigationButton.resolveTab(null, false, true));
        assertEquals(NavigationButton.SUBSCRIPTIONS,
                NavigationButton.resolveTab("UNKNOWN_ENUM_NAME", false, true));
    }

    @Test
    public void avatarThumbnailsResolveToLibraryWithoutEnum() {
        assertEquals(NavigationButton.LIBRARY,
                NavigationButton.resolveTab(null, true, false));
    }

    @Test
    public void subscriptionsIconWinsOverAvatarThumbnails() {
        assertEquals(NavigationButton.SUBSCRIPTIONS,
                NavigationButton.resolveTab(null, true, true));
    }

    @Test
    public void unknownTabStaysUnknownWithoutAnySignal() {
        assertNull(NavigationButton.resolveTab(null, false, false));
        assertNull(NavigationButton.resolveTab("UNKNOWN_ENUM_NAME", false, false));
        // The dummy Library name is a placeholder, not a real enum invoke result.
        assertNull(NavigationButton.resolveTab("YOU_LIBRARY_DUMMY_PLACEHOLDER_NAME", false, false));
    }
}
