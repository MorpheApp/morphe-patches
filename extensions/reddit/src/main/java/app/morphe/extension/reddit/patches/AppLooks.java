/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7456
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.graphics.Color;
import android.os.Build;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

import app.morphe.extension.reddit.patches.AppLook.Id;
import app.morphe.extension.reddit.patches.AppLook.Part;
import app.morphe.extension.reddit.patches.AvatarShapePatch.AvatarShape;
import app.morphe.extension.reddit.patches.CornerStylePatch.CornerStyle;
import app.morphe.extension.reddit.patches.LoadingStylePatch.LoadingStyle;
import app.morphe.extension.reddit.patches.PostButtonStylePatch.PostButtonStyle;
import app.morphe.extension.reddit.patches.PostCardStylePatch.PostCardButtons;
import app.morphe.extension.reddit.patches.PostCardStylePatch.PostCardStyle;
import app.morphe.extension.reddit.patches.RoundedPostCardsPatch.FeedCardColor;
import app.morphe.extension.reddit.patches.TabStylePatch.TabStyle;
import app.morphe.extension.reddit.patches.ThemePatch.ThemeAccent;
import app.morphe.extension.reddit.patches.ThemePatch.ThemeBackground;
import app.morphe.extension.reddit.patches.ThemePatch.ThemeColorRole;
import app.morphe.extension.reddit.patches.TitleStylePatch.TitleStyle;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;

/**
 * The built-in looks and the look saved by the user.
 */
public final class AppLooks {

    // User choices that are not part of a look.
    private static final Set<Setting<?>> USER_CHOICE_SETTINGS = Set.of(
            Settings.NAVIGATION_BAR_TABS,
            Settings.NAVIGATION_BAR_FAVORITE_SUBREDDIT,
            Settings.NAVIGATION_BAR_CUSTOM_FEED,
            Settings.NAVIGATION_BAR_CUSTOM_FEED_NAME,
            Settings.CUSTOM_FONT_FILE_PATH
    );

    @Nullable
    private static AppLooks instance;

    private final Set<Setting<?>> supported;
    private final Set<Setting<?>> supportedExtras;
    private final UnaryOperator<TabStyle> supportedTabStyle;
    private final List<AppLook> builtIn;

    private String cachedMineJson = "";
    @Nullable
    private AppLook cachedMine;

    /**
     * The settings before the first look that needs a restart was applied.
     */
    @Nullable
    private AppLook lookBeforeRestart;

    /**
     * @param supported         Settings of every look that the included patches and this app version
     *                          have a preference for. All other settings are never changed or compared.
     * @param supportedExtras   Same for the extra settings of a look.
     * @param supportedTabStyle Replaces a tab style with the closest supported one.
     */
    AppLooks(Set<Setting<?>> supported, Set<Setting<?>> supportedExtras,
             UnaryOperator<TabStyle> supportedTabStyle) {
        this.supported = supported;
        this.supportedExtras = supportedExtras;
        this.supportedTabStyle = supportedTabStyle;
        this.builtIn = List.of(
                createRedditLook(),
                createBuiltIn(Id.MATERIAL, GlassNavigationBarPreset.MATERIAL, true,
                        TabStyle.FILLED, CornerStyle.EXPRESSIVE, TitleStyle.EXPRESSIVE,
                        LoadingStyle.EXPRESSIVE, PostButtonStyle.JOINED_TONAL, PostCardStyle.MATCH,
                        AvatarShape.REDDIT, ThemeColorPreset.WALLPAPER,
                        125, 16, FeedCardColor.MATERIAL, PostCardButtons.COLOR, false, true, null, null),
                createBuiltIn(Id.IOS, GlassNavigationBarPreset.IOS, true,
                        TabStyle.GLASS, CornerStyle.ROUNDER, TitleStyle.LARGER,
                        LoadingStyle.REDDIT, PostButtonStyle.REDDIT, PostCardStyle.FULL,
                        AvatarShape.REDDIT, ThemeColorPreset.AMOLED,
                        100, 20, FeedCardColor.IOS, PostCardButtons.FROSTED, true, false, "#0088FF", "#F2F2F7"),
                createBuiltIn(Id.ONE_UI, GlassNavigationBarPreset.ONE_UI, false,
                        TabStyle.FILLED, CornerStyle.EXPRESSIVE, TitleStyle.LARGER,
                        LoadingStyle.REDDIT, PostButtonStyle.JOINED, PostCardStyle.REDDIT,
                        AvatarShape.SOFT_SQUARE, ThemeColorPreset.AMOLED,
                        100, 16, FeedCardColor.ONE_UI, PostCardButtons.FROSTED, true, false, "#0381FE", "#F6F6F8"),
                createBuiltIn(Id.COLOR_OS, GlassNavigationBarPreset.COLOR_OS, true,
                        TabStyle.GLASS, CornerStyle.ROUNDER, TitleStyle.REDDIT,
                        LoadingStyle.REDDIT, PostButtonStyle.JOINED, PostCardStyle.FADE,
                        AvatarShape.REDDIT, ThemeColorPreset.AMOLED,
                        100, 18, FeedCardColor.COLOR_OS, PostCardButtons.FROSTED, true, false, null, "#F0F1F2"),
                createBuiltIn(Id.HARMONY_OS, GlassNavigationBarPreset.HARMONY_OS, true,
                        TabStyle.GLASS, CornerStyle.REDDIT, TitleStyle.LARGER,
                        LoadingStyle.REDDIT, PostButtonStyle.REDDIT, PostCardStyle.FADE,
                        AvatarShape.SOFT_SQUARE, ThemeColorPreset.AMOLED,
                        100, 16, FeedCardColor.HARMONY_OS, PostCardButtons.FROSTED, true, false, "#0A59F7", "#F1F3F5")
        );
    }

