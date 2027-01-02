/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.util.AttributeSet;

import app.morphe.extension.shared.settings.preference.BooleanSettingPreference;
import app.morphe.extension.youtube.settings.Settings;

/**
 * The switch of the sideways drag of the hold gesture. Slide to seek uses the same drag,
 * so the summary says that this one is not used while slide to seek is on.
 */
@SuppressWarnings({"deprecation", "unused"})
public class HoldGestureSpeedSwipePreference extends BooleanSettingPreference {

    public HoldGestureSpeedSwipePreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    public CharSequence getSummary() {
        if (Settings.SLIDE_TO_SEEK.get()) {
            return str("morphe_hold_gesture_slide_to_seek_summary");
        }
        return super.getSummary();
    }
}
