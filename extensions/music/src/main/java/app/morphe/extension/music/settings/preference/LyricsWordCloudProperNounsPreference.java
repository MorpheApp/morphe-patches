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

/** Editable list of proper nouns to leave out of the word cloud. */
@SuppressWarnings("unused")
public class LyricsWordCloudProperNounsPreference extends LyricsTextPreference {

    public LyricsWordCloudProperNounsPreference(Context context, AttributeSet attrs) {
        super(context, attrs, Settings.LYRICS_WORD_CLOUD_PROPER_NOUNS, 4, 10);
    }
}