    public static AppLooks get() {
        if (instance == null) {
            instance = new AppLooks(getSupportedSettings(), getSupportedExtras(),
                    TabStylePatch::getSupportedStyle);
        }
        return instance;
    }

    private static Set<Setting<?>> getSupportedSettings() {
        Set<Setting<?>> supported = new HashSet<>();
        final boolean barIncluded = GlassNavigationBarPatch.isPatchIncluded();
        final boolean barSearchSupported = barIncluded && GlassNavigationBarPatch.isSearchButtonSupported();
        if (barIncluded) {
            supported.addAll(GlassNavigationBarPreset.SETTINGS);
        } else if (HighContrastNavigationButtonsPatch.isPatchIncluded()) {
            supported.add(Settings.HIGH_CONTRAST_NAVIGATION_BUTTONS);
        }
        if (barSearchSupported) {
            supported.add(Settings.GLASS_NAVIGATION_BAR_TOP_TABS);
        }
        if (TabStylePatch.isPatchIncluded() || barSearchSupported) {
            supported.add(Settings.TAB_STYLE);
        }
        if (CornerStylePatch.isPatchIncluded()) {
            supported.add(Settings.CORNER_STYLE);
        }
        if (TitleStylePatch.isPatchIncluded()) {
            supported.add(Settings.TITLE_STYLE);
        }
        if (LoadingStylePatch.isPatchIncluded()) {
            supported.add(Settings.LOADING_STYLE);
        }
        if (PostButtonStylePatch.isPatchIncluded()) {
            supported.add(Settings.POST_BUTTON_STYLE);
        }
        if (PostCardStylePatch.isPatchIncluded()) {
            supported.add(Settings.POST_CARD_STYLE);
        }
        if (AvatarShapePatch.isPatchIncluded()) {
            supported.add(Settings.AVATAR_SHAPE);
        }
        if (ThemePatch.isPatchIncluded()) {
            for (ThemeColorRole role : ThemeColorRole.values()) {
                for (boolean dark : new boolean[]{false, true}) {
                    supported.add(role.getSetting(dark));
                    supported.add(role.getColorSetting(dark));
                }
            }
            if (ThemePatch.isAccentSupported()) {
                supported.add(Settings.THEME_ACCENT);
                supported.add(Settings.THEME_ACCENT_COLOR);
            }
        }
        return supported;
    }

