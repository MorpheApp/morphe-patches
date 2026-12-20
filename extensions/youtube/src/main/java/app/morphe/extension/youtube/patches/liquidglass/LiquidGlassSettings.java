/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.liquidglass;

import static app.morphe.extension.shared.StringRef.str;

import app.morphe.extension.youtube.settings.Settings;

/**
 * The liquid glass settings. The values are kept in fields, so the dialog can change them
 * on every move of a slider and the glass is drawn with them right away, and they are saved
 * to the settings when a change ends.
 */
public final class LiquidGlassSettings {

    public static final int REFRACTION_MAX = 100;
    public static final int DISPERSION_MAX = 100;
    public static final int BLUR_MAX_DP = 12;
    public static final int GLOSS_MAX = 100;
    public static final int TINT_OPACITY_MAX = 80;
    public static final int VIBRANCE_MIN = 100;
    public static final int VIBRANCE_MAX = 180;

    public static final int PRESET_CLEAR = 0;
    public static final int PRESET_LENS = 1;
    public static final int PRESET_PASTEL = 2;
    public static final int PRESET_FROSTED = 3;

    public static volatile boolean enabled;
    public static volatile boolean applyNavbar;
    public static volatile boolean applyMiniplayer;
    public static volatile boolean applyMenus;
    public static volatile boolean applyBadges;

    public static volatile int refractionPercent;
    public static volatile int dispersionPercent;
    public static volatile int blurDp;
    public static volatile int glossPercent;
    public static volatile int tintOpacityPercent;
    public static volatile int vibrancePercent;
    public static volatile boolean bubbleIndicator;
    public static volatile boolean bubbleZoom;
    public static volatile boolean detachedSearch;
    public static volatile boolean holdDragTabs;

    static {
        load();
    }

    private LiquidGlassSettings() {
    }

    /**
     * @return If the liquid glass patch is included.
     */
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    private static void load() {
        enabled = Settings.LIQUID_GLASS.get();
        applyNavbar = Settings.LIQUID_GLASS_NAVIGATION_BAR.get();
        applyMiniplayer = Settings.LIQUID_GLASS_MINIPLAYER.get();
        applyMenus = Settings.LIQUID_GLASS_MENUS.get();
        applyBadges = Settings.LIQUID_GLASS_BADGES.get();
        refractionPercent = clamp(Settings.LIQUID_GLASS_REFRACTION.get(), 0, REFRACTION_MAX);
        dispersionPercent = clamp(Settings.LIQUID_GLASS_DISPERSION.get(), 0, DISPERSION_MAX);
        blurDp = clamp(Settings.LIQUID_GLASS_BLUR.get(), 0, BLUR_MAX_DP);
        glossPercent = clamp(Settings.LIQUID_GLASS_GLOSS.get(), 0, GLOSS_MAX);
        tintOpacityPercent = clamp(Settings.LIQUID_GLASS_TINT_OPACITY.get(), 0, TINT_OPACITY_MAX);
        vibrancePercent = clamp(Settings.LIQUID_GLASS_VIBRANCE.get(), VIBRANCE_MIN, VIBRANCE_MAX);
        bubbleIndicator = Settings.LIQUID_GLASS_TAB_BUBBLE.get();
        bubbleZoom = Settings.LIQUID_GLASS_TAB_BUBBLE_ZOOM.get();
        detachedSearch = Settings.LIQUID_GLASS_DETACHED_SEARCH.get();
        holdDragTabs = Settings.LIQUID_GLASS_HOLD_DRAG_TABS.get();
    }

    public static void saveAll() {
        Settings.LIQUID_GLASS.save(enabled);
        Settings.LIQUID_GLASS_NAVIGATION_BAR.save(applyNavbar);
        Settings.LIQUID_GLASS_MINIPLAYER.save(applyMiniplayer);
        Settings.LIQUID_GLASS_MENUS.save(applyMenus);
        Settings.LIQUID_GLASS_BADGES.save(applyBadges);
        Settings.LIQUID_GLASS_REFRACTION.save(refractionPercent);
        Settings.LIQUID_GLASS_DISPERSION.save(dispersionPercent);
        Settings.LIQUID_GLASS_BLUR.save(blurDp);
        Settings.LIQUID_GLASS_GLOSS.save(glossPercent);
        Settings.LIQUID_GLASS_TINT_OPACITY.save(tintOpacityPercent);
        Settings.LIQUID_GLASS_VIBRANCE.save(vibrancePercent);
        Settings.LIQUID_GLASS_TAB_BUBBLE.save(bubbleIndicator);
        Settings.LIQUID_GLASS_TAB_BUBBLE_ZOOM.save(bubbleZoom);
        Settings.LIQUID_GLASS_DETACHED_SEARCH.save(detachedSearch);
        Settings.LIQUID_GLASS_HOLD_DRAG_TABS.save(holdDragTabs);
    }

