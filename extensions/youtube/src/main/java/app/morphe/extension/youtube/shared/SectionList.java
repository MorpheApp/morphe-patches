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
import app.morphe.extension.youtube.settings.Settings;

/** Access to YouTube's own list reload continuation. */
public final class SectionList {
    public interface Access {
        @Nullable
        View patch_getListView();

        /** @return Whether the list has a reload continuation and was reloaded. */
        boolean patch_reload();
    }

    private static final Map<View, WeakReference<Access>> lists =
            Collections.synchronizedMap(new WeakHashMap<>());

    private SectionList() {
    }

    /** Injection point. Called when a section list controller is created. */
    public static void onCreated(Access sectionList) {
        if (!Settings.COMMENT_SEARCH.get() && !Settings.UNWATCHED_VIDEOS_BUTTON.get()
                && !Settings.HIDE_WATCHED_VIDEOS.get()) {
            return;
        }
        try {
            View listView = sectionList.patch_getListView();
            if (listView != null) {
                lists.put(listView, new WeakReference<>(sectionList));
                if (Settings.UNWATCHED_VIDEOS_BUTTON.get()) UnwatchedChannelButton.onListCreated(listView);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "SectionList.onCreated failure", ex);
        }
    }

    /** Reloads the visible list nearest to a button in its page or panel. */
    public static boolean reloadClosest(View view) {
        Access closest = findClosest(view);
        return closest != null && closest.patch_reload();
    }

    @Nullable
    private static Access findClosest(View view) {
        List<ViewParent> ancestors = new ArrayList<>();
        for (ViewParent parent = view.getParent(); parent != null; parent = parent.getParent()) {
            ancestors.add(parent);
        }

        Access closest = null;
        int closestDistance = Integer.MAX_VALUE;
        synchronized (lists) {
            for (Map.Entry<View, WeakReference<Access>> entry : lists.entrySet()) {
                View listView = entry.getKey();
                Access sectionList = entry.getValue().get();
                if (sectionList == null || listView == null || !listView.isShown()) {
                    continue;
                }
                for (ViewParent parent = listView.getParent(); parent != null; parent = parent.getParent()) {
                    final int distance = ancestors.indexOf(parent);
                    if (distance >= 0) {
                        if (distance < closestDistance) {
                            closestDistance = distance;
                            closest = sectionList;
                        }
                        break;
                    }
                }
            }
        }
        return closest;
    }
}
