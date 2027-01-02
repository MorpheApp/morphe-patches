package app.morphe.extension.youtube.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

import app.morphe.extension.youtube.patches.MoveChapterTitlePatch.ActionSpan;

import app.morphe.extension.youtube.patches.MoveChapterTitlePatch.LandscapePosition;
import app.morphe.extension.youtube.patches.MoveChapterTitlePatch.Placement;

public class MoveChapterTitlePatchTest {
    @Test
    public void disabledKeepsOriginalPositionInBothOrientations() {
        for (LandscapePosition position : LandscapePosition.values()) {
            assertEquals(Placement.ORIGINAL, MoveChapterTitlePatch.placement(false, false, position, false));
            assertEquals(Placement.ORIGINAL, MoveChapterTitlePatch.placement(false, true, position, false));
        }
    }

    @Test
    public void portraitAlwaysMovesAboveTimeWhenEnabled() {
        for (LandscapePosition position : LandscapePosition.values()) {
            assertEquals(Placement.ABOVE, MoveChapterTitlePatch.placement(true, false, position, false));
        }
    }

    @Test
    public void landscapeRespectsSelectedPosition() {
        assertEquals(Placement.ORIGINAL, MoveChapterTitlePatch.placement(true, true, LandscapePosition.PORTRAIT_ONLY, false));
        assertEquals(Placement.ABOVE, MoveChapterTitlePatch.placement(true, true, LandscapePosition.ABOVE_TIME, false));
        assertEquals(Placement.ACTIONS, MoveChapterTitlePatch.placement(true, true, LandscapePosition.BESIDE_ACTIONS, false));
    }

    @Test
    public void swapOnlyAppliesToEnabledLandscapeQuickActions() {
        assertEquals(Placement.SWAP, MoveChapterTitlePatch.placement(true, true,
                LandscapePosition.BESIDE_ACTIONS, true));
        assertEquals(Placement.ABOVE, MoveChapterTitlePatch.placement(true, false,
                LandscapePosition.BESIDE_ACTIONS, true));
        assertEquals(Placement.ORIGINAL, MoveChapterTitlePatch.placement(false, true,
                LandscapePosition.BESIDE_ACTIONS, true));
        assertEquals(Placement.ORIGINAL, MoveChapterTitlePatch.placement(true, true,
                LandscapePosition.PORTRAIT_ONLY, true));
        assertEquals(Placement.ABOVE, MoveChapterTitlePatch.placement(true, true,
                LandscapePosition.ABOVE_TIME, true));
    }

    @Test
    public void swapProtectsTimestampWithoutAddingSpaceWhenAlreadySeparated() {
        assertEquals(8, MoveChapterTitlePatch.timestampInset(87, 79));
        assertEquals(0, MoveChapterTitlePatch.timestampInset(87, 87));
        assertEquals(0, MoveChapterTitlePatch.timestampInset(87, 95));
    }

    @Test
    public void besideActionsUsesEntireFreedSpaceWhenMoreVideosIsHidden() {
        List<ActionSpan> buttons = List.of(new ActionSpan(0, 80), new ActionSpan(88, 160),
                new ActionSpan(168, 240), new ActionSpan(248, 320));
        assertEquals(new ActionSpan(328, 800), MoveChapterTitlePatch.actionGap(800, 8, 96, buttons));
    }

    @Test
    public void besideActionsStopsBeforeTrailingMoreVideos() {
        assertEquals(new ActionSpan(328, 632), MoveChapterTitlePatch.actionGap(800, 8, 96,
                List.of(new ActionSpan(640, 800), new ActionSpan(0, 320))));
    }

    @Test
    public void besideActionsReservesFullClickableBoundsFromLivePlayer() {
        // Limrun 1616x720: row x=94, overflow ends x=705, More videos starts x=1211.
        // Reserving only their smaller child images would overlap both hit areas.
        List<ActionSpan> controls = List.of(
                new ActionSpan(21, 611), new ActionSpan(1117, 1407));
        ActionSpan span = MoveChapterTitlePatch.actionGap(1428, 14, 96, controls);
        assertEquals(new ActionSpan(625, 1103), span);
        assertTrue(span.start() + 94 > 705);
        assertTrue(span.end() + 94 < 1211);
    }

    @Test
    public void besideActionsRejectsOpaqueCrowdedOrEmptyRows() {
        assertEquals(null, MoveChapterTitlePatch.actionGap(800, 8, 96, List.of()));
        assertEquals(null, MoveChapterTitlePatch.actionGap(800, 8, 96,
                List.of(new ActionSpan(0, 800))));
        assertEquals(null, MoveChapterTitlePatch.actionGap(400, 8, 96,
                List.of(new ActionSpan(0, 320))));
    }

