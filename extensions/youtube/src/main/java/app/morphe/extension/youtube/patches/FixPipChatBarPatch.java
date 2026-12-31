package app.morphe.extension.youtube.patches;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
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
     * Interface to use obfuscated methods.
     */
    public interface PaneInterface {
        // Method is added during patching.
        Bundle patch_getArguments();
    }

    /**
     * Extra of the intent of a notification, with the command that opens its page or video.
     * The arguments of a pane hold the command of its page under the same name.
     */
    private static final String NAVIGATION_ENDPOINT_EXTRA = "navigation_endpoint";

    /**
     * Extra of the intent of a download notification, with the page to open instead of a command.
     */
    private static final String PANE_EXTRA = "pane";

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

            // The app opens a pane without minimizing the player, which then covers the page.
            // The command of the same page also minimizes the player.
            if (intent.getParcelableExtra(PANE_EXTRA) instanceof PaneInterface pane) {
                byte[] command = pane.patch_getArguments().getByteArray(NAVIGATION_ENDPOINT_EXTRA);
                if (command != null) {
                    intent.removeExtra(PANE_EXTRA);
                    intent.putExtra(NAVIGATION_ENDPOINT_EXTRA, command);
                }
            }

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
