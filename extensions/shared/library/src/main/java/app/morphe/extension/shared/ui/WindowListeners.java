/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui;

import android.view.View;
import android.view.ViewTreeObserver;

import java.util.function.Consumer;

/**
 * The observer of a view belongs to its window, and outlives the view. So a listener that is not
 * removed when the view leaves the window is still called, and keeps the view in memory.
 */
public final class WindowListeners {

    private WindowListeners() {
    }

    /**
     * Listens to the window of the view each time the view is attached to one, until it is detached.
     *
     * @param add    Adds the listener to the observer of the window, which is done now if the view is attached.
     * @param remove Removes the listener again.
     */
    public static void addWhileAttached(View view, Consumer<ViewTreeObserver> add, Consumer<ViewTreeObserver> remove) {
        view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View attached) {
                add.accept(attached.getViewTreeObserver());
            }

            @Override
            public void onViewDetachedFromWindow(View detached) {
                remove.accept(detached.getViewTreeObserver());
            }
        });
        if (view.isAttachedToWindow()) {
            add.accept(view.getViewTreeObserver());
        }
    }
}
