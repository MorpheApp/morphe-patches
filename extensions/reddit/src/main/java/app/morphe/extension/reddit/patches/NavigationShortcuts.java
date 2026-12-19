/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5665
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import app.morphe.extension.reddit.patches.HideNavigationButtonsPatch.ShortcutIconInterface;
import app.morphe.extension.reddit.settings.RedditActivityHook;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.ComposeUtils;
import app.morphe.extension.reddit.utils.ComposeUtils.MutableState;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import kotlin.jvm.functions.Function2;

/**
 * Shortcut buttons offered in the navigation bar editor.
 */
@SuppressWarnings("unused")
public final class NavigationShortcuts {

    public static final String FAVORITE_ID = "ShortcutFavorite";
    public static final String CUSTOM_FEED_ID = "ShortcutCustomFeed";
    public static final String AUTO_SCROLL_ID = "ShortcutAutoScroll";
    private static final String MORPHE_ID = "ShortcutMorphe";
    private static final String SAVED_ID = "ShortcutSaved";

    /**
     * Name of the Reddit icon that the auto-scroll shortcut shows while scrolling.
     */
    private static final String AUTO_SCROLL_PAUSE_ICON_NAME = "pause";

    /**
     * Compose group key of the first shortcut icon. Each shortcut adds its index.
     */
    private static final int ICON_COMPOSABLE_KEY = 0x62300000;

    private static final String MAIN_ACTIVITY_CLASS_NAME = "com.reddit.launch.main.MainActivity";
    /**
     * Marks the links that shortcuts open.
     */
    private static final String EXTRA_SHORTCUT_LINK = "morphe_shortcut_link";

    private static final Pattern SUBREDDIT_PATTERN = Pattern.compile("[A-Za-z0-9_]{2,21}");

    private static final int FAVORITE_LABEL_ID =
            ResourceUtils.getStringIdentifier("morphe_navigation_bar_shortcut_favorite");
    private static final int CUSTOM_FEED_LABEL_ID =
            ResourceUtils.getStringIdentifier("morphe_navigation_bar_shortcut_custom_feed");

    private static final class Shortcut {
        final String id;
        final int labelId;
        final String editorLabelKey;
        /**
         * Name of the Reddit icon.
         */
        final String iconName;
        @Nullable
        final String link;
        /**
         * If the opened page is the page of a navigation bar tab, such as the Inbox tab.
         */
        final boolean opensTab;
        /**
         * Screen classes of the opened page, if the button is selected while the page is shown.
         */
        final String[] screenClasses;

        Shortcut(String id, String labelKey, String editorLabelKey, String iconName, @Nullable String link,
                 String... screenClasses) {
            this(id, labelKey, editorLabelKey, iconName, link, false, screenClasses);
        }

        Shortcut(String id, String labelKey, String editorLabelKey, String iconName, @Nullable String link,
                 boolean opensTab, String... screenClasses) {
            this.id = id;
            this.labelId = ResourceUtils.getStringIdentifier(labelKey);
            this.editorLabelKey = editorLabelKey;
            this.iconName = iconName;
            this.link = link;
            this.opensTab = opensTab;
            this.screenClasses = screenClasses;
        }
    }

