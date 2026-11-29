/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;

@SuppressWarnings("unused")
public final class HideNavigationButtonsPatch {
    /**
     * Interface to use obfuscated methods of legacy navigation buttons.
     */
    public interface NavigationButtonInterface {
        // Methods are added during patching.
        String patch_getLabel();
    }

    /**
     * Interface to use obfuscated methods of modern navigation tab UI models.
     */
    public interface NavigationTabInterface {
        // Methods are added during patching.
        Enum<?> patch_getTab();

        int patch_getLabelResId();

        Object patch_getIcon();
    }

    /**
     * Interface to open a tab of the navigation bar screen.
     */
    public interface NavigationScreenInterface {
        // Methods are added during patching.
        void patch_openTab(Object tabModel, Object params);
    }

    /**
     * Interface to use obfuscated fields of the factory that builds the modern tab UI models.
     */
    public interface NavigationTabFactoryInterface {
        // Methods are added during patching.
        Object[] patch_getTabModels();
    }

    private static final Map<String, NavigationButtonLegacy> labelToButtonLegacy = new HashMap<>();
    private static final Map<String, Integer> offeredTabs = new LinkedHashMap<>();
    private static final Set<String> extraTabs = new HashSet<>();
    private static volatile boolean reorderSupported;
    @Nullable
    private static volatile Object[] factoryTabModels;
    private static volatile WeakReference<Object> navigationScreenRef = new WeakReference<>(null);
    @Nullable
    private static volatile Object navigationParams;
    @Nullable
    private static volatile Object profileTabModel;
    @Nullable
    private static volatile Object profileIcon;

    static {
        for (NavigationButtonLegacy button : NavigationButtonLegacy.values()) {
            labelToButtonLegacy.put(button.label, button);
        }
    }

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    public static boolean isReorderSupported() {
        return reorderSupported;
    }

    public static boolean isUnremovable(@Nullable String name) {
        if ("Profile".equals(name)) {
            return !NavigationProfileButtonPatch.isPatchIncluded();
        }
        return "Home".equals(name);
    }

    @Nullable
    public static Object getProfileIcon() {
        return profileIcon;
    }

    public static boolean canOpenProfileTab() {
        return navigationScreenRef.get() instanceof NavigationScreenInterface
                && profileTabModel != null
                && navigationParams != null;
    }

    public static void openProfileTab() {
        try {
            Object screen = navigationScreenRef.get();
            Object model = profileTabModel;
            Object params = navigationParams;
            if (screen instanceof NavigationScreenInterface navigationScreen && model != null && params != null) {
                navigationScreen.patch_openTab(model, params);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "openProfileTab failure", ex);
        }
    }

    /**
     * Removes a tab from the navigation bar, or adds it back at the end.
     */
    public static void setTabRemoved(String name, boolean removed) {
        List<String> visible = new ArrayList<>();
        List<String> removedTabs = new ArrayList<>();
        computeTabLists(visible, removedTabs);
        visible.remove(name);
        removedTabs.remove(name);
        if (removed) {
            removedTabs.add(name);
        } else {
            visible.add(name);
        }
        saveTabLists(visible, removedTabs);
    }

    public static void saveTabLists(List<String> visible, List<String> removed) {
        List<String> tokens = new ArrayList<>(visible.size() + removed.size());
        tokens.addAll(visible);
        for (String name : removed) {
            tokens.add("-" + name);
        }
        Settings.NAVIGATION_BAR_TABS.save(String.join(",", tokens));
    }

    /**
     * @return Offered tabs mapped to their label string resource id, in app order.
     */
    public static Map<String, Integer> getOfferedTabs() {
        synchronized (offeredTabs) {
            if (!offeredTabs.isEmpty()) {
                return new LinkedHashMap<>(offeredTabs);
            }
        }
        Map<String, Integer> fallback = new LinkedHashMap<>();
        fallback.put("Home", 0);
        fallback.put("Communities", 0);
        fallback.put("Post", 0);
        fallback.put("Chat", 0);
        fallback.put("Inbox", 0);
        fallback.put("Profile", 0);
        return fallback;
    }

    public static boolean hasAnyLegacyHideSwitch() {
        return Settings.HIDE_ANSWERS_BUTTON.get()
                || Settings.HIDE_CHAT_BUTTON.get()
                || Settings.HIDE_CREATE_BUTTON.get()
                || Settings.HIDE_DISCOVER_BUTTON.get()
                || Settings.HIDE_GAMES_BUTTON.get();
    }