    private static Set<Setting<?>> getSupportedExtras() {
        Set<Setting<?>> extras = new LinkedHashSet<>();
        if (GlassNavigationBarPatch.isPatchIncluded() && GlassNavigationBarPatch.isSearchButtonSupported()) {
            extras.add(Settings.GLASS_NAVIGATION_BAR_SEARCH_SIDE);
            extras.add(Settings.GLASS_NAVIGATION_BAR_TOP_TABS_WIDTH);
            extras.add(Settings.GLASS_NAVIGATION_BAR_TOP_TABS_HEIGHT);
        }
        if (HideNavigationButtonsPatch.isPatchIncluded()) {
            extras.add(Settings.NAVIGATION_BAR_TABS);
            extras.add(Settings.NAVIGATION_BAR_FAVORITE_SUBREDDIT);
            extras.add(Settings.NAVIGATION_BAR_CUSTOM_FEED);
            extras.add(Settings.NAVIGATION_BAR_CUSTOM_FEED_NAME);
        }
        if (NavigationIconSizePatch.isPatchIncluded()) {
            extras.add(Settings.NAVIGATION_ICON_SIZE);
        }
        if (NavigationLabelSizePatch.isPatchIncluded()) {
            extras.add(Settings.NAVIGATION_LABEL_SIZE);
        }
        if (HideSearchBarLogoPatch.isPatchIncluded()) {
            extras.add(Settings.HIDE_SEARCH_BAR_LOGO);
        }
        if (CustomizeSearchBarPatch.isPatchIncluded()) {
            extras.add(Settings.SEARCH_BAR_TEXT);
            extras.add(Settings.SEARCH_BAR_HEIGHT);
            extras.add(Settings.SEARCH_BAR_OUTLINE);
        }
        if (ImmersiveModePatch.isPatchIncluded()) {
            extras.add(Settings.IMMERSIVE_MODE);
        }
        if (SeeThroughStatusBarPatch.isPatchIncluded()) {
            extras.add(Settings.SEE_THROUGH_STATUS_BAR);
            extras.add(Settings.SEE_THROUGH_STATUS_BAR_FADE);
        }
        if (PostCardStylePatch.isPatchIncluded()) {
            extras.add(Settings.POST_CARD_BUTTONS);
        }
        if (RoundedPostCardsPatch.isPatchIncluded()) {
            extras.add(Settings.FEED_CARDS);
            extras.add(Settings.FEED_CARDS_COLOR);
            extras.add(Settings.FEED_CARDS_CORNER);
            extras.add(Settings.FEED_CARDS_SPACING);
            extras.add(Settings.FEED_CARDS_STACKED);
            extras.add(Settings.FEED_CARDS_STACK_COUNT);
            extras.add(Settings.FEED_CARDS_STACK_DIM_AMOUNT);
            if (RoundedPostCardsPatch.isStackBlurSupported()) {
                extras.add(Settings.FEED_CARDS_STACK_BLUR_AMOUNT);
            }
        }
        if (FullWidthFeedMediaPatch.isPatchIncluded()) {
            extras.add(Settings.FULL_WIDTH_FEED_MEDIA);
        }
        if (ColorizeCommentIndentLinesPatch.isPatchIncluded()) {
            extras.add(Settings.COLORIZE_COMMENT_INDENT_LINES);
            extras.add(Settings.COLORIZE_COMMENT_INDENT_LINES_PALETTE);
        }
        if (CustomFontPatch.isPatchIncluded()) {
            extras.add(Settings.CUSTOM_FONT);
            extras.add(Settings.CUSTOM_FONT_FILE_PATH);
        }
        if (ForceSystemFontPatch.isPatchIncluded()) {
            extras.add(Settings.FORCE_SYSTEM_FONT);
        }
        if (ThemePatch.isPatchIncluded()) {
            if (ThemePatch.isAccentSupported()) {
                extras.add(Settings.THEME_UPVOTE);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                extras.add(Settings.THEME_LOGO);
                extras.add(Settings.THEME_MATERIAL_YOU_STRENGTH);
            }
        }
        return extras;
    }

    private AppLook createRedditLook() {
        Map<Setting<?>, Object> values = new HashMap<>();
        for (Setting<?> setting : getMineSettings()) {
            if (!USER_CHOICE_SETTINGS.contains(setting)) {
                values.put(setting, setting.defaultValue);
            }
        }
        return new AppLook(Id.REDDIT, values);
    }

