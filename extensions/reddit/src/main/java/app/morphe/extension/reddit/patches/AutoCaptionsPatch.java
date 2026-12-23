/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.app.Activity;
import android.app.Application;
import android.media.AudioTrack;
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
    private static volatile boolean lifecycleRegistered;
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

    private static boolean shouldRun() {
        if (Settings.AUTO_CAPTIONS.get()) {
            active = true;
            return true;
        }
        return active;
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
            if (activity == null || lifecycleRegistered) {
                return;
            }
            Application app = activity.getApplication();
            if (app == null) {
                return;
            }
            lifecycleRegistered = true;
            app.registerActivityLifecycleCallbacks(new LifecycleCallbacks());
        } catch (Exception ex) {
            Logger.printException(() -> "onMainActivityCreated failure", ex);
        }
    }

    /**
     * Injection point. Replaces the call of AudioTrack.write().
     */
    public static int write(AudioTrack track, ByteBuffer buffer, int size, int mode) {
        if (!shouldRun()) {
            return track.write(buffer, size, mode);
        }
        int startPos = -1;
        if (buffer != null && size > 0) {
            try {
                startPos = buffer.position();
            } catch (Exception ex) {
                Logger.printException(() -> "write position failure", ex);
            }
        }
        final int written = track.write(buffer, size, mode);
        if (written > 0 && track != null && buffer != null && startPos >= 0) {
            try {
                LiveCaptions.onAudioWritten(track, buffer, startPos, written);
            } catch (Exception ex) {
                Logger.printException(() -> "write failure", ex);
            }
        }
        return written;
    }

    /**
     * Injection point.
     */
    public static void onSubtitleCues(View view, List<?> cues) {
        if (!Settings.AUTO_CAPTIONS.get()) {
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
        if (!Settings.AUTO_CAPTIONS.get()) {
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
            resumedActivity = new WeakReference<>(activity);
            try {
                if (shouldRun()) {
                    LiveCaptions.onActivityResumed(activity);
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
                if (shouldRun()) {
                    LiveCaptions.onActivityPaused();
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onActivityPaused failure", ex);
            }
        }
    }
}
