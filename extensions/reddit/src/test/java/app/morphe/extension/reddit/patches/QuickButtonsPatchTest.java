/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7252
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.reddit.patches.QuickButtonsPatch.QuickButton;
import app.morphe.extension.reddit.patches.QuickButtonsPatch.ShareSheetClick;

public class QuickButtonsPatchTest {

    @Test
    public void shareSheetOnlyTakesClickOfItsPost() {
        ShareSheetClick first = new ShareSheetClick(QuickButton.DOWNLOAD, "t3_first");
        ShareSheetClick second = new ShareSheetClick(QuickButton.COPY_LINK, "second");
        List<ShareSheetClick> clicks = new ArrayList<>(List.of(first, second));

        assertNull(ShareSheetClick.take(clicks, null));
        assertNull(ShareSheetClick.take(clicks, "t3_other"));
        assertSame(second, ShareSheetClick.take(clicks, "t3_second"));
        assertNull(ShareSheetClick.take(clicks, "t3_second"));
        assertSame(first, ShareSheetClick.take(clicks, "t3_first"));
    }

    @Test
    public void clickOfUnknownPostIsTakenByAnyPost() {
        ShareSheetClick click = new ShareSheetClick(QuickButton.AWARD, null);
        List<ShareSheetClick> clicks = new ArrayList<>(List.of(click));

        assertNull(ShareSheetClick.take(clicks, null));
        assertSame(click, ShareSheetClick.take(clicks, "t3_any"));
    }
}
