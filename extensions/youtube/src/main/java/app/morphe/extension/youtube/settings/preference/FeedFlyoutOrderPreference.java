/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7338
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.util.AttributeSet;

import java.util.List;
import java.util.Map;

import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.settings.preference.ButtonsOrderPreference;
import app.morphe.extension.youtube.patches.FeedFlyoutOrderPatch;
import app.morphe.extension.youtube.patches.utils.FlyoutUtils;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Sorts the items of the menus of feed videos.
 */
@SuppressWarnings({"unused", "deprecation"})
public class FeedFlyoutOrderPreference extends ButtonsOrderPreference {

    public FeedFlyoutOrderPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected StringSetting getOrderSetting() {
        return Settings.FEED_FLYOUT_ORDER;
    }

    @Override
    protected Map<String, String> getDiscoveredButtons() {
        return FeedFlyoutOrderPatch.discoveredItems;
    }

    @Override
    protected List<String> getShownButtons() {
        return FeedFlyoutOrderPatch.shownItems;
    }

    @Override
    protected CharSequence getLabel(String id, String label) {
        // The items added by Morphe are labeled in the current language, the items of the app
        // with the label of the server.
        return FlyoutUtils.getFlyoutItemName(id, label);
    }

    @Override
    public boolean isEnabled() {
        return super.isEnabled() && !copyDiscoveredButtons().isEmpty();
    }

    @Override
    public CharSequence getSummary() {
        return copyDiscoveredButtons().isEmpty()
                ? str("morphe_filter_names_discovered_hint")
                : super.getSummary();
    }
}
