/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5665
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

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
    private static final String MORPHE_ID = "ShortcutMorphe";
    private static final String FAVORITE_SCREEN_CLASS =
            "com.reddit.screens.pager.v2.SubredditPagerV2Screen";
    private static final String CUSTOM_FEED_SCREEN_CLASS =
            "com.reddit.screen.customfeed.customfeed.CustomFeedScreen";
    private static final String CUSTOM_FEED_POSTS_SCREEN_CLASS =
            "com.reddit.feeds.custom.impl.screen.CustomFeedPostsScreen";

    /**
     * Compose group key of the first shortcut icon. Each shortcut adds its index.
     */
    private static final int ICON_COMPOSABLE_KEY = 0x62300000;

    private static final Pattern SUBREDDIT_PATTERN = Pattern.compile("[A-Za-z0-9_]{2,21}");

    private static final int FAVORITE_LABEL_ID =
            ResourceUtils.getStringIdentifier("morphe_navigation_bar_shortcut_favorite");
    private static final int CUSTOM_FEED_LABEL_ID =
            ResourceUtils.getStringIdentifier("morphe_navigation_bar_shortcut_custom_feed");

    private static final class Shortcut {
        final String id;
        final String labelKey;
        final String editorLabelKey;
        /**
         * Name of the Reddit icon.
         */
        final String iconName;
        @Nullable
        final String link;

        Shortcut(String id, String labelKey, String editorLabelKey, String iconName, @Nullable String link) {
            this.id = id;
            this.labelKey = labelKey;
            this.editorLabelKey = editorLabelKey;
            this.iconName = iconName;
            this.link = link;
        }
    }

    private static final Shortcut[] SHORTCUTS = {
            new Shortcut(FAVORITE_ID,
                    "morphe_navigation_bar_shortcut_favorite",
                    "morphe_navigation_bar_shortcut_favorite_editor",
                    "rslash",
                    null),
            new Shortcut("ShortcutChat",
                    "morphe_navigation_bar_shortcut_chat",
                    "morphe_navigation_bar_shortcut_chat_editor",
                    "chat",
                    "reddit://reddit/chat"),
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
                    null),
    };

    /**
     * Icon content of a shortcut tab, called by the app as a composable lambda.
     */
    private static final class IconContent implements Function2<Object, Object, Object> {
        private final HideNavigationButtonsPatch.ShortcutIconInterface icon;

        IconContent(HideNavigationButtonsPatch.ShortcutIconInterface icon) {
            this.icon = icon;
        }

        @Override
        public Object invoke(Object composer, Object changed) {
            try {
                icon.patch_drawIcon(composer);
            } catch (Exception ex) {
                Logger.printException(() -> "IconContent failure", ex);
            }
            return null;
        }
    }

    @Nullable
    private static List<Object> models;
    private static volatile Map<Object, Shortcut> modelToShortcut = Collections.emptyMap();
    @Nullable
    private static volatile String pendingId;
    @Nullable
    private static volatile String activeId;
    private static volatile int activeResId;
    @Nullable
    private static volatile String activeRawLabel;
    private static volatile WeakReference<Object> boundScreen = new WeakReference<>(null);
    @Nullable
    private static volatile MutableState highlightState;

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
            Object icon = icons.get(shortcut.iconName);
            if (!(icon instanceof HideNavigationButtonsPatch.ShortcutIconInterface shortcutIcon)) {
                Logger.printException(() -> "Icon not found: " + shortcut.iconName);
                continue;
            }
            Object model = factory.patch_newShortcutTab(
                    ResourceUtils.getStringIdentifier(shortcut.labelKey),
                    ICON_COMPOSABLE_KEY + i,
                    new IconContent(shortcutIcon));
            list.add(model);
            shortcutsByModel.put(model, shortcut);
        }

        modelToShortcut = shortcutsByModel;
        models = list;
        return list;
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

        boolean highlightable = isHighlightable(shortcut.id);
        if (highlightable) {
            if (shortcut.id.equals(activeId) && getActiveLabel() != null) {
                return true;
            }
            clearHighlight();
        }

        if (MORPHE_ID.equals(shortcut.id)) {
            RedditActivityHook.openSettings();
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

        Activity activity = Utils.getActivity();
        if (link == null || activity == null) {
            Logger.printDebug(() -> "Cannot open shortcut: " + shortcut.id);
            return true;
        }

        if (highlightable) {
            pendingId = shortcut.id;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(link));
            intent.setPackage(activity.getPackageName());
            activity.startActivity(intent);
        } catch (Exception ex) {
            if (highlightable) {
                pendingId = null;
            }
            Logger.printException(() -> "Failed to open shortcut: " + shortcut.id, ex);
        }
        return true;
    }

    /**
     * Injection point.
     */
    public static void onScreenAttached(@Nullable Object screen) {
        if (screen == null) {
            return;
        }

        try {
            String pending = pendingId;
            if (pending != null && matchesShortcutScreen(pending, screen.getClass().getName())) {
                int resId = getShortcutLabelResId(pending);
                String label = resId != 0 ? getBarLabel(resId, null) : null;
                if (label != null) {
                    boundScreen = new WeakReference<>(screen);
                    activeId = pending;
                    activeResId = resId;
                    activeRawLabel = resolveRawLabel(resId);
                    setActiveLabel(label);
                }
                pendingId = null;
                return;
            }

            if (screen == boundScreen.get()) {
                int resId = activeResId;
                String label = resId != 0 ? getBarLabel(resId, null) : null;
                if (label != null) {
                    setActiveLabel(label);
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onScreenAttached failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onScreenDetached(@Nullable Object screen) {
        if (screen == null) {
            return;
        }

        try {
            if (screen == boundScreen.get()) {
                setActiveLabel(null);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onScreenDetached failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static boolean isTabSelected(@Nullable String label, boolean original) {
        try {
            // Always read state so Compose subscribes to highlight changes.
            String activeLabel = getActiveLabel();
            if (activeLabel == null) {
                return original;
            }
            if (label == null) {
                return false;
            }
            return label.equals(activeLabel) || label.equals(activeRawLabel);
        } catch (Exception ex) {
            Logger.printException(() -> "isTabSelected failure", ex);
            return original;
        }
    }

    static void clearHighlight() {
        pendingId = null;
        activeId = null;
        activeResId = 0;
        activeRawLabel = null;
        boundScreen = new WeakReference<>(null);
        setActiveLabel(null);
    }

    private static boolean isHighlightable(String id) {
        return FAVORITE_ID.equals(id) || CUSTOM_FEED_ID.equals(id);
    }

    private static boolean matchesShortcutScreen(String id, String className) {
        if (FAVORITE_ID.equals(id)) {
            return FAVORITE_SCREEN_CLASS.equals(className);
        }
        if (CUSTOM_FEED_ID.equals(id)) {
            return CUSTOM_FEED_SCREEN_CLASS.equals(className)
                    || CUSTOM_FEED_POSTS_SCREEN_CLASS.equals(className);
        }
        return false;
    }

    private static int getShortcutLabelResId(String id) {
        if (FAVORITE_ID.equals(id)) {
            return FAVORITE_LABEL_ID;
        }
        if (CUSTOM_FEED_ID.equals(id)) {
            return CUSTOM_FEED_LABEL_ID;
        }
        return 0;
    }

    @Nullable
    private static String resolveRawLabel(int resId) {
        if (resId == 0) {
            return null;
        }
        Context context = Utils.getContext();
        if (context == null) {
            return null;
        }
        try {
            return context.getString(resId);
        } catch (Exception ex) {
            Logger.printException(() -> "resolveRawLabel failure", ex);
            return null;
        }
    }

    @Nullable
    private static MutableState getHighlightState() {
        MutableState state = highlightState;
        if (state == null) {
            synchronized (NavigationShortcuts.class) {
                state = highlightState;
                if (state == null) {
                    Object created = ComposeUtils.newMutableState(null);
                    if (created instanceof MutableState mutableState) {
                        state = mutableState;
                        highlightState = state;
                    }
                }
            }
        }
        return state;
    }

    @Nullable
    private static String getActiveLabel() {
        MutableState state = getHighlightState();
        if (state != null) {
            Object value = state.patch_getValue();
            return value instanceof String ? (String) value : null;
        }
        return null;
    }

    private static void setActiveLabel(@Nullable String label) {
        MutableState state = getHighlightState();
        if (state != null) {
            state.patch_setValue(label);
        }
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
        for (Shortcut shortcut : SHORTCUTS) {
            if (shortcut.id.equals(id)) {
                return str(shortcut.editorLabelKey);
            }
        }
        return null;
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
