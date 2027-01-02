/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7456
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.os.Build;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.UnaryOperator;

import app.morphe.extension.reddit.patches.AppLook.Id;
import app.morphe.extension.reddit.patches.AppLook.Part;
import app.morphe.extension.reddit.patches.AvatarShapePatch.AvatarShape;
import app.morphe.extension.reddit.patches.CornerStylePatch.CornerStyle;
import app.morphe.extension.reddit.patches.LoadingStylePatch.LoadingStyle;
import app.morphe.extension.reddit.patches.PostButtonStylePatch.PostButtonStyle;
import app.morphe.extension.reddit.patches.PostCardStylePatch.PostCardStyle;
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
 * Built-in looks, My look, matching and applying.
 */
public final class AppLooks {

    static final List<Setting<?>> ALL_BAR_SETTINGS = List.of(
            Settings.GLASS_NAVIGATION_BAR,
            Settings.GLASS_NAVIGATION_BAR_COLOR,
            Settings.GLASS_NAVIGATION_BAR_STYLE,
            Settings.GLASS_NAVIGATION_BAR_OPACITY,
            Settings.GLASS_NAVIGATION_BAR_STRENGTH,
            Settings.GLASS_NAVIGATION_BAR_BLUR,
            Settings.GLASS_NAVIGATION_BAR_SHINE,
            Settings.GLASS_NAVIGATION_BAR_READABILITY,
            Settings.GLASS_NAVIGATION_BAR_GRAIN,
            Settings.GLASS_NAVIGATION_BAR_REFRACTION,
            Settings.GLASS_NAVIGATION_BAR_ROUND_ENDS,
            Settings.GLASS_NAVIGATION_BAR_HEIGHT,
            Settings.GLASS_NAVIGATION_BAR_WIDTH,
            Settings.GLASS_NAVIGATION_BAR_POSITION,
            Settings.GLASS_NAVIGATION_BAR_SHOW_LABELS,
            Settings.GLASS_NAVIGATION_BAR_LABELS_SELECTED_ONLY,
            Settings.GLASS_NAVIGATION_BAR_LABEL_BESIDE_ICON,
            Settings.GLASS_NAVIGATION_BAR_SLIDING_SELECTION,
            Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON,
            Settings.HIGH_CONTRAST_NAVIGATION_BUTTONS
    );

    @Nullable
    private static AppLooks instance;

    private final Set<Setting<?>> supported;
    private final Set<Setting<?>> supportedExtras;
    private final boolean themeSupported;
    private final List<AppLook> builtIn;

    @Nullable
    private String cachedMineRaw;
    @Nullable
    private AppLook cachedMine;
    @Nullable
    private Map<Setting<?>, Object> valuesBeforeApply;

    AppLooks(Set<Setting<?>> supported, boolean themeSupported) {
        this(supported, Collections.emptySet(), themeSupported);
    }

    AppLooks(Set<Setting<?>> supported, Set<Setting<?>> supportedExtras, boolean themeSupported) {
        this(supported, supportedExtras, themeSupported, UnaryOperator.identity());
    }

