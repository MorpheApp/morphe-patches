/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.shared;

import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.ResourceUtils;

/**
 * The view that holds the inline players of the feeds, which is drawn below the page.
 */
public final class InlinePlayerContainer {

    private static final int CONTAINER_ID = ResourceUtils.getIdIdentifier("inline_player_container");

    private static WeakReference<View> containerRef = new WeakReference<>(null);

    private InlinePlayerContainer() {
    }

    /**
     * Must be called on the main thread.
     *
     * @param view Any view of the window.
     * @return The container in the window of the view, or null if it is not shown.
     */
    @Nullable
    public static ViewGroup findShown(View view) {
        if (CONTAINER_ID == 0) return null;

        View root = view.getRootView();
        View container = containerRef.get();
        if (container == null || !container.isAttachedToWindow() || container.getRootView() != root) {
            container = root.findViewById(CONTAINER_ID);
            if (container == null) return null;
            containerRef = new WeakReference<>(container);
        }
        return container instanceof ViewGroup group && group.isShown() ? group : null;
    }
}
