/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.search;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.preference.PreferenceScreen;
import android.view.MenuItem;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.Toolbar;

import androidx.annotation.Nullable;

import java.util.Objects;

import app.morphe.extension.reddit.patches.ThemePatch;
import app.morphe.extension.reddit.settings.RedditActivityHook;
import app.morphe.extension.reddit.settings.preference.RedditPreferenceFragment;
import app.morphe.extension.reddit.settings.preference.RedditSettingsStyle;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.settings.search.AiSearchBorderDrawable;
import app.morphe.extension.shared.settings.search.BaseSearchViewController;

/**
 * Search view controller of the Reddit settings dialog.
 */
@SuppressWarnings("deprecation")
public class RedditSearchViewController extends BaseSearchViewController {

    private final Runnable closeSettings;

    /**
     * Constructs a search controller for the main Reddit settings dialog.
     */
    public RedditSearchViewController(Activity activity, Window window, Toolbar toolbar,
                                      FrameLayout searchContainer, FrameLayout overlayParent,
                                      RedditPreferenceFragment fragment, Runnable closeSettings) {
        this(activity, window, toolbar, searchContainer, overlayParent, fragment, closeSettings, null);
    }

    /**
     * Constructs a search controller for a nested Reddit settings sub-page dialog.
     */
    public RedditSearchViewController(Activity activity, Dialog dialog, Toolbar toolbar,
                                      FrameLayout searchContainer, PreferenceScreen subPage,
                                      RedditPreferenceFragment fragment) {
        this(activity,
                Objects.requireNonNull(dialog.getWindow()),
                toolbar,
                searchContainer,
                dialog.findViewById(android.R.id.content),
                fragment,
                dialog::dismiss,
                subPage);
    }

    private RedditSearchViewController(Activity activity, Window window, Toolbar toolbar,
                                       FrameLayout searchContainer, FrameLayout overlayParent,
                                       RedditPreferenceFragment fragment, Runnable closeSettings,
                                       @Nullable PreferenceScreen scopeScreen) {
        super(activity, window, toolbar, searchContainer, overlayParent, fragment, scopeScreen);
        this.closeSettings = closeSettings;

        if (RedditSettingsStyle.isModernStyle()) {
            overlayContainer.setBackgroundColor(RedditSettingsStyle.getBackgroundColor());
            Drawable background = searchView.getBackground();
            if (background instanceof AiSearchBorderDrawable border) {
                applyThemeBackground(border.getBackground());
            } else if (background instanceof GradientDrawable gradient) {
                applyThemeBackground(gradient);
            }
            // Same color as the back button.
            final int textColor = RedditSettingsStyle.getTextColor();
            for (MenuItem item : otherMenuItems) {
                Drawable icon = item.getIcon();
                if (icon != null) {
                    icon.setTint(textColor);
                }
            }
        }
    }

    @Override
    protected void styleSearchIcon(Drawable icon) {
        if (RedditSettingsStyle.isModernStyle()) {
            icon.setTint(RedditSettingsStyle.getTextColor());
        }
    }

    @Override
    protected boolean animatesOnOpen() {
        return !RedditActivityHook.isSettingsSearchPillShown();
    }

    @Override
    protected boolean useWideSearchBar() {
        return SharedSettings.SETTINGS_SEARCH_BAR.get();
    }

    @Override
    protected boolean showLanguageAndAboutButtons() {
        return SharedSettings.SETTINGS_SEARCH_BAR.get();
    }

    @Override
    protected String getAboutIconName() {
        return "morphe_settings_about";
    }

    @Override
    protected String getAboutIconBoldName() {
        return "morphe_settings_about_bold";
    }

    /**
     * Applies the Reddit theme's secondary fill to a search bar background when {@link ThemePatch} is included.
     */
    private static void applyThemeBackground(GradientDrawable background) {
        if (ThemePatch.isPatchIncluded()) {
            ColorStateList fill = background.getColor();
            if (fill != null) {
                background.setColor(ThemePatch.getSecondaryBackgroundColor(
                        fill.getDefaultColor(), Utils.isDarkModeEnabled()));
            }
        }
    }

    /**
     * Creates a rounded search bar background with the same fill as the Morphe settings search field.
     */
    public static GradientDrawable createSearchBarBackground(float cornerRadius) {
        GradientDrawable background = createBackgroundDrawable();
        background.setCornerRadius(cornerRadius);
        applyThemeBackground(background);
        return background;
    }

    /**
     * Opens the search UI when the settings are opened from the search bar of the Reddit settings.
     */
    public void openSearchFromOutside() {
        if (!isSearchActive) {
            openSearch();
        }
    }

    @Override
    protected void closeSettings() {
        closeSettings.run();
    }
}
