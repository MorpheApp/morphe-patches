/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/23
 * https://github.com/MorpheApp/morphe-patches/pull/6189
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.settings.preference;

import android.content.Context;
import android.util.AttributeSet;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.patches.GmsCoreSupportPatch;
import app.morphe.extension.shared.settings.preference.OAuth2Preference;

@SuppressWarnings("unused")
public final class SpoofVideoStreamsSignInPreference extends OAuth2Preference {

    public SpoofVideoStreamsSignInPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public SpoofVideoStreamsSignInPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public SpoofVideoStreamsSignInPreference(Context context) {
        super(context);
    }


    public SpoofVideoStreamsSignInPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    @Override
    protected boolean isSettingEnabled() {
        // TODO: Integrate with 'OAuth2Preference'
        // return SpoofVideoStreamsPatch.isSpoofingEnabled() && SpoofVideoStreamsPatch.getPreferredClient().supportsOAuth2 && !GmsCoreSupportPatch.isRemoteAuthEnabled();
        return Settings.SPOOF_VIDEO_STREAMS.get() &&
                Settings.SPOOF_VIDEO_STREAMS_CLIENT_TYPE.get().supportsOAuth2 &&
                !GmsCoreSupportPatch.isRemoteAuthEnabled();
    }
}
