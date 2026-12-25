package app.morphe.extension.youtube.patches;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.PowerManager;

import androidx.annotation.Nullable;

import java.util.List;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.youtube.ambientlight.AmbientLightController;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.Event;

@SuppressWarnings("unused")
public final class AmbientModePatch {

    /**
     * Constant found in: androidx.window.embedding.DividerAttributes
     */
    private static final int DIVIDER_ATTRIBUTES_COLOR_SYSTEM_DEFAULT = -16777216;

    /** The Ambient mode toggle of the player flyout menu, which the lights of Morphe follow too. */
    private static volatile boolean ambientModeToggle = true;
    private static final Event<Boolean> onAmbientModeToggleChange = new Event<>();

    /**
     * Injection point. Called when the app resumes and whenever the toggle changes.
     */
    public static void setAmbientModeToggle(@Nullable Boolean enabled) {
        if (enabled == null || enabled == ambientModeToggle) return;

        ambientModeToggle = enabled;
        onAmbientModeToggleChange.invoke(enabled);
    }

    /**
     * @return If the toggle of the player flyout menu is on, and battery saver does not turn Ambient mode off.
     */
    public static boolean isAmbientModeAllowed() {
        return ambientModeToggle && !bypassAmbientModeRestrictions(
                (PowerManager) Utils.getContext().getSystemService(Context.POWER_SERVICE));
    }

    /**
     * @return If YouTube's own Ambient mode lights the watch page, which it never does in the light theme.
     */
    public static boolean isAmbientModeOn() {
        return Utils.isDarkModeEnabled() && disableAmbientMode(true) && isAmbientModeAllowed();
    }

    /**
     * @param observer Called on the main thread whenever {@link #isAmbientModeAllowed()} may have changed.
     */
    public static void observeAmbientModeAllowed(Runnable observer) {
        onAmbientModeToggleChange.addObserver(enabled -> Utils.runOnMainThread(observer));
        Utils.getContext().registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                observer.run();
            }
        }, new IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED));
    }

    /**
     * Bypass Ambient mode restrictions.
     * @return {@link PowerManager#isPowerSaveMode()}
     */
    public static boolean bypassAmbientModeRestrictions(PowerManager powerManager) {
        return !Settings.BYPASS_AMBIENT_MODE_RESTRICTIONS.get() && powerManager.isPowerSaveMode();
    }

    /**
     * Disable Ambient mode.
     */
    public static boolean disableAmbientMode(boolean original) {
        return !Settings.DISABLE_AMBIENT_MODE.get() && !AmbientLightController.replacesAmbientMode() && original;
    }

    /**
     * Injection point for fullscreen background color.
     */
    public static int getFullScreenBackgroundColor(int originalColor) {
        if (Settings.DISABLE_FULLSCREEN_AMBIENT_MODE.get() || AmbientLightController.replacesAmbientMode()) {
            return DIVIDER_ATTRIBUTES_COLOR_SYSTEM_DEFAULT;
        }

        return originalColor;
    }

    /**
     * Applies only to YouTube's built-in Ambient mode; Enhanced Ambient mode has its own placement option.
     */
    public static final class DisableFullscreenAmbientModeAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return !Settings.ENHANCED_AMBIENT_MODE.get() && !Settings.DISABLE_AMBIENT_MODE.get();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.ENHANCED_AMBIENT_MODE, Settings.DISABLE_AMBIENT_MODE);
        }
    }
}