    public static void resetLegacyHideSwitches() {
        Settings.HIDE_ANSWERS_BUTTON.resetToDefault();
        Settings.HIDE_CHAT_BUTTON.resetToDefault();
        Settings.HIDE_CREATE_BUTTON.resetToDefault();
        Settings.HIDE_DISCOVER_BUTTON.resetToDefault();
        Settings.HIDE_GAMES_BUTTON.resetToDefault();
    }

    public static boolean isTabRemoved(@Nullable String name) {
        if (name == null || isUnremovable(name)) {
            return false;
        }
        String raw = Settings.NAVIGATION_BAR_TABS.get().trim();
        if (raw.isEmpty()) {
            return isLegacyHidden(name);
        }
        for (String part : raw.split(",")) {
            String token = part.trim();
            if (token.startsWith("-") && token.substring(1).trim().equals(name)) {
                return true;
            }
        }
        return false;
    }

    public static void computeTabLists(List<String> outVisible, List<String> outRemoved) {
        computeTabLists(getOfferedTabs().keySet(), outVisible, outRemoved);
    }

    private static void computeTabLists(Collection<String> appOrder,
                                        List<String> outVisible,
                                        List<String> outRemoved) {
        Set<String> extra;
        synchronized (extraTabs) {
            extra = new HashSet<>(extraTabs);
        }
        String raw = Settings.NAVIGATION_BAR_TABS.get().trim();
        if (raw.isEmpty()) {
            for (String tab : appOrder) {
                if (extra.contains(tab) || (!isUnremovable(tab) && isLegacyHidden(tab))) {
                    outRemoved.add(tab);
                } else {
                    outVisible.add(tab);
                }
            }
            return;
        }

        Set<String> appSet = new LinkedHashSet<>(appOrder);
        Set<String> mentioned = new HashSet<>();
        for (String part : raw.split(",")) {
            String token = part.trim();
            if (token.isEmpty()) {
                continue;
            }
            boolean removed = token.startsWith("-");
            String name = removed ? token.substring(1).trim() : token;
            if (name.isEmpty()) {
                continue;
            }
            if (isUnremovable(name) && removed) {
                continue;
            }
            if (!mentioned.add(name) || !appSet.contains(name)) {
                continue;
            }
            if (removed) {
                outRemoved.add(name);
            } else {
                outVisible.add(name);
            }
        }

        // Keep tabs offered by the app that aren't in the setting in their app position relative to neighbours.
        List<String> appList = new ArrayList<>(appOrder);
        for (int i = 0; i < appList.size(); i++) {
            String tab = appList.get(i);
            if (mentioned.contains(tab)) {
                continue;
            }
            if (extra.contains(tab)) {
                outRemoved.add(tab);
                continue;
            }
            int insertAt = -1;
            for (int prev = i - 1; prev >= 0; prev--) {
                int idx = outVisible.indexOf(appList.get(prev));
                if (idx >= 0) {
                    insertAt = idx + 1;
                    break;
                }
            }
            if (insertAt < 0) {
                for (int next = i + 1; next < appList.size(); next++) {
                    int idx = outVisible.indexOf(appList.get(next));
                    if (idx >= 0) {
                        insertAt = idx;
                        break;
                    }
                }
            }
            if (insertAt < 0) {
                outVisible.add(tab);
            } else {
                outVisible.add(insertAt, tab);
            }
        }
    }

    private static boolean isLegacyHidden(String name) {
        return switch (name) {
            case "Answers" -> Settings.HIDE_ANSWERS_BUTTON.get();
            case "Chat" -> Settings.HIDE_CHAT_BUTTON.get();
            case "Post" -> Settings.HIDE_CREATE_BUTTON.get();
            case "Communities", "MyCommunities" -> Settings.HIDE_DISCOVER_BUTTON.get();
            case "Games" -> Settings.HIDE_GAMES_BUTTON.get();
            default -> false;
        };
    }

