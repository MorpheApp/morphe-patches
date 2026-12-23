/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui;

import android.text.TextWatcher;

/**
 * A text watcher that only uses the changed text, and can be a lambda.
 */
public interface AfterTextChanged extends TextWatcher {

    @Override
    default void beforeTextChanged(CharSequence text, int start, int count, int after) {
    }

    @Override
    default void onTextChanged(CharSequence text, int start, int before, int count) {
    }
}