    private static final Shortcut[] SHORTCUTS = {
            new Shortcut(FAVORITE_ID,
                    "morphe_navigation_bar_shortcut_favorite",
                    "morphe_navigation_bar_shortcut_favorite_editor",
                    "rslash",
                    null,
                    "com.reddit.screens.pager.v2.SubredditPagerV2Screen"),
            new Shortcut("ShortcutChat",
                    "morphe_navigation_bar_shortcut_chat",
                    "morphe_navigation_bar_shortcut_chat_editor",
                    "chat",
                    "reddit://reddit/chat",
                    // The link opens the Chat tab of the Inbox.
                    true,
                    "com.reddit.unifiedinbox.impl.home.UnifiedInboxScreen"),
            new Shortcut("ShortcutSettings",
                    "morphe_navigation_bar_shortcut_settings",
                    "morphe_navigation_bar_shortcut_settings_editor",
                    "settings",
                    "reddit://reddit/settings"),
            new Shortcut(MORPHE_ID,
                    "morphe_navigation_bar_shortcut_morphe",
                    "morphe_navigation_bar_shortcut_morphe_editor",
                    "tools",
                    null),
            new Shortcut("ShortcutPopular",
                    "morphe_navigation_bar_shortcut_popular",
                    "morphe_navigation_bar_shortcut_popular_editor",
                    "popular",
                    "reddit://reddit/r/popular"),
            new Shortcut(SAVED_ID,
                    "morphe_navigation_bar_shortcut_saved",
                    "morphe_navigation_bar_shortcut_saved_editor",
                    "save",
                    null,
                    "com.reddit.profile.ui.screens.detail.ProfileDetailsScreen"),
            new Shortcut("ShortcutDrafts",
                    "morphe_navigation_bar_shortcut_drafts",
                    "morphe_navigation_bar_shortcut_drafts",
                    "edit",
                    "reddit://reddit/drafts"),
            new Shortcut("ShortcutModQueue",
                    "morphe_navigation_bar_shortcut_modqueue",
                    "morphe_navigation_bar_shortcut_modqueue",
                    "modqueue",
                    "reddit://reddit/mod/queue"),
            new Shortcut("ShortcutExplore",
                    "morphe_navigation_bar_shortcut_explore",
                    "morphe_navigation_bar_shortcut_explore",
                    "discover",
                    "reddit://reddit/explore"),
            new Shortcut(CUSTOM_FEED_ID,
                    "morphe_navigation_bar_shortcut_custom_feed",
                    "morphe_navigation_bar_shortcut_custom_feed",
                    "customfeed",
                    null,
                    "com.reddit.screen.customfeed.customfeed.CustomFeedScreen",
                    "com.reddit.feeds.custom.impl.screen.CustomFeedPostsScreen"),
            new Shortcut(AUTO_SCROLL_ID,
                    "morphe_navigation_bar_shortcut_auto_scroll",
                    "morphe_navigation_bar_shortcut_auto_scroll_editor",
                    "play",
                    null),
    };

    /**
     * Icon content of a shortcut tab, called by the app as a composable lambda.
     */
    private record IconContent(
            ShortcutIconInterface icon,
            @Nullable ShortcutIconInterface selectedIcon,
            int labelId) implements Function2<Object, Object, Object> {

        @Override
        public Object invoke(Object composer, Object changed) {
            try {
                if (selectedIcon != null && NavigationShortcutHighlight.isIconSelected(labelId)) {
                    selectedIcon.patch_drawIcon(composer);
                } else {
                    icon.patch_drawIcon(composer);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "IconContent failure", ex);
            }
            return null;
        }
    }

    /**
     * Icon content of the auto-scroll shortcut tab. Reading the state recomposes the icon when it changes.
     */
    private record AutoScrollIconContent(
            ShortcutIconInterface playIcon,
            ShortcutIconInterface pauseIcon,
            MutableState scrolling) implements Function2<Object, Object, Object> {

        @Override
        public Object invoke(Object composer, Object changed) {
            try {
                (Boolean.TRUE.equals(scrolling.patch_getValue()) ? pauseIcon : playIcon).patch_drawIcon(composer);
            } catch (Exception ex) {
                Logger.printException(() -> "AutoScrollIconContent failure", ex);
            }
            return null;
        }
    }

    @Nullable
    private static List<Object> models;
    private static volatile Map<Object, Shortcut> modelToShortcut = Collections.emptyMap();
    /**
     * Whether auto-scroll is scrolling, or null if the auto-scroll shortcut was not created.
     */
    @Nullable
    private static volatile MutableState autoScrollState;

    private NavigationShortcuts() {
    }

