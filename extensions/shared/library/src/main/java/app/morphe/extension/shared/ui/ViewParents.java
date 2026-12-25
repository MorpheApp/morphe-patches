/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui;

import android.view.View;

import androidx.annotation.Nullable;

/**
 * Walks from a view up to the views that hold it.
 */
public final class ViewParents {

    private ViewParents() {
    }

    /**
     * @return The parent, or null if the view has none or is the root of its window.
     */
    @Nullable
    public static View parentOf(View view) {
        return view.getParent() instanceof View parent ? parent : null;
    }

    /**
     * @return If the view is the ancestor itself or is inside it.
     */
    public static boolean isInside(@Nullable View view, View ancestor) {
        for (View current = view; current != null; current = parentOf(current)) {
            if (current == ancestor) return true;
        }
        return false;
    }
}