    private AppLooks(Set<Setting<?>> supported, Set<Setting<?>> supportedExtras,
                     boolean themeSupported, UnaryOperator<TabStyle> supportedTabStyle) {
        this.supported = Collections.unmodifiableSet(new LinkedHashSet<>(supported));
        this.supportedExtras = Collections.unmodifiableSet(new LinkedHashSet<>(supportedExtras));
        this.themeSupported = themeSupported;
        this.builtIn = List.of(
                buildBuiltIn(Id.REDDIT, GlassNavigationBarPreset.REDDIT, null,
                        TabStyle.REDDIT, CornerStyle.REDDIT, TitleStyle.REDDIT,
                        LoadingStyle.REDDIT, PostButtonStyle.REDDIT, PostCardStyle.REDDIT,
                        AvatarShape.REDDIT, ThemeColorPreset.REDDIT, supportedTabStyle),
                buildBuiltIn(Id.MATERIAL, GlassNavigationBarPreset.MATERIAL, null,
                        TabStyle.FILLED, CornerStyle.EXPRESSIVE, TitleStyle.EXPRESSIVE,
                        LoadingStyle.EXPRESSIVE, PostButtonStyle.JOINED_TONAL, PostCardStyle.MATCH,
                        AvatarShape.REDDIT, ThemeColorPreset.WALLPAPER, supportedTabStyle),
                buildBuiltIn(Id.IOS, GlassNavigationBarPreset.IOS, Boolean.TRUE,
                        TabStyle.GLASS, CornerStyle.ROUNDER, TitleStyle.REDDIT,
                        LoadingStyle.REDDIT, PostButtonStyle.REDDIT, PostCardStyle.FULL,
                        AvatarShape.REDDIT, ThemeColorPreset.AMOLED, supportedTabStyle),
                buildBuiltIn(Id.ONE_UI, GlassNavigationBarPreset.ONE_UI, null,
                        TabStyle.FILLED, CornerStyle.EXPRESSIVE, TitleStyle.LARGER,
                        LoadingStyle.REDDIT, PostButtonStyle.JOINED, PostCardStyle.REDDIT,
                        AvatarShape.SOFT_SQUARE, ThemeColorPreset.AMOLED, supportedTabStyle),
                buildBuiltIn(Id.COLOR_OS, GlassNavigationBarPreset.COLOR_OS, null,
                        TabStyle.GLASS, CornerStyle.ROUNDER, TitleStyle.REDDIT,
                        LoadingStyle.REDDIT, PostButtonStyle.JOINED, PostCardStyle.FADE,
                        AvatarShape.REDDIT, ThemeColorPreset.REDDIT, supportedTabStyle),
                buildBuiltIn(Id.HARMONY_OS, GlassNavigationBarPreset.HARMONY_OS, Boolean.TRUE,
                        TabStyle.GLASS, CornerStyle.ROUNDER, TitleStyle.REDDIT,
                        LoadingStyle.REDDIT, PostButtonStyle.REDDIT, PostCardStyle.FADE,
                        AvatarShape.SOFT_SQUARE, ThemeColorPreset.REDDIT, supportedTabStyle)
        );
    }

    public static AppLooks get() {
        AppLooks current = instance;
        if (current == null) {
            current = createDefault();
            instance = current;
        }
        return current;
    }