    /**
     * Injection point.
     *
     * @return The subreddit or custom feed name for the Favorite and Custom feed labels.
     */
    public static String getBarLabel(int labelResId, String label) {
        try {
            if (labelResId == FAVORITE_LABEL_ID) {
                String subreddit = getFavoriteSubreddit();
                if (subreddit != null) {
                    return subreddit;
                }
            } else if (labelResId == CUSTOM_FEED_LABEL_ID) {
                String name = CustomFeedShortcut.getChosenName();
                if (name != null) {
                    return name;
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getBarLabel failure", ex);
        }
        return label;
    }

    @Nullable
    private static ShortcutIconInterface getIcon(Map<?, ?> icons, String name) {
        return icons.get(name) instanceof ShortcutIconInterface icon ? icon : null;
    }

    /**
     * @param anyTabModel Any tab UI model. Its class creates the shortcut tab UI models.
     * @return The shortcut tab UI models, or an empty list if the app version has no shortcuts.
     */
    static synchronized List<Object> getModels(Object anyTabModel) {
        if (models != null) {
            return models;
        }
        if (!(anyTabModel instanceof HideNavigationButtonsPatch.ShortcutTabFactoryInterface factory)) {
            models = Collections.emptyList();
            return models;
        }

        Map<?, ?> icons = factory.patch_getIconRegistry();
        List<Object> list = new ArrayList<>(SHORTCUTS.length);
        Map<Object, Shortcut> shortcutsByModel = new IdentityHashMap<>(SHORTCUTS.length);
        for (int i = 0; i < SHORTCUTS.length; i++) {
            Shortcut shortcut = SHORTCUTS[i];
            final boolean isAutoScroll = AUTO_SCROLL_ID.equals(shortcut.id);
            // Feed auto-scroll needs a restart to turn on or off.
            if (isAutoScroll && !FeedAutoScrollPatch.isTrackingFeeds()) {
                continue;
            }
            ShortcutIconInterface shortcutIcon = getIcon(icons, shortcut.iconName);
            if (shortcutIcon == null) {
                Logger.printException(() -> "Icon not found: " + shortcut.iconName);
                continue;
            }
            Function2<Object, Object, Object> iconContent;
            if (isAutoScroll) {
                ShortcutIconInterface pauseIcon = getIcon(icons, AUTO_SCROLL_PAUSE_ICON_NAME);
                if (pauseIcon == null) {
                    Logger.printException(() -> "Icon not found: " + AUTO_SCROLL_PAUSE_ICON_NAME);
                    continue;
                }
                MutableState state = (MutableState) ComposeUtils.newMutableState(Boolean.FALSE);
                autoScrollState = state;
                iconContent = new AutoScrollIconContent(shortcutIcon, pauseIcon, state);
            } else {
                ShortcutIconInterface selectedIcon = shortcut.screenClasses.length == 0
                        ? null : getIcon(icons, shortcut.iconName + "-fill");
                iconContent = new IconContent(shortcutIcon, selectedIcon, shortcut.labelId);
            }
            Object model = factory.patch_newShortcutTab(
                    shortcut.labelId,
                    ICON_COMPOSABLE_KEY + i,
                    iconContent);
            list.add(model);
            shortcutsByModel.put(model, shortcut);
        }

        modelToShortcut = shortcutsByModel;
        models = list;
        if (autoScrollState != null) {
            // The floating button can already be shown.
            Utils.runOnMainThread(FeedAutoScrollButton::updateVisibility);
        }
        return list;
    }

    /**
     * @return If the navigation bar has the auto-scroll button, which replaces the floating button.
     *         Tablets keep the floating button.
     */
    static boolean isAutoScrollShortcutShown() {
        return autoScrollState != null && !Utils.isTablet();
    }

    static void setAutoScrollScrolling(boolean scrolling) {
        MutableState state = autoScrollState;
        if (state != null) {
            state.patch_setValue(scrolling);
        }
    }

    /**
     * @param tabNames Names of the navigation bar buttons.
     * @return If a button is a shortcut that is selected while its page is shown.
     */
    static boolean hasSelectableShortcut(Collection<String> tabNames) {
        for (Shortcut shortcut : SHORTCUTS) {
            if (shortcut.screenClasses.length > 0 && tabNames.contains(shortcut.id)) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    static String getName(@Nullable Object tabModel) {
        Shortcut shortcut = modelToShortcut.get(tabModel);
        return shortcut == null ? null : shortcut.id;
    }

    /**
     * @return If the tab is a shortcut, which opens its screen instead of selecting the tab.
     */
    static boolean onClick(@Nullable Object tabModel) {
        Shortcut shortcut = modelToShortcut.get(tabModel);
        if (shortcut == null) {
            return false;
        }
        if (AUTO_SCROLL_ID.equals(shortcut.id)) {
            FeedAutoScrollPatch.onNavigationBarButtonClick();
            return true;
        }

        // The page of the shortcut is already shown.
        if (NavigationShortcutHighlight.isSelected(shortcut.labelId)) {
            return true;
        }

        if (MORPHE_ID.equals(shortcut.id)) {
            RedditActivityHook.openSettings();
            return true;
        }
        if (SAVED_ID.equals(shortcut.id)) {
            // Expected before the screen is pushed, because pushing can attach it right away.
            NavigationShortcutHighlight.expectPage(shortcut.labelId, shortcut.opensTab, shortcut.screenClasses);
            if (!HideNavigationButtonsPatch.openProfileScreen(HideNavigationButtonsPatch.PROFILE_DESTINATION_SAVED)) {
                // Signed out, the Profile tab opens instead and the button is not selected for it.
                NavigationShortcutHighlight.expectPage(shortcut.labelId, false, new String[0]);
            }
            return true;
        }

        String link;
        if (FAVORITE_ID.equals(shortcut.id)) {
            String subreddit = getFavoriteSubreddit();
            link = subreddit == null ? null : "reddit://reddit/r/" + subreddit;
        } else if (CUSTOM_FEED_ID.equals(shortcut.id)) {
            link = CustomFeedShortcut.getLink();
        } else {
            link = shortcut.link;
        }

        Activity activity = RedditActivityHook.getFrontActivity();
        if (link == null || activity == null) {
            Logger.printDebug(() -> "Cannot open shortcut: " + shortcut.id);
            return true;
        }

        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(link));
            intent.setPackage(activity.getPackageName());
            intent.putExtra(EXTRA_SHORTCUT_LINK, true);
            activity.startActivity(intent);
            NavigationShortcutHighlight.expectPage(shortcut.labelId, shortcut.opensTab, shortcut.screenClasses);
        } catch (Exception ex) {
            // Handled here, otherwise the app would open the tab the shortcuts use.
            Logger.printException(() -> "Failed to open shortcut: " + shortcut.id, ex);
        }
        return true;
    }

    static void openStartFeed(Activity activity, String path, @Nullable Object model) {
        if (!(activity instanceof ChangeStartPagePatch.FeedHost host)) {
            return;
        }
        Intent feed = ChangeStartPagePatch.createFeedIntent(activity, path);
        if (feed == null) {
            return;
        }
        if (model == null) {
            host.patch_openStartFeed(feed);
            return;
        }

        // As with Saved, the screen can attach before the handler returns.
        Shortcut shortcut = modelToShortcut.get(model);
        if (shortcut == null) {
            return;
        }
        NavigationShortcutHighlight.expectPage(shortcut.labelId, shortcut.opensTab, shortcut.screenClasses);
        boolean opened = false;
        try {
            opened = host.patch_openStartFeed(feed);
        } finally {
            if (!opened) {
                NavigationShortcutHighlight.expectPage(shortcut.labelId, false, new String[0]);
            }
        }
    }

    /**
     * Injection point. Called by the deep link activity before it starts the screen of a link.
     * <p>
     * The app opens the page of a link in a new MainActivity on top of the current one.
     * After going back from it, the app and Morphe keep using the closed MainActivity,
     * so buttons such as the profile button and the Morphe settings stop responding.
     * Shortcut links open in the current MainActivity instead.
     */
    public static void onDeepLinkStartActivity(Activity deepLinkActivity, Intent intent) {
        try {
            if (!deepLinkActivity.getIntent().getBooleanExtra(EXTRA_SHORTCUT_LINK, false)) {
                return;
            }
            ComponentName component = intent.getComponent();
            if (component != null && MAIN_ACTIVITY_CLASS_NAME.equals(component.getClassName())) {
                intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onDeepLinkStartActivity failure", ex);
        }
    }

    @Nullable
    private static Shortcut findShortcut(String id) {
        for (Shortcut shortcut : SHORTCUTS) {
            if (shortcut.id.equals(id)) {
                return shortcut;
            }
        }
        return null;
    }

    /**
     * @return Name of the Reddit icon of a shortcut, or null if the tab is not a shortcut.
     */
    @Nullable
    static String getIconName(String id) {
        Shortcut shortcut = findShortcut(id);
        return shortcut == null ? null : shortcut.iconName;
    }

    /**
     * @param favoriteSubreddit Subreddit of the Favorite shortcut, or null if none is chosen.
     * @param customFeedName    Name of the Custom feed shortcut feed, or null if none is chosen.
     * @return The navigation bar label of a shortcut, or null if the tab is not a shortcut.
     */
    @Nullable
    static String getBarLabel(String id, @Nullable String favoriteSubreddit, @Nullable String customFeedName) {
        Shortcut shortcut = findShortcut(id);
        if (shortcut == null) {
            return null;
        }
        if (FAVORITE_ID.equals(id) && favoriteSubreddit != null) {
            return favoriteSubreddit;
        }
        if (CUSTOM_FEED_ID.equals(id) && customFeedName != null) {
            return customFeedName;
        }
        return Utils.getContext().getString(shortcut.labelId);
    }

    /**
     * @param favoriteSubreddit Subreddit of the Favorite shortcut, or null if none is chosen.
     * @param customFeedName    Name of the Custom feed shortcut feed, or null if none is chosen.
     * @return The editor label of a shortcut, or null if the tab is not a shortcut.
     */
    @Nullable
    public static String getEditorLabel(String id, @Nullable String favoriteSubreddit,
                                        @Nullable String customFeedName) {
        if (FAVORITE_ID.equals(id) && favoriteSubreddit != null) {
            return "r/" + favoriteSubreddit;
        }
        if (CUSTOM_FEED_ID.equals(id) && customFeedName != null) {
            return customFeedName;
        }
        Shortcut shortcut = findShortcut(id);
        return shortcut == null ? null : str(shortcut.editorLabelKey);
    }

    /**
     * @return If the shortcut needs a subreddit or feed chosen before it is added.
     */
    public static boolean isConfigurable(String id) {
        return FAVORITE_ID.equals(id) || CUSTOM_FEED_ID.equals(id);
    }

    @Nullable
    public static String getFavoriteSubreddit() {
        return normalizeSubreddit(Settings.NAVIGATION_BAR_FAVORITE_SUBREDDIT.get());
    }

    public static void setFavoriteSubreddit(@Nullable String name) {
        String normalized = normalizeSubreddit(name);
        if (normalized == null) {
            Settings.NAVIGATION_BAR_FAVORITE_SUBREDDIT.resetToDefault();
        } else {
            Settings.NAVIGATION_BAR_FAVORITE_SUBREDDIT.save(normalized);
        }
    }

    /**
     * @return The subreddit name without an r/ prefix, or null if it is not a valid name.
     */
    @Nullable
    public static String normalizeSubreddit(@Nullable String name) {
        if (name == null) {
            return null;
        }
        String subreddit = name.trim();
        if (subreddit.startsWith("/")) {
            subreddit = subreddit.substring(1);
        }
        if (subreddit.regionMatches(true, 0, "r/", 0, 2)) {
            subreddit = subreddit.substring(2);
        }
        return SUBREDDIT_PATTERN.matcher(subreddit).matches() ? subreddit : null;
    }
}
