/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7173
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import android.content.Context;
import android.util.AttributeSet;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.settings.preference.JsonDictPreference;

/** Visual key-value editor for {@link Settings#LYRICS_TUNING_PARAMS}. */
@SuppressWarnings("unused")
public class LyricsTuningParamsPreference extends JsonDictPreference {

    public LyricsTuningParamsPreference(Context context, AttributeSet attrs) {
        super(context, attrs, Settings.LYRICS_TUNING_PARAMS);
    }
}