    private static AppLooks createDefault() {
        Set<Setting<?>> supported = new LinkedHashSet<>();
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
        Set<Setting<?>> supportedExtras = new LinkedHashSet<>();
        if (barSearchSupported) {
            supportedExtras.add(Settings.GLASS_NAVIGATION_BAR_SEARCH_SIDE);
            supportedExtras.add(Settings.GLASS_NAVIGATION_BAR_TOP_TABS_WIDTH);
            supportedExtras.add(Settings.GLASS_NAVIGATION_BAR_TOP_TABS_HEIGHT);
        }
        if (HideNavigationButtonsPatch.isPatchIncluded()) {
            supportedExtras.add(Settings.NAVIGATION_BAR_TABS);
            supportedExtras.add(Settings.NAVIGATION_BAR_FAVORITE_SUBREDDIT);
            supportedExtras.add(Settings.NAVIGATION_BAR_CUSTOM_FEED);
            supportedExtras.add(Settings.NAVIGATION_BAR_CUSTOM_FEED_NAME);
        }
        if (NavigationIconSizePatch.isPatchIncluded()) {
            supportedExtras.add(Settings.NAVIGATION_ICON_SIZE);
        }
        if (NavigationLabelSizePatch.isPatchIncluded()) {
            supportedExtras.add(Settings.NAVIGATION_LABEL_SIZE);
        }
        if (HideSearchBarLogoPatch.isPatchIncluded()) {
            supportedExtras.add(Settings.HIDE_SEARCH_BAR_LOGO);
        }
        if (CustomizeSearchBarPatch.isPatchIncluded()) {
            supportedExtras.add(Settings.SEARCH_BAR_TEXT);
            supportedExtras.add(Settings.SEARCH_BAR_HEIGHT);
            supportedExtras.add(Settings.SEARCH_BAR_OUTLINE);
        }
        if (ImmersiveModePatch.isPatchIncluded()) {
            supportedExtras.add(Settings.IMMERSIVE_MODE);
        }
        if (SeeThroughStatusBarPatch.isPatchIncluded()) {
            supportedExtras.add(Settings.SEE_THROUGH_STATUS_BAR);
            supportedExtras.add(Settings.SEE_THROUGH_STATUS_BAR_FADE);
        }
        if (PostCardStylePatch.isPatchIncluded()) {
            supportedExtras.add(Settings.POST_CARD_BUTTONS);
        }
        if (RoundedPostCardsPatch.isPatchIncluded()) {
            supportedExtras.add(Settings.FEED_CARDS);
            supportedExtras.add(Settings.FEED_CARDS_CORNER);
            supportedExtras.add(Settings.FEED_CARDS_SPACING);
            supportedExtras.add(Settings.FEED_CARDS_STACKED);
            supportedExtras.add(Settings.FEED_CARDS_STACK_COUNT);
            supportedExtras.add(Settings.FEED_CARDS_STACK_DIM_AMOUNT);
            if (RoundedPostCardsPatch.isStackBlurSupported()) {
                supportedExtras.add(Settings.FEED_CARDS_STACK_BLUR_AMOUNT);
            }
        }
        if (FullWidthFeedMediaPatch.isPatchIncluded()) {
            supportedExtras.add(Settings.FULL_WIDTH_FEED_MEDIA);
        }
        if (ColorizeCommentIndentLinesPatch.isPatchIncluded()) {
            supportedExtras.add(Settings.COLORIZE_COMMENT_INDENT_LINES);
            supportedExtras.add(Settings.COLORIZE_COMMENT_INDENT_LINES_PALETTE);
        }
        if (CustomFontPatch.isPatchIncluded()) {
            supportedExtras.add(Settings.CUSTOM_FONT);
            supportedExtras.add(Settings.CUSTOM_FONT_FILE_PATH);
        }
        if (ForceSystemFontPatch.isPatchIncluded()) {
            supportedExtras.add(Settings.FORCE_SYSTEM_FONT);
        }
        final boolean themeSupported = ThemePatch.isPatchIncluded();
        if (themeSupported) {
            for (ThemeColorRole role : ThemeColorRole.values()) {
                for (boolean dark : new boolean[]{false, true}) {
                    supported.add(role.getSetting(dark));
                    supported.add(role.getColorSetting(dark));
                }
            }
            if (ThemePatch.isAccentSupported()) {
                supported.add(Settings.THEME_ACCENT);
                supported.add(Settings.THEME_ACCENT_COLOR);
                supportedExtras.add(Settings.THEME_UPVOTE);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                supportedExtras.add(Settings.THEME_LOGO);
                supportedExtras.add(Settings.THEME_MATERIAL_YOU_STRENGTH);
            }
        }
        return new AppLooks(supported, supportedExtras, themeSupported, TabStylePatch::getSupportedStyle);
    }

