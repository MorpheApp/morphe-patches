package app.morphe.extension.youtube.patches.liquidglass;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;

/**
 * Simple settings store and single Settings row opening {@link SeekbarStudio}.
 * Keeps only the default YouTube seekbar with full Y-axis placement on Shorts.
 */
@SuppressWarnings({"unused", "deprecation"})
public final class ShortsSeekbarSettings {

    private static final String PREFS_NAME = "morphe_prefs";

    public static final String KEY_SCREEN = "custom_shorts_seekbar_screen";
    public static final String KEY_EDGE_TO_EDGE = "custom_shorts_edge_to_edge";
    public static final String KEY_Y_OFFSET_DP = "custom_shorts_seekbar_y_offset_dp";
    public static final String KEY_Y_OFFSET_PCT = "custom_shorts_seekbar_y_offset_pct";
    public static final String KEY_SIDE_MARGIN_DP = "custom_shorts_seekbar_side_margin_dp";

    private static volatile boolean initialized;
    private static volatile Context appContext;
    private static volatile SharedPreferences prefs;

    public static volatile boolean edgeToEdgeShorts = true;
    /** 0 = normal bottom position, 100 = near top of screen (free Y-axis travel). */
    public static volatile int yOffsetPercent = 3;
    public static volatile int sideMarginDp = 16;

    private static int defaultPatchYOffsetDp = 24;

    private ShortsSeekbarSettings() {
    }

    public static void setDefaultPatchYOffsetDp(int offsetDp) {
        defaultPatchYOffsetDp = offsetDp;
    }

    public static int estimateMaxLiftDp(Context ctx) {
        if (ctx == null) {
            return 720;
        }
        float density = ctx.getResources().getDisplayMetrics().density;
        float heightDp = ctx.getResources().getDisplayMetrics().heightPixels / Math.max(0.5f, density);
        return Math.max(300, Math.round(heightDp - 96f));
    }

    public static int currentOffsetDp(Context ctx) {
        return Math.round(estimateMaxLiftDp(ctx) * (yOffsetPercent / 100f));
    }

    public static void ensureLoaded(Context context) {
        if (context == null) {
            return;
        }
        Context app = context.getApplicationContext();
        if (app != null) {
            appContext = app;
        }
        if (!initialized) {
            reload(context);
        }
    }

    public static void reload(Context context) {
        if (context == null) {
            return;
        }
        SharedPreferences sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs = sp;
        edgeToEdgeShorts = sp.getBoolean(KEY_EDGE_TO_EDGE, true);
        if (sp.contains(KEY_Y_OFFSET_PCT)) {
            yOffsetPercent = clamp(sp.getInt(KEY_Y_OFFSET_PCT, 3), 0, 100);
        } else {
            int legacyDp = sp.getInt(KEY_Y_OFFSET_DP, defaultPatchYOffsetDp);
            int maxDp = estimateMaxLiftDp(context);
            yOffsetPercent = clamp(Math.round((legacyDp * 100f) / Math.max(1, maxDp)), 0, 100);
        }
        sideMarginDp = clamp(sp.getInt(KEY_SIDE_MARGIN_DP, 16), 0, 48);
        initialized = true;
    }

    public static void saveAll() {
        SharedPreferences sp = prefs;
        if (sp == null) {
            return;
        }
        sp.edit()
                .putBoolean(KEY_EDGE_TO_EDGE, edgeToEdgeShorts)
                .putInt(KEY_Y_OFFSET_PCT, yOffsetPercent)
                .putInt(KEY_SIDE_MARGIN_DP, sideMarginDp)
                .apply();
    }

    public static void resetDefaults() {
        edgeToEdgeShorts = true;
        int maxDp = estimateMaxLiftDp(appContext);
        yOffsetPercent = clamp(Math.round((defaultPatchYOffsetDp * 100f) / Math.max(1, maxDp)), 0, 100);
        sideMarginDp = 16;
        saveAll();
        ShortsSeekbarPositionPatch.refreshShortsSeekbar();
    }

    public static boolean isAnyShortsNavigationBarHidden() {
        Context ctx = appContext;
        if (ctx == null) {
            return false;
        }
        SharedPreferences sp = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return sp.getBoolean("morphe_hide_shorts_navigation_bar", false)
                || sp.getBoolean("morphe_hide_navigation_bar", false);
    }

    

    public static String buildSummary() {
        return "Height " + yOffsetPercent + "% • Drag anywhere up or down (YouTube default bar)";
    }

    private static int clamp(int val, int min, int max) {
        return Math.max(min, Math.min(max, val));
    }
}
