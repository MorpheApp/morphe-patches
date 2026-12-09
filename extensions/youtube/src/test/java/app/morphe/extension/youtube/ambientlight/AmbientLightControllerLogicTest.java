/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6085
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.ambientlight;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import app.morphe.extension.youtube.ambientlight.AmbientLightController.AmbientPlacement;
import app.morphe.extension.youtube.shared.PlayerType;

public class AmbientLightControllerLogicTest {
    private static final int DARK_APP_PAGE = AmbientLightMath.APP_DARK_PAGE_COLOR;
    private static final int LIGHT_APP_PAGE = AmbientLightMath.APP_LIGHT_PAGE_COLOR;

    @Test
    public void placementEverywhereAllowsWatchFullscreenAndSlidesOnly() {
        for (PlayerType type : PlayerType.values()) {
            boolean expected = type == PlayerType.WATCH_WHILE_MAXIMIZED
                    || type == PlayerType.WATCH_WHILE_FULLSCREEN
                    || type == PlayerType.WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN
                    || type == PlayerType.WATCH_WHILE_SLIDING_MINIMIZED_MAXIMIZED;
            assertEquals("EVERYWHERE inactive " + type, expected,
                    AmbientLightPolicy.allowsPlacement(AmbientPlacement.EVERYWHERE, type, false));
            assertEquals("EVERYWHERE active " + type, expected,
                    AmbientLightPolicy.allowsPlacement(AmbientPlacement.EVERYWHERE, type, true));
        }
    }

    @Test
    public void placementWatchPageOnlyBlocksFullscreenAndFullscreenEntrySlide() {
        assertTrue(AmbientLightPolicy.allowsPlacement(AmbientPlacement.WATCH_PAGE_ONLY, PlayerType.WATCH_WHILE_MAXIMIZED, false));
        assertTrue(AmbientLightPolicy.allowsPlacement(AmbientPlacement.WATCH_PAGE_ONLY, PlayerType.WATCH_WHILE_SLIDING_MINIMIZED_MAXIMIZED, false));
        // Pulling down from fullscreen while inactive stays off until portrait settles.
        assertFalse(AmbientLightPolicy.allowsPlacement(AmbientPlacement.WATCH_PAGE_ONLY, PlayerType.WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN, false));
        // Leaving portrait while active keeps fading smoothly.
        assertTrue(AmbientLightPolicy.allowsPlacement(AmbientPlacement.WATCH_PAGE_ONLY, PlayerType.WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN, true));
        assertFalse(AmbientLightPolicy.allowsPlacement(AmbientPlacement.WATCH_PAGE_ONLY, PlayerType.WATCH_WHILE_FULLSCREEN, true));
    }

    @Test
    public void placementFullscreenOnlyBlocksWatchPageAndMiniplayerSlide() {
        assertFalse(AmbientLightPolicy.allowsPlacement(AmbientPlacement.FULLSCREEN_ONLY, PlayerType.WATCH_WHILE_MAXIMIZED, false));
        assertFalse(AmbientLightPolicy.allowsPlacement(AmbientPlacement.FULLSCREEN_ONLY, PlayerType.WATCH_WHILE_SLIDING_MINIMIZED_MAXIMIZED, false));
        assertFalse(AmbientLightPolicy.allowsPlacement(AmbientPlacement.FULLSCREEN_ONLY, PlayerType.WATCH_WHILE_SLIDING_MINIMIZED_MAXIMIZED, true));
        // Entering fullscreen from portrait waits until fullscreen is settled.
        assertFalse(AmbientLightPolicy.allowsPlacement(AmbientPlacement.FULLSCREEN_ONLY, PlayerType.WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN, false));
        // Leaving fullscreen while active stays active until transition finishes.
        assertTrue(AmbientLightPolicy.allowsPlacement(AmbientPlacement.FULLSCREEN_ONLY, PlayerType.WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN, true));
        assertTrue(AmbientLightPolicy.allowsPlacement(AmbientPlacement.FULLSCREEN_ONLY, PlayerType.WATCH_WHILE_FULLSCREEN, false));
    }