    private AppLook buildBuiltIn(Id id,
                                 GlassNavigationBarPreset barPreset,
                                 @Nullable Boolean searchOverride,
                                 TabStyle tabStyle,
                                 CornerStyle cornerStyle,
                                 TitleStyle titleStyle,
                                 LoadingStyle loadingStyle,
                                 PostButtonStyle postButtonStyle,
                                 PostCardStyle postCardStyle,
                                 AvatarShape avatarShape,
                                 ThemeColorPreset theme,
                                 UnaryOperator<TabStyle> supportedTabStyle) {
        Map<Setting<?>, Object> map = new LinkedHashMap<>();
        for (Setting<?> setting : ALL_BAR_SETTINGS) {
            if (!supported.contains(setting)) {
                continue;
            }
            if (setting == Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON && searchOverride != null) {
                map.put(setting, searchOverride);
            } else {
                map.put(setting, barPreset.valueFor(setting));
            }
        }

        final boolean barOn = barPreset.valueFor(Settings.GLASS_NAVIGATION_BAR);
        final boolean searchOn = searchOverride != null
                ? searchOverride
                : barPreset.valueFor(Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON);
        if (barOn && searchOn && supported.contains(Settings.GLASS_NAVIGATION_BAR_TOP_TABS)) {
            map.put(Settings.GLASS_NAVIGATION_BAR_TOP_TABS, Boolean.TRUE);
        }

        if (supported.contains(Settings.TAB_STYLE) && tabStyle == supportedTabStyle.apply(tabStyle)) {
            map.put(Settings.TAB_STYLE, tabStyle);
        }
        putIfSupported(map, Settings.CORNER_STYLE, cornerStyle);
        putIfSupported(map, Settings.TITLE_STYLE, titleStyle);
        putIfSupported(map, Settings.LOADING_STYLE, loadingStyle);
        putIfSupported(map, Settings.POST_BUTTON_STYLE, postButtonStyle);
        putIfSupported(map, Settings.POST_CARD_STYLE, postCardStyle);
        putIfSupported(map, Settings.AVATAR_SHAPE, avatarShape);

        if (themeSupported && theme.isAvailable()) {
            for (ThemeColorPreset.PresetValue<?> presetValue : theme.values) {
                if (supported.contains(presetValue.setting())) {
                    map.put(presetValue.setting(), presetValue.value());
                }
            }
        }

        return new AppLook(id, map);
    }

    private <T> void putIfSupported(Map<Setting<?>, Object> map, Setting<T> setting, T value) {
        if (supported.contains(setting)) {
            map.put(setting, value);
        }
    }

    public boolean isAvailable() {
        int parts = 0;
        for (Setting<?> setting : ALL_BAR_SETTINGS) {
            if (setting != Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON && supported.contains(setting)) {
                parts++;
                break;
            }
        }
        if (supported.contains(Settings.TAB_STYLE)) parts++;
        if (supported.contains(Settings.CORNER_STYLE)) parts++;
        if (supported.contains(Settings.TITLE_STYLE)) parts++;
        if (supported.contains(Settings.LOADING_STYLE)) parts++;
        if (supported.contains(Settings.POST_BUTTON_STYLE)) parts++;
        if (supported.contains(Settings.POST_CARD_STYLE)) parts++;
        if (supported.contains(Settings.AVATAR_SHAPE)) parts++;
        if (themeSupported) parts++;
        return parts >= 2;
    }

    public List<AppLook> getAvailableLooks() {
        AppLook mine = getMine();
        List<AppLook> looks = new ArrayList<>(builtIn.size() + (mine != null ? 1 : 0));
        for (AppLook look : builtIn) {
            looks.add(look);
            if (look.id == Id.REDDIT && mine != null) {
                looks.add(mine);
            }
        }
        return looks;
    }

    public AppLook getBuiltIn(Id id) {
        for (AppLook look : builtIn) {
            if (look.id == id) {
                return look;
            }
        }
        throw new IllegalArgumentException("Not a built-in look: " + id);
    }

    public List<Part> getChangedParts(AppLook look) {
        List<Part> parts = new ArrayList<>();
        collectChanges(look, parts);
        return parts;
    }

