/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference.categories;

import android.content.Context;
import android.os.Build;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;

import app.morphe.extension.reddit.patches.AppIconPatch;
import app.morphe.extension.reddit.patches.AppLooks;
import app.morphe.extension.reddit.patches.AvatarShapePatch;
import app.morphe.extension.reddit.patches.ColorizeCommentIndentLinesPatch;
import app.morphe.extension.reddit.patches.CommentPreview;
import app.morphe.extension.reddit.patches.CornerStylePatch;
import app.morphe.extension.reddit.patches.CustomFontPatch;
import app.morphe.extension.reddit.patches.DisableScreenshotPopupPatch;
import app.morphe.extension.reddit.patches.FeedMediaMaxHeightPatch;
import app.morphe.extension.reddit.patches.FinerTextSizePatch;
import app.morphe.extension.reddit.patches.ForceSystemFontPatch;
import app.morphe.extension.reddit.patches.FullWidthFeedMediaPatch;
import app.morphe.extension.reddit.patches.HideExitHintPatch;
import app.morphe.extension.reddit.patches.HideInAppToastsPatch;
import app.morphe.extension.reddit.patches.HideSuspensionBannerPatch;
import app.morphe.extension.reddit.patches.HighQualityAvatarsPatch;
import app.morphe.extension.reddit.patches.LoadingStylePatch;
import app.morphe.extension.reddit.patches.PostButtonStylePatch;
import app.morphe.extension.reddit.patches.PostCardStylePatch;
import app.morphe.extension.reddit.patches.PostCardStylePreview;
import app.morphe.extension.reddit.patches.RemoveSubRedditDialogPatch;
import app.morphe.extension.reddit.patches.RoundedPostCardsPatch;
import app.morphe.extension.reddit.patches.ShapesPreview;
import app.morphe.extension.reddit.patches.TabletGridFeedPatch;
import app.morphe.extension.reddit.patches.ThemePatch;
import app.morphe.extension.reddit.patches.ThemePatch.ThemeColorRole;
import app.morphe.extension.reddit.patches.ThemePatch.ThemeBackground;
import app.morphe.extension.reddit.patches.TitleStylePatch;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.settings.preference.AppLookCardsPreference;
import app.morphe.extension.reddit.settings.preference.CustomFontFilePreference;
import app.morphe.extension.reddit.settings.preference.CustomFontTogglePreference;
import app.morphe.extension.reddit.settings.preference.ForceSystemFontPreference;
import app.morphe.extension.reddit.settings.preference.LivePreviewPreference;
import app.morphe.extension.reddit.settings.preference.NumberSettingPreference;
import app.morphe.extension.reddit.settings.preference.PreviewSeekBarPreference;
import app.morphe.extension.reddit.settings.preference.ThemeAccentPreference;
import app.morphe.extension.reddit.settings.preference.ThemeAdvancedPreviewPreference;
import app.morphe.extension.reddit.settings.preference.ThemeCardsPreference;
import app.morphe.extension.reddit.settings.preference.ThemePresetPreference;
import app.morphe.extension.reddit.settings.preference.ThemePreviewPreference;
import app.morphe.extension.reddit.settings.preference.ThemeWallpaperPreference;
import app.morphe.extension.shared.settings.EnumSetting;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.settings.preference.ColorPickerPreference;

@SuppressWarnings("deprecation")
public class GeneralPreferenceCategory extends ConditionalPreferenceCategory {
    public GeneralPreferenceCategory(Context context, PreferenceScreen screen) {
        super(context, screen, "morphe_general_screen",
                "morphe_appearance_screen_title", "morphe_general_screen_summary");
    }

    @Override
    public boolean getSettingsStatus() {
        return ThemePatch.isPatchIncluded() ||
                PostCardStylePatch.isPatchIncluded() ||
                PostButtonStylePatch.isPatchIncluded() ||
                RoundedPostCardsPatch.isPatchIncluded() ||
                CornerStylePatch.isPatchIncluded() ||
                AvatarShapePatch.isPatchIncluded() ||
                TitleStylePatch.isPatchIncluded() ||
                LoadingStylePatch.isPatchIncluded() ||
                FullWidthFeedMediaPatch.isPatchIncluded() ||
                FeedMediaMaxHeightPatch.isPatchIncluded() ||
                TabletGridFeedPatch.isPatchIncluded() ||
                CustomFontPatch.isPatchIncluded() ||
                ForceSystemFontPatch.isPatchIncluded() ||
                FinerTextSizePatch.isPatchIncluded() ||
                AppIconPatch.isPatchIncluded() ||
                HighQualityAvatarsPatch.isPatchIncluded() ||
                ColorizeCommentIndentLinesPatch.isPatchIncluded() ||
                DisableScreenshotPopupPatch.isPatchIncluded() ||
                RemoveSubRedditDialogPatch.isPatchIncluded() ||
                HideInAppToastsPatch.isPatchIncluded() ||
                HideExitHintPatch.isPatchIncluded() ||
                HideSuspensionBannerPatch.isPatchIncluded() ||
                AppearanceBars.getSettingsStatus();
    }

