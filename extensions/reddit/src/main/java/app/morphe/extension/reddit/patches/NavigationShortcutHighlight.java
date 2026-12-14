/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5703
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.reddit.settings.RedditActivityHook;
import app.morphe.extension.reddit.utils.ComposeUtils;
import app.morphe.extension.reddit.utils.ComposeUtils.MutableState;
import app.morphe.extension.shared.Logger;

/**
 * Selects the button of a navigation bar shortcut while the page it opened is shown.
 * <p>
 * Reddit never selects a shortcut button, because the app does not show the tab the shortcuts use.
 * A shortcut opens its page in a new activity with its own navigation bar, so the pages
 * are tracked for each activity and the selection follows the resumed activity.
 * <p>
 * Everything except {@link #setShortcutsInBar(boolean)} runs on the main thread.
 */
@SuppressWarnings("unused")
public final class NavigationShortcutHighlight {

    /**
     * A screen opened by a shortcut.
     */
    private static final class Page {
        final WeakReference<Object> screen;
        final int labelResId;
        /**
         * If the screen is the page of a navigation bar tab. Its tab button shows it again,
         * so the shortcut button is not selected for it after it is left.
         */
        final boolean isTab;
        /**
         * Activity the screen is attached to. Empty while the screen is not shown.
         */
        WeakReference<Activity> activity = new WeakReference<>(null);

        Page(Object screen, int labelResId, boolean isTab) {
            this.screen = new WeakReference<>(screen);
            this.labelResId = labelResId;
            this.isTab = isTab;
        }
    }

    private static final class ResumedActivityTracker implements Application.ActivityLifecycleCallbacks {
        @Override
        public void onActivityResumed(@NonNull Activity activity) {
            try {
                resumedActivity = new WeakReference<>(activity);
                update();
            } catch (Exception ex) {
                Logger.printException(() -> "onActivityResumed failure", ex);
            }
        }

        @Override
        public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle state) {
        }

        @Override
        public void onActivityStarted(@NonNull Activity activity) {
        }

        @Override
        public void onActivityPaused(@NonNull Activity activity) {
        }

        @Override
        public void onActivityStopped(@NonNull Activity activity) {
        }

