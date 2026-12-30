/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */
package app.morphe.extension.youtube.settings.preference;

import android.content.Context;
import android.util.AttributeSet;
import java.util.List;
import java.util.Map;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.settings.preference.ButtonsOrderPreference;
import app.morphe.extension.youtube.patches.FeedFlyoutOrderPatch;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings({"unused", "deprecation"})
public final class FeedFlyoutOrderPreference extends ButtonsOrderPreference {
    public FeedFlyoutOrderPreference(Context context, AttributeSet attrs) { super(context, attrs); }
    @Override protected StringSetting getOrderSetting() { return Settings.FEED_FLYOUT_ORDER; }
    @Override protected Map<String, String> getDiscoveredButtons() { return FeedFlyoutOrderPatch.discovered; }
    @Override protected List<String> getShownButtons() { return FeedFlyoutOrderPatch.shown; }
}
