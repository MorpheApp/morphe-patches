package app.morphe.extension.youtube.patches.liquidglass;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;

/**
 * Simple settings store and single Settings launcher row for Apple Liquid Glass across YouTube.
 * Tapping the row opens {@link LiquidGlassStudio} with a real-time interactive preview.
 */
@SuppressWarnings({"unused", "deprecation"})
public final class LiquidGlassSettings {

    private static final String PREFS_NAME = "morphe_prefs";

    public static final String KEY_SCREEN = "custom_liquid_glass_navbar_screen";
    public static final String KEY_ENABLED = "custom_lg_enabled";
    public static final String KEY_APPLY_NAVBAR = "custom_lg_apply_navbar";
    public static final String KEY_APPLY_MINIPLAYER = "custom_lg_apply_miniplayer";
    public static final String KEY_APPLY_MENUS = "custom_lg_apply_menus";
    public static final String KEY_APPLY_BADGES = "custom_lg_apply_badges";

    public static final String KEY_REFRACTION = "custom_lg_refraction";
    public static final String KEY_DISPERSION = "custom_lg_dispersion";
    public static final String KEY_BLUR_DP = "custom_lg_blur_dp";
    public static final String KEY_GLOSS = "custom_lg_gloss";
    public static final String KEY_TINT_OPACITY = "custom_lg_tint_opacity";
    public static final String KEY_VIBRANCE = "custom_lg_vibrance";
    public static final String KEY_BUBBLE_INDICATOR = "custom_lg_bubble_indicator";
    public static final String KEY_BUBBLE_ZOOM = "custom_lg_bubble_zoom";
    public static final String KEY_DETACHED_SEARCH = "custom_lg_detached_search";
    public static final String KEY_HOLD_DRAG_TABS = "custom_lg_hold_drag_tabs";

    // Default values matched to the clear curved Apple Liquid Glass reference look.
    public static final int DEF_REFRACTION = 78;
    public static final int DEF_DISPERSION = 58;
    public static final int DEF_BLUR_DP = 2;
    public static final int DEF_GLOSS = 82;
    public static final int DEF_TINT_OPACITY = 22;
    public static final int DEF_VIBRANCE = 135;

    private static volatile boolean initialized;
    private static volatile SharedPreferences prefs;

    public static volatile boolean enabled = true;
    public static volatile boolean applyNavbar = true;
    public static volatile boolean applyMiniplayer = true;
    public static volatile boolean applyMenus = true;
    public static volatile boolean applyBadges = true;

    public static volatile int refractionPercent = DEF_REFRACTION;
    public static volatile int dispersionPercent = DEF_DISPERSION;
    public static volatile int blurDp = DEF_BLUR_DP;
    public static volatile int glossPercent = DEF_GLOSS;
    public static volatile int tintOpacityPercent = DEF_TINT_OPACITY;
    public static volatile int vibrancePercent = DEF_VIBRANCE;
    public static volatile boolean bubbleIndicator = true;
    public static volatile boolean bubbleZoom = true;
    public static volatile boolean detachedSearch = true;
    public static volatile boolean holdDragTabs = true;

    private LiquidGlassSettings() {
    }

