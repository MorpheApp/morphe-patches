/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import android.content.Context;
import android.util.AttributeSet;

import app.morphe.extension.shared.patches.GmsCoreSupportPatch;
import app.morphe.extension.shared.settings.preference.OAuth2Preference;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public final class SpoofVideoStreamsSignInPreference extends OAuth2Preference {

    public SpoofVideoStreamsSignInPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public SpoofVideoStreamsSignInPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public SpoofVideoStreamsSignInPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public SpoofVideoStreamsSignInPreference(Context context) {
        super(context);
    }

    @Override
    protected boolean isSettingEnabled() {
        // TODO: Integrate with 'OAuth2Preference'.
        // return SpoofVideoStreamsPatch.isSpoofingEnabled() && SpoofVideoStreamsPatch.getPreferredClient().supportsOAuth2 && !GmsCoreSupportPatch.isRemoteAuthEnabled();
        return Settings.SPOOF_VIDEO_STREAMS.get() &&
                Settings.SPOOF_VIDEO_STREAMS_CLIENT_TYPE.get().supportsOAuth2 &&
                !GmsCoreSupportPatch.isRemoteAuthEnabled();
    }
}
