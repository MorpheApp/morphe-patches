/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7017
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import android.content.Context;
import android.util.AttributeSet;

import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.spoof.MicroGStreamSpoofingPatch.MicroGStreamSpoofing;

/**
 * Turns 'Spoof video streams' off when a kind of MicroG spoofing is picked, and on again when this is disabled,
 * because without either of them most users have playback issues.
 */
@SuppressWarnings({"deprecation", "unused"})
public class MicroGStreamSpoofingPreference extends CustomDialogListPreference {

    @Override
    protected boolean persistString(String value) {
        // Also called when the preference only shows the value of the setting.
        final boolean changed = !value.equals(SharedYouTubeSettings.MICROG_STREAM_SPOOFING.get().name());
        final boolean persisted = super.persistString(value);
        if (changed) {
            SharedYouTubeSettings.SPOOF_VIDEO_STREAMS.save(
                    SharedYouTubeSettings.MICROG_STREAM_SPOOFING.get() == MicroGStreamSpoofing.DISABLED);
        }
        return persisted;
    }

    public MicroGStreamSpoofingPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public MicroGStreamSpoofingPreference(Context context) {
        super(context);
    }
}