    public List<Setting<?>> getChangedExtras(AppLook look) {
        List<Setting<?>> changed = new ArrayList<>();
        for (Setting<?> setting : supportedExtras) {
            if (look.sets(setting)
                    && setting.isAvailable()
                    && !Objects.equals(setting.get(), look.valueOf(setting))) {
                changed.add(setting);
            }
        }
        return changed;
    }

    public boolean matches(AppLook look) {
        return getChangedParts(look).isEmpty() && getChangedExtras(look).isEmpty();
    }

    public boolean needsRestart(AppLook look) {
        if (collectChanges(look, null)) {
            return true;
        }
        for (Setting<?> setting : getChangedExtras(look)) {
            if (setting.rebootApp) {
                return true;
            }
        }
        return false;
    }

    private boolean collectChanges(AppLook look, @Nullable List<Part> parts) {
        boolean restart = false;
        final boolean hasBarSetting = isActive(look, Settings.GLASS_NAVIGATION_BAR);
        final boolean barNow = hasBarSetting && Settings.GLASS_NAVIGATION_BAR.get();
        final boolean barLook = hasBarSetting && look.valueOf(Settings.GLASS_NAVIGATION_BAR);
        final boolean bothBarsOff = hasBarSetting && !barNow && !barLook;

        boolean barChanged = false;
        for (Setting<?> setting : ALL_BAR_SETTINGS) {
            if (setting == Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON || !isActive(look, setting)) {
                continue;
            }
            if (bothBarsOff && setting != Settings.GLASS_NAVIGATION_BAR
                    && setting != Settings.HIGH_CONTRAST_NAVIGATION_BUTTONS) {
                continue;
            }
            if (!Objects.equals(setting.get(), look.valueOf(setting))) {
                barChanged = true;
                if (setting.rebootApp) {
                    restart = true;
                }
            }
        }
        if (barChanged && parts != null) {
            parts.add(Part.BAR);
        }

        if (!bothBarsOff && isActive(look, Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON)) {
            final boolean searchNow = (!hasBarSetting || barNow)
                    && Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON.get();
            final boolean searchLook = (!hasBarSetting || barLook)
                    && look.valueOf(Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON);
            if (searchNow != searchLook) {
                if (parts != null) {
                    parts.add(Part.SEARCH);
                }
                if (Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON.rebootApp) {
                    restart = true;
                }
            }
        }

        if (!bothBarsOff && barLook
                && isActive(look, Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON)
                && look.valueOf(Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON)
                && isActive(look, Settings.GLASS_NAVIGATION_BAR_TOP_TABS)
                && !Objects.equals(Settings.GLASS_NAVIGATION_BAR_TOP_TABS.get(),
                look.valueOf(Settings.GLASS_NAVIGATION_BAR_TOP_TABS))) {
            if (parts != null) {
                parts.add(Part.HOME_TABS);
            }
            if (Settings.GLASS_NAVIGATION_BAR_TOP_TABS.rebootApp) {
                restart = true;
            }
        }

        restart |= checkPart(look, parts, Part.TABS, Settings.TAB_STYLE);
        restart |= checkPart(look, parts, Part.CORNERS, Settings.CORNER_STYLE);
        restart |= checkPart(look, parts, Part.TITLES, Settings.TITLE_STYLE);
        restart |= checkPart(look, parts, Part.LOADING, Settings.LOADING_STYLE);
        restart |= checkPart(look, parts, Part.BUTTONS, Settings.POST_BUTTON_STYLE);
        restart |= checkPart(look, parts, Part.CARDS, Settings.POST_CARD_STYLE);
        restart |= checkPart(look, parts, Part.AVATARS, Settings.AVATAR_SHAPE);

        if (isColorsChanged(look)) {
            if (parts != null) {
                parts.add(Part.COLORS);
            }
            restart = true;
        }

        return restart;
    }

    private boolean checkPart(AppLook look, @Nullable List<Part> parts, Part part, Setting<?> setting) {
        if (!isActive(look, setting) || Objects.equals(setting.get(), look.valueOf(setting))) {
            return false;
        }
        if (parts != null) {
            parts.add(part);
        }
        return setting.rebootApp;
    }

