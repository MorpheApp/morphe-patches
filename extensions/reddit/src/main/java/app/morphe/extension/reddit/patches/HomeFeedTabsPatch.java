/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5192
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;

import com.reddit.feedslegacy.switcher.homepager.model.HomePagerScreenTab;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;

@SuppressWarnings("unused")
public class HomeFeedTabsPatch {

    /**
     * Popular tab for app versions that do not have one.
     */
    public static final class PopularTab extends HomePagerScreenTab {
        private static final String ID = "popular";
        private static final PopularTab INSTANCE = new PopularTab();

        /**
         * Used by the app to restore the tab from a saved screen state.
         */
        public static final Parcelable.Creator<PopularTab> CREATOR = new Parcelable.Creator<>() {
            @Override
            public PopularTab createFromParcel(Parcel source) {
                return INSTANCE;
            }

            @Override
            public PopularTab[] newArray(int size) {
                return new PopularTab[size];
            }
        };

        private PopularTab() {
            super(ID);
        }

        @Override
        public int describeContents() {
            return 0;
        }

        @Override
        public void writeToParcel(Parcel dest, int flags) {
        }
    }

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    /**
     * Injection point.
     *
     * @return If the tabs are shown. Always false if the modern home is disabled.
     */
    public static boolean showHomeFeedTabs() {
        return Settings.HOME_FEED_TABS.get() && Settings.HOME_FEED_TABS.isAvailable();
    }

    /**
     * Injection point.
     *
     * @param original If the tabs can be switched by swiping.
     */
    public static boolean enableTabSwipe(boolean original) {
        if (Settings.DISABLE_HOME_FEED_SWIPE.get()) return false;
        return showHomeFeedTabs() || original;
    }

    /**
     * Injection point. Only used with app versions that do not have a Popular tab.
     *
     * @param tabs Tabs of the home feed.
     * @return The tabs with the Popular tab added, if the tabs are shown.
     */
    public static List<?> addPopularTab(List<?> tabs) {
        try {
            if (showHomeFeedTabs()) {
                List<Object> allTabs = new ArrayList<>(tabs);
                allTabs.add(PopularTab.INSTANCE);
                return allTabs;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "addPopularTab failure", ex);
        }
        return tabs;
    }

    /**
     * Injection point.
     */
    public static String getPopularTabTitle() {
        return ResourceUtils.getString("popular_feed_label");
    }

    /**
     * Injection point.
     */
    public static boolean isPopularTab(String tabId) {
        return PopularTab.ID.equals(tabId);
    }

    /**
     * Injection point.
     *
     * @return Arguments of a Popular feed screen that is shown as a tab of the home feed.
     */
    public static Bundle getPopularFeedArguments() {
        Bundle arguments = new Bundle();
        arguments.putBoolean("suppress_screen_view_events", true);
        // A standalone screen adds space for the status bar, which the home feed already has.
        arguments.putBoolean("is_standalone_screen", false);
        return arguments;
    }
}