    @Test
    public void besideActionsAccountsForOverlappingAndClippedControls() {
        assertEquals(new ActionSpan(328, 800), MoveChapterTitlePatch.actionGap(800, 8, 96,
                List.of(new ActionSpan(100, 320), new ActionSpan(-20, 200),
                        new ActionSpan(810, 860))));
    }

    @Test
    public void swapRequiresThreeQuartersOfTheActionsWidth() {
        assertTrue(MoveChapterTitlePatch.fitsActions(1412, 1412));
        assertTrue(MoveChapterTitlePatch.fitsActions(1059, 1412));
        assertFalse(MoveChapterTitlePatch.fitsActions(1058, 1412));
        assertFalse(MoveChapterTitlePatch.fitsActions(-20, 1412));
    }

    @Test
    public void captionIsRaisedOnlyIfItOverlapsTheTitle() {
        assertEquals(-78, MoveChapterTitlePatch.captionOffset(675, 767, 689, 759));
        assertEquals(0, MoveChapterTitlePatch.captionOffset(597, 689, 689, 759));
        assertEquals(0, MoveChapterTitlePatch.captionOffset(907, 999, 689, 759));
        assertEquals(0, MoveChapterTitlePatch.captionOffset(20, 112, 689, 759));
    }

    @Test
    public void adaptiveSizeChoosesLargestFittingSize() {
        assertEquals(28, MoveChapterTitlePatch.largestFittingTextSize(14, 50, size -> size <= 28));
        assertEquals(50, MoveChapterTitlePatch.largestFittingTextSize(14, 50, size -> true));
    }

    @Test
    public void adaptiveSizeNeverShrinksNativeText() {
        assertEquals(14, MoveChapterTitlePatch.largestFittingTextSize(14, 50, size -> false));
        assertEquals(14, MoveChapterTitlePatch.largestFittingTextSize(14, 10, size -> true));
    }

    @Test
    public void adaptiveSizeReclaimsExtraSpaceWhenMoreVideosIsHidden() {
        ActionSpan visible = MoveChapterTitlePatch.actionGap(800, 8, 96,
                List.of(new ActionSpan(0, 320), new ActionSpan(640, 800)));
        ActionSpan hidden = MoveChapterTitlePatch.actionGap(800, 8, 96,
                List.of(new ActionSpan(0, 320)));
        int visibleSize = MoveChapterTitlePatch.largestFittingTextSize(14, 48,
                size -> size * 12 <= visible.end() - visible.start());
        int hiddenSize = MoveChapterTitlePatch.largestFittingTextSize(14, 48,
                size -> size * 12 <= hidden.end() - hidden.start());
        assertTrue(hiddenSize > visibleSize);
    }

    @Test
    public void modernLayoutAlignsWithTimestampLeftMargin() {
        MoveChapterTitlePatch.LayoutConfig config = MoveChapterTitlePatch.computeLayoutConfig(
                true, 48, 40, 24, 32, 16, 4
        );

        assertEquals(48, config.horizontalMargin);
        assertEquals(16, config.bottomMargin);
        assertEquals(0, config.chapterBottomPadding);
        assertFalse(config.clearLeadingDrawable);
    }

    @Test
    public void modernLayoutFallsBackToMarginStartThenDefault() {
        MoveChapterTitlePatch.LayoutConfig fromStart = MoveChapterTitlePatch.computeLayoutConfig(
                true, 0, 44, 24, 32, 16, 4
        );
        assertEquals(44, fromStart.horizontalMargin);

        MoveChapterTitlePatch.LayoutConfig fromDefault = MoveChapterTitlePatch.computeLayoutConfig(
                true, 0, 0, 24, 32, 16, 4
        );
        assertEquals(32, fromDefault.horizontalMargin);
        assertEquals(16, fromDefault.bottomMargin);
        assertFalse(fromDefault.clearLeadingDrawable);
    }

    @Test
    public void classicLayoutUsesTimestampPaddingAndClearsLeadingDot() {
        MoveChapterTitlePatch.LayoutConfig config = MoveChapterTitlePatch.computeLayoutConfig(
                false, 0, 0, 42, 32, 16, 4
        );

        assertEquals(42, config.horizontalMargin);
        assertEquals(0, config.bottomMargin);
        assertEquals(4, config.chapterBottomPadding);
        assertTrue(config.clearLeadingDrawable);
    }

