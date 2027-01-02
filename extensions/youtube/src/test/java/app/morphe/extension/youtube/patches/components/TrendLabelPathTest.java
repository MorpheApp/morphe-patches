/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7440
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.components;

import org.junit.Test;
import static org.junit.Assert.*;

public class TrendLabelPathTest {
    private static final String PREFIX =
            "reel_player_overlay.e|reel_metapanel.e|reel_carousel.e|";

    @Test public void hidesNewLabelButton() {
        assertTrue(TrendLabelPath.isTrendLabel(PREFIX + "button_inner.e$New"));
    }

    @Test public void hidesTrendingLabelButton() {
        assertTrue(TrendLabelPath.isTrendLabel(
                PREFIX + "button_inner.e$yt_outline_experimental_trending"));
    }

    @Test public void keepsOtherCarouselButtons() {
        assertFalse(TrendLabelPath.isTrendLabel(PREFIX + "button_inner.e$yt_outline_audio_"));
        assertFalse(TrendLabelPath.isTrendLabel(PREFIX + "button_inner.e$Newer"));
    }

    @Test public void keepsLabelsOutsideShortsHierarchy() {
        assertFalse(TrendLabelPath.isTrendLabel("some_shelf.e|button_inner.e$New"));
        assertTrue(TrendLabelPath.isTrendLabel(
                "reel_player_overlay.e|button_inner.e$New"));
        assertFalse(TrendLabelPath.isTrendLabel(null));
    }
}
