/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import android.content.Context;
import android.util.AttributeSet;

import androidx.annotation.Nullable;

import java.util.Map;
import java.util.Objects;

import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.settings.preference.ColorListPreference;

/**
 * Color of the lyrics text or of the solid background, saved as the slot of the color.
 */
@SuppressWarnings({"unused", "deprecation"})
public final class LyricsColorPreference extends ColorListPreference {

    private static final String CUSTOM_SLOT = "-1";

    private static final Map<String, StringSetting> CUSTOM_COLORS = Map.of(
            Settings.LYRICS_TEXT_COLOR_SLOT.key, Settings.LYRICS_FULLSCREEN_TEXT_COLOR,
            Settings.LYRICS_FULLSCREEN_TEXT_COLOR_SLOT.key, Settings.LYRICS_FULLSCREEN_CUSTOM_TEXT_COLOR,
            Settings.LYRICS_PANEL_BG_COLOR_SLOT.key, Settings.LYRICS_PANEL_BG_COLOR,
            Settings.LYRICS_FULLSCREEN_BG_COLOR_SLOT.key, Settings.LYRICS_FULLSCREEN_BG_COLOR);

    public LyricsColorPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    private StringSetting customColor() {
        return Objects.requireNonNull(CUSTOM_COLORS.get(getKey()));
    }

    @Override
    protected int getEntryColor(String value) {
        final int slot = Integer.parseInt(value);
        String customColor = customColor().get();
        final boolean isTextColor = Settings.LYRICS_TEXT_COLOR_SLOT.key.equals(getKey())
                || Settings.LYRICS_FULLSCREEN_TEXT_COLOR_SLOT.key.equals(getKey());
        return isTextColor
                ? LyricsBackgroundStyle.resolveTextColor(slot, customColor, false)
                : LyricsBackgroundStyle.resolveBackgroundColor(slot, customColor);
    }

    @Nullable
    @Override
    protected String getCustomColorKey(String value) {
        return CUSTOM_SLOT.equals(value) ? customColor().key : null;
    }

    @Override
    protected CharSequence getCustomColorTitle(String customColorKey) {
        return getTitle();
    }
}
