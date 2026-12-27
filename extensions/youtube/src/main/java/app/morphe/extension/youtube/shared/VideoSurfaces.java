/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.shared;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.PixelCopy;
import android.view.Surface;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.ToLongFunction;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.ambientlight.LightSurface;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Finds the view the video is drawn on.
 */
public final class VideoSurfaces {
    /** How many layouts above a view of the player are searched for the video. */
    private static final int MAX_PLAYER_ANCESTORS = 8;

    /**
     * Asynchronous, so a copy is shown with the next frame. Other messages wait until a frame that is
     * already requested is drawn, and the copy would be shown one frame later.
     */
    private static final Handler MAIN_HANDLER = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
            ? Handler.createAsync(Looper.getMainLooper())
            : new Handler(Looper.getMainLooper());

    /**
     * If this version of the system crashed the app while it copied a video. The graphics driver of some devices
     * cannot read the buffers of some videos, and Android then crashes in its own code, which cannot be caught.
     * Read before the first copy.
     */
    private static final class CopyCrash {
        /**
         * The method of Android that copies a surface, in the backtrace of the crash.
         */
        private static final String COPY_CLASS = "Readback";
        private static final String COPY_METHOD = "copySurfaceInto";

        static final boolean FOUND = isFound();

        private static boolean isFound() {
            // The backtrace of a native crash is available with Android 12+.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false;

            try {
                // Android keeps only the last exits of the app. A new version of the system can have a fixed driver.
                if (Build.FINGERPRINT.equals(Settings.VIDEO_COPY_CRASH_SYSTEM.get())) return true;

                ActivityManager manager = Utils.getContext().getSystemService(ActivityManager.class);
                for (ApplicationExitInfo exit : manager.getHistoricalProcessExitReasons(null, 0, 0)) {
                    if (exit.getReason() != ApplicationExitInfo.REASON_CRASH_NATIVE) continue;

                    try (InputStream trace = exit.getTraceInputStream()) {
                        if (trace == null) continue;
                        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                        byte[] buffer = new byte[8192];
                        for (int read; (read = trace.read(buffer)) != -1; ) {
                            bytes.write(buffer, 0, read);
                        }
                        String text = new String(bytes.toByteArray(), StandardCharsets.ISO_8859_1);
                        if (text.contains(COPY_CLASS) && text.contains(COPY_METHOD)
                                && text.contains(Build.FINGERPRINT)) {
                            Settings.VIDEO_COPY_CRASH_SYSTEM.save(Build.FINGERPRINT);
                            Logger.printInfo(() -> "Videos are not copied, as the system crashed while copying one");
                            return true;
                        }
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "CopyCrash failure", ex);
            }
            return false;
        }
    }

    private VideoSurfaces() {
    }

    /**
     * @param playerView A view of the player, such as a button.
     * @return The largest shown video surface in the closest layout above the view that has one, or null.
     */
    @Nullable
    public static View findVideoSurface(View playerView) {
        return findVideoSurface(playerView, MAX_PLAYER_ANCESTORS);
    }

    /**
     * @param playerView   A view of the player, such as a button.
     * @param maxAncestors How many layouts above the view are searched, more for a view deep in the controls.
     * @return The largest shown video surface in the closest layout above the view that has one, or null.
     */
    @Nullable
    public static View findVideoSurface(View playerView, int maxAncestors) {
        ViewParent parent = playerView.getParent();
        for (int i = 0; i < maxAncestors && parent instanceof ViewGroup group;
             i++, parent = parent.getParent()) {
            View surface = findLargestSurface(group, view -> (long) view.getWidth() * view.getHeight());
            if (surface != null) return surface;
        }
        return null;
    }

    /**
     * @param view The view that is or holds the video surfaces.
     * @param area How large a video surface is. One with an area of 0 is not found.
     * @return The largest shown video surface, or null.
     */
    @Nullable
    public static View findLargestSurface(View view, ToLongFunction<View> area) {
        return findLargestSurface(view, area, null);
    }

    /**
     * @return If the view can show a video. Ambient light draws on surfaces around the video.
     */
    public static boolean isVideoSurface(View view) {
        return (view instanceof SurfaceView && !(view instanceof LightSurface)) || view instanceof TextureView;
    }

    @Nullable
    private static View findLargestSurface(View view, ToLongFunction<View> area, @Nullable View best) {
        // YouTube can hide a video surface that is being replaced by setting its alpha to 0.
        if (view.getVisibility() != View.VISIBLE || view.getAlpha() == 0) return best;

        if (isVideoSurface(view)
                && area.applyAsLong(view) > (best == null ? 0 : area.applyAsLong(best))) {
            best = view;
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                best = findLargestSurface(group.getChildAt(i), area, best);
            }
        }
        return best;
    }

    /**
     * Injection point.
     * <p>
     * Called in place of {@link PixelCopy#request(Surface, Bitmap, PixelCopy.OnPixelCopyFinishedListener, Handler)}
     * for the copies made while a video plays. The copy fails on a system that crashes while it copies a video.
     */
    public static void requestCopy(Surface surface, Bitmap bitmap, PixelCopy.OnPixelCopyFinishedListener listener,
                                   Handler handler) {
        if (CopyCrash.FOUND) {
            handler.post(() -> listener.onPixelCopyFinished(PixelCopy.ERROR_SOURCE_NO_DATA));
            return;
        }
        // Same as without the area, which is the call the patch replaces.
        PixelCopy.request(surface, null, bitmap, listener, handler);
    }

    public interface CopyListener {
        /**
         * @param copied If the video was copied, which it is not if it is a video with DRM, for example.
         * @param same   If the copy is the same as the previous one.
         */
        void onCopied(boolean copied, boolean same);
    }

    /**
     * Copies what a video surface shows, scaled to the size of the bitmap.
     *
     * @param previous The copy to compare the new one with, or null. Compared on the worker thread if possible, as
     *                 all the pixels of a still video are compared.
     * @param worker   A background thread, as the copy blocks the thread before Android 14.
     * @param listener Called later on the main thread.
     */
    public static void copy(View video, Bitmap bitmap, @Nullable Bitmap previous, Handler worker,
                            CopyListener listener) {
        if (video instanceof SurfaceView surface) {
            worker.post(() -> {
                try {
                    if (surface.getHolder().getSurface().isValid()) {
                        requestCopy(surface.getHolder().getSurface(), bitmap, result -> {
                            final boolean copied = result == PixelCopy.SUCCESS;
                            if (previous == null) {
                                listener.onCopied(copied, false);
                                return;
                            }
                            final boolean same = copied && bitmap.sameAs(previous);
                            MAIN_HANDLER.post(() -> listener.onCopied(copied, same));
                        }, previous == null ? MAIN_HANDLER : worker);
                        return;
                    }
                } catch (IllegalArgumentException ex) {
                    Logger.printDebug(() -> "The video surface went away during the copy", ex);
                }
                MAIN_HANDLER.post(() -> listener.onCopied(false, false));
            });
        } else {
            final boolean copied = video instanceof TextureView texture && texture.isAvailable()
                    && texture.getBitmap(bitmap) != null;
            MAIN_HANDLER.post(() -> listener.onCopied(copied,
                    copied && previous != null && bitmap.sameAs(previous)));
        }
    }
}