    public static void resetDefaults() {
        Settings.LIQUID_GLASS.resetToDefault();
        Settings.LIQUID_GLASS_NAVIGATION_BAR.resetToDefault();
        Settings.LIQUID_GLASS_MINIPLAYER.resetToDefault();
        Settings.LIQUID_GLASS_MENUS.resetToDefault();
        Settings.LIQUID_GLASS_BADGES.resetToDefault();
        Settings.LIQUID_GLASS_REFRACTION.resetToDefault();
        Settings.LIQUID_GLASS_DISPERSION.resetToDefault();
        Settings.LIQUID_GLASS_BLUR.resetToDefault();
        Settings.LIQUID_GLASS_GLOSS.resetToDefault();
        Settings.LIQUID_GLASS_TINT_OPACITY.resetToDefault();
        Settings.LIQUID_GLASS_VIBRANCE.resetToDefault();
        Settings.LIQUID_GLASS_TAB_BUBBLE.resetToDefault();
        Settings.LIQUID_GLASS_TAB_BUBBLE_ZOOM.resetToDefault();
        Settings.LIQUID_GLASS_DETACHED_SEARCH.resetToDefault();
        Settings.LIQUID_GLASS_HOLD_DRAG_TABS.resetToDefault();
        load();
        notifyChanged();
    }

    public static void applyPreset(int preset) {
        enabled = true;
        bubbleIndicator = true;
        bubbleZoom = true;
        switch (preset) {
            case PRESET_CLEAR -> {
                refractionPercent = 66;
                dispersionPercent = 36;
                blurDp = 1;
                glossPercent = 76;
                tintOpacityPercent = 16;
                vibrancePercent = 130;
            }
            case PRESET_LENS -> {
                refractionPercent = 88;
                dispersionPercent = 72;
                blurDp = 1;
                glossPercent = 92;
                tintOpacityPercent = 18;
                vibrancePercent = 140;
            }
            case PRESET_PASTEL -> {
                refractionPercent = 56;
                dispersionPercent = 48;
                blurDp = 3;
                glossPercent = 80;
                tintOpacityPercent = 28;
                vibrancePercent = 150;
            }
            case PRESET_FROSTED -> {
                refractionPercent = 42;
                dispersionPercent = 20;
                blurDp = 7;
                glossPercent = 58;
                tintOpacityPercent = 36;
                vibrancePercent = 120;
                bubbleZoom = false;
            }
            default -> throw new IllegalArgumentException("Unknown preset: " + preset);
        }
        saveAll();
        notifyChanged();
    }

    public static void notifyChanged() {
        LiquidGlassNavBar.invalidateActive();
        LiquidGlassMenus.invalidateActive();
    }

    public static boolean isNavbarActive() {
        return isPatchIncluded() && enabled && applyNavbar;
    }

    public static boolean isMiniplayerActive() {
        return isPatchIncluded() && enabled && applyMiniplayer;
    }

    public static boolean isMenusActive() {
        return isPatchIncluded() && enabled && applyMenus;
    }

    public static boolean isBadgesActive() {
        return isPatchIncluded() && enabled && applyBadges;
    }

    /**
     * @return If the detached search button is shown.
     */
    public static boolean isDetachedSearchActive() {
        return isNavbarActive() && detachedSearch;
    }

    public static String buildSummary() {
        if (!enabled) {
            return str("morphe_liquid_glass_settings_summary_off");
        }
        StringBuilder parts = new StringBuilder();
        appendPart(parts, applyNavbar, "morphe_liquid_glass_navigation_bar_title");
        appendPart(parts, applyMiniplayer, "morphe_liquid_glass_miniplayer_title");
        appendPart(parts, applyMenus, "morphe_liquid_glass_menus_title");
        appendPart(parts, applyBadges, "morphe_liquid_glass_badges_title");
        return parts.length() == 0
                ? str("morphe_liquid_glass_settings_summary_none")
                : str("morphe_liquid_glass_settings_summary_on", parts);
    }

    private static void appendPart(StringBuilder parts, boolean applied, String titleKey) {
        if (!applied) return;
        if (parts.length() > 0) parts.append(", ");
        parts.append(str(titleKey));
    }

    private static int clamp(int val, int min, int max) {
        return Math.max(min, Math.min(max, val));
    }
}