    private boolean isColorsChanged(AppLook look) {
        if (!themeSupported) {
            return false;
        }
        for (ThemeColorRole role : ThemeColorRole.values()) {
            for (boolean dark : new boolean[]{false, true}) {
                if (isColorChoiceChanged(look, role.getSetting(dark), role.getColorSetting(dark),
                        ThemeBackground.CUSTOM)) {
                    return true;
                }
            }
        }
        return isColorChoiceChanged(look, Settings.THEME_ACCENT, Settings.THEME_ACCENT_COLOR,
                ThemeAccent.CUSTOM);
    }

    private <T extends Enum<T>> boolean isColorChoiceChanged(AppLook look,
                                                             Setting<T> choiceSetting,
                                                             Setting<String> colorSetting,
                                                             T customValue) {
        if (!isActive(look, choiceSetting)) {
            return false;
        }
        T current = choiceSetting.get();
        T target = look.valueOf(choiceSetting);
        if (!current.equals(target)) {
            return true;
        }
        if (current == customValue && isActive(look, colorSetting)) {
            return !colorSetting.get().equalsIgnoreCase(look.valueOf(colorSetting));
        }
        return false;
    }

    private boolean isActive(AppLook look, Setting<?> setting) {
        return supported.contains(setting) && look.sets(setting);
    }

    @Nullable
    public AppLook getCurrent() {
        String selectedName = Settings.APP_LOOK_SELECTED.get();
        if (!selectedName.isEmpty()) {
            AppLook selected = findByIdName(selectedName);
            if (selected != null) {
                if (matches(selected)) {
                    return selected;
                }
                // Keep a My look with only extra changes from matching an identical built-in look.
                if (selected.id == Id.MINE && getChangedParts(selected).isEmpty()) {
                    return null;
                }
            }
        }
        AppLook mine = getMine();
        if (mine != null && matches(mine)) {
            return mine;
        }
        for (AppLook look : builtIn) {
            if (matches(look)) {
                return look;
            }
        }
        return null;
    }

    @Nullable
    private AppLook findByIdName(String name) {
        if (Id.MINE.name().equals(name)) {
            return getMine();
        }
        for (AppLook look : builtIn) {
            if (look.id.name().equals(name)) {
                return look;
            }
        }
        return null;
    }

    public void apply(AppLook look) {
        final boolean restart = needsRestart(look);
        if (restart && valuesBeforeApply == null) {
            Map<Setting<?>, Object> snapshot = new LinkedHashMap<>();
            recordRebootValues(snapshot, supported);
            recordRebootValues(snapshot, supportedExtras);
            valuesBeforeApply = snapshot;
        }
        for (Setting<?> setting : supported) {
            if (look.sets(setting)) {
                saveSetting(look, setting);
            }
        }
        for (Setting<?> setting : supportedExtras) {
            if (look.sets(setting)) {
                saveSetting(look, setting);
            }
        }
        Settings.APP_LOOK_SELECTED.save(look.id.name());
        if (restart) {
            AbstractPreferenceFragment.setRestartNeeded();
        }
    }

    private static void recordRebootValues(Map<Setting<?>, Object> snapshot, Set<Setting<?>> settings) {
        for (Setting<?> setting : settings) {
            if (setting.rebootApp) {
                snapshot.put(setting, setting.get());
            }
        }
    }

    public boolean isRestartPending() {
        Map<Setting<?>, Object> before = valuesBeforeApply;
        if (before == null) {
            return false;
        }
        for (Map.Entry<Setting<?>, Object> entry : before.entrySet()) {
            if (!Objects.equals(entry.getValue(), entry.getKey().get())) {
                return true;
            }
        }
        return false;
    }

    private static <T> void saveSetting(AppLook look, Setting<T> setting) {
        setting.save(look.valueOf(setting));
    }