    @Test
    public void entryFadeFollowsMonotonicSymmetricSmoothstepCurve() {
        assertEquals(0, AmbientLightPolicy.entryFadeAlpha(-10));
        assertEquals(0, AmbientLightPolicy.entryFadeAlpha(0));
        long dur = AmbientLightPolicy.ENTRY_FADE_DURATION_MS;
        int prev = 0;
        for (long t = 0; t <= dur; t += 16) {
            int cur = AmbientLightPolicy.entryFadeAlpha(t);
            assertTrue("Non-monotonic at " + t, cur >= prev);
            assertEquals("Symmetry at " + t, 256, cur + AmbientLightPolicy.entryFadeAlpha(dur - t), 1);
            prev = cur;
        }
        assertEquals(128, AmbientLightPolicy.entryFadeAlpha(dur / 2));
        assertEquals(256, AmbientLightPolicy.entryFadeAlpha(dur));
        assertEquals(256, AmbientLightPolicy.entryFadeAlpha(dur + 500));
    }

    @Test
    public void shownStrengthCombinesRestScrollDimAndEntryFadeCleanly() {
        assertEquals(0, AmbientLightPolicy.computeShownStrength(128, 256, 0));
        assertEquals(0, AmbientLightPolicy.computeShownStrength(256, 64, 0));

        assertEquals(128, AmbientLightPolicy.computeShownStrength(128, 256, 256));
        assertEquals(64, AmbientLightPolicy.computeShownStrength(128, 64, 256));
        assertEquals(32, AmbientLightPolicy.computeShownStrength(32, 64, 256));

        assertEquals(64, AmbientLightPolicy.computeShownStrength(128, 256, 128));
        assertEquals(32, AmbientLightPolicy.computeShownStrength(128, 64, 128));
    }

    @Test
    public void regression5470AndPageColorShadowingInLithoColorResolution() {
        int maxBtnW = 486, maxBtnH = 192;
        int darkBlueTheme = 0xFF001029;

        // 1. Wide vivid banners (red subscribe banner, blue info box) MUST keep their opaque color
        // (regression guard against local pageColor variable shadowing watchPageColor!).
        assertEquals(AmbientLightPolicy.LITHO_KEEP_ORIGINAL,
                AmbientLightPolicy.classifyLithoDrawable(0xFFFF0000, 1080, 300, maxBtnW, maxBtnH, true, darkBlueTheme, DARK_APP_PAGE));
        assertEquals(0xFFFF0000,
                AmbientLightPolicy.resolveLithoColor(0xFFFF0000, 1080, 300, maxBtnW, maxBtnH, true, darkBlueTheme, DARK_APP_PAGE));

        // 2. Raised card surface of the colored theme (#5470 / #5496) becomes a translucent veil, NOT 0.
        int raisedBlueCard = 0xFF0E1E37;
        assertEquals(AmbientLightPolicy.LITHO_APPLY_SEE_THROUGH,
                AmbientLightPolicy.classifyLithoDrawable(raisedBlueCard, 1080, 300, maxBtnW, maxBtnH, true, darkBlueTheme, DARK_APP_PAGE));
        int veil = AmbientLightPolicy.resolveLithoColor(raisedBlueCard, 1080, 300, maxBtnW, maxBtnH, true, darkBlueTheme, DARK_APP_PAGE);
        assertTrue((veil >>> 24) > 0 && (veil >>> 24) < 0xFF);
        assertEquals(0xFFFFFF, veil & 0xFFFFFF);

        // 3. Pure-black AMOLED theme (#FF000000, commit f1487375d) preserves 1 LSB (0x00000001 != 0).
        int blackThemeOut = AmbientLightPolicy.resolveLithoColor(
                0xFF000000, 1080, 300, maxBtnW, maxBtnH, true, 0xFF000000, DARK_APP_PAGE);
        assertEquals(0x00000001, blackThemeOut);

        // 4. Small button keeps original page color; unmounted/other-window drawable defers as pending.
        assertEquals(AmbientLightPolicy.LITHO_KEEP_ORIGINAL,
                AmbientLightPolicy.classifyLithoDrawable(DARK_APP_PAGE, 200, 100, maxBtnW, maxBtnH, true, DARK_APP_PAGE, DARK_APP_PAGE));
        assertEquals(AmbientLightPolicy.LITHO_DEFER_PENDING,
                AmbientLightPolicy.classifyLithoDrawable(DARK_APP_PAGE, 1080, 300, maxBtnW, maxBtnH, false, DARK_APP_PAGE, DARK_APP_PAGE));
        assertEquals(DARK_APP_PAGE,
                AmbientLightPolicy.resolveLithoColor(DARK_APP_PAGE, 1080, 300, maxBtnW, maxBtnH, false, DARK_APP_PAGE, DARK_APP_PAGE));
    }

