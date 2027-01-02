/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7436
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.returnyoutubedislike;

import org.junit.Test;
import static org.junit.Assert.*;

public class ActionBarCountVisibilityTest {
    @Test public void hideRestoredDislikesPreservesLikes() {
        assertFalse(ActionBarCountVisibility.isHidden(true, false, true));
        assertTrue(ActionBarCountVisibility.isHidden(false, false, true));
    }

    @Test public void disabledPreservesBothCounts() {
        assertFalse(ActionBarCountVisibility.isHidden(true, false, false));
        assertFalse(ActionBarCountVisibility.isHidden(false, false, false));
    }

    @Test public void compactBarHidesLikesTooWideBarKeepsThem() {
        assertTrue(ActionBarCountVisibility.isCompactCountHidden(true, false));
        assertFalse(ActionBarCountVisibility.isCompactCountHidden(true, true));
        assertFalse(ActionBarCountVisibility.isCompactCountHidden(false, false));
    }

    @Test public void hideLikeCountRemainsIndependent() {
        assertTrue(ActionBarCountVisibility.isHidden(true, true, false));
        assertFalse(ActionBarCountVisibility.isHidden(false, true, false));
        assertTrue(ActionBarCountVisibility.isHidden(true, true, true));
        assertTrue(ActionBarCountVisibility.isHidden(false, true, true));
    }
}
