/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6744
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.reddit.patches.HideNavigationButtonsPatch.TAB_HOME;
import static app.morphe.extension.reddit.patches.HideNavigationButtonsPatch.TAB_POST;
import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import androidx.annotation.Nullable;

import com.reddit.frontpage.util.DeepLinkUtil;
import com.reddit.screen.customfeed.navigation.CustomFeedDeepLinkModule;

import java.lang.ref.WeakReference;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.reddit.settings.RedditActivityHook;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;

/**
 * Opens a navigation bar tab, a shortcut or a feed when Reddit is launched from the app icon.
 */
@SuppressWarnings("unused")
public final class ChangeStartPagePatch {

    /**
     * Added to the navigation screen during patching.
     */
    public interface NavigationScreen {
        /**
         * Selects the tab and opens its content.
         */
        void patch_openStartPage(Enum<?> tab);
    }

    /**
     * Added to MainActivity during patching.
     */
    public interface FeedHost {
        /**
         * Opens a deep link intent over the current page, as for a link received while Reddit is open.
         *
         * @return If the link was opened.
         */
        boolean patch_openStartFeed(Intent intent);
    }

    /**
     * Start page value that opens the custom feed picker. The saved value is the feed path.
     */
    public static final String CUSTOM_FEED = "CustomFeed";
    private static final String LATEST = "Latest";

    private static final String EXTRA_INITIAL_TAB = "com.reddit.arg.initial_tab";
    private static final String EXTRA_DEEP_LINKER = "com.reddit.frontpage.deep_linker";
    private static final String EXTRA_DEEP_LINKER_HOLDER_KEY = "com.reddit.frontpage.deep_linker_holder_key";
    private static final String EXTRA_DEEP_LINK_URI = "deep_link_uri";

    /**
     * Start page to open once the navigation bar is built, or null if none.
     */
    @Nullable
    private static volatile String pendingPage;
    private static volatile WeakReference<Activity> launchActivity = new WeakReference<>(null);
    @Nullable
    private static volatile WeakReference<NavigationScreen> pendingScreen;

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    private static boolean isDestination(String name) {
        return !TAB_POST.equals(name) && !NavigationShortcuts.AUTO_SCROLL_ID.equals(name);
    }

    /**
     * @return Start pages mapped to their labels. Uses the current navigation bar editor order,
     *         including changes that take effect after a restart.
     */
    public static Map<String, String> getStartPages(Context context) {
        Map<String, Integer> offered = HideNavigationButtonsPatch.getOfferedTabs();
        List<String> visible = HideNavigationButtonsPatch.getConfiguredTabs(null,
                GlassNavigationBarPatch.isSearchButtonConfigured());
        String favorite = NavigationShortcuts.getFavoriteSubreddit();
        String customFeed = CustomFeedShortcut.getChosenName();

        Map<String, String> pages = new LinkedHashMap<>();
        for (String name : visible) {
            if (!isDestination(name)
                    || (NavigationShortcuts.FAVORITE_ID.equals(name) && favorite == null)
                    || (NavigationShortcuts.CUSTOM_FEED_ID.equals(name) && customFeed == null)) {
                continue;
            }
            String label;
            if (TAB_HOME.equals(name)) {
                label = str("morphe_change_start_page_entry_default");
            } else {
                label = NavigationShortcuts.getEditorLabel(name, favorite, customFeed);
                if (label == null) {
                    label = HideNavigationButtonsPatch.getTabLabel(context, name, offered.getOrDefault(name, 0));
                }
            }
            pages.put(name, label);
        }
        pages.put(LATEST, ResourceUtils.getString("latest_feed_label"));
        pages.put(CUSTOM_FEED, str("morphe_change_start_page_custom_feed"));
        return pages;
    }

    /**
     * Called with the complete list of custom feeds of the user. Only that list can tell
     * that a feed listed before is gone. A pasted link can be a public feed the user
     * never followed, so a feed missing from the list is not unavailable by itself.
     */
    static void onAllFeedsLoaded(List<CustomFeedShortcut.FeedEntry> feeds) {
        if (Settings.CHANGE_START_PAGE.isSetToDefault()) {
            return;
        }
        String path = CustomFeedShortcut.normalizePath(Settings.CHANGE_START_PAGE.get());
        if (path == null) {
            return;
        }

        if (CustomFeedShortcut.containsFeed(feeds, path)) {
            if (!path.equalsIgnoreCase(Settings.CHANGE_START_PAGE_LISTED_FEED.get())) {
                Settings.CHANGE_START_PAGE_LISTED_FEED.save(path);
            }
            if (!Settings.CHANGE_START_PAGE_UNAVAILABLE_FEED.isSetToDefault()) {
                Settings.CHANGE_START_PAGE_UNAVAILABLE_FEED.resetToDefault();
            }
        } else if (!isUnavailableFeed(path)
                && (path.equalsIgnoreCase(Settings.CHANGE_START_PAGE_LISTED_FEED.get())
                || CustomFeedShortcut.isKnownFeed(path))) {
            Settings.CHANGE_START_PAGE_UNAVAILABLE_FEED.save(path);
        }
    }

    /**
     * @return If the start page is a custom feed that is no longer in the feed list of the user.
     */
    public static boolean isUnavailableFeed(@Nullable String page) {
        String path = CustomFeedShortcut.normalizePath(page);
        return path != null && path.equalsIgnoreCase(Settings.CHANGE_START_PAGE_UNAVAILABLE_FEED.get());
    }