    @Test
    public void regression6036ZoomedVideoWithFullscreenPanelDetectionAndSide() {
        int[] player = {0, 0, 2400, 1080};
        int[] zoomedVideo = {0, -180, 2400, 1260};
        int[] rightPanel = {1560, 0, 2400, 1080};
        int[] leftRtlPanel = {0, 0, 840, 1080};

        assertTrue(AmbientLightPolicy.isValidPlayerPanel(rightPanel, 0, 0, 2400, 1080));
        assertTrue(AmbientLightPolicy.isPanelOverVideo(rightPanel, zoomedVideo));
        assertTrue(AmbientLightPolicy.isPanelAtEnd(rightPanel, player));
        assertFalse(AmbientLightPolicy.isPanelAtEnd(leftRtlPanel, player));
    }

    @Test
    public void pageScanSchedulerBacksOffOnStaticPlaybackAndReactsToDirtyEvents() {
        AmbientLightPolicy.PageScanScheduler scheduler = new AmbientLightPolicy.PageScanScheduler();
        // Cold start always scans immediately.
        assertTrue(scheduler.shouldScan(100L, false));
        scheduler.onScanCompleted(100L, true);
        assertEquals(2_000L, scheduler.currentIdleIntervalMs());

        // Static playback without layout dirty backs off exponentially: 2s -> 4s -> 8s -> 16s cap.
        assertFalse(scheduler.shouldScan(1_500L, false));
        assertTrue(scheduler.shouldScan(2_100L, false));
        scheduler.onScanCompleted(2_100L, false);
        assertEquals(4_000L, scheduler.currentIdleIntervalMs());

        assertFalse(scheduler.shouldScan(5_000L, false));
        assertTrue(scheduler.shouldScan(6_100L, false));
        scheduler.onScanCompleted(6_100L, false);
        assertEquals(8_000L, scheduler.currentIdleIntervalMs());

        scheduler.onScanCompleted(14_100L, false);
        assertEquals(16_000L, scheduler.currentIdleIntervalMs());
        scheduler.onScanCompleted(30_100L, false);
        assertEquals(16_000L, scheduler.currentIdleIntervalMs());

        // Layout dirty throttles at 1,000ms during scroll churn, while urgent/forceImmediate fires at 0ms.
        scheduler.markLayoutDirty();
        assertFalse(scheduler.shouldScan(30_600L, false));
        assertTrue(scheduler.shouldScan(31_100L, false));
        scheduler.onScanCompleted(31_100L, true);
        assertEquals(2_000L, scheduler.currentIdleIntervalMs());

        assertTrue(scheduler.shouldScan(31_150L, true));
        scheduler.onScanCompleted(31_150L, false);
        scheduler.markUrgentDirty();
        assertTrue(scheduler.shouldScan(31_160L, false));
    }

    @Test
    public void identitySnapshotTracksSteadyRecycledAndShrinkingListChildrenWithReferenceIdentity() {
        // Equal-valued Strings with distinct object references MUST be distinguished by ==, not equals().
        String a = new String("row");
        String b = new String("row");
        String c = new String("row");
        String d = new String("row");
        assertEquals(a, b);
        assertNotSame(a, b);

        AmbientLightPolicy.IdentitySnapshot<String> snap = new AmbientLightPolicy.IdentitySnapshot<>();

        // Frame 1: initial items a, b, c are all new.
        snap.beginFrame();
        assertTrue(snap.recordAndCheckIsNew(a));
        assertTrue(snap.recordAndCheckIsNew(b));
        assertTrue(snap.recordAndCheckIsNew(c));
        snap.endFrame();

        // Frame 2: steady order a, b, c -> none new (O(1) slot fast path).
        snap.beginFrame();
        assertFalse(snap.recordAndCheckIsNew(a));
        assertFalse(snap.recordAndCheckIsNew(b));
        assertFalse(snap.recordAndCheckIsNew(c));
        snap.endFrame();

        // Frame 3: scrolled window b, c, d -> b and c recognized in hash table, only d is new.
        snap.beginFrame();
        assertFalse(snap.recordAndCheckIsNew(b));
        assertFalse(snap.recordAndCheckIsNew(c));
        assertTrue(snap.recordAndCheckIsNew(d));
        snap.endFrame();

        // Frame 4: clear() resets all state.
        snap.clear();
        snap.beginFrame();
        assertTrue(snap.recordAndCheckIsNew(b));
        snap.endFrame();
    }
}
