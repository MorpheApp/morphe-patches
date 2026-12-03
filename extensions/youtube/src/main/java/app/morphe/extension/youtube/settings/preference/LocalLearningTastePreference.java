/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.settings.preference;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import app.morphe.extension.youtube.learning.LocalLearningTasteDialog;

/**
 * Opens the dialog that shows numbers about how the user watches.
 */
@SuppressWarnings({"unused", "deprecation"})
public class LocalLearningTastePreference extends Preference {

    public LocalLearningTastePreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        installClickListener();
    }

    public LocalLearningTastePreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        installClickListener();
    }

    public LocalLearningTastePreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        installClickListener();
    }

    public LocalLearningTastePreference(Context context) {
        super(context);
        installClickListener();
    }

    private void installClickListener() {
        setOnPreferenceClickListener(preference -> {
            LocalLearningTasteDialog.show(preference.getContext());
            return true;
        });
    }
}
