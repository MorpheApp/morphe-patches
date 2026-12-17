/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6591
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import android.content.Context;
import android.util.AttributeSet;

import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.settings.preference.ColorListPreference;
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
    protected StringSetting getCustomColorSetting() {
        return Settings.LIVE_CHAT_TRANSLATE_COLOR;
    }
}
