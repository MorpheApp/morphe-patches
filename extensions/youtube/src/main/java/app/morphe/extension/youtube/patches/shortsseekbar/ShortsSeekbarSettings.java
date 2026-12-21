/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.shortsseekbar;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;

import app.morphe.extension.youtube.settings.Settings;

/**
 * The settings of the Shorts seekbar position, edited with {@link SeekbarStudio}.
 * The values are kept here while the studio edits them, and saved with {@link #saveAll()}.
 */
public final class ShortsSeekbarSettings {

    public static final int POSITION_MAX = 100;
    public static final int SIDE_MARGIN_MAX_DP = 48;

    public static volatile boolean fullScreenShorts;
    /**
     * 0 keeps the seekbar where the app places it, 100 places it near the top of the screen.
     */
    public static volatile int yOffsetPercent;
    /**
     * The margin at both sides of the seekbar, or 0 to keep the margin of the app.
     */
    public static volatile int sideMarginDp;

    static {
        load();
    }

    private ShortsSeekbarSettings() {
    }

    private static void load() {
        fullScreenShorts = Settings.SHORTS_SEEKBAR_FULL_SCREEN.get();
        yOffsetPercent = clamp(Settings.SHORTS_SEEKBAR_POSITION.get(), 0, POSITION_MAX);
        sideMarginDp = clamp(Settings.SHORTS_SEEKBAR_SIDE_MARGIN.get(), 0, SIDE_MARGIN_MAX_DP);
    }

    public static void saveAll() {
        Settings.SHORTS_SEEKBAR_FULL_SCREEN.save(fullScreenShorts);
        Settings.SHORTS_SEEKBAR_POSITION.save(yOffsetPercent);
        Settings.SHORTS_SEEKBAR_SIDE_MARGIN.save(sideMarginDp);
    }

    public static void resetDefaults() {
        Settings.SHORTS_SEEKBAR_FULL_SCREEN.resetToDefault();
        Settings.SHORTS_SEEKBAR_POSITION.resetToDefault();
        Settings.SHORTS_SEEKBAR_SIDE_MARGIN.resetToDefault();
        load();
        ShortsSeekbarPositionPatch.refreshShortsSeekbar();
    }

    /**
     * @return If the seekbar is moved or its margins are changed.
     */
    public static boolean isSeekbarChanged() {
        return yOffsetPercent > 0 || sideMarginDp > 0;
    }

    /**
     * @return About how far the seekbar can be moved up, in dp.
     */
    public static int estimateMaxLiftDp(Context context) {
        float density = context.getResources().getDisplayMetrics().density;
        float heightDp = context.getResources().getDisplayMetrics().heightPixels / Math.max(0.5f, density);
        return Math.max(300, Math.round(heightDp - 96f));
    }

    public static int currentOffsetDp(Context context) {
        return Math.round(estimateMaxLiftDp(context) * (yOffsetPercent / 100f));
    }

    public static String buildSummary() {
        return yOffsetPercent == 0
                ? str("morphe_shorts_seekbar_position_summary_default")
                : str("morphe_shorts_seekbar_position_summary_height", yOffsetPercent);
    }

    static int clamp(int val, int min, int max) {
        return Math.max(min, Math.min(max, val));
    }
}
