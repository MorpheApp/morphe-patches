/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.util.AttributeSet;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;

/**
 * Background style of the lyrics, with an explanation of the styles whose name does not tell enough.
 */
@SuppressWarnings({"unused", "deprecation"})
public final class LyricsBackgroundStylePreference extends CustomDialogListPreference {

    public LyricsBackgroundStylePreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    public void setSummary(CharSequence entry) {
        String style = getValue();
        final boolean hasHint = Settings.LYRICS_BG_DEFAULT.equals(style)
                || Settings.SHARE_BG_COVER.equals(style)
                || Settings.SHARE_BG_ANIMATED_ARTWORK.equals(style);
        super.setSummary(hasHint
                ? entry + "\n" + str("morphe_music_lyrics_panel_bg_" + style + "_hint")
                : entry);
    }
}