    @Override
    public void addPreferences(Context context) {
        if (AppLooks.get().isAvailable()) {
            addPreference(new AppLookCardsPreference(context));
        }
        addSubPage(context, "morphe_appearance_theme_screen",
                "morphe_appearance_section_theme_title", "morphe_appearance_theme_screen_summary",
                group -> addThemePreferences(context, group));
        addSubPage(context, "morphe_appearance_shapes_screen",
                "morphe_appearance_section_shapes_title", "morphe_appearance_shapes_screen_summary",
                group -> addShapesPreferences(context, group));
        addSubPage(context, "morphe_appearance_post_cards_screen",
                "morphe_appearance_section_post_cards_title", "morphe_appearance_post_cards_screen_summary",
                group -> addPostCardsPreferences(context, group));
        AppearanceBars bars = new AppearanceBars(this);
        addSubPage(context, "morphe_appearance_tabs_screen",
                "morphe_appearance_section_tabs_title", "morphe_appearance_tabs_screen_summary",
                group -> bars.addTabsPreferences(context, group));
        addSubPage(context, "morphe_navigation_bar_screen",
                "morphe_navigation_bar_screen_title", "morphe_navigation_bar_page_summary",
                group -> bars.addNavigationBarPreferences(context, group));
        addSection(context, "morphe_general_section_popups_banners_title", this::addPopupsAndBannersPreferences);
    }

    private void addThemePresetPreferences(Context context,
                                           PreferenceGroup group,
                                           EnumSetting<ThemeBackground> setting,
                                           StringSetting customColorSetting,
                                           boolean dark) {
        group.addPreference(new ThemePresetPreference(context, setting, customColorSetting, dark));
        addIndentedPreference(group, new ColorPickerPreference(context, customColorSetting));
    }

    private void addAdvancedThemeColorPreferences(Context context, PreferenceGroup group) {
        if (page != null) {
            group.addPreference(new ThemeAdvancedPreviewPreference(context));
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            group.addPreference(new ThemeWallpaperPreference(context));
            addList(group, Settings.THEME_MATERIAL_YOU_STRENGTH);
        }
        for (boolean dark : new boolean[]{true, false}) {
            for (ThemeColorRole role : ThemeColorRole.values()) {
                addThemePresetPreferences(context, group, role.getSetting(dark), role.getColorSetting(dark), dark);
            }
        }
        if (ThemePatch.isAccentSupported()) {
            group.addPreference(new ThemeAccentPreference(context));
            addIndentedPreference(group, new ColorPickerPreference(
                    context,
                    Settings.THEME_ACCENT_COLOR
            ));
        }
    }

