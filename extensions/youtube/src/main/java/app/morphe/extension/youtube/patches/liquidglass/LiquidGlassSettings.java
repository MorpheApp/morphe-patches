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

    // Locked Apple Liquid Glass optical defaults matching the sliding droplet physics across all surfaces.
    public static final int DEFAULT_REFRACTION_PERCENT = 90;
    public static final int DEFAULT_DISPERSION_PERCENT = 90;
    public static final int DEFAULT_BLUR_DP = 0;
    public static final int DEFAULT_GLOSS_PERCENT = 92;
    public static final int DEFAULT_VIBRANCE_PERCENT = 124;
    public static final int TINT_OPACITY_MAX = 60;

    public static volatile boolean enabled;
    public static volatile boolean applyNavbar;
    public static volatile boolean applyMiniplayer;
    public static volatile boolean applyMenus;
    public static volatile boolean applyBadges;
    public static volatile boolean applyPlayerButtons;

    public static final int refractionPercent = DEFAULT_REFRACTION_PERCENT;
    public static final int dispersionPercent = DEFAULT_DISPERSION_PERCENT;
    public static final int blurDp = DEFAULT_BLUR_DP;
    public static final int glossPercent = DEFAULT_GLOSS_PERCENT;
    public static volatile int tintOpacityPercent;
    public static final int vibrancePercent = DEFAULT_VIBRANCE_PERCENT;
    public static final boolean bubbleIndicator = true;
    public static final boolean bubbleZoom = true;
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
        applyPlayerButtons = Settings.LIQUID_GLASS_PLAYER_BUTTONS.get();
        tintOpacityPercent = clamp(Settings.LIQUID_GLASS_TINT_OPACITY.get(), 0, TINT_OPACITY_MAX);
        detachedSearch = Settings.LIQUID_GLASS_DETACHED_SEARCH.get();
        holdDragTabs = Settings.LIQUID_GLASS_HOLD_DRAG_TABS.get();
    }

    public static void saveAll() {
        Settings.LIQUID_GLASS.save(enabled);
        Settings.LIQUID_GLASS_NAVIGATION_BAR.save(applyNavbar);
        Settings.LIQUID_GLASS_MINIPLAYER.save(applyMiniplayer);
        Settings.LIQUID_GLASS_MENUS.save(applyMenus);
        Settings.LIQUID_GLASS_BADGES.save(applyBadges);
        Settings.LIQUID_GLASS_PLAYER_BUTTONS.save(applyPlayerButtons);
        Settings.LIQUID_GLASS_TINT_OPACITY.save(tintOpacityPercent);
        Settings.LIQUID_GLASS_DETACHED_SEARCH.save(detachedSearch);
        Settings.LIQUID_GLASS_HOLD_DRAG_TABS.save(holdDragTabs);
    }

    public static void resetDefaults() {
        Settings.LIQUID_GLASS.resetToDefault();
        Settings.LIQUID_GLASS_NAVIGATION_BAR.resetToDefault();
        Settings.LIQUID_GLASS_MINIPLAYER.resetToDefault();
        Settings.LIQUID_GLASS_MENUS.resetToDefault();
        Settings.LIQUID_GLASS_BADGES.resetToDefault();
        Settings.LIQUID_GLASS_PLAYER_BUTTONS.resetToDefault();
        Settings.LIQUID_GLASS_TINT_OPACITY.resetToDefault();
        Settings.LIQUID_GLASS_DETACHED_SEARCH.resetToDefault();
        Settings.LIQUID_GLASS_HOLD_DRAG_TABS.resetToDefault();
        load();
        notifyChanged();
    }

    public static void notifyChanged() {
        LiquidGlassNavBar.invalidateActive();
        if (LiquidGlassEngine.SUPPORTED) {
            LiquidGlassMenus.invalidateActive();
        }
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

    public static boolean isPlayerButtonsActive() {
        return isPatchIncluded() && enabled && applyPlayerButtons;
    }

    /**
     * @return If the detached search button is shown.
     */
    public static boolean isDetachedSearchActive() {
        return isNavbarActive() && detachedSearch;
    }

    /**
     * The glass is tinted more than the setting where its content would be hard to read. The added tint fades out
     * below the default of the setting, so glass without a tint is clear everywhere.
     *
     * @return How much of the added tint is used, from 0 to 1.
     */
    static float getReadabilityTint() {
        return Math.min(1, tintOpacityPercent / (float) Settings.LIQUID_GLASS_TINT_OPACITY.defaultValue);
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
        appendPart(parts, applyPlayerButtons, "morphe_liquid_glass_player_buttons_title");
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
