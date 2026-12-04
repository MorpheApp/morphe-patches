/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5858
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.Preference;
import android.preference.PreferenceManager;
import android.util.AttributeSet;

import androidx.annotation.Nullable;

import app.morphe.extension.music.patches.lyrics.requests.SpotifyProvider;
import app.morphe.extension.music.settings.Settings;

/**
 * Opens the Spotify token dialog of the lyrics settings from other settings screens,
 * and says so in the summary if Spotify no longer accepts the saved token.
 */
@SuppressWarnings({"unused", "deprecation"})
public class SpotifyTokenPreference extends Preference {

    @Nullable
    private final CharSequence defaultSummary;

    public SpotifyTokenPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        defaultSummary = getSummary();
    }

    @Override
    protected void onAttachedToHierarchy(PreferenceManager preferenceManager) {
        super.onAttachedToHierarchy(preferenceManager);
        updateSummary();
    }

    private void updateSummary() {
        final boolean rejected = SpotifyProvider.isTokenRejected()
                && !Settings.SPOTIFY_TOKEN.get().isBlank();
        setSummary(rejected
                ? str("morphe_music_animated_artwork_spotify_token_summary_rejected")
                : defaultSummary);
    }

    @Override
    protected void onClick() {
        LyricsTokenDialogPreference.spotify(getContext()).showDialog(this::updateSummary);
    }
}
