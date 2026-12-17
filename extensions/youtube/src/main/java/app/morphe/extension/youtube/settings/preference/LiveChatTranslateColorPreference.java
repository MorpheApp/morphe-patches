/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6591
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import android.content.Context;
import android.util.AttributeSet;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.settings.preference.ColorListPreference;
import app.morphe.extension.youtube.patches.LiveChatTranslatePatch;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Picks the color of translated chat messages: the color of the message, a preset color, or the custom color.
 */
@SuppressWarnings("unused")
public class LiveChatTranslateColorPreference extends ColorListPreference {

    public LiveChatTranslateColorPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public LiveChatTranslateColorPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public LiveChatTranslateColorPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public LiveChatTranslateColorPreference(Context context) {
        super(context);
    }

    @Override
    protected int getEntryColor(String value) {
        // The color of the message is the empty dot of a transparent color.
        return colorOf(LiveChatTranslatePatch.TEXT_COLOR_CUSTOM.equals(value)
                ? Settings.LIVE_CHAT_TRANSLATE_COLOR.get()
                : value);
    }

    @Nullable
    @Override
    protected String getCustomColorKey(String value) {
        return LiveChatTranslatePatch.TEXT_COLOR_CUSTOM.equals(value)
                ? Settings.LIVE_CHAT_TRANSLATE_COLOR.key
                : null;
    }
}