    private static boolean hasDeepLink(Intent intent) {
        return intent.hasExtra(EXTRA_DEEP_LINKER) || intent.hasExtra(EXTRA_DEEP_LINKER_HOLDER_KEY);
    }

    private static boolean isLauncherIntent(Intent intent) {
        return Intent.ACTION_MAIN.equals(intent.getAction())
                && intent.hasCategory(Intent.CATEGORY_LAUNCHER)
                && intent.getData() == null && !hasDeepLink(intent)
                && (intent.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0;
    }

    /**
     * Opens a feed over Home, so Back returns to Home.
     *
     * @param path Latest or a normalized custom feed path.
     * @param model Tab UI model of the Custom feed shortcut, which is selected while the feed
     *              is shown, or null to open a feed without a shortcut.
     */
    private static void openFeed(Activity activity, String path, @Nullable Object model) {
        Bundle extras = new Bundle();
        Intent feed;
        if (LATEST.equals(path)) {
            extras.putString(EXTRA_DEEP_LINK_URI, "reddit://reddit/latest");
            feed = DeepLinkUtil.latest(activity, extras);
        } else {
            extras.putString(EXTRA_DEEP_LINK_URI, CustomFeedShortcut.getLink(path));
            feed = path.startsWith("me/")
                    ? CustomFeedDeepLinkModule.customFeedWithMePath(activity, extras)
                    : CustomFeedDeepLinkModule.customFeedWithFullPath(activity, extras);
        }
        // Signed out, Reddit can return a plain Home intent for a me/m/ link.
        if (feed == null || !hasDeepLink(feed)) {
            Logger.printDebug(() -> "No feed intent for: " + path);
            return;
        }

        NavigationShortcuts.openShortcutPage(model, () -> ((FeedHost) activity).patch_openStartFeed(feed));
    }

    /**
     * Injection point. An incoming link or notification takes priority over the start page.
     */
    public static void cancelPendingNavigation() {
        pendingPage = null;
        pendingScreen = null;
    }

    /**
     * Injection point. Only a fresh launch from the app icon opens the start page.
     */
    public static void onMainActivityCreated(Activity activity, @Nullable Bundle savedInstanceState) {
        try {
            cancelPendingNavigation();
            String page = Settings.CHANGE_START_PAGE.get();
            if (TAB_HOME.equals(page) || savedInstanceState != null
                    || !isDestination(page) || isUnavailableFeed(page)) {
                return;
            }

            if (isLauncherIntent(activity.getIntent())) {
                launchActivity = new WeakReference<>(activity);
                pendingPage = page;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onMainActivityCreated failure", ex);
        }
    }

    /**
     * Injection point. Reddit can rebuild the navigation screen without recreating the activity.
     *
     * @param initialScreen Screen the navigation screen opens over Home, or null if none.
     */
    @SuppressWarnings("deprecation")
    public static void onNavigationScreenCreated(NavigationScreen screen, Bundle args, @Nullable Object initialScreen) {
        try {
            if (pendingPage == null || pendingScreen != null) {
                return;
            }
            if (initialScreen != null || args.getSerializable(EXTRA_INITIAL_TAB) != null) {
                // Reddit opens another page itself.
                pendingPage = null;
                return;
            }
            pendingScreen = new WeakReference<>(screen);
        } catch (Exception ex) {
            Logger.printException(() -> "onNavigationScreenCreated failure", ex);
        }
    }

    /**
     * Called when the navigation bar tabs are built. Waits for Home, so Back from the start page
     * returns to Home.
     *
     * @param models  Tab UI models by tab name.
     * @param visible Names of the shown tabs. Only a feed without a shortcut can open without a tab.
     */
    static void onNavigationTabsReady(Object screen, Map<String, Object> models, Collection<String> visible) {
        String page = pendingPage;
        WeakReference<NavigationScreen> screenRef = pendingScreen;
        if (page == null || screenRef == null || screen != screenRef.get()) {
            return;
        }
        pendingPage = null;

        String feedPath = LATEST.equals(page) ? LATEST : CustomFeedShortcut.normalizePath(page);
        Object model = models.get(page);
        if (feedPath == null && (model == null || !visible.contains(page))) {
            pendingScreen = null;
            return;
        }

        Utils.runOnMainThread(() -> {
            try {
                // Cleared if a link arrived meanwhile.
                if (pendingScreen != screenRef) {
                    return;
                }
                pendingScreen = null;

                Activity activity = launchActivity.get();
                if (activity == null || activity != RedditActivityHook.getFrontActivity()
                        || isUnavailableFeed(page)) {
                    return;
                }

                if (feedPath != null) {
                    openFeed(activity, feedPath, null);
                } else if (NavigationShortcuts.CUSTOM_FEED_ID.equals(page)) {
                    String path = CustomFeedShortcut.getChosenPath();
                    if (path != null) {
                        openFeed(activity, path, model);
                    }
                } else if (!HideNavigationButtonsPatch.onTabClick(model)
                        && model instanceof HideNavigationButtonsPatch.NavigationTabInterface button) {
                    // Not a shortcut, so a Reddit tab.
                    Enum<?> tab = button.patch_getTab();
                    if (tab != null && tab.name().equals(page)) {
                        ((NavigationScreen) screen).patch_openStartPage(tab);
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onNavigationTabsReady failure", ex);
            }
        });
    }
}
