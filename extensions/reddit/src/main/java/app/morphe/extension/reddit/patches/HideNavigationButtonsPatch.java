/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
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

        @Nullable
        Object patch_createProfileScreen(String destination);

        boolean patch_pushScreen(Object screen);

        void patch_longClickProfileTab(Object tabModel);
    }

    /**
     * Interface to use obfuscated fields of the factory that builds the modern tab UI models.
     */
    public interface NavigationTabFactoryInterface {
        // Methods are added during patching.
        Object[] patch_getTabModels();
    }

    /**
     * Interface to create a Search tab UI model, added to the modern tab UI model class.
     */
    public interface SearchTabFactoryInterface {
        // Methods are added during patching.
        Object patch_newSearchTab();
    }

    /**
     * Interface to draw a shortcut icon, added to the Reddit icon model class.
     */
    public interface ShortcutIconInterface {
        // Methods are added during patching.
        void patch_drawIcon(Object composer);
    }

    /**
     * Interface to create shortcut tab UI models, added to the modern tab UI model class.
     */
    public interface ShortcutTabFactoryInterface {
        // Methods are added during patching.
        Object patch_newShortcutTab(int labelResId, int composableKey, Object iconContent);

        /**
         * @return Reddit icons mapped by their name.
         */
        Map<?, ?> patch_getIconRegistry();
    }

    public static final String TAB_HOME = "Home";
    public static final String TAB_POST = "Post";
    public static final String TAB_PROFILE = "Profile";
    public static final String TAB_SEARCH = "Search";

    /**
     * Names of UserProfileDestination constants, the tab a profile screen opens at.
     */
    static final String PROFILE_DESTINATION_POSTS = "POSTS";
    static final String PROFILE_DESTINATION_SAVED = "SAVED";

    /**
     * Prefix of a tab name in the setting that marks the tab as removed.
     */
    private static final String REMOVED_PREFIX = "-";
    private static final String SEPARATOR = ",";

    private static final int MAX_VISIBLE_TABS = 6;
    /**
     * The glass Search button takes the place of one navigation bar button.
     */
    private static final int MAX_VISIBLE_TABS_WITH_SEARCH_BUTTON = MAX_VISIBLE_TABS - 1;

    private static final Map<String, NavigationButtonLegacy> labelToButtonLegacy = new HashMap<>();
    private static final Map<String, Integer> offeredTabs = new LinkedHashMap<>();
    private static volatile int unmappedTabCount;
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

    /**
     * @return If the app version supports the Search tab.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isSearchTabSupported() {
        return false; // Modified during patching.
    }

    /**
     * @return If the Search tab is added to the navigation bar.
     *         The tab is only offered while the glass Search button is enabled.
     */
    public static boolean isSearchTabAdded() {
        return isSearchTabSupported() && Boolean.FALSE.equals(parseSetting().get(TAB_SEARCH));
    }

    /**
     * @param searchTabInBar If the Search tab is in the navigation bar, which hides the glass Search button.
     * @return The maximum number of navigation bar buttons.
     */
    public static int getMaxVisibleTabs(boolean searchTabInBar) {
        return getMaxVisibleTabs(GlassNavigationBarPatch.isSearchButtonEnabled(), searchTabInBar);
    }

    /**
     * @param searchButtonEnabled If the glass Search button is enabled in the settings,
     *                            which the bar only uses after a restart.
     */
    static int getMaxVisibleTabs(boolean searchButtonEnabled, boolean searchTabInBar) {
        return searchButtonEnabled && !searchTabInBar
                ? MAX_VISIBLE_TABS_WITH_SEARCH_BUTTON
                : MAX_VISIBLE_TABS;
    }

    /**
     * A saved list can have more buttons than the bar holds. Home is always kept.
     * Auto-scroll is always kept and does not count toward the limit.
     */
    static List<String> capVisibleTabs(List<String> names, int limit) {
        final int maxVisible = Math.max(1, limit);
        List<String> result = new ArrayList<>(names);
        final int autoScrollIndex = result.indexOf(NavigationShortcuts.AUTO_SCROLL_ID);
        if (autoScrollIndex >= 0) {
            result.remove(autoScrollIndex);
        }
        if (result.size() > maxVisible) {
            boolean hasHome = result.contains(TAB_HOME);
            result = new ArrayList<>(result.subList(0, maxVisible));
            if (hasHome && !result.contains(TAB_HOME)) {
                result.set(maxVisible - 1, TAB_HOME);
            }
        }
        if (autoScrollIndex >= 0) {
            result.add(Math.min(autoScrollIndex, result.size()), NavigationShortcuts.AUTO_SCROLL_ID);
        }
        return result;
    }

    /**
     * Injection point.
     *
     * @param tabModel Tab UI model of the tapped navigation bar tab.
     * @return If the tap was handled and the app must not open a tab.
     */
    public static boolean onTabClick(@Nullable Object tabModel) {
        try {
            if (NavigationShortcuts.onClick(tabModel)) {
                return true;
            }
            // The Create button opens the post composer on top of the shown page.
            if (!TAB_POST.equals(getTabName(tabModel))) {
                NavigationShortcutHighlight.leavePage();
            }
            if (tabModel != null && tabModel == searchTabModel) {
                GlassNavigationBarSearchButton.openSearch();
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

    public static boolean isRemovable(String name) {
        if (TAB_PROFILE.equals(name)) {
            return NavigationProfileButtonPatch.isPatchIncluded();
        }
        return !TAB_HOME.equals(name) && !NavigationShortcuts.AUTO_SCROLL_ID.equals(name);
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

    private static void openProfileTab() {
        Object screen = navigationScreenRef.get();
        Object model = profileTabModel;
        Object params = navigationParams;
        if (screen instanceof NavigationScreenInterface navigationScreen && model != null && params != null) {
            navigationScreen.patch_openTab(model, params);
        }
    }

    /**
     * Does what long pressing the Profile tab does, which opens the account switcher.
     */
    static void longClickProfileTab() {
        Object screen = navigationScreenRef.get();
        Object model = profileTabModel;
        if (screen instanceof NavigationScreenInterface navigationScreen && model != null) {
            navigationScreen.patch_longClickProfileTab(model);
        }
    }

    /**
     * Opens the profile of the signed-in user over the current tab, or the Profile tab if that is not possible.
     */
    public static void openProfileScreen() {
        openProfileScreen(PROFILE_DESTINATION_POSTS);
    }

    /**
     * Opens the profile of the signed-in user over the current tab, or the Profile tab if that is not possible.
     *
     * @param destination Profile tab the screen opens at, one of the PROFILE_DESTINATION constants.
     * @return If the profile screen was opened, and not the Profile tab.
     */
    static boolean openProfileScreen(String destination) {
        try {
            Object screen = navigationScreenRef.get();
            if (screen instanceof NavigationScreenInterface navigationScreen) {
                Object profileScreen = navigationScreen.patch_createProfileScreen(destination);
                if (profileScreen != null) {
                    if (PostSidePanelPatch.isPatchIncluded()) {
                        PostSidePanelPatch.setOpenedFromProfileButton(profileScreen);
                    }
                    if (navigationScreen.patch_pushScreen(profileScreen)) {
                        return true;
                    }
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "openProfileScreen failure", ex);
        }
        openProfileTab();
        return false;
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
     * @param labelResId Label of the offered tab, or 0 if unknown.
     * @return The label of a Reddit tab or the Search tab.
     */
    public static String getTabLabel(Context context, String tabName, int labelResId) {
        if (labelResId != 0) {
            return context.getString(labelResId);
        }
        return switch (tabName) {
            case TAB_HOME -> str("morphe_navigation_bar_tab_home");
            case "Communities", "MyCommunities" -> str("morphe_navigation_bar_tab_communities");
            case "Answers" -> str("morphe_navigation_bar_tab_answers");
            case TAB_POST -> str("morphe_navigation_bar_tab_create");
            case "Chat" -> str("morphe_navigation_bar_tab_chat");
            case "Inbox", "UnifiedInbox" -> str("morphe_navigation_bar_tab_inbox");
            case "Games" -> str("morphe_navigation_bar_tab_games");
            case TAB_PROFILE -> str("morphe_navigation_bar_tab_profile");
            case TAB_SEARCH -> str("morphe_navigation_bar_tab_search");
            default -> tabName;
        };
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
                tabs.put(name, removed && isRemovable(name));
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

    /**
     * Buttons the bar will show after a restart, including pending edits in the preview.
     */
    static List<String> getConfiguredTabs(@Nullable List<String> pending, boolean searchButton) {
        List<String> names = new ArrayList<>();
        if (pending == null) {
            computeTabLists(names, new ArrayList<>());
        } else {
            names.addAll(pending);
        }
        if (!searchButton) {
            names.remove(TAB_SEARCH);
        }
        final int limit = getMaxVisibleTabs(searchButton, names.contains(TAB_SEARCH)) - unmappedTabCount;
        return capVisibleTabs(names, limit);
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

        // Tabs the setting doesn't mention keep their app position relative to their neighbors.
        boolean appendAutoScroll = false;
        List<String> appList = new ArrayList<>(appOrder);
        for (int i = 0, size = appList.size(); i < size; i++) {
            String tab = appList.get(i);
            if (outVisible.contains(tab) || outRemoved.contains(tab)) {
                continue;
            }
            // Auto-scroll is at the end until it is moved.
            if (NavigationShortcuts.AUTO_SCROLL_ID.equals(tab)) {
                appendAutoScroll = true;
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
        if (appendAutoScroll) {
            outVisible.add(NavigationShortcuts.AUTO_SCROLL_ID);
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

            // Any tab UI model can create the Search tab model.
            if (isSearchTabSupported()
                    && GlassNavigationBarPatch.isSearchButtonEnabled()
                    && !listed.contains(TAB_SEARCH)
                    && models.length > 0
                    && models[0] instanceof SearchTabFactoryInterface factory) {
                result.add(getSearchTabModel(factory));
                added.add(TAB_SEARCH);
            }

            // Any tab UI model can create the shortcut tab models.
            if (models.length > 0) {
                for (Object shortcutModel : NavigationShortcuts.getModels(models[0])) {
                    String name = getTabName(shortcutModel);
                    if (!listed.contains(name) && added.add(name)) {
                        result.add(shortcutModel);
                    }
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

    private static Object getSearchTabModel(SearchTabFactoryInterface factory) {
        Object model = searchTabModel;
        if (model == null) {
            model = factory.patch_newSearchTab();
            searchTabModel = model;
        }
        return model;
    }

    @Nullable
    private static String getTabName(@Nullable Object item) {
        // The Search tab model uses the MyCommunities tab, which the app never shows.
        if (item != null && item == searchTabModel) {
            return TAB_SEARCH;
        }
        String shortcutId = NavigationShortcuts.getName(item);
        if (shortcutId != null) {
            return shortcutId;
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

            final boolean autoScrollShown = NavigationShortcuts.isAutoScrollShortcutShown();
            Map<String, Integer> seenOffered = new LinkedHashMap<>();
            Map<String, Object> itemsByName = new LinkedHashMap<>();
            List<Object> unmappedItems = new ArrayList<>();
            for (Object item : tabs) {
                if (item instanceof NavigationTabInterface tabItem) {
                    String name = getTabName(item);
                    if (name != null) {
                        if (NavigationShortcuts.AUTO_SCROLL_ID.equals(name) && !autoScrollShown) {
                            continue;
                        }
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
                    unmappedTabCount = unmappedItems.size();
                }
            }

            boolean hasExtraTabs;
            synchronized (extraTabs) {
                hasExtraTabs = !extraTabs.isEmpty();
            }
            if (!hasExtraTabs && Settings.NAVIGATION_BAR_TABS.get().isEmpty()) {
                ChangeStartPagePatch.onNavigationTabsReady(screen, itemsByName, seenOffered.keySet());
                return tabs;
            }

            List<String> visibleNames = new ArrayList<>(seenOffered.size());
            computeTabLists(seenOffered.keySet(), visibleNames, new ArrayList<>());

            final int maxVisible = getMaxVisibleTabs(visibleNames.contains(TAB_SEARCH)) - unmappedItems.size();
            visibleNames = capVisibleTabs(visibleNames, maxVisible);

            List<Object> result = new ArrayList<>(visibleNames.size() + unmappedItems.size());
            for (String name : visibleNames) {
                Object item = itemsByName.get(name);
                if (item != null) {
                    result.add(item);
                }
            }
            result.addAll(unmappedItems);
            NavigationShortcutHighlight.setShortcutsInBar(NavigationShortcuts.hasSelectableShortcut(visibleNames));
            ChangeStartPagePatch.onNavigationTabsReady(screen, itemsByName, visibleNames);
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