    /**
     * @param searchButton If the look has the search button beside the glass bar,
     *                     which not every navigation bar preset of the same name has.
     */
    private AppLook createBuiltIn(Id id,
                                  GlassNavigationBarPreset bar,
                                  boolean searchButton,
                                  TabStyle tabStyle,
                                  CornerStyle cornerStyle,
                                  TitleStyle titleStyle,
                                  LoadingStyle loadingStyle,
                                  PostButtonStyle postButtonStyle,
                                  PostCardStyle postCardStyle,
                                  AvatarShape avatarShape,
                                  ThemeColorPreset theme,
                                  int topTabsHeight,
                                  int feedCardsCorner,
                                  FeedCardColor feedCardColor,
                                  PostCardButtons postCardButtons,
                                  boolean seeThroughStatusBar,
                                  boolean themeLogoAndUpvote,
                                  @Nullable String accent,
                                  @Nullable String lightCanvas) {
        Map<Setting<?>, Object> values = new HashMap<>();
        for (Setting<?> setting : GlassNavigationBarPreset.ALL_SETTINGS) {
            values.put(setting, bar.valueFor(setting));
        }
        values.put(Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON, searchButton);
        if (searchButton) {
            values.put(Settings.GLASS_NAVIGATION_BAR_TOP_TABS, true);
        }
        values.put(Settings.GLASS_NAVIGATION_BAR_TOP_TABS_HEIGHT, topTabsHeight);
        // A style that is only partly supported is reduced, so that no other style is left in use.
        values.put(Settings.TAB_STYLE, supportedTabStyle.apply(tabStyle));
        values.put(Settings.CORNER_STYLE, cornerStyle);
        values.put(Settings.TITLE_STYLE, titleStyle);
        values.put(Settings.LOADING_STYLE, loadingStyle);
        values.put(Settings.POST_BUTTON_STYLE, postButtonStyle);
        values.put(Settings.POST_CARD_STYLE, postCardStyle);
        values.put(Settings.POST_CARD_BUTTONS, postCardButtons);
        values.put(Settings.FEED_CARDS, true);
        values.put(Settings.FEED_CARDS_COLOR, feedCardColor);
        values.put(Settings.FEED_CARDS_CORNER, feedCardsCorner);
        values.put(Settings.FEED_CARDS_SPACING, 8);
        values.put(Settings.SEE_THROUGH_STATUS_BAR, seeThroughStatusBar);
        values.put(Settings.SEE_THROUGH_STATUS_BAR_FADE, true);
        values.put(Settings.THEME_LOGO, themeLogoAndUpvote);
        values.put(Settings.THEME_UPVOTE, themeLogoAndUpvote);
        values.put(Settings.AVATAR_SHAPE, avatarShape);
        // Below Android 12 the wallpaper theme is not available; use Reddit instead so another look's colors never stay.
        ThemeColorPreset usedTheme = theme.isAvailable() ? theme : ThemeColorPreset.REDDIT;
        for (ThemeColorPreset.PresetValue<?> presetValue : usedTheme.values) {
            values.put(presetValue.setting(), presetValue.value());
        }
        if (accent != null) {
            values.put(Settings.THEME_ACCENT, ThemeAccent.CUSTOM);
            values.put(Settings.THEME_ACCENT_COLOR, accent);
        } else {
            values.put(Settings.THEME_ACCENT, usedTheme.accent);
        }
        if (lightCanvas != null) {
            values.put(ThemeColorRole.CANVAS.getSetting(false), ThemeBackground.CUSTOM);
            values.put(ThemeColorRole.CANVAS.getColorSetting(false), lightCanvas);
        }

        values.keySet().retainAll(getMineSettings());
        return new AppLook(id, values);
    }

    /**
     * @return If the included patches have at least two parts to combine.
     */
    public boolean isAvailable() {
        int parts = 0;
        if (supported.contains(Settings.GLASS_NAVIGATION_BAR)
                || supported.contains(Settings.HIGH_CONTRAST_NAVIGATION_BUTTONS)) {
            parts++;
        }
        if (supported.contains(Settings.THEME_LIGHT)) {
            parts++;
        }
        for (Part part : Part.values()) {
            if (part.setting != null && supported.contains(part.setting)) {
                parts++;
            }
        }
        return parts >= 2;
    }

    /**
     * @return The built-in looks, with My look after the first if it is saved.
     */
    public List<AppLook> getAvailableLooks() {
        List<AppLook> looks = new ArrayList<>(builtIn);
        AppLook mine = getMine();
        if (mine != null) {
            looks.add(Id.MINE.ordinal(), mine);
        }
        return looks;
    }

    /**
     * @return The look, or null if it is My look and none is saved.
     */
    @Nullable
    public AppLook getLook(Id id) {
        for (AppLook look : getAvailableLooks()) {
            if (look.id == id) {
                return look;
            }
        }
        return null;
    }

