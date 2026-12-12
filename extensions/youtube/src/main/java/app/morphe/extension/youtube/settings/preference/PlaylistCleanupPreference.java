/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6059
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.patches.PlaylistCleanupPatch;

/**
 * Chooses a playlist of the account and cleans it up.
 */
@SuppressWarnings({"unused", "deprecation"})
public class PlaylistCleanupPreference extends Preference {

    public PlaylistCleanupPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        setPersistent(false);
    }

    public PlaylistCleanupPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setPersistent(false);
    }

    public PlaylistCleanupPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        setPersistent(false);
    }

    public PlaylistCleanupPreference(Context context) {
        super(context);
        setPersistent(false);
    }

    @Override
    protected void onClick() {
        try {
            PlaylistCleanupPatch.showPlaylistPicker(getContext());
        } catch (Exception ex) {
            Logger.printException(() -> "Could not show the playlist cleanup", ex);
        }
    }
}
