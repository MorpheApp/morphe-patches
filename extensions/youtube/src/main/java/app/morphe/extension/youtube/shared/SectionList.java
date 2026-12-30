/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.shared;

import android.view.View;
import android.view.ViewParent;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.patches.UnwatchedChannelButton;
import app.morphe.extension.youtube.patches.components.CommentsSearchFilter;

/**
 * Section lists, such as the feeds, the channel tabs and the list of the comments panel.
 */
public final class SectionList {

    /**
     * Added during patching to the controller of the section lists.
     */
    public interface Access {
        @Nullable
        View patch_getListView();

        /**
         * Reloads the list as when the sort order of the comments is changed, if the list can be reloaded.
         *
         * @return If the list is reloaded.
         */
        boolean patch_reload();

        /**
         * Refreshes the list. Reloads it if it can be reloaded, otherwise loads it again.
         */
        void patch_refresh();
    }

    /**
     * Section lists by their list view.
     */
    private static final Map<View, WeakReference<Access>> lists =
            Collections.synchronizedMap(new WeakHashMap<>());

    private SectionList() {
    }

    /**
     * Injection point.
     * Called when the controller of a section list is created.
     */
    public static void onCreated(Access sectionList) {
        try {
            View listView = sectionList.patch_getListView();
            if (listView != null) {
                lists.put(listView, new WeakReference<>(sectionList));
                UnwatchedChannelButton.onSectionListCreated(listView);
                CommentsSearchFilter.onSectionListCreated(listView);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onCreated failure", ex);
        }
    }

    /**
     * Reloads the shown list closest to the view, which is the list of the page or panel of the view.
     *
     * @return If the list is reloaded.
     */
    public static boolean reloadClosest(View view) {
        Access sectionList = findClosest(view);
        if (sectionList == null) {
            Logger.printDebug(() -> "No section list found");
            return false;
        }
        return sectionList.patch_reload();
    }

    /**
     * Refreshes the shown list closest to the view, which is the list of the page or panel of the view.
     *
     * @return If a list is refreshed.
     */
    public static boolean refreshClosest(View view) {
        Access sectionList = findClosest(view);
        if (sectionList == null) {
            Logger.printDebug(() -> "No section list found");
            return false;
        }
        sectionList.patch_refresh();
        return true;
    }

    /** Refreshes the specific list bound to a standalone page's shared toolbar. */
    public static boolean refreshList(@Nullable View listView) {
        if (listView == null || !listView.isShown()) return false;
        WeakReference<Access> reference = lists.get(listView);
        Access sectionList = reference == null ? null : reference.get();
        if (sectionList == null) return false;
        sectionList.patch_refresh();
        return true;
    }

    @Nullable
    private static Access findClosest(View view) {
        List<ViewParent> ancestors = new ArrayList<>();
        for (ViewParent parent = view.getParent(); parent != null; parent = parent.getParent()) {
            ancestors.add(parent);
        }

        Access closestList = null;
        int closestDistance = Integer.MAX_VALUE;
        synchronized (lists) {
            for (Map.Entry<View, WeakReference<Access>> entry : lists.entrySet()) {
                View listView = entry.getKey();
                Access sectionList = entry.getValue().get();
                if (sectionList == null || !listView.isShown()) {
                    continue;
                }
                // The distance to the first ancestor of the view that is also an ancestor of the list.
                for (ViewParent parent = listView.getParent(); parent != null; parent = parent.getParent()) {
                    final int distance = ancestors.indexOf(parent);
                    if (distance >= 0) {
                        if (distance < closestDistance) {
                            closestDistance = distance;
                            closestList = sectionList;
                        }
                        break;
                    }
                }
            }
        }
        return closestList;
    }
}
