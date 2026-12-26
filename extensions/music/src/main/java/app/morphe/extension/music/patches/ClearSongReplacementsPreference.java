/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6279
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import app.morphe.extension.shared.ui.CustomDialog;

@SuppressWarnings({"deprecation", "unused"})
public final class ClearSongReplacementsPreference extends Preference {
    public ClearSongReplacementsPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        setPersistent(false);
    }

    @Override
    protected void onClick() {
        new CustomDialog.Builder(getContext())
                .setTitle(str("morphe_music_clear_replacements_title"))
                .setMessage(str("morphe_music_clear_replacements_message"))
                .setOkButton(ReplacementMappings::clear)
                .setCancelButton()
                .show();
    }
}
