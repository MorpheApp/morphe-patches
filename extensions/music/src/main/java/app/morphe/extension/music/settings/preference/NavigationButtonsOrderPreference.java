/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6332
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.settings.preference;

import android.content.Context;
import android.util.AttributeSet;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import app.morphe.extension.music.patches.NavigationBarPatch;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.settings.preference.ButtonsOrderPreference;

/**
 * Sorts the navigation buttons. Once an order is set, the summary shows it.
 */
@SuppressWarnings({"unused", "deprecation"})
public class NavigationButtonsOrderPreference extends ButtonsOrderPreference {

    private final CharSequence defaultSummary;

    public NavigationButtonsOrderPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        defaultSummary = getSummary();
        updateSummary();
    }

    @Override
    protected StringSetting getOrderSetting() {
        return Settings.NAVIGATION_BUTTONS_ORDER;
    }

    @Override
    protected Map<String, String> getDiscoveredButtons() {
        return NavigationBarPatch.discoveredNavigationButtons;
    }

    @Override
    protected List<String> getShownButtons() {
        return NavigationBarPatch.navigationButtons;
    }

    @Override
    protected void onOrderChanged() {
        updateSummary();
    }

    private void updateSummary() {
        if (Settings.NAVIGATION_BUTTONS_ORDER.isSetToDefault()) {
            setSummary(defaultSummary);
            return;
        }

        Map<String, String> discoveredButtons = copyDiscoveredButtons();
        List<String> labels = new ArrayList<>();
        for (String id : getOrder(discoveredButtons)) {
            labels.add(discoveredButtons.get(id));
        }
        setSummary(String.join(" → ", labels));
    }
}
