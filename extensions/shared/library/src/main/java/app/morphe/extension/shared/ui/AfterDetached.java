/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui;

import android.view.View;

import androidx.annotation.NonNull;

/**
 * An attach listener that is only used when the view is removed from its window, and can be a lambda.
 */
public interface AfterDetached extends View.OnAttachStateChangeListener {

    @Override
    default void onViewAttachedToWindow(@NonNull View view) {
    }
}