    private void addThemePreferences(Context context, PreferenceGroup group) {
        if (ThemePatch.isPatchIncluded()) {
            ThemeCardsPreference cards = new ThemeCardsPreference(context);
            ThemePreviewPreference preview = new ThemePreviewPreference(context);
            cards.setDarkMode(preview.isDarkMode());
            preview.setOnDarkModeChangeListener(cards::setDarkMode);
            group.addPreference(cards);
            group.addPreference(preview);

            addSubPage(context, group, "morphe_theme_advanced_colors_screen",
                    "morphe_theme_advanced_colors_title", "morphe_theme_advanced_colors_summary",
                    advancedPage -> addAdvancedThemeColorPreferences(context, advancedPage));

            if (ThemePatch.isAccentSupported()) {
                addSwitches(group, Settings.THEME_UPVOTE);
            }

            // The accent color of the logo is a Material You color.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                addSwitches(group, Settings.THEME_LOGO);
            }
        }
    }

    private void addPostCardsPreferences(Context context, PreferenceGroup group) {
        if (PostCardStylePreview.isSupported()) {
            group.addPreference(new LivePreviewPreference(
                    context, "morphe_post_card_style_preview", PostCardStylePreview::new));
        }

        if (PostCardStylePatch.isPatchIncluded()) {
            addList(group, Settings.POST_CARD_STYLE);
            addList(group, Settings.POST_CARD_BUTTONS);
        }

        if (PostButtonStylePatch.isPatchIncluded()) {
            addList(group, Settings.POST_BUTTON_STYLE);
        }

        if (RoundedPostCardsPatch.isPatchIncluded()) {
            addSwitches(group, Settings.FEED_CARDS);
            addIndentedList(group, Settings.FEED_CARDS_COLOR);
            addIndentedPreference(group, new PreviewSeekBarPreference(
                    context,
                    Settings.FEED_CARDS_CORNER,
                    PostCardStylePreview::new
            ));
            addIndentedPreference(group, new PreviewSeekBarPreference(
                    context,
                    Settings.FEED_CARDS_SPACING,
                    PostCardStylePreview::new
            ));
            addIndentedSwitch(group, Settings.FEED_CARDS_STACKED);
            addIndentedPreference(group, new PreviewSeekBarPreference(
                    context,
                    Settings.FEED_CARDS_STACK_COUNT,
                    PostCardStylePreview::new
            ));
            addIndentedPreference(group, new PreviewSeekBarPreference(
                    context,
                    Settings.FEED_CARDS_STACK_DIM_AMOUNT,
                    PostCardStylePreview::new
            ));
            if (RoundedPostCardsPatch.isStackBlurSupported()) {
                addIndentedPreference(group, new PreviewSeekBarPreference(
                        context,
                        Settings.FEED_CARDS_STACK_BLUR_AMOUNT,
                        PostCardStylePreview::new
                ));
            }
        }

        addSection(context, group, "morphe_appearance_section_feed_media_title",
                section -> addFeedMediaPreferences(context, section));
        addSection(context, group, "morphe_comments_screen_title",
                section -> addCommentLinesPreferences(context, section));
    }

    private void addFeedMediaPreferences(Context context, PreferenceGroup group) {
        if (FullWidthFeedMediaPatch.isPatchIncluded()) {
            addSwitches(group, Settings.FULL_WIDTH_FEED_MEDIA);
        }

        if (FeedMediaMaxHeightPatch.isPatchIncluded()) {
            group.addPreference(new NumberSettingPreference(
                    context,
                    Settings.FEED_MEDIA_MAX_HEIGHT
            ));
        }

        if (TabletGridFeedPatch.isPatchIncluded()) {
            addSwitches(group, Settings.TABLET_GRID_FEED);
            addIndentedList(group, Settings.TABLET_GRID_COLUMNS);
        }
    }

    private void addCommentLinesPreferences(Context context, PreferenceGroup group) {
        if (ColorizeCommentIndentLinesPatch.isPatchIncluded()) {
            group.addPreference(new LivePreviewPreference(
                    context, "morphe_comment_lines_preview", CommentPreview::new));
            addSwitches(group, Settings.COLORIZE_COMMENT_INDENT_LINES);
            addIndentedList(group, Settings.COLORIZE_COMMENT_INDENT_LINES_PALETTE);
        }
    }

    private void addShapesPreferences(Context context, PreferenceGroup group) {
        if (ShapesPreview.isSupported()) {
            group.addPreference(new LivePreviewPreference(
                    context, "morphe_shapes_preview", ShapesPreview::new));
        }

        if (CornerStylePatch.isPatchIncluded()) {
            addList(group, Settings.CORNER_STYLE);
        }

        if (AvatarShapePatch.isPatchIncluded()) {
            addList(group, Settings.AVATAR_SHAPE);
        }

        if (TitleStylePatch.isPatchIncluded()) {
            addList(group, Settings.TITLE_STYLE);
        }

        if (LoadingStylePatch.isPatchIncluded()) {
            addList(group, Settings.LOADING_STYLE);
        }

        addSection(context, group, "morphe_appearance_section_fonts_title",
                section -> addFontsPreferences(context, section));
        addSection(context, group, "morphe_appearance_section_icons_title",
                section -> addIconsPreferences(context, section));
    }

    private void addFontsPreferences(Context context, PreferenceGroup group) {
        if (CustomFontPatch.isPatchIncluded()) {
            group.addPreference(new CustomFontTogglePreference(context));
            group.addPreference(new CustomFontFilePreference(
                    context,
                    Settings.CUSTOM_FONT_FILE_PATH
            ));
        }

        if (ForceSystemFontPatch.isPatchIncluded()) {
            group.addPreference(new ForceSystemFontPreference(context));
        }

        if (FinerTextSizePatch.isPatchIncluded()) {
            addSwitches(group, Settings.FINER_TEXT_SIZE);
        }
    }

    private void addIconsPreferences(Context context, PreferenceGroup group) {
        if (AppIconPatch.isPatchIncluded()) {
            group.addPreference(AppIconPatch.getIconPreference(context));
        }

        if (HighQualityAvatarsPatch.isPatchIncluded()) {
            addSwitches(group, Settings.HIGH_QUALITY_AVATARS);
        }
    }

    private void addPopupsAndBannersPreferences(PreferenceGroup group) {
        if (DisableScreenshotPopupPatch.isPatchIncluded()) {
            addSwitches(group, Settings.DISABLE_SCREENSHOT_POPUP);
        }

        if (RemoveSubRedditDialogPatch.isPatchIncluded()) {
            addSwitches(group, Settings.REMOVE_NOTIFICATION_DIALOG);
        }

        if (HideInAppToastsPatch.isPatchIncluded()) {
            addSwitches(group, Settings.HIDE_IN_APP_TOASTS);
        }

        if (HideExitHintPatch.isPatchIncluded()) {
            addSwitches(group, Settings.HIDE_EXIT_HINT);
        }

        if (HideSuspensionBannerPatch.isPatchIncluded()) {
            addSwitches(group, Settings.HIDE_SUSPENSION_BANNER);
        }
    }
}
