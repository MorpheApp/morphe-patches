/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui;

import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Walks through a view and all views in it, a parent before its children.
 */
public final class ViewTree {

    private ViewTree() {
    }

    /**
     * @return The first view that matches, which can be the view itself.
     */
    @Nullable
    public static View find(View view, Predicate<View> matches) {
        return find(view, Integer.MAX_VALUE, matches);
    }

    /**
     * @param maxDepth How many levels of children are searched.
     * @return The first view that matches, which can be the view itself.
     */
    @Nullable
    public static View find(View view, int maxDepth, Predicate<View> matches) {
        if (matches.test(view)) {
            return view;
        }
        if (maxDepth > 0 && view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View found = find(group.getChildAt(i), maxDepth - 1, matches);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    public static void forEach(View view, Consumer<View> action) {
        action.accept(view);
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                forEach(group.getChildAt(i), action);
            }
        }
    }
}
