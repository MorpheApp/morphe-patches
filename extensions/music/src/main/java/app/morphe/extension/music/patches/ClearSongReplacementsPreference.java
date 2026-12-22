/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6279
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.AlertDialog;
import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

@SuppressWarnings({"deprecation", "unused"})
public final class ClearSongReplacementsPreference extends Preference {
    public ClearSongReplacementsPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        setPersistent(false);
        setTitle(str("morphe_music_clear_replacements_title"));
    }

    @Override
    protected void onClick() {
        new AlertDialog.Builder(getContext())
                .setMessage(str("morphe_music_clear_replacements_message"))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> ReplacementMappings.clear())
                .show();
    }
}
