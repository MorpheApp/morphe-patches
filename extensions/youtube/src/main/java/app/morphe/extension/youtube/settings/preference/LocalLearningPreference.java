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

import app.morphe.extension.youtube.learning.LocalLearningDialog;

/**
 * Opens the dialog that shows what Local learning learned.
 */
@SuppressWarnings({"unused", "deprecation"})
public class LocalLearningPreference extends Preference {

    public LocalLearningPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        installClickListener();
    }

    public LocalLearningPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        installClickListener();
    }

    public LocalLearningPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        installClickListener();
    }

    public LocalLearningPreference(Context context) {
        super(context);
        installClickListener();
    }

    private void installClickListener() {
        setOnPreferenceClickListener(preference -> {
            LocalLearningDialog.show(preference.getContext());
            return true;
        });
    }
}
