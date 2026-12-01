/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5665
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import app.morphe.extension.reddit.settings.RedditActivityHook;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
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
    private static final int COMPOSABLE_KEY_BASE = 0x62300000;
    private static final Pattern SUBREDDIT_PATTERN = Pattern.compile("[A-Za-z0-9_]{2,21}");

    private static final class ShortcutDef {
        final String id;
        final String labelKey;
        final String editorLabelKey;
        final String iconName;
        @Nullable
        final String deepLink;
        final int composableKey;

        ShortcutDef(
                String id,
                String labelKey,
                String editorLabelKey,
                String iconName,
                @Nullable String deepLink,
                int index) {
            this.id = id;
            this.labelKey = labelKey;
            this.editorLabelKey = editorLabelKey;
            this.iconName = iconName;
            this.deepLink = deepLink;
            this.composableKey = COMPOSABLE_KEY_BASE + index;
        }
    }

    private static final ShortcutDef[] CATALOGUE = {
        new ShortcutDef(
                FAVORITE_ID,
                "morphe_navigation_bar_shortcut_favorite",
                "morphe_navigation_bar_shortcut_favorite_editor",
                "rslash",
                null,
                0),
        new ShortcutDef(
                "ShortcutChat",
                "morphe_navigation_bar_shortcut_chat",
                "morphe_navigation_bar_shortcut_chat_editor",
                "chat",
                "reddit://reddit/chat",
                1),
        new ShortcutDef(
                "ShortcutSettings",
                "morphe_navigation_bar_shortcut_settings",
                "morphe_navigation_bar_shortcut_settings_editor",
                "settings",
                "reddit://reddit/settings",
                2),
        new ShortcutDef(
                MORPHE_ID,
                "morphe_navigation_bar_shortcut_morphe",
                "morphe_navigation_bar_shortcut_morphe_editor",
                "tools",
                null,
                3),
        new ShortcutDef(
                "ShortcutPopular",
                "morphe_navigation_bar_shortcut_popular",
                "morphe_navigation_bar_shortcut_popular_editor",
                "popular",
                "reddit://reddit/r/popular",
                4),
        new ShortcutDef(
                "ShortcutDrafts",
                "morphe_navigation_bar_shortcut_drafts",
                "morphe_navigation_bar_shortcut_drafts",
                "edit",
                "reddit://reddit/drafts",
                5),
        new ShortcutDef(
                "ShortcutModQueue",
                "morphe_navigation_bar_shortcut_modqueue",
                "morphe_navigation_bar_shortcut_modqueue",
                "modqueue",
                "reddit://reddit/mod/queue",
                6),
        new ShortcutDef(
                "ShortcutExplore",
                "morphe_navigation_bar_shortcut_explore",
                "morphe_navigation_bar_shortcut_explore",
                "discover",
                "reddit://reddit/explore",
                7),
        new ShortcutDef(
                CUSTOM_FEED_ID,
                "morphe_navigation_bar_shortcut_custom_feed",
                "morphe_navigation_bar_shortcut_custom_feed_editor",
                "customfeed",
                null,
                8),
    };

    private static final class IconContent implements Function2<Object, Object, Object> {
        private final Object icon;

        IconContent(Object icon) {
            this.icon = icon;
        }

        @Override
        public Object invoke(Object composer, Object changed) {
            try {
                if (icon instanceof HideNavigationButtonsPatch.ShortcutIconInterface shortcutIcon) {
                    shortcutIcon.patch_drawIcon(composer);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "IconContent failure", ex);
            }
            return null;
        }
    }

    @Nullable
    private static volatile Map<?, ?> iconRegistry;
    @Nullable
    private static volatile List<Object> cachedModels;
    private static volatile Map<Object, String> modelToId = Collections.emptyMap();
    private static volatile int favoriteLabelResId;
    private static volatile int customFeedLabelResId;

    private NavigationShortcuts() {}

    @SuppressWarnings("SameReturnValue")
    public static boolean isSupported() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     */
    public static void setIconRegistry(Map<?, ?> registry) {
        iconRegistry = registry;
    }

    /**
     * Injection point.
     */
    public static String getBarLabel(int labelResId, String label) {
        try {
            int favId = favoriteLabelResId;
            if (favId == 0) {
                favId = ResourceUtils.getIdentifier(
                        ResourceType.STRING, "morphe_navigation_bar_shortcut_favorite");
                if (favId != 0) {
                    favoriteLabelResId = favId;
                }
            }
            if (favId != 0 && labelResId == favId) {
                String saved = getFavoriteSubreddit();
                if (saved != null) {
                    return saved;
                }
            }
            int customId = customFeedLabelResId;
            if (customId == 0) {
                customId = ResourceUtils.getIdentifier(
                        ResourceType.STRING, "morphe_navigation_bar_shortcut_custom_feed");
                if (customId != 0) {
                    customFeedLabelResId = customId;
                }
            }
            if (customId != 0 && labelResId == customId) {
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

    static List<Object> createModels(@Nullable Object anyTabModel) {
        if (!isSupported()) {
            return Collections.emptyList();
        }
        List<Object> existing = cachedModels;
        if (existing != null) {
            return existing;
        }
        if (!(anyTabModel instanceof HideNavigationButtonsPatch.ShortcutTabFactoryInterface factory)) {
            return Collections.emptyList();
        }

        synchronized (NavigationShortcuts.class) {
            if (cachedModels != null) {
                return cachedModels;
            }
            Map<?, ?> registry = ensureIconRegistry(factory);
            if (registry == null) {
                return Collections.emptyList();
            }

            List<Object> models = new ArrayList<>(CATALOGUE.length);
            Map<Object, String> ids = new IdentityHashMap<>(CATALOGUE.length);
            for (ShortcutDef def : CATALOGUE) {
                Object iconObj = registry.get(def.iconName);
                if (iconObj == null) {
                    continue;
                }
                int labelResId = ResourceUtils.getIdentifier(ResourceType.STRING, def.labelKey);
                if (labelResId == 0) {
                    continue;
                }
                Object model = factory.patch_newShortcutTab(
                        labelResId, def.composableKey, new IconContent(iconObj));
                if (model != null) {
                    models.add(model);
                    ids.put(model, def.id);
                }
            }

            modelToId = Collections.unmodifiableMap(ids);
            cachedModels = Collections.unmodifiableList(models);
            return cachedModels;
        }
    }

    @Nullable
    private static Map<?, ?> ensureIconRegistry(HideNavigationButtonsPatch.ShortcutTabFactoryInterface factory) {
        Map<?, ?> registry = iconRegistry;
        if (registry != null) {
            return registry;
        }
        String className = factory.patch_getIconRegistryClassName();
        if (className != null && !className.isEmpty()) {
            try {
                Class.forName(className, true, NavigationShortcuts.class.getClassLoader());
            } catch (Throwable ex) {
                Logger.printException(() -> "ensureIconRegistry failure", ex);
            }
        }
        return iconRegistry;
    }

    @Nullable
    static String getName(@Nullable Object model) {
        if (model == null) {
            return null;
        }
        return modelToId.get(model);
    }

    static boolean onClick(@Nullable Object model) {
        String id = getName(model);
        if (id == null) {
            return false;
        }
        ShortcutDef def = findById(id);
        if (def == null) {
            return false;
        }
        if (MORPHE_ID.equals(id)) {
            try {
                RedditActivityHook.openSettings();
            } catch (Exception ex) {
                Logger.printException(() -> "openSettings shortcut failure", ex);
            }
            return true;
        }
        String link;
        if (FAVORITE_ID.equals(id)) {
            String subreddit = getFavoriteSubreddit();
            if (subreddit == null) {
                return true;
            }
            link = "reddit://reddit/r/" + Uri.encode(subreddit);
        } else if (CUSTOM_FEED_ID.equals(id)) {
            link = CustomFeedShortcut.getLink();
        } else {
            link = def.deepLink;
        }
        if (link == null) {
            return true;
        }
        try {
            Activity activity = Utils.getActivity();
            if (activity != null && (activity.isFinishing() || activity.isDestroyed())) {
                activity = null;
            }
            Context launchContext = activity != null ? activity : Utils.getContext();
            if (launchContext == null) {
                return true;
            }
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(link));
            intent.setPackage(launchContext.getPackageName());
            if (activity == null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            launchContext.startActivity(intent);
        } catch (ActivityNotFoundException ex) {
            Logger.printException(() -> "Shortcut activity not found: " + id, ex);
        } catch (Throwable ex) {
            Logger.printException(() -> "Failed to open shortcut: " + id, ex);
        }
        return true;
    }

    @Nullable
    public static String getEditorLabel(@Nullable String id) {
        if (id == null) {
            return null;
        }
        ShortcutDef def = findById(id);
        if (def == null) {
            return null;
        }
        if (FAVORITE_ID.equals(id)) {
            String saved = getFavoriteSubreddit();
            if (saved != null) {
                return "r/" + saved;
            }
        } else if (CUSTOM_FEED_ID.equals(id)) {
            String saved = CustomFeedShortcut.getChosenName();
            if (saved != null) {
                return saved;
            }
        }
        return str(def.editorLabelKey);
    }

    @Nullable
    public static String getFavoriteSubreddit() {
        return normalizeSubreddit(Settings.NAVIGATION_BAR_FAVORITE_SUBREDDIT.get());
    }

    public static void setFavoriteSubreddit(@Nullable String name) {
        String normalized = normalizeSubreddit(name);
        if (normalized != null) {
            Settings.NAVIGATION_BAR_FAVORITE_SUBREDDIT.save(normalized);
        }
    }

    public static void clearFavoriteSubreddit() {
        Settings.NAVIGATION_BAR_FAVORITE_SUBREDDIT.resetToDefault();
    }

    @Nullable
    public static String normalizeSubreddit(@Nullable String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        if (s.startsWith("/")) {
            s = s.substring(1);
        }
        if (s.length() >= 2 && (s.charAt(0) == 'r' || s.charAt(0) == 'R') && s.charAt(1) == '/') {
            s = s.substring(2);
        }
        return SUBREDDIT_PATTERN.matcher(s).matches() ? s : null;
    }

    @Nullable
    private static ShortcutDef findById(String id) {
        for (ShortcutDef def : CATALOGUE) {
            if (def.id.equals(id)) {
                return def;
            }
        }
        return null;
    }
}
