/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference.categories;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.os.Build;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;

import app.morphe.extension.reddit.patches.AppIconPatch;
import app.morphe.extension.reddit.patches.CustomFontPatch;
import app.morphe.extension.reddit.patches.DisableScreenshotPopupPatch;
import app.morphe.extension.reddit.patches.FinerTextSizePatch;
import app.morphe.extension.reddit.patches.ForceSystemFontPatch;
import app.morphe.extension.reddit.patches.HideExitHintPatch;
import app.morphe.extension.reddit.patches.HideInAppToastsPatch;
import app.morphe.extension.reddit.patches.HideSuspensionBannerPatch;
import app.morphe.extension.reddit.patches.HighQualityAvatarsPatch;
import app.morphe.extension.reddit.patches.ImmersiveModePatch;
import app.morphe.extension.reddit.patches.PermanentNsfwPatch;
import app.morphe.extension.reddit.patches.RemoveSubRedditDialogPatch;
import app.morphe.extension.reddit.patches.SeeThroughStatusBarPatch;
import app.morphe.extension.reddit.patches.ThemePatch;
import app.morphe.extension.reddit.patches.ThemePatch.ThemeColorRole;
import app.morphe.extension.reddit.patches.ThemePatch.ThemeBackground;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.settings.preference.CustomFontFilePreference;
import app.morphe.extension.reddit.settings.preference.CustomFontTogglePreference;
import app.morphe.extension.reddit.settings.preference.ForceSystemFontPreference;
import app.morphe.extension.reddit.settings.preference.RedditSettingsStyle;
import app.morphe.extension.reddit.settings.preference.ThemeAccentPreference;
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
                "morphe_general_title", "morphe_general_screen_summary");
    }

    @Override
    public boolean getSettingsStatus() {
        return ThemePatch.isPatchIncluded() ||
                CustomFontPatch.isPatchIncluded() ||
                ForceSystemFontPatch.isPatchIncluded() ||
                FinerTextSizePatch.isPatchIncluded() ||
                HighQualityAvatarsPatch.isPatchIncluded() ||
                AppIconPatch.isPatchIncluded() ||
                ImmersiveModePatch.isPatchIncluded() ||
                SeeThroughStatusBarPatch.isPatchIncluded() ||
                DisableScreenshotPopupPatch.isPatchIncluded() ||
                PermanentNsfwPatch.isPatchIncluded() ||
                RemoveSubRedditDialogPatch.isPatchIncluded() ||
                HideInAppToastsPatch.isPatchIncluded() ||
                HideExitHintPatch.isPatchIncluded() ||
                HideSuspensionBannerPatch.isPatchIncluded();
    }

    @Override
    public void addPreferences(Context context) {
        addSection(context, "morphe_general_section_theme_fonts_title",
                group -> addThemeAndFontsPreferences(context, group));
        addSection(context, "morphe_general_section_screen_title", this::addScreenPreferences);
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

    private void addThemeAndFontsPreferences(Context context, PreferenceGroup group) {
        if (ThemePatch.isPatchIncluded()) {
            ThemeCardsPreference cards = new ThemeCardsPreference(context);
            ThemePreviewPreference preview = new ThemePreviewPreference(context);
            cards.setDarkMode(preview.isDarkMode());
            preview.setOnDarkModeChangeListener(cards::setDarkMode);
            group.addPreference(cards);
            group.addPreference(preview);

            PreferenceGroup advancedTarget = group;
            if (page != null) {
                PreferenceScreen advancedPage = RedditSettingsStyle.createSubPage(
                        getPreferenceManager(),
                        context,
                        "morphe_theme_advanced_colors_screen",
                        str("morphe_theme_advanced_colors_title"),
                        str("morphe_theme_advanced_colors_summary")
                );
                group.addPreference(advancedPage);
                advancedTarget = advancedPage;
            }
            addAdvancedThemeColorPreferences(context, advancedTarget);

            // The accent color of the logo is a Material You color.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                addSwitches(group, Settings.THEME_LOGO);
            }
        }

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

        if (HighQualityAvatarsPatch.isPatchIncluded()) {
            addSwitches(group, Settings.HIGH_QUALITY_AVATARS);
        }

        if (AppIconPatch.isPatchIncluded()) {
            group.addPreference(AppIconPatch.getIconPreference(context));
        }
    }

    private void addScreenPreferences(PreferenceGroup group) {
        if (ImmersiveModePatch.isPatchIncluded()) {
            addSwitches(group, Settings.IMMERSIVE_MODE);
        }

        if (SeeThroughStatusBarPatch.isPatchIncluded()) {
            addSwitches(group, Settings.SEE_THROUGH_STATUS_BAR);
            addIndentedSwitch(group, Settings.SEE_THROUGH_STATUS_BAR_FADE);
        }
    }

    private void addPopupsAndBannersPreferences(PreferenceGroup group) {
        if (DisableScreenshotPopupPatch.isPatchIncluded()) {
            addSwitches(group, Settings.DISABLE_SCREENSHOT_POPUP);
        }

        if (PermanentNsfwPatch.isPatchIncluded()) {
            addSwitches(group, Settings.PERMANENTLY_DISABLE_NSFW);
        }

        if (RemoveSubRedditDialogPatch.isPatchIncluded()) {
            addSwitches(group,
                    Settings.REMOVE_NSFW_DIALOG,
                    Settings.REMOVE_MATURE_POST_DIALOG,
                    Settings.REMOVE_NOTIFICATION_DIALOG);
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