        @Override
        public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle state) {
        }

        @Override
        public void onActivityDestroyed(@NonNull Activity activity) {
        }
    }

    private static volatile boolean shortcutsInBar;
    /**
     * Pages opened by shortcuts, the most recently attached last.
     */
    private static final List<Page> pages = new ArrayList<>();
    /**
     * Screen classes of the page a tapped shortcut opens, until that page is attached.
     */
    @Nullable
    private static String[] expectedScreenClasses;
    private static int expectedLabelResId;
    private static boolean expectedIsTab;
    private static WeakReference<Activity> resumedActivity = new WeakReference<>(null);
    private static boolean isTrackingActivities;
    /**
     * Label resource id of the selected shortcut button, or 0 if none is selected.
     */
    private static int selectedLabelResId;
    /**
     * Label of the selected shortcut button, or null. The navigation bar buttons read it,
     * so they are composed again when it changes.
     */
    @Nullable
    private static MutableState selectedLabel;

    private NavigationShortcutHighlight() {
    }

    /**
     * @param inBar If the navigation bar has a shortcut that can be selected.
     */
    static void setShortcutsInBar(boolean inBar) {
        shortcutsInBar = inBar;
    }

    static boolean isSelected(int labelResId) {
        return labelResId != 0 && selectedLabelResId == labelResId;
    }

    static boolean isIconSelected(int labelResId) {
        // Read the same Compose state as the tab tint so the icon redraws when selection changes.
        return getSelectedLabel().patch_getValue() != null && isSelected(labelResId);
    }

    /**
     * Called after a shortcut opened a page.
     *
     * @param labelResId    Label of the shortcut button.
     * @param isTab         If the page is the page of a navigation bar tab.
     * @param screenClasses Screen classes of the page, or an empty array if the button is not selected for it.
     */
    static void expectPage(int labelResId, boolean isTab, String[] screenClasses) {
        expectedLabelResId = labelResId;
        expectedIsTab = isTab;
        expectedScreenClasses = screenClasses.length == 0 ? null : screenClasses;
    }

    /**
     * Called when another navigation bar button is tapped, which leaves the shown page.
     * The button of a page is selected again if the page is attached again, unless the page is the page
     * of a navigation bar tab.
     */
    static void leavePage() {
        expectedScreenClasses = null;

        if (pages.isEmpty()) {
            return;
        }

        Activity resumed = resumedActivity.get();
        pages.removeIf(page -> page.isTab && page.activity.get() == resumed);
        for (Page page : pages) {
            if (page.activity.get() == resumed) {
                page.activity = new WeakReference<>(null);
            }
        }
        update();
    }

    /**
     * Injection point.
     */
    public static void onScreenAttached(Object screen, @Nullable View view) {
        try {
            if (view == null || (expectedScreenClasses == null && pages.isEmpty())) {
                return;
            }

            Page page = findPage(screen);
            if (isExpectedScreen(screen)) {
                page = new Page(screen, expectedLabelResId, expectedIsTab);
                expectedScreenClasses = null;
                pages.removeIf(old -> old.screen.get() == screen);
            } else if (page == null) {
                return;
            } else {
                pages.remove(page);
            }

            Activity activity = RedditActivityHook.unwrapActivity(view.getContext());
            if (activity == null) {
                Logger.printException(() -> "Activity not found for screen: " + screen);
                return;
            }
            page.activity = new WeakReference<>(activity);
            pages.add(page);

            if (!isTrackingActivities) {
                isTrackingActivities = true;
                activity.getApplication().registerActivityLifecycleCallbacks(new ResumedActivityTracker());
            }
            // The screen can be attached after its activity is resumed.
            resumedActivity = new WeakReference<>(activity);
            update();
        } catch (Exception ex) {
            Logger.printException(() -> "onScreenAttached failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onScreenDetached(Object screen) {
        try {
            if (pages.isEmpty()) {
                return;
            }

            Page page = findPage(screen);
            if (page != null) {
                page.activity = new WeakReference<>(null);
                update();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onScreenDetached failure", ex);
        }
    }

    /**
     * Injection point.
     *
     * @param label    Label string of the navigation bar button, before it is changed for a shortcut.
     * @param selected If Reddit selects the button.
     * @return If the button is selected.
     */
    public static boolean isTabSelected(@Nullable String label, boolean selected) {
        if (!shortcutsInBar) {
            return selected;
        }

        try {
            // Always read the state, so the button is composed again when it changes.
            Object shortcutLabel = getSelectedLabel().patch_getValue();
            return shortcutLabel == null ? selected : shortcutLabel.equals(label);
        } catch (Exception ex) {
            Logger.printException(() -> "isTabSelected failure", ex);
            return selected;
        }
    }

    /**
     * The profile avatar is drawn separately and never represents a shortcut.
     */
    public static boolean isProfileSelected(boolean selected) {
        return isTabSelected(null, selected);
    }

    private static boolean isExpectedScreen(Object screen) {
        if (expectedScreenClasses != null) {
            String className = screen.getClass().getName();
            for (String expected : expectedScreenClasses) {
                if (expected.equals(className)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Nullable
    private static Page findPage(Object screen) {
        for (Page page : pages) {
            if (page.screen.get() == screen) {
                return page;
            }
        }
        return null;
    }

    private static void update() {
        pages.removeIf(page -> page.screen.get() == null);

        int labelResId = 0;
        String label = null;
        Activity resumed = resumedActivity.get();
        if (resumed != null) {
            for (int i = pages.size() - 1; i >= 0; i--) {
                Page page = pages.get(i);
                if (page.activity.get() == resumed) {
                    labelResId = page.labelResId;
                    label = resumed.getString(labelResId);
                    break;
                }
            }
        }

        selectedLabelResId = labelResId;
        getSelectedLabel().patch_setValue(label);
    }

    private static MutableState getSelectedLabel() {
        if (selectedLabel == null) {
            selectedLabel = (MutableState) ComposeUtils.newMutableState(null);
        }
        return selectedLabel;
    }
}
