/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5451
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import android.content.Context;
import android.util.AttributeSet;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.settings.preference.JsonDictPreference;

@SuppressWarnings("unused")
public class LyricsCoverStyleParamsPreference extends JsonDictPreference {

    public LyricsCoverStyleParamsPreference(Context context, AttributeSet attrs) {
        super(context, attrs, Settings.LYRICS_COVER_STYLE_PARAMS);
    }
}
