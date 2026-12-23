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
public final class SyncPreference extends ConsentSwitchPreference {
    public SyncPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    boolean isAllowed() {
        return RecordingPrivacy.allowsSync();
    }

    @Override
    void disable() {
        RecordingPrivacy.disableSync();
    }

    @Override
    void requestEnable(Runnable done) {
        Context context = getContext();
        confirmEnable(
                context,
                str("morphe_series_tracker_youtube_progress_title"),
                str("morphe_series_tracker_sync_consent"),
                str("morphe_series_tracker_enable_short"),
                consentGeneration -> {
                    final boolean enabled = RecordingPrivacy.enableSync(consentGeneration);
                    if (enabled) TrackerService.get(context).syncYouTube(true, () -> {});
                    return enabled;
                },
                done);
    }
}
