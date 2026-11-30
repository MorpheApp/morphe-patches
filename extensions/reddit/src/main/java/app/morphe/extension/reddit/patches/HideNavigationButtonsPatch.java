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
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import kotlin.jvm.functions.Function0;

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

    /**
     * Interface to create a Search navigation tab model.
     */
    public interface SearchTabFactoryInterface {
        // Method is added during patching.
        Object patch_newSearchTab(int labelResId, int clickResId);
    }

    public static final String TAB_HOME = "Home";
    public static final String TAB_POST = "Post";
    public static final String TAB_PROFILE = "Profile";
    public static final String TAB_SEARCH = "Search";

    /**
     * Prefix of a tab name in the setting that marks the tab as removed.
     */
    private static final String REMOVED_PREFIX = "-";
    private static final String SEPARATOR = ",";

    private static final Map<String, NavigationButtonLegacy> labelToButtonLegacy = new HashMap<>();
    private static final Map<String, Integer> offeredTabs = new LinkedHashMap<>();
    /**
     * Tabs the app builds but doesn't show, which are offered as removed tabs.
     */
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
    @Nullable
    private static volatile Object searchTabModel;
    @Nullable
    private static Boolean searchTabInBar;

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

    @SuppressWarnings("SameReturnValue")
    public static boolean isSearchTabSupported() {
        return false; // Modified during patching.
    }

    public static boolean isSearchTabInBar() {
        Boolean cached = searchTabInBar;
        if (cached != null) {
            return cached;
        }
        boolean result = isSearchTabSupported()
                && GlassNavigationBarPatch.isSearchButtonEnabled()
                && Boolean.FALSE.equals(parseSetting().get(TAB_SEARCH));
        searchTabInBar = result;
        return result;
    }

    /**
     * Injection point.
     */
    public static boolean onTabClick(@Nullable Object model) {
        try {
            if (model != null && model == searchTabModel) {
                Function0<?> action = GlassNavigationBarSearchButton.getSearchAction();
                if (action != null) {
                    action.invoke();
                }
                return true;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onTabClick failure", ex);
        }
        return false;
    }

    public static boolean isReorderSupported() {
        return reorderSupported;
    }

    public static boolean isUnremovable(String name) {
        if (TAB_PROFILE.equals(name)) {
            return !NavigationProfileButtonPatch.isPatchIncluded();
        }
        return TAB_HOME.equals(name);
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
        Object screen = navigationScreenRef.get();
        Object model = profileTabModel;
        Object params = navigationParams;
        if (screen instanceof NavigationScreenInterface navigationScreen && model != null && params != null) {
            navigationScreen.patch_openTab(model, params);
        }
    }

    /**
     * @return Offered tabs mapped to their label string resource id (0 if unknown), in app order.
     */
    public static Map<String, Integer> getOfferedTabs() {
        synchronized (offeredTabs) {
            if (!offeredTabs.isEmpty()) {
                return new LinkedHashMap<>(offeredTabs);
            }
        }

        // The navigation bar was not built yet.
        Map<String, Integer> fallback = new LinkedHashMap<>();
        for (String name : List.of(TAB_HOME, "Communities", TAB_POST, "Chat", "Inbox", TAB_PROFILE)) {
            fallback.put(name, 0);
        }
        return fallback;
    }

    /**
     * Tab names of the setting in bar order, mapped to whether the tab is removed.
     */
    private static Map<String, Boolean> parseSetting() {
        Map<String, Boolean> tabs = new LinkedHashMap<>();
        for (String part : Settings.NAVIGATION_BAR_TABS.get().split(SEPARATOR)) {
            String token = part.trim();
            boolean removed = token.startsWith(REMOVED_PREFIX);
            String name = removed ? token.substring(REMOVED_PREFIX.length()).trim() : token;
            if (!name.isEmpty() && !tabs.containsKey(name)) {
                tabs.put(name, removed && !isUnremovable(name));
            }
        }
        return tabs;
    }

    public static boolean isTabRemoved(String name) {
        return Boolean.TRUE.equals(parseSetting().get(name));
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
        (removed ? removedTabs : visible).add(name);
        saveTabLists(visible, removedTabs);
    }

    public static void saveTabLists(List<String> visible, List<String> removed) {
        List<String> tokens = new ArrayList<>(visible);
        for (String name : removed) {
            tokens.add(REMOVED_PREFIX + name);
        }
        // Keep tabs the app doesn't offer now, such as Chat while signed out.
        for (Map.Entry<String, Boolean> entry : parseSetting().entrySet()) {
            String name = entry.getKey();
            if (!visible.contains(name) && !removed.contains(name)) {
                tokens.add(entry.getValue() ? REMOVED_PREFIX + name : name);
            }
        }
        Settings.NAVIGATION_BAR_TABS.save(String.join(SEPARATOR, tokens));
    }

    public static void computeTabLists(List<String> outVisible, List<String> outRemoved) {
        computeTabLists(getOfferedTabs().keySet(), outVisible, outRemoved);
    }

    private static void computeTabLists(Collection<String> appOrder,
                                        List<String> outVisible,
                                        List<String> outRemoved) {
        for (Map.Entry<String, Boolean> entry : parseSetting().entrySet()) {
            String name = entry.getKey();
            if (appOrder.contains(name)) {
                (entry.getValue() ? outRemoved : outVisible).add(name);
            }
        }

        Set<String> extra;
        synchronized (extraTabs) {
            extra = new HashSet<>(extraTabs);
        }

        // Tabs the setting doesn't mention keep their app position relative to their neighbours.
        List<String> appList = new ArrayList<>(appOrder);
        for (int i = 0, size = appList.size(); i < size; i++) {
            String tab = appList.get(i);
            if (outVisible.contains(tab) || outRemoved.contains(tab)) {
                continue;
            }
            if (extra.contains(tab)) {
                outRemoved.add(tab);
                continue;
            }

            int insertAt = -1;
            for (int previous = i - 1; previous >= 0 && insertAt < 0; previous--) {
                int index = outVisible.indexOf(appList.get(previous));
                if (index >= 0) {
                    insertAt = index + 1;
                }
            }
            for (int next = i + 1; next < size && insertAt < 0; next++) {
                insertAt = outVisible.indexOf(appList.get(next));
            }
            outVisible.add(insertAt < 0 ? outVisible.size() : insertAt, tab);
        }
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
                if (name == null || TAB_HOME.equals(name) || TAB_PROFILE.equals(name)
                        || listed.contains(name) || !added.add(name)) {
                    continue;
                }
                result.add(model);
            }

            if (isSearchTabSupported()
                    && GlassNavigationBarPatch.isSearchButtonEnabled()
                    && !listed.contains(TAB_SEARCH)
                    && !result.isEmpty()
                    && result.get(0) instanceof SearchTabFactoryInterface factory) {
                Object searchModel = getOrCreateSearchTabModel(factory);
                if (searchModel != null && added.add(TAB_SEARCH)) {
                    result.add(searchModel);
                }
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
    private static Object getOrCreateSearchTabModel(SearchTabFactoryInterface factory) {
        Object existing = searchTabModel;
        if (existing != null) {
            return existing;
        }
        final int labelResId = ResourceUtils.getIdentifier(ResourceType.STRING, "action_search");
        final int clickResId = ResourceUtils.getIdentifier(ResourceType.STRING, "click_label_search_reddit");
        if (labelResId == 0 || clickResId == 0) {
            return null;
        }
        Object created = factory.patch_newSearchTab(labelResId, clickResId);
        searchTabModel = created;
        return created;
    }

    @Nullable
    private static String getTabName(@Nullable Object item) {
        // MyCommunities is unused by Reddit's bar, so it carries the injected Search model.
        if (item != null && item == searchTabModel) {
            return TAB_SEARCH;
        }
        if (item instanceof NavigationTabInterface tabItem) {
            Enum<?> tabEnum = tabItem.patch_getTab();
            if (tabEnum != null) {
                return tabEnum.name();
            }
        }
        return null;
    }

    /**
     * Injection point. App versions before 2026.45.0 have no tab list params.
     */
    @Nullable
    public static Iterable<?> editNavigationTabs(@Nullable Iterable<?> tabs, Object screen) {
        return editNavigationTabs(tabs, screen, null);
    }

    /**
     * Injection point.
     */
    @Nullable
    public static Iterable<?> editNavigationTabs(@Nullable Iterable<?> tabs, Object screen, @Nullable Object params) {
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
                    String name = getTabName(item);
                    if (name != null) {
                        // The icon getter is only added with the profile button.
                        if (TAB_PROFILE.equals(name) && NavigationProfileButtonPatch.isPatchIncluded()) {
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
            if (!hasExtraTabs && Settings.NAVIGATION_BAR_TABS.get().isEmpty()) {
                return tabs;
            }

            List<String> visibleNames = new ArrayList<>(seenOffered.size());
            computeTabLists(seenOffered.keySet(), visibleNames, new ArrayList<>());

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
        CREATE(TAB_POST, "action_create"),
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
