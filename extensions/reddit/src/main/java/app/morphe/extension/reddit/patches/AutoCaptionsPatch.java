/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.app.Activity;
import android.media.AudioTrack;
import android.os.Build;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.util.List;

import app.morphe.extension.reddit.patches.captions.LiveCaptions;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.utils.ActivityLifecycleAdapter;

// No field, static initializer or signature may reference captions or assistant classes,
// because the settings screen loads this class even when the patch is not included.
@SuppressWarnings("unused")
public final class AutoCaptionsPatch {

    public enum CaptionEngineType {
        ANDROID,
        GEMINI_NANO
    }

    /**
     * If captions were turned on since the app started, so turning them off is noticed.
     */
    private static volatile boolean active;
    private static boolean lifecycleRegistered;
    private static volatile WeakReference<Activity> resumedActivity = new WeakReference<>(null);

    private AutoCaptionsPatch() {
    }

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * @return If this Android version can recognize the sound of a video instead of the microphone.
     */
    public static boolean isSupported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU;
    }

    public static boolean isEnabled() {
        return Settings.AUTO_CAPTIONS.get() && isSupported();
    }

    private static boolean shouldRun() {
        if (active) {
            return true;
        }
        if (isEnabled()) {
            active = true;
            return true;
        }
        return false;
    }

    /**
     * Called after captions are turned off and torn down.
     */
    public static void onCaptionsStopped() {
        active = false;
    }

    @Nullable
    public static Activity getResumedActivity() {
        return resumedActivity.get();
    }

    /**
     * Injection point.
     */
    public static void onMainActivityCreated(Activity activity) {
        try {
            if (lifecycleRegistered || !isSupported()) {
                return;
            }
            lifecycleRegistered = true;
            activity.getApplication().registerActivityLifecycleCallbacks(new LifecycleCallbacks());
        } catch (Exception ex) {
            Logger.printException(() -> "onMainActivityCreated failure", ex);
        }
    }

    /**
     * Injection point. Replaces the call of AudioTrack.write().
     * Called on the audio thread of the player for each buffer.
     */
    public static int write(AudioTrack track, ByteBuffer buffer, int size, int mode) {
        if (!shouldRun()) {
            return track.write(buffer, size, mode);
        }
        // The write moves the position of the buffer.
        final int start = buffer == null ? 0 : buffer.position();
        final int written = track.write(buffer, size, mode);
        if (written > 0) {
            try {
                LiveCaptions.onAudioWritten(track, buffer, start, written);
            } catch (Exception ex) {
                Logger.printException(() -> "write failure", ex);
            }
        }
        return written;
    }

    /**
     * Injection point.
     */
    public static void onSubtitleCues(View view, @Nullable List<?> cues) {
        if (!isEnabled()) {
            return;
        }
        try {
            LiveCaptions.onRedditCues(view, cues);
        } catch (Exception ex) {
            Logger.printException(() -> "onSubtitleCues failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onVideoMediaState(@Nullable Object key, @Nullable Object state) {
        if (!isEnabled()) {
            return;
        }
        try {
            LiveCaptions.onVideoMediaState(key, state);
        } catch (Exception ex) {
            Logger.printException(() -> "onVideoMediaState failure", ex);
        }
    }

    private static final class LifecycleCallbacks extends ActivityLifecycleAdapter {
        @Override
        public void onActivityResumed(@NonNull Activity activity) {
            try {
                // The settings are another activity, so turning captions on is noticed when returning from it.
                if (shouldRun()) {
                    resumedActivity = new WeakReference<>(activity);
                    LiveCaptions.onActivityResumed();
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onActivityResumed failure", ex);
            }
        }

        @Override
        public void onActivityPaused(@NonNull Activity activity) {
            if (resumedActivity.get() != activity) {
                return;
            }
            resumedActivity = new WeakReference<>(null);
            try {
                LiveCaptions.onActivityPaused();
            } catch (Exception ex) {
                Logger.printException(() -> "onActivityPaused failure", ex);
            }
        }
    }
}
