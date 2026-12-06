/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.app.AlertDialog;
import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import app.morphe.extension.youtube.learning.LocalLearningAccess;

/**
 * Erases the Local learning profile now, after a confirmation.
 *
 * This is an action rather than a persisted switch: nothing is written to settings, so importing
 * settings cannot erase another device's profile.
 */
@SuppressWarnings({"unused", "deprecation"})
public class LocalLearningErasePreference extends Preference {

    public LocalLearningErasePreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        installClickListener();
    }

    public LocalLearningErasePreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        installClickListener();
    }

    public LocalLearningErasePreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        installClickListener();
    }

    public LocalLearningErasePreference(Context context) {
        super(context);
        installClickListener();
    }

    private void installClickListener() {
        setOnPreferenceClickListener(preference -> {
            final Context context = preference.getContext();
            new AlertDialog.Builder(context)
                    .setTitle(str("morphe_local_learning_erase_title"))
                    .setMessage(str("morphe_local_learning_erase_summary"))
                    .setPositiveButton(str("morphe_local_learning_erase_confirm"),
                            (dialog, which) -> LocalLearningAccess.eraseNow())
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            return true;
        });
    }
}