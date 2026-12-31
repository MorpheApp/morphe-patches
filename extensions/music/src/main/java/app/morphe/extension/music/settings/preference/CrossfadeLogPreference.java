/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.util.AttributeSet;

import app.morphe.extension.music.patches.crossfade.CrossfadeLog;
import app.morphe.extension.shared.settings.preference.BooleanSettingPreference;
import app.morphe.extension.shared.ui.CustomDialog;

/**
 * Switch of the debug log. Turning it off deletes the saved log.
 */
@SuppressWarnings({"unused", "deprecation"})
public final class CrossfadeLogPreference extends BooleanSettingPreference {

    public CrossfadeLogPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected boolean callChangeListener(Object newValue) {
        // only a tap comes through here, not the screen loading the value
        if (Boolean.FALSE.equals(newValue) && CrossfadeLog.isSaved()) {
            new CustomDialog.Builder(getContext())
                    .setTitle(str("morphe_music_crossfade_debug_log_delete_title"))
                    .setMessage(str("morphe_music_crossfade_debug_log_delete_message"))
                    .setOkButton(str("morphe_music_crossfade_debug_log_delete_button"), () -> {
                        setChecked(false);
                        CrossfadeLog.delete();
                    })
                    .setCancelButton()
                    .show();
            return false;
        }
        return super.callChangeListener(newValue);
    }
}
