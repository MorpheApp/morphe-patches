/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.search;

import android.app.Activity;
import android.preference.Preference;
import android.preference.PreferenceScreen;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.Toolbar;

import androidx.annotation.Nullable;

import app.morphe.extension.reddit.patches.ThemePatch;
import app.morphe.extension.reddit.settings.RedditActivityHook;
import app.morphe.extension.reddit.settings.preference.NavigationBarPreviewPreference;
import app.morphe.extension.reddit.settings.preference.RedditPreferenceFragment;
import app.morphe.extension.reddit.settings.preference.RedditSettingsStyle;
import app.morphe.extension.reddit.settings.preference.ThemeCardsPreference;
import app.morphe.extension.reddit.settings.preference.ThemePreviewPreference;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.search.BaseSearchViewController;

/**
 * Search view controller of the Reddit settings dialog.
 */
@SuppressWarnings("deprecation")
public class RedditSearchViewController extends BaseSearchViewController {

    /**
     * Closes the settings dialog. Null for a sub-page, which the base class closes.
     */
    @Nullable
    private final Runnable closeSettings;

    /**
     * Constructs a search controller for the main screen of the settings dialog.
     */
    public RedditSearchViewController(Activity activity, Window window, Toolbar toolbar,
                                      FrameLayout searchContainer, FrameLayout overlayParent,
                                      RedditPreferenceFragment fragment, Runnable closeSettings) {
        super(activity, window, toolbar, searchContainer, overlayParent, fragment);
        this.closeSettings = closeSettings;
        styleOverlay();
    }

    /**
     * Constructs a search controller for a sub-page.
     */
    public RedditSearchViewController(Activity activity, Toolbar toolbar, PreferenceScreen subPage,
                                      RedditPreferenceFragment fragment) {
        super(activity, toolbar, subPage, fragment);
        this.closeSettings = null;
        styleOverlay();
    }

    private void styleOverlay() {
        if (RedditSettingsStyle.isModernStyle()) {
            overlayContainer.setBackgroundColor(RedditSettingsStyle.getBackgroundColor());
        }
    }

    @Override
    protected boolean shouldIncludePreference(Preference preference, int currentDepth, int includeDepth) {
        return super.shouldIncludePreference(preference, currentDepth, includeDepth)
                && !(preference instanceof NavigationBarPreviewPreference)
                && !(preference instanceof ThemeCardsPreference)
                && !(preference instanceof ThemePreviewPreference);
    }

    @Override
    protected int getIconColor() {
        // Same color as the back button.
        return RedditSettingsStyle.isModernStyle()
                ? RedditSettingsStyle.getTextColor()
                : super.getIconColor();
    }

    @Override
    protected int getSearchFieldColor() {
        return getRedditSearchFieldColor();
    }

    /**
     * @return Fill color of the Morphe search fields, also used by the search bar of the Reddit settings.
     */
    public static int getRedditSearchFieldColor() {
        final int color = getDefaultSearchFieldColor();
        if (RedditSettingsStyle.isModernStyle() && ThemePatch.isPatchIncluded()) {
            // Same fill as the Reddit search fields.
            return ThemePatch.getSecondaryBackgroundColor(color, Utils.isDarkModeEnabled());
        }
        return color;
    }

    @Override
    protected boolean animatesOnOpen() {
        // The search bar of the Reddit settings that opened these settings already animated.
        return !RedditActivityHook.isSettingsSearchBarShown();
    }

    @Override
    protected String getAboutIconName() {
        return "morphe_settings_about";
    }

    @Override
    protected String getAboutIconBoldName() {
        return "morphe_settings_about_bold";
    }

    @Override
    protected void closeSettings() {
        if (closeSettings != null) {
            closeSettings.run();
        }
    }
}
