/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared;

import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

/**
 * Finds the buttons of the player action bar ({@code @id/video_action_bar}), such as like and share.
 */
public final class PlayerActionBar {

    private PlayerActionBar() {
    }

    /**
     * @return The view holding one cell per button, below the wrappers of the action bar, or null if
     *         the action bar has no buttons yet.
     */
    @Nullable
    public static ViewGroup findItemsHost(View view) {
        if (view instanceof ViewGroup group) {
            if (group.getChildCount() >= 2) {
                int clickableChildren = 0;
                for (int i = 0, count = group.getChildCount(); i < count; i++) {
                    if (findFirstClickable(group.getChildAt(i)) != null) {
                        clickableChildren++;
                    }
                }
                if (clickableChildren >= 2) return group;
            }
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                ViewGroup found = findItemsHost(group.getChildAt(i));
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * @return The view or its first visible descendant that is clickable, or null if there is none.
     */
    @Nullable
    public static View findFirstClickable(View view) {
        if (view.isClickable() && view.getVisibility() == View.VISIBLE) {
            return view;
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View found = findFirstClickable(group.getChildAt(i));
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
