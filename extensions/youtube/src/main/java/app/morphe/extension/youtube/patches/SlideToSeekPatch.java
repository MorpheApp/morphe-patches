package app.morphe.extension.youtube.patches;

import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public final class SlideToSeekPatch {
    private static final boolean SLIDE_TO_SEEK_DISABLED = !Settings.SLIDE_TO_SEEK.get();

    /**
     * @return If a long press and a drag seek the video. The value of the setting when the app started.
     */
    public static boolean isSlideToSeekEnabled() {
        return !SLIDE_TO_SEEK_DISABLED;
    }

    /**
     * Injection point.
     */
    public static boolean isSlideToSeekDisabled(boolean isDisabled) {
        if (!isDisabled) return false;

        return SLIDE_TO_SEEK_DISABLED;
    }
}
