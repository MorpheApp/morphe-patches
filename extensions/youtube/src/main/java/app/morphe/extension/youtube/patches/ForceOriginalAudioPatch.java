package app.morphe.extension.youtube.patches;

import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public class ForceOriginalAudioPatch {

    private static final float NORMAL_PLAYBACK_SPEED = 1.0f;

    private static volatile boolean operatingRateRaised;

    /**
     * Injection point.
     */
    public static void setEnabled() {
        app.morphe.extension.shared.patches.ForceOriginalAudioPatch.setEnabled(
                Settings.SPOOF_VIDEO_STREAMS_CLIENT_TYPE.get()
        );
    }

    /**
     * Injection point.
     */
    public static void onAppBackgrounded() {
        operatingRateRaised = false;
    }

    /**
     * Injection point.
     * Called each time the player sets the decoder operating rate, also when the playback speed changes.
     */
    public static boolean disableVideoFormatsMaxFrameRate(boolean original) {
        if (keepVideoFormatsMaxFrameRate(VideoInformation.getPlaybackSpeed())) {
            return original;
        }
        return app.morphe.extension.shared.patches.ForceOriginalAudioPatch.disableVideoFormatsMaxFrameRate(original);
    }

    static boolean keepVideoFormatsMaxFrameRate(float playbackSpeed) {
        if (playbackSpeed > NORMAL_PLAYBACK_SPEED) {
            operatingRateRaised = true;
        }
        return operatingRateRaised;
    }
}