    @Test
    public void classicLayoutFallsBackToDefaultMarginWhenPaddingUnset() {
        MoveChapterTitlePatch.LayoutConfig config = MoveChapterTitlePatch.computeLayoutConfig(
                false, 0, 0, 0, 32, 16, 4
        );

        assertEquals(32, config.horizontalMargin);
        assertEquals(0, config.bottomMargin);
        assertEquals(4, config.chapterBottomPadding);
        assertTrue(config.clearLeadingDrawable);
    }

    @Test
    public void matchChapterHeightToLeadingActions() {
        assertEquals(new ActionSpan(10, 50), MoveChapterTitlePatch.chapterHeight(64, false, 330,
                List.of(new ActionSpan(0, 150), new ActionSpan(160, 320), new ActionSpan(650, 800)),
                List.of(new ActionSpan(12, 48), new ActionSpan(10, 50), new ActionSpan(0, 64))));
    }

    @Test
    public void maximizeChapterHeightUsesFullRow() {
        assertEquals(new ActionSpan(0, 64), MoveChapterTitlePatch.chapterHeight(64, true, 330,
                List.of(new ActionSpan(0, 320)), List.of(new ActionSpan(10, 50))));
    }

    @Test
    public void matchedChapterHeightClipsToNativeRow() {
        assertEquals(new ActionSpan(0, 64), MoveChapterTitlePatch.chapterHeight(64, false, 330,
                List.of(new ActionSpan(0, 150), new ActionSpan(160, 320)),
                List.of(new ActionSpan(-10, 40), new ActionSpan(30, 70))));
    }

    @Test
    public void unknownChapterHeightUsesNativeRow() {
        assertEquals(new ActionSpan(0, 64), MoveChapterTitlePatch.chapterHeight(64, false, 330,
                List.of(new ActionSpan(0, 320)), List.of(new ActionSpan(70, 90))));
        assertEquals(new ActionSpan(0, 64), MoveChapterTitlePatch.chapterHeight(64, false, 330,
                List.of(new ActionSpan(0, 320)), List.of()));
    }

    @Test
    public void maximizingHeightAllowsLargerAdaptiveText() {
        List<ActionSpan> controls = List.of(new ActionSpan(0, 320));
        List<ActionSpan> bounds = List.of(new ActionSpan(10, 50));
        ActionSpan matched = MoveChapterTitlePatch.chapterHeight(64, false, 330, controls, bounds);
        ActionSpan full = MoveChapterTitlePatch.chapterHeight(64, true, 330, controls, bounds);
        int matchedSize = MoveChapterTitlePatch.largestFittingTextSize(14, matched.end() - matched.start(), size -> true);
        int fullSize = MoveChapterTitlePatch.largestFittingTextSize(14, full.end() - full.start(), size -> true);
        assertEquals(40, matchedSize);
        assertEquals(64, fullSize);
        assertTrue(fullSize > matchedSize);
    }

    @Test
    public void portraitOnlyPreservesLandscapePivot() {
        for (LandscapePosition position : LandscapePosition.values()) {
            assertTrue(MoveChapterTitlePatch.landscapePivot(true, false, position));
            assertFalse(MoveChapterTitlePatch.landscapePivot(false, true, position));
            assertEquals(position == LandscapePosition.PORTRAIT_ONLY,
                    MoveChapterTitlePatch.landscapePivot(true, true, position));
        }
    }

    @Test
    public void restoreOnlyOurCaptionTranslation() {
        assertEquals(8.5f, MoveChapterTitlePatch.restoredTranslation(-31.5f, 8.5f, -40), 0f);
        assertEquals(12f, MoveChapterTitlePatch.restoredTranslation(12f, 8.5f, -40), 0f);
    }

    @Test
    public void raisingCaptionsClearsNewOverlapsInEitherOrder() {
        assertEquals(-100, MoveChapterTitlePatch.groupOffset(new int[]{770, 790, 650, 730}, 4, 690, 760));
        assertEquals(-100, MoveChapterTitlePatch.groupOffset(new int[]{650, 730, 770, 790}, 4, 690, 760));
        assertEquals(0, MoveChapterTitlePatch.groupOffset(new int[]{770, 790, 650, 730}, 2, 690, 760));
    }

    @Test
    public void swappedActionsTrackChangesWithoutLearningCompressedWidths() {
        assertEquals(400, MoveChapterTitlePatch.requiredWidth(300, 400, 420));
        assertEquals(250, MoveChapterTitlePatch.requiredWidth(400, 250, 420));
        assertEquals(400, MoveChapterTitlePatch.requiredWidth(400, 300, 300));
        assertEquals(400, MoveChapterTitlePatch.requiredWidth(400, 0, 420));
    }
}