    public boolean matches(AppLook look) {
        return getChangedParts(look).isEmpty() && getChangedExtras(look).isEmpty();
    }

    /**
     * @return The parts that look different after applying {@code look}.
     */
    public List<Part> getChangedParts(AppLook look) {
        final boolean barNow = look.sets(Settings.GLASS_NAVIGATION_BAR) && Settings.GLASS_NAVIGATION_BAR.get();
        final boolean barAfter = look.valueOf(Settings.GLASS_NAVIGATION_BAR);
        final boolean searchNow = barNow && Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON.get();
        final boolean searchAfter = barAfter && look.valueOf(Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON);

        List<Part> changed = new ArrayList<>();
        for (Part part : Part.values()) {
            final boolean partChanged = switch (part) {
                case BAR -> isBarChanged(look, barNow || barAfter);
                case SEARCH -> look.sets(Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON) && searchNow != searchAfter;
                case HOME_TABS -> searchAfter && isChanged(look, Settings.GLASS_NAVIGATION_BAR_TOP_TABS);
                case COLORS -> isColorsChanged(look);
                default -> isChanged(look, part.setting);
            };
            if (partChanged) {
                changed.add(part);
            }
        }
        return changed;
    }

    /**
     * @return The extra settings that change after applying {@code look},
     *         without those that do nothing because their parent setting is off.
     */
    public List<Setting<?>> getChangedExtras(AppLook look) {
        List<Setting<?>> changed = new ArrayList<>();
        for (Setting<?> setting : supportedExtras) {
            if (setting.isAvailable() && isChanged(look, setting)) {
                changed.add(setting);
            }
        }
        return changed;
    }

