/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4374
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.util.AttributeSet;

import java.util.List;
import java.util.Map;

import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.settings.preference.ButtonsOrderPreference;
import app.morphe.extension.youtube.patches.NavigationBarPatch;
import app.morphe.extension.youtube.series.HistoryNavigation;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Sorts the navigation buttons, or the toolbar buttons.
 */
@SuppressWarnings({"unused", "deprecation"})
public class NavigationButtonsOrderPreference extends ButtonsOrderPreference {

    public NavigationButtonsOrderPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    private boolean isToolbar() {
        return Settings.TOOLBAR_BUTTONS_ORDER.key.equals(getKey());
    }

    @Override
    protected StringSetting getOrderSetting() {
        return isToolbar() ? Settings.TOOLBAR_BUTTONS_ORDER : Settings.NAVIGATION_BUTTONS_ORDER;
    }

    @Override
    protected Map<String, String> getDiscoveredButtons() {
        return isToolbar()
                ? NavigationBarPatch.discoveredToolbarButtons
                : NavigationBarPatch.discoveredNavigationButtons;
    }

    @Override
    protected List<String> getShownButtons() {
        return isToolbar()
                ? NavigationBarPatch.toolbarButtons
                : NavigationBarPatch.navigationButtons;
    }

    @Override
    protected CharSequence getLabel(String id, String label) {
        // The buttons added by Morphe are labeled in the current language,
        // the buttons of the app with the label of the server.
        return switch (id) {
            case NavigationBarPatch.SEARCH_PIVOT_IDENTIFIER -> str("menu_search");
            case NavigationBarPatch.SETTINGS_PIVOT_IDENTIFIER,
                 NavigationBarPatch.SETTING_BUTTON_ENUM_NAME -> str("menu_settings");
            case NavigationBarPatch.WATCH_LATER_PIVOT_IDENTIFIER -> str("morphe_watch_later");
            case NavigationBarPatch.DOWNLOADS_PIVOT_IDENTIFIER -> str("morphe_navigation_downloads");
            case NavigationBarPatch.HISTORY_PIVOT_IDENTIFIER -> str("morphe_navigation_history");
            case HistoryNavigation.PIVOT_IDENTIFIER -> str("morphe_series_tracker_ui_series");
            default -> label;
        };
    }
}
