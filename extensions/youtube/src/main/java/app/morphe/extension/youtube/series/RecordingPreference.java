/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3114
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.series;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.util.AttributeSet;


@SuppressWarnings("unused")
public final class RecordingPreference extends ConsentSwitchPreference {
    public RecordingPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    boolean isAllowed() {
        return RecordingPrivacy.allowsRecording();
    }

    @Override
    void disable() {
        RecordingPrivacy.disable();
    }

    @Override
    void requestEnable(Runnable done) {
        requestEnable(getContext(), done);
    }

    static void requestEnable(Context context, Runnable done) {
        confirmEnable(
                context,
                str("morphe_series_tracker_record_followed_progress_title"),
                str("morphe_series_tracker_record_consent"),
                str("morphe_series_tracker_enable"),
                RecordingPrivacy::enable,
                done);
    }
}
