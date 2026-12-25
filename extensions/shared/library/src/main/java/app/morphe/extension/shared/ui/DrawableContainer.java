/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */


package app.morphe.extension.shared.ui;

import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;

/**
 * A drawable that draws other drawables. A redraw or an animation frame that one of them
 * requests is requested for the whole drawable.
 */
public interface DrawableContainer extends Drawable.Callback {

    /** @see Drawable#invalidateSelf() */
    void invalidateSelf();

    /** @see Drawable#scheduleSelf(Runnable, long) */
    void scheduleSelf(@NonNull Runnable what, long when);

    /** @see Drawable#unscheduleSelf(Runnable) */
    void unscheduleSelf(@NonNull Runnable what);

    @Override
    default void invalidateDrawable(@NonNull Drawable who) {
        invalidateSelf();
    }

    @Override
    default void scheduleDrawable(@NonNull Drawable who, @NonNull Runnable what, long when) {
        scheduleSelf(what, when);
    }

    @Override
    default void unscheduleDrawable(@NonNull Drawable who, @NonNull Runnable what) {
        unscheduleSelf(what);
    }
}
