/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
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

import com.reddit.screen.customfeed.navigation.CustomFeedDeepLinkModule;

import java.lang.ref.WeakReference;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.reddit.settings.RedditActivityHook;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

@SuppressWarnings("unused")
public final class ChangeStartPagePatch {
    public interface NavigationScreen {
        void patch_openStartPage(Enum<?> tab);
    }

    public interface FeedHost {
        boolean patch_openStartFeed(Intent intent);
    }

    public static final String CUSTOM_FEED = "CustomFeed";

    private static final String INITIAL_TAB = "com.reddit.arg.initial_tab";

    @Nullable
    private static String pendingPage;
    private static WeakReference<Activity> launchActivity = new WeakReference<>(null);
    @Nullable
    private static WeakReference<NavigationScreen> pendingScreen;

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    private static boolean isDestination(String name) {
        return !TAB_POST.equals(name) && !NavigationShortcuts.AUTO_SCROLL_ID.equals(name);
    }

    /**
     * Use the editor's current order, including changes that take effect after a restart.
     */
    public static Map<String, String> getStartPages(Context context) {
        Map<String, Integer> offered = HideNavigationButtonsPatch.getOfferedTabs();
        List<String> visible = HideNavigationButtonsPatch.getConfiguredTabs(null,
                GlassNavigationBarPatch.isSearchButtonConfigured());
        Map<String, String> pages = new LinkedHashMap<>();
        String favorite = NavigationShortcuts.getFavoriteSubreddit();
        String customFeed = CustomFeedShortcut.getChosenName();
        for (String name : visible) {
            if (!isDestination(name)
                    || (NavigationShortcuts.FAVORITE_ID.equals(name) && favorite == null)
                    || (NavigationShortcuts.CUSTOM_FEED_ID.equals(name) && customFeed == null)) {
                continue;
            }
            String label = NavigationShortcuts.getEditorLabel(name, favorite, customFeed);
            if (TAB_HOME.equals(name)) {
                label = str("morphe_change_start_page_entry_default");
            } else if (label == null) {
                label = HideNavigationButtonsPatch.getTabLabel(context, name, offered.getOrDefault(name, 0));
            }
            pages.put(name, label);
        }
        pages.put(CUSTOM_FEED, str("morphe_change_start_page_custom_feed"));
        return pages;
    }

    private static boolean hasDeepLink(Intent intent) {
        return intent.hasExtra("com.reddit.frontpage.deep_linker")
                || intent.hasExtra("com.reddit.frontpage.deep_linker_holder_key");
    }

    private static boolean isLauncherIntent(Intent intent) {
        return Intent.ACTION_MAIN.equals(intent.getAction())
                && intent.hasCategory(Intent.CATEGORY_LAUNCHER)
                && intent.getData() == null && !hasDeepLink(intent)
                && (intent.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0;
    }

    @Nullable
    static Intent createFeedIntent(Activity activity, String path) {
        Bundle extras = new Bundle();
        extras.putString("deep_link_uri", CustomFeedShortcut.getLink(path));
        Intent feed = path.startsWith("me/")
                ? CustomFeedDeepLinkModule.customFeedWithMePath(activity, extras)
                : CustomFeedDeepLinkModule.customFeedWithFullPath(activity, extras);
        // Signed out, Reddit can return a plain Home intent for a me/m/ link.
        return feed != null && hasDeepLink(feed) ? feed : null;
    }

    /**
     * Injection point. An incoming link or notification takes priority over queued navigation.
     */
    public static void cancelPendingNavigation() {
        pendingPage = null;
        pendingScreen = null;
    }

    /**
     * Injection point. Only a fresh launch from the app icon should change the start page.
     */
    public static void onMainActivityCreated(Activity activity, @Nullable Bundle savedInstanceState) {
        try {
            cancelPendingNavigation();
            String page = Settings.CHANGE_START_PAGE.get();
            if (TAB_HOME.equals(page) || savedInstanceState != null
                    || page.equalsIgnoreCase(Settings.UNAVAILABLE_START_FEED.get())) {
                return;
            }

            Intent intent = activity.getIntent();
            if (isLauncherIntent(intent) && isDestination(page) && !HideNavigationButtonsPatch.isTabRemoved(page)) {
                launchActivity = new WeakReference<>(activity);
                pendingPage = page;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onMainActivityCreated failure", ex);
        }
    }

    /**
     * Injection point. Reddit can rebuild the navigation screen without recreating the activity.
     */
    @SuppressWarnings("deprecation")
    public static void onNavigationScreenCreated(NavigationScreen screen, Bundle args, @Nullable Object initialScreen) {
        try {
            String page = pendingPage;
            if (page == null || pendingScreen != null) {
                return;
            }
            if (initialScreen != null || args.getSerializable(INITIAL_TAB) != null) {
                pendingPage = null;
                return;
            }
            pendingScreen = new WeakReference<>(screen);
        } catch (Exception ex) {
            Logger.printException(() -> "onNavigationScreenCreated failure", ex);
        }
    }

    /**
     * Wait for Home so Back from a feed returns to it. Only a standalone feed can open
     * without a visible button.
     */
    static void onNavigationTabsReady(Object screen, Map<String, Object> models, Collection<String> visible) {
        String page = pendingPage;
        if (page == null || pendingScreen == null || screen != pendingScreen.get()) {
            return;
        }
        pendingPage = null;
        String feedPath = CustomFeedShortcut.normalizePath(page);
        Object model = models.get(page);
        if (feedPath == null && (model == null || !visible.contains(page))) {
            pendingScreen = null;
            return;
        }
        Utils.runOnMainThread(() -> {
            try {
                if (pendingScreen == null || screen != pendingScreen.get()) {
                    return;
                }
                pendingScreen = null;
                Activity activity = launchActivity.get();
                if (activity == null || activity != RedditActivityHook.getFrontActivity()
                        || !isLauncherIntent(activity.getIntent())
                        || page.equalsIgnoreCase(Settings.UNAVAILABLE_START_FEED.get())) {
                    return;
                }
                if (feedPath != null) {
                    NavigationShortcuts.openStartFeed(activity, feedPath, null);
                } else if (NavigationShortcuts.CUSTOM_FEED_ID.equals(page)) {
                    String path = CustomFeedShortcut.getChosenPath();
                    if (path != null) {
                        NavigationShortcuts.openStartFeed(activity, path, model);
                    }
                } else if (!HideNavigationButtonsPatch.onTabClick(model)
                        && model instanceof HideNavigationButtonsPatch.NavigationTabInterface button) {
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
