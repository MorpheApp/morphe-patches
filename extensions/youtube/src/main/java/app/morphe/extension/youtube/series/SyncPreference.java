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

import app.morphe.extension.shared.Utils;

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
        requestEnable(getContext(), done);
    }

    static void requestEnable(Context context, Runnable done) {
        if (!RecordingPrivacy.canEnable()) {
            Utils.showSnackbarLong(str("morphe_series_tracker_identity_unavailable"));
            return;
        }
        long consentGeneration = RecordingPrivacy.generation();
        NativeSheet.confirm(
                context,
                str("morphe_series_tracker_youtube_progress_title"),
                str("morphe_series_tracker_sync_consent"),
                str("morphe_series_tracker_enable_short"),
                () -> {
                    boolean enabled = RecordingPrivacy.enableSync(consentGeneration);
                    if (!enabled)
                        Utils.showSnackbarLong(str("morphe_series_tracker_identity_unavailable"));
                    if (enabled) TrackerService.get(context).syncYouTube(true, () -> {});
                    done.run();
                });
    }
}