    public void select(AppLook look) {
        Settings.APP_LOOK_SELECTED.save(look.id.name());
    }

    @Nullable
    public AppLook getMine() {
        String raw = Settings.APP_LOOK_MINE.get();
        if (raw.isEmpty()) {
            cachedMineRaw = raw;
            cachedMine = null;
            return null;
        }
        if (raw.equals(cachedMineRaw)) {
            return cachedMine;
        }
        cachedMineRaw = raw;
        try {
            JSONObject json = new JSONObject(raw);
            Map<Setting<?>, Object> values = new LinkedHashMap<>();
            for (Setting<?> setting : supported) {
                values.put(setting, parseValue(json, setting));
            }
            for (Setting<?> setting : supportedExtras) {
                if (json.has(setting.key)) {
                    values.put(setting, parseValue(json, setting));
                }
            }
            cachedMine = new AppLook(Id.MINE, values);
        } catch (JSONException ex) {
            Logger.printException(() -> "Invalid saved app look", ex);
            cachedMine = null;
        }
        return cachedMine;
    }

    public boolean saveMine() {
        try {
            JSONObject json = new JSONObject();
            for (Setting<?> setting : supported) {
                json.put(setting.key, String.valueOf(setting.get()));
            }
            for (Setting<?> setting : supportedExtras) {
                json.put(setting.key, String.valueOf(setting.get()));
            }
            Settings.APP_LOOK_MINE.save(json.toString());
            Settings.APP_LOOK_SELECTED.save(Id.MINE.name());
            return true;
        } catch (JSONException ex) {
            Logger.printException(() -> "Failed to save app look", ex);
            return false;
        }
    }

    public boolean isMineChanged() {
        return getMine() != null
                && getCurrent() == null
                && Id.MINE.name().equals(Settings.APP_LOOK_SELECTED.get());
    }

    public boolean isUpdateAvailable() {
        return getMine() != null && getCurrent() == null;
    }

    public boolean isMineInUse() {
        AppLook current = getCurrent();
        return current != null && current.id == Id.MINE;
    }

    public void removeMine() {
        if (isMineInUse()) {
            apply(getBuiltIn(Id.REDDIT));
        } else if (Id.MINE.name().equals(Settings.APP_LOOK_SELECTED.get())) {
            Settings.APP_LOOK_SELECTED.resetToDefault();
        }
        Settings.APP_LOOK_MINE.resetToDefault();
    }

    @SuppressWarnings("unchecked")
    private static <T> T parseValue(JSONObject json, Setting<T> setting) {
        if (!json.has(setting.key) || json.isNull(setting.key)) {
            return setting.defaultValue;
        }
        Object opt = json.opt(setting.key);
        if (opt == null || JSONObject.NULL.equals(opt)) {
            return setting.defaultValue;
        }
        Object def = setting.defaultValue;
        if (def instanceof String) {
            return opt instanceof String string ? (T) string : setting.defaultValue;
        }
        String raw = opt instanceof String string ? string : String.valueOf(opt);
        if (def instanceof Boolean) {
            if ("true".equals(raw)) {
                return (T) Boolean.TRUE;
            }
            if ("false".equals(raw)) {
                return (T) Boolean.FALSE;
            }
            return setting.defaultValue;
        }
        if (def instanceof Integer) {
            try {
                return (T) Integer.valueOf(raw);
            } catch (NumberFormatException ex) {
                return setting.defaultValue;
            }
        }
        if (def instanceof Enum<?> enumDefault) {
            return (T) parseEnum(raw, enumDefault);
        }
        return setting.defaultValue;
    }

    private static Enum<?> parseEnum(String name, Enum<?> fallback) {
        for (Enum<?> value : fallback.getDeclaringClass().getEnumConstants()) {
            if (value.name().equals(name)) {
                return value;
            }
        }
        return fallback;
    }
}
