/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7456
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

import app.morphe.extension.reddit.patches.AppLook.Id;
import app.morphe.extension.reddit.patches.AppLook.Part;
import app.morphe.extension.reddit.patches.CornerStylePatch.CornerStyle;
import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.GlassSearchButtonSide;
import app.morphe.extension.reddit.patches.RoundedPostCardsPatch.FeedCardColor;
import app.morphe.extension.reddit.patches.TabStylePatch.TabStyle;
import app.morphe.extension.reddit.patches.ThemePatch.ThemeAccent;
import app.morphe.extension.reddit.patches.ThemePatch.ThemeBackground;
import app.morphe.extension.reddit.patches.ThemePatch.ThemeColorRole;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.TestEnvironment;
import app.morphe.extension.shared.settings.Setting;

public class AppLooksTest {

    private static Set<Setting<?>> allSettings;
    private static Set<Setting<?>> extraSettings;

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
        allSettings = createAllSettings();
        extraSettings = createExtraSettings();
    }

    @After
    public void resetSettings() {
        for (Setting<?> setting : allSettings) {
            setting.resetToDefault();
        }
        for (Setting<?> setting : extraSettings) {
            setting.resetToDefault();
        }
        Settings.APP_LOOK_SELECTED.resetToDefault();
        Settings.APP_LOOK_MINE.resetToDefault();
    }

    private static Set<Setting<?>> createAllSettings() {
        Set<Setting<?>> settings = new LinkedHashSet<>(GlassNavigationBarPreset.ALL_SETTINGS);
        settings.add(Settings.GLASS_NAVIGATION_BAR_TOP_TABS);
        settings.add(Settings.TAB_STYLE);
        settings.add(Settings.CORNER_STYLE);
        settings.add(Settings.TITLE_STYLE);
        settings.add(Settings.LOADING_STYLE);
        settings.add(Settings.POST_BUTTON_STYLE);
        settings.add(Settings.POST_CARD_STYLE);
        settings.add(Settings.AVATAR_SHAPE);
        for (ThemeColorRole role : ThemeColorRole.values()) {
            for (boolean dark : new boolean[]{false, true}) {
                settings.add(role.getSetting(dark));
                settings.add(role.getColorSetting(dark));
            }
        }
        settings.add(Settings.THEME_ACCENT);
        settings.add(Settings.THEME_ACCENT_COLOR);
        return settings;
    }

    private static Set<Setting<?>> createExtraSettings() {
        Set<Setting<?>> settings = new LinkedHashSet<>();
        settings.add(Settings.GLASS_NAVIGATION_BAR_SEARCH_SIDE);
        settings.add(Settings.GLASS_NAVIGATION_BAR_TOP_TABS_WIDTH);
        settings.add(Settings.GLASS_NAVIGATION_BAR_TOP_TABS_HEIGHT);
        settings.add(Settings.NAVIGATION_BAR_TABS);
        settings.add(Settings.NAVIGATION_BAR_FAVORITE_SUBREDDIT);
        settings.add(Settings.NAVIGATION_BAR_CUSTOM_FEED);
        settings.add(Settings.NAVIGATION_BAR_CUSTOM_FEED_NAME);
        settings.add(Settings.NAVIGATION_ICON_SIZE);
        settings.add(Settings.NAVIGATION_LABEL_SIZE);
        settings.add(Settings.HIDE_SEARCH_BAR_LOGO);
        settings.add(Settings.SEARCH_BAR_TEXT);
        settings.add(Settings.SEARCH_BAR_HEIGHT);
        settings.add(Settings.SEARCH_BAR_OUTLINE);
        settings.add(Settings.IMMERSIVE_MODE);
        settings.add(Settings.SEE_THROUGH_STATUS_BAR);
        settings.add(Settings.SEE_THROUGH_STATUS_BAR_FADE);
        settings.add(Settings.POST_CARD_BUTTONS);
        settings.add(Settings.FEED_CARDS);
        settings.add(Settings.FEED_CARDS_COLOR);
        settings.add(Settings.FEED_CARDS_CORNER);
        settings.add(Settings.FEED_CARDS_SPACING);
        settings.add(Settings.FEED_CARDS_STACKED);
        settings.add(Settings.FEED_CARDS_STACK_COUNT);
        settings.add(Settings.FEED_CARDS_STACK_DIM_AMOUNT);
        settings.add(Settings.FEED_CARDS_STACK_BLUR_AMOUNT);
        settings.add(Settings.FULL_WIDTH_FEED_MEDIA);
        settings.add(Settings.COLORIZE_COMMENT_INDENT_LINES);
        settings.add(Settings.COLORIZE_COMMENT_INDENT_LINES_PALETTE);
        settings.add(Settings.CUSTOM_FONT);
        settings.add(Settings.CUSTOM_FONT_FILE_PATH);
        settings.add(Settings.FORCE_SYSTEM_FONT);
        settings.add(Settings.THEME_UPVOTE);
        settings.add(Settings.THEME_LOGO);
        settings.add(Settings.THEME_MATERIAL_YOU_STRENGTH);
        return settings;
    }

    private static AppLooks allLooks() {
        return new AppLooks(allSettings, extraSettings, UnaryOperator.identity());
    }

    @Test
    public void everyBuiltInLookIsInUseAfterApplyingIt() {
        AppLooks looks = allLooks();
        for (Id id : Id.values()) {
            if (id == Id.MINE) continue;
            AppLook look = looks.getLook(id);
            looks.apply(look);
            AppLook current = looks.getCurrent();
            assertNotNull(current);
            assertEquals(id, current.id);
            assertTrue(looks.getChangedParts(look).isEmpty());
        }
    }

    @Test
    public void tabStyleIsReducedToTheSupportedParts() {
        // Only filled tabs are supported.
        AppLooks looks = new AppLooks(allSettings, extraSettings,
                style -> style.filled ? TabStyle.FILLED : TabStyle.REDDIT);

        looks.apply(looks.getLook(Id.MATERIAL));
        assertEquals(TabStyle.FILLED, Settings.TAB_STYLE.get());

        AppLook ios = looks.getLook(Id.IOS);
        assertTrue(looks.getChangedParts(ios).contains(Part.TABS));
        looks.apply(ios);
        assertEquals(TabStyle.REDDIT, Settings.TAB_STYLE.get());

        Settings.TAB_STYLE.save(TabStyle.GLASS_FILLED);
        looks.saveMine();
        AppLook mine = looks.getMine();
        assertNotNull(mine);
        assertEquals(TabStyle.FILLED, mine.valueOf(Settings.TAB_STYLE));
    }

    @Test
    public void barPresetsAndLooksShareValues() {
        AppLooks looks = allLooks();

        looks.apply(looks.getLook(Id.MATERIAL));
        assertEquals(GlassNavigationBarPreset.MATERIAL, GlassNavigationBarPreset.current());

        looks.apply(looks.getLook(Id.IOS));
        assertEquals(GlassNavigationBarPreset.IOS, GlassNavigationBarPreset.find(Setting::get, false));
    }

    @Test
    public void mineWithSameValuesAsBuiltInStaysSelectedUntilBuiltInIsSelected() {
        AppLooks looks = allLooks();
        AppLook material = looks.getLook(Id.MATERIAL);

        looks.apply(material);
        looks.saveMine();

        AppLook current = looks.getCurrent();
        assertNotNull(current);
        assertEquals(Id.MINE, current.id);

        looks.select(material);
        current = looks.getCurrent();
        assertNotNull(current);
        assertEquals(Id.MATERIAL, current.id);
    }

    @Test
    public void mineChangedTracksEditsOnlyWhenMineIsSelected() {
        AppLooks looks = allLooks();
        AppLook oneUi = looks.getLook(Id.ONE_UI);

        looks.apply(oneUi);
        Settings.CORNER_STYLE.save(CornerStyle.ROUNDER);
        assertFalse(looks.isMineChanged());

        looks.apply(oneUi);
        looks.saveMine();
        assertFalse(looks.isMineChanged());

        Settings.CORNER_STYLE.save(CornerStyle.ROUNDER);
        assertTrue(looks.isMineChanged());

        looks.saveMine();
        assertFalse(looks.isMineChanged());
        AppLook current = looks.getCurrent();
        assertNotNull(current);
        assertEquals(Id.MINE, current.id);
    }

    @Test
    public void updateAvailableTracksCustomSetupFromAnotherLook() {
        AppLooks looks = allLooks();
        AppLook ios = looks.getLook(Id.IOS);

        assertFalse(looks.isUpdateAvailable());
        looks.apply(ios);
        Settings.CORNER_STYLE.save(CornerStyle.EXPRESSIVE);
        assertNull(looks.getCurrent());
        assertFalse(looks.isUpdateAvailable());

        looks.apply(looks.getLook(Id.ONE_UI));
        looks.saveMine();

        looks.apply(ios);
        assertFalse(looks.isUpdateAvailable());

        Settings.CORNER_STYLE.save(CornerStyle.EXPRESSIVE);
        assertTrue(looks.isUpdateAvailable());
        assertFalse(looks.isMineChanged());

        looks.saveMine();
        assertFalse(looks.isUpdateAvailable());
        AppLook current = looks.getCurrent();
        assertNotNull(current);
        assertEquals(Id.MINE, current.id);
    }

    @Test
    public void removingMineInUseAppliesRedditAndNotInUseKeepsOtherSettings() {
        AppLooks looks = allLooks();
        AppLook ios = looks.getLook(Id.IOS);

        looks.apply(ios);
        looks.saveMine();
        assertTrue(looks.isMineInUse());

        looks.removeMine();
        assertNull(looks.getMine());
        AppLook current = looks.getCurrent();
        assertNotNull(current);
        assertEquals(Id.REDDIT, current.id);

        looks.apply(ios);
        looks.saveMine();
        AppLook colorOs = looks.getLook(Id.COLOR_OS);
        looks.apply(colorOs);
        assertFalse(looks.isMineInUse());

        looks.removeMine();
        assertNull(looks.getMine());
        current = looks.getCurrent();
        assertNotNull(current);
        assertEquals(Id.COLOR_OS, current.id);
        assertEquals(TabStyle.GLASS, Settings.TAB_STYLE.get());
        assertEquals(CornerStyle.ROUNDER, Settings.CORNER_STYLE.get());
    }

    @Test
    public void brokenJsonReturnsNullAndInvalidFieldsFallBackToDefaults() throws JSONException {
        AppLooks looks = allLooks();

        Settings.APP_LOOK_MINE.save("{not valid json");
        assertNull(looks.getMine());

        JSONObject partial = new JSONObject();
        partial.put(Settings.CORNER_STYLE.key, "NOT_A_CORNER_STYLE");
        partial.put(Settings.GLASS_NAVIGATION_BAR_OPACITY.key, "abc");
        partial.put(Settings.GLASS_NAVIGATION_BAR.key, "yes");
        partial.put(Settings.TAB_STYLE.key, TabStyle.FILLED.name());
        Settings.APP_LOOK_MINE.save(partial.toString());

        AppLook mine = looks.getMine();
        assertNotNull(mine);
        assertEquals(Settings.CORNER_STYLE.defaultValue, mine.valueOf(Settings.CORNER_STYLE));
        assertEquals(Settings.GLASS_NAVIGATION_BAR_OPACITY.defaultValue,
                mine.valueOf(Settings.GLASS_NAVIGATION_BAR_OPACITY));
        assertEquals(Settings.GLASS_NAVIGATION_BAR.defaultValue,
                mine.valueOf(Settings.GLASS_NAVIGATION_BAR));
        assertEquals(Settings.POST_CARD_STYLE.defaultValue, mine.valueOf(Settings.POST_CARD_STYLE));
        assertEquals(TabStyle.FILLED, mine.valueOf(Settings.TAB_STYLE));
    }

    @Test
    public void barOffInBothIgnoresOtherBarSettingsButComparesHighContrast() {
        AppLooks looks = allLooks();
        AppLook reddit = looks.getLook(Id.REDDIT);

        Settings.GLASS_NAVIGATION_BAR.save(false);
        Settings.GLASS_NAVIGATION_BAR_OPACITY.save(42);
        Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON.save(true);
        Settings.GLASS_NAVIGATION_BAR_TOP_TABS.save(false);
        assertTrue(looks.getChangedParts(reddit).isEmpty());

        Settings.HIGH_CONTRAST_NAVIGATION_BUTTONS.save(true);
        assertEquals(List.of(Part.BAR), looks.getChangedParts(reddit));
    }

    @Test
    public void customColorComparesOnlyWhenBothChoicesAreCustomIgnoringCase() {
        AppLooks looks = allLooks();
        AppLook reddit = looks.getLook(Id.REDDIT);

        Settings.THEME_LIGHT.save(ThemeBackground.APP_DEFAULT);
        Settings.THEME_LIGHT_COLOR.save("#112233");
        assertTrue(looks.getChangedParts(reddit).isEmpty());

        Settings.THEME_LIGHT.save(ThemeBackground.CUSTOM);
        Settings.THEME_LIGHT_COLOR.save("#AAbbCC");
        Settings.THEME_ACCENT.save(ThemeAccent.CUSTOM);
        Settings.THEME_ACCENT_COLOR.save("#1122aa");
        looks.saveMine();

        Settings.THEME_LIGHT_COLOR.save("#aaBBcc");
        Settings.THEME_ACCENT_COLOR.save("#1122AA");
        AppLook mine = looks.getMine();
        assertNotNull(mine);
        assertTrue(looks.getChangedParts(mine).isEmpty());

        Settings.THEME_LIGHT_COLOR.save("#000000");
        assertEquals(List.of(Part.COLORS), looks.getChangedParts(mine));
    }

    @Test
    public void unsupportedSettingsAreNotAppliedComparedOrListed() {
        Set<Setting<?>> partial = Set.of(Settings.CORNER_STYLE, Settings.TITLE_STYLE);
        AppLooks looks = new AppLooks(partial, Set.of(), UnaryOperator.identity());
        AppLook material = looks.getLook(Id.MATERIAL);

        assertFalse(material.sets(Settings.TAB_STYLE));
        assertFalse(material.sets(Settings.GLASS_NAVIGATION_BAR));
        assertFalse(material.sets(Settings.THEME_DARK));

        Settings.TAB_STYLE.save(TabStyle.GLASS);
        Settings.GLASS_NAVIGATION_BAR.save(true);
        Settings.THEME_DARK.save(ThemeBackground.PURE_BLACK);

        List<Part> changes = looks.getChangedParts(material);
        assertEquals(List.of(Part.CORNERS, Part.TITLES), changes);

        looks.apply(material);
        assertEquals(CornerStyle.EXPRESSIVE, Settings.CORNER_STYLE.get());
        assertEquals(TabStyle.GLASS, Settings.TAB_STYLE.get());
        assertTrue(Settings.GLASS_NAVIGATION_BAR.get());
        assertEquals(ThemeBackground.PURE_BLACK, Settings.THEME_DARK.get());
    }

    @Test
    public void extraChangeMarksMineChangedAndApplyingRestoresIt() {
        AppLooks looks = allLooks();
        Settings.GLASS_NAVIGATION_BAR.save(true);
        Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON.save(true);
        looks.saveMine();

        Settings.GLASS_NAVIGATION_BAR_SEARCH_SIDE.save(GlassSearchButtonSide.START);
        AppLook mine = looks.getMine();
        assertNotNull(mine);
        assertTrue(looks.isMineChanged());
        assertEquals(List.of(Settings.GLASS_NAVIGATION_BAR_SEARCH_SIDE), looks.getChangedExtras(mine));

        looks.apply(mine);
        assertEquals(GlassSearchButtonSide.END, Settings.GLASS_NAVIGATION_BAR_SEARCH_SIDE.get());
        assertFalse(looks.isMineChanged());
    }

    @Test
    public void mineMatchingBuiltInWithChangedExtraReturnsNullUntilSaved() {
        AppLooks looks = allLooks();
        looks.apply(looks.getLook(Id.MATERIAL));
        looks.saveMine();

        Settings.NAVIGATION_BAR_TABS.save("-Chat");
        assertNull(looks.getCurrent());
        assertTrue(looks.isMineChanged());

        looks.saveMine();
        AppLook current = looks.getCurrent();
        assertNotNull(current);
        assertEquals(Id.MINE, current.id);
    }

    @Test
    public void builtInLooksIgnoreExtras() {
        AppLooks looks = allLooks();
        Settings.GLASS_NAVIGATION_BAR_SEARCH_SIDE.save(GlassSearchButtonSide.START);
        Settings.NAVIGATION_BAR_TABS.save("x");
        Settings.CUSTOM_FONT_FILE_PATH.save("/sdcard/font.ttf");

        looks.apply(looks.getLook(Id.IOS));
        assertEquals(GlassSearchButtonSide.START, Settings.GLASS_NAVIGATION_BAR_SEARCH_SIDE.get());
        assertEquals("x", Settings.NAVIGATION_BAR_TABS.get());
        assertEquals("/sdcard/font.ttf", Settings.CUSTOM_FONT_FILE_PATH.get());
        AppLook current = looks.getCurrent();
        assertNotNull(current);
        assertEquals(Id.IOS, current.id);
    }

    @Test
    public void builtInLooksSetTopTabsHeight() {
        AppLooks looks = allLooks();
        Settings.GLASS_NAVIGATION_BAR_TOP_TABS_HEIGHT.save(140);

        looks.apply(looks.getLook(Id.MATERIAL));
        assertEquals(Integer.valueOf(125), Settings.GLASS_NAVIGATION_BAR_TOP_TABS_HEIGHT.get());

        looks.apply(looks.getLook(Id.IOS));
        assertEquals(Integer.valueOf(100), Settings.GLASS_NAVIGATION_BAR_TOP_TABS_HEIGHT.get());
    }

    @Test
    public void redditResetsLookSettingsAndExtrasExceptUserChoices() {
        AppLooks looks = allLooks();
        Set<Setting<?>> kept = Set.of(
                Settings.NAVIGATION_BAR_TABS,
                Settings.NAVIGATION_BAR_FAVORITE_SUBREDDIT,
                Settings.NAVIGATION_BAR_CUSTOM_FEED,
                Settings.NAVIGATION_BAR_CUSTOM_FEED_NAME,
                Settings.CUSTOM_FONT_FILE_PATH
        );

        looks.apply(looks.getLook(Id.IOS));
        assertTrue(Settings.FEED_CARDS.get());
        assertEquals(Integer.valueOf(20), Settings.FEED_CARDS_CORNER.get());
        assertEquals(ThemeAccent.CUSTOM, Settings.THEME_ACCENT.get());
        assertEquals("#0088FF", Settings.THEME_ACCENT_COLOR.get());

        looks.apply(looks.getLook(Id.REDDIT));
        for (Setting<?> setting : allSettings) {
            if (!kept.contains(setting)) {
                assertEquals(setting.key, setting.defaultValue, setting.get());
            }
        }
        for (Setting<?> setting : extraSettings) {
            if (!kept.contains(setting)) {
                assertEquals(setting.key, setting.defaultValue, setting.get());
            }
        }
        AppLook current = looks.getCurrent();
        assertNotNull(current);
        assertEquals(Id.REDDIT, current.id);
        assertFalse(looks.isRestartPending());
    }

    @Test
    public void redditKeepsUserChoiceSettings() {
        AppLooks looks = allLooks();
        Settings.NAVIGATION_BAR_TABS.save("x");
        Settings.NAVIGATION_BAR_FAVORITE_SUBREDDIT.save("pics");
        Settings.NAVIGATION_BAR_CUSTOM_FEED.save("/user/me/m/feed");
        Settings.NAVIGATION_BAR_CUSTOM_FEED_NAME.save("Feed");
        Settings.CUSTOM_FONT_FILE_PATH.save("/sdcard/font.ttf");

        looks.apply(looks.getLook(Id.REDDIT));
        assertEquals("x", Settings.NAVIGATION_BAR_TABS.get());
        assertEquals("pics", Settings.NAVIGATION_BAR_FAVORITE_SUBREDDIT.get());
        assertEquals("/user/me/m/feed", Settings.NAVIGATION_BAR_CUSTOM_FEED.get());
        assertEquals("Feed", Settings.NAVIGATION_BAR_CUSTOM_FEED_NAME.get());
        assertEquals("/sdcard/font.ttf", Settings.CUSTOM_FONT_FILE_PATH.get());
    }

    @Test
    public void mineWithoutExtrasIgnoresThemUntilResaved() {
        AppLooks looks = allLooks();
        Settings.APP_LOOK_MINE.save(new JSONObject().toString());
        Settings.APP_LOOK_SELECTED.save(Id.MINE);

        Settings.NAVIGATION_ICON_SIZE.save(120);
        assertFalse(looks.isMineChanged());
        AppLook mine = looks.getMine();
        assertNotNull(mine);
        assertTrue(looks.getChangedExtras(mine).isEmpty());

        looks.apply(mine);
        assertEquals(Integer.valueOf(120), Settings.NAVIGATION_ICON_SIZE.get());

        looks.saveMine();
        Settings.NAVIGATION_ICON_SIZE.save(90);
        assertTrue(looks.isMineChanged());
    }

    @Test
    public void disabledChildExtraIsIgnoredWhenParentIsOff() {
        AppLooks looks = allLooks();
        looks.saveMine();

        Settings.FEED_CARDS_CORNER.save(24);
        AppLook mine = looks.getMine();
        assertNotNull(mine);
        assertTrue(looks.getChangedExtras(mine).isEmpty());

        Settings.FEED_CARDS.save(true);
        assertEquals(List.of(Settings.FEED_CARDS, Settings.FEED_CARDS_CORNER),
                looks.getChangedExtras(mine));
    }

    @Test
    public void builtInLooksSetFeedCardColorAndRedditResetsIt() {
        AppLooks looks = allLooks();
        for (Id id : List.of(Id.MATERIAL, Id.IOS, Id.ONE_UI, Id.COLOR_OS, Id.HARMONY_OS)) {
            looks.apply(looks.getLook(id));
            assertEquals(FeedCardColor.valueOf(id.name()), Settings.FEED_CARDS_COLOR.get());
        }

        looks.apply(looks.getLook(Id.REDDIT));
        assertEquals(FeedCardColor.SHADED, Settings.FEED_CARDS_COLOR.get());
    }

    @Test
    public void restartPendingTracksChangesFromFirstApply() {
        AppLooks looks = allLooks();
        assertFalse(looks.isRestartPending());

        looks.apply(looks.getLook(Id.IOS));
        assertTrue(looks.isRestartPending());

        looks.apply(looks.getLook(Id.REDDIT));
        assertFalse(looks.isRestartPending());
    }
}