    public static void ensureLoaded(Context context) {
        if (context == null) {
            return;
        }
        if (prefs == null) {
            Context app = context.getApplicationContext();
            prefs = (app != null ? app : context).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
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
        enabled = sp.getBoolean(KEY_ENABLED, true);
        applyNavbar = sp.getBoolean(KEY_APPLY_NAVBAR, true);
        applyMiniplayer = sp.getBoolean(KEY_APPLY_MINIPLAYER, true);
        applyMenus = sp.getBoolean(KEY_APPLY_MENUS, true);
        applyBadges = sp.getBoolean(KEY_APPLY_BADGES, true);
        refractionPercent = clamp(sp.getInt(KEY_REFRACTION, DEF_REFRACTION), 0, 100);
        dispersionPercent = clamp(sp.getInt(KEY_DISPERSION, DEF_DISPERSION), 0, 100);
        blurDp = clamp(sp.getInt(KEY_BLUR_DP, DEF_BLUR_DP), 0, 12);
        glossPercent = clamp(sp.getInt(KEY_GLOSS, DEF_GLOSS), 0, 100);
        tintOpacityPercent = clamp(sp.getInt(KEY_TINT_OPACITY, DEF_TINT_OPACITY), 0, 80);
        vibrancePercent = clamp(sp.getInt(KEY_VIBRANCE, DEF_VIBRANCE), 100, 180);
        bubbleIndicator = sp.getBoolean(KEY_BUBBLE_INDICATOR, true);
        bubbleZoom = sp.getBoolean(KEY_BUBBLE_ZOOM, true);
        detachedSearch = sp.getBoolean(KEY_DETACHED_SEARCH, true);
        holdDragTabs = sp.getBoolean(KEY_HOLD_DRAG_TABS, true);
        initialized = true;
    }

    public static void saveAll() {
        SharedPreferences sp = prefs;
        if (sp == null) {
            return;
        }
        sp.edit()
                .putBoolean(KEY_ENABLED, enabled)
                .putBoolean(KEY_APPLY_NAVBAR, applyNavbar)
                .putBoolean(KEY_APPLY_MINIPLAYER, applyMiniplayer)
                .putBoolean(KEY_APPLY_MENUS, applyMenus)
                .putBoolean(KEY_APPLY_BADGES, applyBadges)
                .putInt(KEY_REFRACTION, refractionPercent)
                .putInt(KEY_DISPERSION, dispersionPercent)
                .putInt(KEY_BLUR_DP, blurDp)
                .putInt(KEY_GLOSS, glossPercent)
                .putInt(KEY_TINT_OPACITY, tintOpacityPercent)
                .putInt(KEY_VIBRANCE, vibrancePercent)
                .putBoolean(KEY_BUBBLE_INDICATOR, bubbleIndicator)
                .putBoolean(KEY_BUBBLE_ZOOM, bubbleZoom)
                .putBoolean(KEY_DETACHED_SEARCH, detachedSearch)
                .putBoolean(KEY_HOLD_DRAG_TABS, holdDragTabs)
                .apply();
    }

    public static void resetDefaults() {
        enabled = true;
        applyNavbar = true;
        applyMiniplayer = true;
        applyMenus = true;
        applyBadges = true;
        refractionPercent = DEF_REFRACTION;
        dispersionPercent = DEF_DISPERSION;
        blurDp = DEF_BLUR_DP;
        glossPercent = DEF_GLOSS;
        tintOpacityPercent = DEF_TINT_OPACITY;
        vibrancePercent = DEF_VIBRANCE;
        bubbleIndicator = true;
        bubbleZoom = true;
        detachedSearch = true;
        holdDragTabs = true;
        saveAll();
        notifyChanged();
    }

    public static void applyPreset(int preset) {
        enabled = true;
        switch (preset) {
            case 0 -> { // Clear (clean Apple iOS 26 liquid glass)
                refractionPercent = 66;
                dispersionPercent = 36;
                blurDp = 1;
                glossPercent = 76;
                tintOpacityPercent = 16;
                vibrancePercent = 130;
                bubbleIndicator = true;
                bubbleZoom = true;
            }
            case 1 -> { // Lens (matches uploaded reference image)
                refractionPercent = 88;
                dispersionPercent = 72;
                blurDp = 1;
                glossPercent = 92;
                tintOpacityPercent = 18;
                vibrancePercent = 140;
                bubbleIndicator = true;
                bubbleZoom = true;
            }
            case 2 -> { // Pastel (soft airy cheerful glow)
                refractionPercent = 56;
                dispersionPercent = 48;
                blurDp = 3;
                glossPercent = 80;
                tintOpacityPercent = 28;
                vibrancePercent = 150;
                bubbleIndicator = true;
                bubbleZoom = true;
            }
            case 3 -> { // Frosted (soft blur for easiest reading)
                refractionPercent = 42;
                dispersionPercent = 20;
                blurDp = 7;
                glossPercent = 58;
                tintOpacityPercent = 36;
                vibrancePercent = 120;
                bubbleIndicator = true;
                bubbleZoom = false;
            }
            default -> {
                resetDefaults();
                return;
            }
        }
        saveAll();
        notifyChanged();
    }

    public static void notifyChanged() {
        LiquidGlassNavBar.invalidateActive();
        LiquidGlassMenus.invalidateActive();
    }

    public static boolean isNavbarActive() {
        return enabled && applyNavbar;
    }

    public static boolean isMiniplayerActive() {
        return enabled && applyMiniplayer;
    }

    public static boolean isMenusActive() {
        return enabled && applyMenus;
    }

    public static boolean isBadgesActive() {
        return enabled && applyBadges;
    }

    public static String buildSummary() {
        if (!enabled) {
            return "Off • Tap to turn on and preview";
        }
        StringBuilder sb = new StringBuilder("Live preview");
        int count = 0;
        StringBuilder parts = new StringBuilder();
        if (applyNavbar) {
            parts.append("Bottom bar");
            count++;
        }
        if (applyMiniplayer) {
            if (count > 0) parts.append(", ");
            parts.append("Miniplayer");
            count++;
        }
        if (applyMenus) {
            if (count > 0) parts.append(", ");
            parts.append("Menus");
            count++;
        }
        if (applyBadges) {
            if (count > 0) parts.append(", ");
            parts.append("Badges");
            count++;
        }
        if (count > 0) {
            sb.append(" • ").append(parts);
        }
        return sb.toString();
    }

    

    private static int clamp(int val, int min, int max) {
        return Math.max(min, Math.min(max, val));
    }
}