    public boolean needsRestart(AppLook look) {
        if (!getChangedParts(look).isEmpty()) {
            return true;
        }
        for (Setting<?> setting : getChangedExtras(look)) {
            if (setting.rebootApp) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return If the settings differ from those before the first look was applied.
     */
    public boolean isRestartPending() {
        return lookBeforeRestart != null && needsRestart(lookBeforeRestart);
    }

    private static boolean isChanged(AppLook look, Setting<?> setting) {
        return look.sets(setting) && !setting.get().equals(look.valueOf(setting));
    }

    /**
     * @param glassShown If the glass bar is on now or with the look. Otherwise its settings do nothing.
     */
    private static boolean isBarChanged(AppLook look, boolean glassShown) {
        if (isChanged(look, Settings.GLASS_NAVIGATION_BAR)
                || isChanged(look, Settings.HIGH_CONTRAST_NAVIGATION_BUTTONS)) {
            return true;
        }
        if (glassShown) {
            for (Setting<?> setting : GlassNavigationBarPreset.ALL_SETTINGS) {
                if (setting != Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON && isChanged(look, setting)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isColorsChanged(AppLook look) {
        for (ThemeColorRole role : ThemeColorRole.values()) {
            for (boolean dark : new boolean[]{false, true}) {
                if (isColorChanged(look, role.getSetting(dark), role.getColorSetting(dark),
                        ThemeBackground.CUSTOM)) {
                    return true;
                }
            }
        }
        return isColorChanged(look, Settings.THEME_ACCENT, Settings.THEME_ACCENT_COLOR, ThemeAccent.CUSTOM);
    }

    /**
     * The custom color only counts while it is used. It can be saved in lower case.
     */
    private static <T> boolean isColorChanged(AppLook look, Setting<T> setting,
                                              Setting<String> colorSetting, T custom) {
        return isChanged(look, setting)
                || look.sets(colorSetting) && setting.get() == custom
                && !colorSetting.get().equalsIgnoreCase(look.valueOf(colorSetting));
    }

    /**
     * @return The look in use, or null if the settings match none. Looks can have the same values,
     *         and then the one selected last is used.
     */
    @Nullable
    public AppLook getCurrent() {
        // My look with only other extras must not be taken for a built-in look with the same parts.
        AppLook mine = getMine();
        if (mine != null && Settings.APP_LOOK_SELECTED.get() == Id.MINE
                && !matches(mine) && getChangedParts(mine).isEmpty()) {
            return null;
        }
        AppLook current = null;
        for (AppLook look : getAvailableLooks()) {
            if (matches(look)) {
                if (look.id == Settings.APP_LOOK_SELECTED.get()) {
                    return look;
                }
                if (current == null) {
                    current = look;
                }
            }
        }
        return current;
    }

    public void apply(AppLook look) {
        // Must be checked before the settings are saved.
        final boolean restartNeeded = needsRestart(look);
        if (restartNeeded && lookBeforeRestart == null) {
            Map<Setting<?>, Object> values = new HashMap<>();
            for (Setting<?> setting : getMineSettings()) {
                values.put(setting, setting.get());
            }
            lookBeforeRestart = new AppLook(Id.MINE, values);
        }
        look.save();
        select(look);
        if (restartNeeded) {
            AbstractPreferenceFragment.setRestartNeeded();
        }
    }

    public void select(AppLook look) {
        Settings.APP_LOOK_SELECTED.save(look.id);
    }

    /**
     * @return The look saved by the user, or null if none is saved.
     */
    @Nullable
    public AppLook getMine() {
        String json = Settings.APP_LOOK_MINE.get();
        if (!json.equals(cachedMineJson)) {
            cachedMineJson = json;
            cachedMine = json.isEmpty() ? null : parseMine(json);
        }
        return cachedMine;
    }

    @Nullable
    private AppLook parseMine(String jsonString) {
        try {
            JSONObject json = new JSONObject(jsonString);
            Map<Setting<?>, Object> values = new HashMap<>();
            for (Setting<?> setting : supported) {
                // Settings that did not exist when the look was saved had no effect.
                values.put(setting, json.has(setting.key)
                        ? parseValue(setting, json.getString(setting.key))
                        : setting.defaultValue);
            }
            for (Setting<?> setting : supportedExtras) {
                // A look saved without an extra does not change it.
                if (json.has(setting.key)) {
                    values.put(setting, parseValue(setting, json.getString(setting.key)));
                }
            }
            // The look can be saved with other patches or another app version.
            values.computeIfPresent(Settings.TAB_STYLE,
                    (setting, style) -> supportedTabStyle.apply((TabStyle) style));
            return new AppLook(Id.MINE, values);
        } catch (JSONException ex) {
            Logger.printException(() -> "Invalid saved app look", ex);
            return null;
        }
    }

    /**
     * @return The value, or the default if it is invalid, such as an enum value that no longer exists.
     */
    private Object parseValue(Setting<?> setting, String value) {
        try {
            if (setting.defaultValue instanceof Boolean) {
                return Boolean.valueOf(value);
            }
            if (setting.defaultValue instanceof Integer) {
                return Integer.valueOf(value);
            }
            if (setting.defaultValue instanceof Enum<?> enumValue) {
                return Enum.valueOf(enumValue.getDeclaringClass(), value);
            }
            // Only the strings of the extras are not colors.
            if (supported.contains(setting)) {
                Color.parseColor(value);
            }
            return value;
        } catch (IllegalArgumentException ex) {
            Logger.printException(() -> "Invalid value of saved app look: " + setting.key + ": " + value, ex);
            return setting.defaultValue;
        }
    }

    private Set<Setting<?>> getMineSettings() {
        Set<Setting<?>> settings = new HashSet<>(supported);
        settings.addAll(supportedExtras);
        return settings;
    }

    /**
     * Saves the current settings as the look of the user, and selects it.
     */
    public void saveMine() {
        Map<String, String> values = new HashMap<>();
        for (Setting<?> setting : getMineSettings()) {
            values.put(setting.key, setting.get().toString());
        }
        Settings.APP_LOOK_MINE.save(new JSONObject(values).toString());
        Settings.APP_LOOK_SELECTED.save(Id.MINE);
    }

    /**
     * @return If the look of the user was selected last, and the settings changed since then.
     */
    public boolean isMineChanged() {
        return Settings.APP_LOOK_SELECTED.get() == Id.MINE && isUpdateAvailable();
    }

    /**
     * @return If a look of the user is saved, and the settings match none of the looks.
     */
    public boolean isUpdateAvailable() {
        return getMine() != null && getCurrent() == null;
    }

    public boolean isMineInUse() {
        AppLook current = getCurrent();
        return current != null && current.id == Id.MINE;
    }

    /**
     * Removes the look of the user. If it is in use, the Reddit look is applied.
     */
    public void removeMine() {
        if (isMineInUse()) {
            apply(builtIn.get(0));
        } else if (Settings.APP_LOOK_SELECTED.get() == Id.MINE) {
            Settings.APP_LOOK_SELECTED.resetToDefault();
        }
        Settings.APP_LOOK_MINE.resetToDefault();
    }
}
