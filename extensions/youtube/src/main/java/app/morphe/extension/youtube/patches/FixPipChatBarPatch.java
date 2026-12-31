package app.morphe.extension.youtube.patches;

import android.app.Activity;
import android.content.Intent;
import android.view.View;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

@SuppressWarnings("unused")
public class FixPipChatBarPatch {

    /**
     * Interface to use obfuscated methods.
     */
    public interface MainActivityInterface {
        // Method is added during patching.
        void patch_onNewIntent(Intent intent);
    }

    /**
     * Extra of the intent of a notification, with the command that opens its page or video.
     */
    private static final String NAVIGATION_ENDPOINT_EXTRA = "navigation_endpoint";

    /**
     * Intent of the notification tapped in picture-in-picture, until the window is expanded.
     */
    @Nullable
    private static Intent postponedIntent;

    /**
     * Injection point.
     * Android gives the intent to the activity before picture-in-picture ends. The app then opens
     * the page of the notification first, and covers it with the player it restores afterwards.
     *
     * @return If the intent is opened later by {@link #onPipModeChanged(Activity, boolean)}.
     */
    public static boolean postponeNotificationIntent(Activity activity, Intent intent) {
        try {
            // A newer intent replaces the one that is waiting.
            postponedIntent = null;

            if (intent.hasExtra(NAVIGATION_ENDPOINT_EXTRA) && activity.isInPictureInPictureMode()) {
                Logger.printDebug(() -> "Opening the notification after picture-in-picture ends");
                postponedIntent = intent;
                return true;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "postponeNotificationIntent failure", ex);
        }

        return false;
    }

    /**
     * Injection point.
     */
    public static void onPipModeChanged(Activity activity, boolean isEnteringPip) {
        Logger.printVerbose(() -> "Picture-in-picture: " + isEnteringPip);
        if (!isEnteringPip) {
            Intent intent = postponedIntent;
            if (intent != null) {
                postponedIntent = null;
                // The app restores the player after this hook, in the same main thread message.
                Utils.runOnMainThread(() ->
                        ((MainActivityInterface) activity).patch_onNewIntent(intent));
            }
            return;
        }

        View navBarBg = activity.findViewById(android.R.id.navigationBarBackground);
        if (navBarBg != null) navBarBg.setVisibility(View.GONE);
    }
}
