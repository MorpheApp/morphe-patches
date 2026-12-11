/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6285
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import app.morphe.extension.music.patches.askmusic.AskMusicPatch;

/**
 * Opens the chat of Ask Music.
 */
@SuppressWarnings({"unused", "deprecation"})
public final class AskMusicStudioPreference extends Preference {

    public AskMusicStudioPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public AskMusicStudioPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public AskMusicStudioPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public AskMusicStudioPreference(Context context) {
        super(context);
    }

    @Override
    protected void onClick() {
        AskMusicPatch.openStudio(getContext());
    }
}
