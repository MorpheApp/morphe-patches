/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import android.content.Context;
import android.util.AttributeSet;

import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.preference.BooleanSettingPreference;

/**
 * Gives fullscreen lyrics a text or a background of their own, which starts as the one of the panel.
 */
@SuppressWarnings({"unused", "deprecation"})
public final class LyricsSeparateSwitchPreference extends BooleanSettingPreference {

    public LyricsSeparateSwitchPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected boolean persistBoolean(boolean value) {
        BooleanSetting setting = getSetting();
        // Also called to show a saved value.
        if (value && setting != null && !setting.get()) {
            if (setting == Settings.LYRICS_TEXT_COLOR_SEPARATE) {
                LyricsBackgroundStyle.copyPanelTextToFullscreen();
            } else {
                LyricsBackgroundStyle.copyPanelBackgroundToFullscreen(getContext());
            }
        }
        return super.persistBoolean(value);
    }
}
