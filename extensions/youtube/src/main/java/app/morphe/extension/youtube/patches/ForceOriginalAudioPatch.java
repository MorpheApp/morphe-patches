package app.morphe.extension.youtube.patches;

import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public class ForceOriginalAudioPatch {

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
     * Called each time the player sets the decoder operating rate, also when the playback speed changes.
     */
    public static boolean disableVideoFormatsMaxFrameRate(boolean original) {
        // Faster playback needs the decoder to run at the frame rate of the video times the speed.
        if (VideoInformation.getPlaybackSpeed() > 1) {
            return original;
        }
        return app.morphe.extension.shared.patches.ForceOriginalAudioPatch.disableVideoFormatsMaxFrameRate(original);
    }
}
