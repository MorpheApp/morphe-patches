/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7017
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.util.AttributeSet;

import app.morphe.extension.shared.settings.SharedYouTubeSettings;

/**
 * Shows why 'Spoof video streams' cannot be turned on while Morphe MicroG replaces it.
 */
@SuppressWarnings({"deprecation", "unused"})
public class SpoofVideoStreamsSwitchPreference extends BooleanSettingPreference {

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        setSummary(str(SharedYouTubeSettings.SPOOF_VIDEO_STREAMS.isAvailable()
                ? "morphe_spoof_video_streams_summary"
                : "morphe_spoof_video_streams_unavailable_summary"));
    }

    public SpoofVideoStreamsSwitchPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }
}
