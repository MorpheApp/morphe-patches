/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5858
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

/**
 * Opens the Spotify token dialog of the lyrics settings from other settings screens.
 */
@SuppressWarnings({"unused", "deprecation"})
public class SpotifyTokenPreference extends Preference {

    public SpotifyTokenPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onClick() {
        LyricsTokenDialogPreference.spotify(getContext()).showDialog(null);
    }
}