    /**
     * Injection point.
     */
    public static void hideNavigationButtonsLegacy(List<Object> list, Object object) {
        if (list == null) {
            return;
        }

        try {
            if (object instanceof NavigationButtonInterface button) {
                String label = button.patch_getLabel();
                if (label != null) {
                    NavigationButtonLegacy buttonEnum = labelToButtonLegacy.get(label);
                    if (buttonEnum != null && isTabRemoved(buttonEnum.tabName)) {
                        return;
                    }
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hideNavigationButtonsLegacy failure", ex);
        }

        list.add(object);
    }

    /**
     * Injection point.
     */
    public static void setTabFactory(Object factory) {
        try {
            // The tab models are final fields, so reading them once is enough.
            if (factoryTabModels == null && factory instanceof NavigationTabFactoryInterface tabFactory) {
                factoryTabModels = tabFactory.patch_getTabModels();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setTabFactory failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static List<?> addHiddenTabModels(List<?> list) {
        try {
            Object[] models = factoryTabModels;
            if (list == null || models == null) {
                return list;
            }

            Set<String> listed = new HashSet<>();
            for (Object item : list) {
                String name = getTabName(item);
                if (name != null) {
                    listed.add(name);
                }
            }

            List<Object> result = new ArrayList<>(list);
            Set<String> added = new HashSet<>();
            for (Object model : models) {
                String name = getTabName(model);
                if (name == null || "Home".equals(name) || "Profile".equals(name)
                        || listed.contains(name) || !added.add(name)) {
                    continue;
                }
                result.add(model);
            }

            synchronized (extraTabs) {
                extraTabs.clear();
                extraTabs.addAll(added);
            }
            return result;
        } catch (Exception ex) {
            Logger.printException(() -> "addHiddenTabModels failure", ex);
            return list;
        }
    }

    @Nullable
    private static String getTabName(@Nullable Object item) {
        if (item instanceof NavigationTabInterface tabItem) {
            Enum<?> tabEnum = tabItem.patch_getTab();
            if (tabEnum != null) {
                return tabEnum.name();
            }
        }
        return null;
    }

    /**
     * Injection point.
     */
    @Nullable
    public static Iterable<?> editNavigationTabs(@Nullable Iterable<?> tabs, Object screen, Object params) {
        reorderSupported = true;
        if (tabs == null) {
            return null;
        }

        try {
            navigationScreenRef = new WeakReference<>(screen);
            navigationParams = params;

            Map<String, Integer> seenOffered = new LinkedHashMap<>();
            Map<String, Object> itemsByName = new LinkedHashMap<>();
            List<Object> unmappedItems = new ArrayList<>();
            for (Object item : tabs) {
                if (item instanceof NavigationTabInterface tabItem) {
                    Enum<?> tabEnum = tabItem.patch_getTab();
                    if (tabEnum != null) {
                        String name = tabEnum.name();
                        // The icon getter is only added with the profile button.
                        if ("Profile".equals(name) && NavigationProfileButtonPatch.isPatchIncluded()) {
                            profileTabModel = item;
                            profileIcon = tabItem.patch_getIcon();
                        }
                        seenOffered.put(name, tabItem.patch_getLabelResId());
                        itemsByName.put(name, item);
                        continue;
                    }
                }
                unmappedItems.add(item);
            }

            if (!seenOffered.isEmpty()) {
                synchronized (offeredTabs) {
                    offeredTabs.clear();
                    offeredTabs.putAll(seenOffered);
                }
            }

            boolean hasExtraTabs;
            synchronized (extraTabs) {
                hasExtraTabs = !extraTabs.isEmpty();
            }
            if (!hasExtraTabs && Settings.NAVIGATION_BAR_TABS.get().trim().isEmpty() && !hasAnyLegacyHideSwitch()) {
                return tabs;
            }

            List<String> visibleNames = new ArrayList<>(seenOffered.size());
            List<String> removedNames = new ArrayList<>();
            computeTabLists(seenOffered.keySet(), visibleNames, removedNames);

            List<Object> result = new ArrayList<>(visibleNames.size() + unmappedItems.size());
            for (String name : visibleNames) {
                Object item = itemsByName.get(name);
                if (item != null) {
                    result.add(item);
                }
            }
            result.addAll(unmappedItems);
            return result;
        } catch (Exception ex) {
            Logger.printException(() -> "editNavigationTabs failure", ex);
            return tabs;
        }
    }

    private enum NavigationButtonLegacy {
        ANSWERS("Answers", "answers_label"),
        CHAT("Chat", "label_chat"),
        CREATE("Post", "action_create"),
        DISCOVER("Communities", "communities_label"),
        GAMES("Games", "label_games");

        final String tabName;
        final String label;

        NavigationButtonLegacy(String tabName, String resourceName) {
            this.tabName = tabName;
            this.label = ResourceUtils.getStringIdentifier(resourceName) == 0
                    ? "dummy_bogus_legacy_label" // Some legacy strings are missing with 2026.26.0+
                    : ResourceUtils.getString(resourceName);
        }
    }
}
