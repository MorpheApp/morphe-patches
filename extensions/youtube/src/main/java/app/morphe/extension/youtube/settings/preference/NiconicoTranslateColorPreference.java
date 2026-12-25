/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6951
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
 * Picks the color of translated Niconico comments: the color of the comment, a preset color, or the custom color.
 */
@SuppressWarnings("unused")
public class NiconicoTranslateColorPreference extends ColorListPreference {

    public NiconicoTranslateColorPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected StringSetting getCustomColorSetting() {
        return Settings.NICONICO_COMMENTS_TRANSLATE_COLOR;
    }
}
