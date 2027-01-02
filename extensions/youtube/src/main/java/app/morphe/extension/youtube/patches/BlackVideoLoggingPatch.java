/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7113
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.app.Activity;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.media.MediaCodec;
import android.media.MediaCrypto;
import android.media.MediaFormat;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.view.PixelCopy;
import android.view.Surface;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.VideoState;
import app.morphe.extension.youtube.shared.VideoSurfaces;

/**
 * Logs why a video that plays shows no picture, such as a video with only audio after the app is opened.
 * <p>
 * The picture goes from the decoder to a surface, and from the surface to the screen below the views of the app.
 * Each step is checked, so the log shows the first one without a picture.
 * <p>
 * Uses {@link Logger#printInfo}, which keeps the log even if debugging is turned on after the picture was missing.
 */
@SuppressWarnings("unused")
public final class BlackVideoLoggingPatch {

    /**
     * How long a video plays without a picture until it is logged. The picture is shown later than the audio starts.
     */
    private static final long MIN_TIME_WITHOUT_PICTURE_MILLISECONDS = 4000;

    private static final long CHECK_INTERVAL_MILLISECONDS = 500;

    /**
     * Largest change of the video time between two calls while a video plays. A larger one is a seek.
     */
    private static final long MAX_TIME_STEP_MILLISECONDS = 5000;

    /**
     * The brightest color channel of a black pixel. Black of a video is not always zero.
     */
    private static final int MAX_BLACK = 20;

    private static final int COPY_WIDTH = 32;
    private static final int COPY_HEIGHT = 18;

    private static final int MAX_EVENTS = 40;
    private static final int MAX_COVERING_VIEWS = 20;

    /**
     * A result of a copy that is not a result of {@link PixelCopy}.
     */
    private static final int COPY_NOT_POSSIBLE = -1;

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    /**
     * A decoder that draws on a surface.
     */
    private static final class VideoDecoder {
        final String name;
        final String format;
        /** Null after the decoder is released. */
        @Nullable
        Surface surface;
        volatile int shownFrames;

        VideoDecoder(String name, String format, Surface surface) {
            this.name = name;
            this.format = format;
            this.surface = surface;
        }
    }

    /** Synchronized on itself, as decoders are used on their own threads. */
    private static final Map<MediaCodec, VideoDecoder> decoders = new WeakHashMap<>();
    @Nullable
    private static VideoDecoder lastDecoder;

    /** What happened to the player and the decoders, oldest first. Synchronized on itself. */
    private static final ArrayDeque<String> events = new ArrayDeque<>();

    /** Increased if a new video or another surface must be checked. */
    private static volatile int playback;

    // Only used on the main thread.
    private static int checkedPlayback = -1;
    private static long lastCheckTime;
    /** When the picture was first missing, or 0. */
    private static long withoutPictureSince;
    private static boolean logged;
    private static boolean pictureShown;
    private static boolean copying;

    private static volatile long lastVideoTime;

    static {
        VideoInformation.onVideoIdChange.addObserver(videoId -> {
            addEvent("Video: " + videoId);
            playback++;
        });
        PlayerType.getOnChange().addObserver(type -> {
            addEvent("Player: " + type);
        });
        VideoState.getOnChange().addObserver(state -> {
            addEvent("State: " + state);
        });
    }

    private BlackVideoLoggingPatch() {
    }

    private static void addEvent(String event) {
        synchronized (events) {
            if (events.size() == MAX_EVENTS) events.removeFirst();
            events.addLast(getTimeSinceStart() + " " + event);
        }
    }

    private static String getTimeSinceStart() {
        return (SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()) / 1000f + "s";
    }

    /**
     * Injection point. Called after the call.
     */
    public static void onDecoderConfigured(MediaCodec codec, MediaFormat format, Surface surface,
                                           MediaCrypto crypto, int flags) {
        try {
            if (surface == null) return; // Audio.

            VideoDecoder decoder = new VideoDecoder(codec.getName(), getFormat(format)
                    + (crypto == null ? "" : " DRM"), surface);
            synchronized (decoders) {
                decoders.put(codec, decoder);
                lastDecoder = decoder;
            }
            addEvent("Decoder started: " + decoder.name + " " + decoder.format + " on " + surface);
            playback++;
        } catch (Exception ex) {
            Logger.printException(() -> "onDecoderConfigured failure", ex);
        }
    }

    private static String getFormat(MediaFormat format) {
        StringBuilder builder = new StringBuilder(String.valueOf(format.getString(MediaFormat.KEY_MIME)));
        for (String key : new String[]{MediaFormat.KEY_WIDTH, MediaFormat.KEY_HEIGHT, MediaFormat.KEY_PROFILE,
                MediaFormat.KEY_COLOR_TRANSFER}) {
            if (format.containsKey(key)) {
                builder.append(' ').append(key).append(": ").append(format.getInteger(key));
            }
        }
        return builder.toString();
    }

    /**
     * Injection point. Called after the call.
     */
    public static void onDecoderSurfaceChanged(MediaCodec codec, Surface surface) {
        try {
            synchronized (decoders) {
                VideoDecoder decoder = decoders.get(codec);
                if (decoder == null) return;
                decoder.surface = surface;
                decoder.shownFrames = 0;
                lastDecoder = decoder;
            }
            addEvent("Decoder draws on " + surface);
            playback++;
        } catch (Exception ex) {
            Logger.printException(() -> "onDecoderSurfaceChanged failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onDecoderReleased(MediaCodec codec) {
        synchronized (decoders) {
            VideoDecoder decoder = decoders.remove(codec);
            if (decoder == null) return;
            decoder.surface = null;
            addEvent("Decoder released: " + decoder.name + " after " + decoder.shownFrames + " frames");
        }
    }

    /**
     * Injection point.
     */
    public static void onDecoderFrame(MediaCodec codec, int index, boolean render) {
        if (render) onDecoderFrame(codec);
    }

    /**
     * Injection point.
     */
    public static void onDecoderFrame(MediaCodec codec, int index, long renderTime) {
        onDecoderFrame(codec);
    }

    private static void onDecoderFrame(MediaCodec codec) {
        synchronized (decoders) {
            VideoDecoder decoder = decoders.get(codec);
            if (decoder != null && ++decoder.shownFrames == 1) {
                addEvent("Decoder showed its first frame on " + decoder.surface);
            }
        }
    }

    /**
     * Injection point. Called at least once a second while a video plays.
     */
    public static void setVideoTime(long videoTime) {
        final long step = videoTime - lastVideoTime;
        lastVideoTime = videoTime;
        if (step > 0 && step < MAX_TIME_STEP_MILLISECONDS) {
            Utils.runOnMainThreadNowOrLater(BlackVideoLoggingPatch::checkPicture);
        }
    }

    private static void checkPicture() {
        try {
            final long now = SystemClock.elapsedRealtime();
            if (copying || now - lastCheckTime < CHECK_INTERVAL_MILLISECONDS) return;
            lastCheckTime = now;
            final int currentPlayback = playback;
            if (checkedPlayback != currentPlayback) {
                checkedPlayback = currentPlayback;
                withoutPictureSince = 0;
                logged = false;
                pictureShown = false;
            }
            if (pictureShown) return;

            Activity activity = Utils.getActivity();
            // Nothing is shown in the background, and a small player can be behind other views.
            if (activity == null || !activity.hasWindowFocus() || activity.isInPictureInPictureMode()
                    || !(PlayerType.getCurrent().isMaximizedOrFullscreen()
                    || VideoInformation.isShortsPlayerInFront())) {
                withoutPictureSince = 0;
                return;
            }

            View root = activity.getWindow().getDecorView();
            View video = VideoSurfaces.findLargestSurface(root, view -> (long) view.getWidth() * view.getHeight());
            if (video == null) {
                onPictureChecked(activity, null, COPY_NOT_POSSIBLE, true, null);
                return;
            }

            copying = true;
            Bitmap picture = Bitmap.createBitmap(COPY_WIDTH, COPY_HEIGHT, Bitmap.Config.ARGB_8888);
            if (video instanceof SurfaceView surfaceView) {
                if (surfaceView.getHolder().getSurface().isValid()) {
                    VideoSurfaces.requestCopy(surfaceView.getHolder().getSurface(), picture,
                            result -> checkViewsOverVideo(activity, video, result, picture), MAIN_HANDLER);
                } else {
                    checkViewsOverVideo(activity, video, COPY_NOT_POSSIBLE, picture);
                }
            } else {
                final boolean copied = ((TextureView) video).getBitmap(picture) != null;
                checkViewsOverVideo(activity, video, copied ? PixelCopy.SUCCESS : COPY_NOT_POSSIBLE, picture);
            }
        } catch (Exception ex) {
            copying = false;
            Logger.printException(() -> "checkPicture failure", ex);
        }
    }

    /**
     * Copies the views of the app where the video is. A surface view is below them, and the copy is transparent
     * where the video can be seen.
     */
    private static void checkViewsOverVideo(Activity activity, View video, int result, Bitmap picture) {
        try {
            final boolean isBlack = result != PixelCopy.SUCCESS || isBlack(picture, false);
            Rect area = new Rect();
            if (!video.getGlobalVisibleRect(area) || area.isEmpty()) {
                copying = false;
                onPictureChecked(activity, video, result, isBlack, null);
                return;
            }
            Bitmap views = Bitmap.createBitmap(COPY_WIDTH, COPY_HEIGHT, Bitmap.Config.ARGB_8888);
            PixelCopy.request(activity.getWindow(), area, views, viewsResult -> {
                copying = false;
                onPictureChecked(activity, video, result, isBlack,
                        viewsResult == PixelCopy.SUCCESS ? views : null);
            }, MAIN_HANDLER);
        } catch (Exception ex) {
            copying = false;
            // The window can go away during the check.
            Logger.printDebug(() -> "Could not copy the views over the video", ex);
        }
    }

    /**
     * @param opaque If only opaque pixels are black, and the others show what is below them.
     */
    private static boolean isBlack(Bitmap bitmap, boolean opaque) {
        int visible = 0;
        for (int pixel : getPixels(bitmap)) {
            if (opaque && Color.alpha(pixel) < 250) {
                visible++;
            } else if (Math.max(Color.red(pixel), Math.max(Color.green(pixel), Color.blue(pixel))) > MAX_BLACK) {
                visible++;
            }
        }
        // The buttons of the player and small texts are not a picture.
        return visible <= (opaque ? COPY_WIDTH * COPY_HEIGHT / 4 : 0);
    }

    private static int[] getPixels(Bitmap bitmap) {
        int[] pixels = new int[COPY_WIDTH * COPY_HEIGHT];
        bitmap.getPixels(pixels, 0, COPY_WIDTH, 0, 0, COPY_WIDTH, COPY_HEIGHT);
        return pixels;
    }

    /**
     * @param video The view of the video, or null if none is shown.
     * @param views The views over the video, or null if they could not be copied.
     */
    private static void onPictureChecked(Activity activity, @Nullable View video, int result, boolean isBlack,
                                         @Nullable Bitmap views) {
        try {
            final boolean isCovered = views != null && isBlack(views, true);
            // The views draw a video of a texture view, so a black video is not covered.
            final boolean isCoveredByView = isCovered && (video instanceof SurfaceView || !isBlack);

            final long now = SystemClock.elapsedRealtime();
            if (withoutPictureSince == 0) withoutPictureSince = now;
            final long timeWithoutPicture = now - withoutPictureSince;

            if (!isBlack && !isCovered) {
                if (logged) {
                    Logger.printInfo(() -> "The picture is shown after " + timeWithoutPicture
                            + "ms without it, at " + getTimeSinceStart() + getEvents());
                }
                pictureShown = true;
                return;
            }

            if (logged || timeWithoutPicture < MIN_TIME_WITHOUT_PICTURE_MILLISECONDS) return;
            logged = true;

            VideoDecoder decoder;
            synchronized (decoders) {
                decoder = lastDecoder;
            }
            Logger.printInfo(() -> "The video plays without a picture: "
                    + getCause(video, result, isBlack, isCoveredByView, decoder)
                    + "\nVideo: " + VideoInformation.getVideoId()
                    + " time: " + VideoInformation.getVideoTime()
                    + " quality: " + VideoInformation.getCurrentQuality()
                    + " live: " + VideoInformation.isLiveStream()
                    + " player: " + PlayerType.getCurrent()
                    + " Shorts: " + VideoInformation.isShortsPlayerInFront()
                    + "\nApp: " + Utils.getAppVersionName() + " patches: " + Utils.getPatchesReleaseVersion()
                    + " open for: " + getTimeSinceStart()
                    + "\nDevice: " + Build.MANUFACTURER + ' ' + Build.MODEL + " Android: " + Build.VERSION.SDK_INT
                    + "\nDecoder: " + (decoder == null ? "none" : decoder.name + ' ' + decoder.format
                    + " shown frames: " + decoder.shownFrames + " surface: " + getSurface(decoder.surface))
                    + "\nCopy of the video: " + result + " black: " + isBlack + " views over it are black: " + isCovered
                    + getEvents());

            StringBuilder viewTree = new StringBuilder();
            appendVideoViews(viewTree, activity.getWindow().getDecorView(), decoder);
            if (video != null) {
                Rect area = new Rect();
                video.getGlobalVisibleRect(area);
                appendViewsOverVideo(viewTree.append("\nViews over the video, bottom first:"),
                        activity.getWindow().getDecorView(), video, area, new int[2]);
            }
            Logger.printInfo(() -> "Video views:" + viewTree);
            Logger.printInfo(() -> "Changed settings:" + getChangedSettings());
        } catch (Exception ex) {
            Logger.printException(() -> "onPictureChecked failure", ex);
        }
    }

    /**
     * @return The first step from the decoder to the screen that has no picture.
     */
    private static String getCause(@Nullable View video, int result, boolean isBlack, boolean isCovered,
                                   @Nullable VideoDecoder decoder) {
        if (isCovered && !isBlack) {
            return "COVERED. The video is drawn, but a black view of the app is over it";
        }
        if (decoder == null) {
            return "NO DECODER. No hardware decoder was started, so the app plays only the audio, casts the video,"
                    + " or uses its own software decoder";
        }
        Surface surface = decoder.surface;
        if (surface == null) {
            return "DECODER RELEASED. The decoder was stopped and no other one was started";
        }
        if (decoder.shownFrames == 0) {
            return "NO FRAMES. The decoder was started but showed no frame, so the stream or the decoder is broken";
        }
        if (video == null) {
            return "NO VIDEO VIEW. The decoder shows frames, but the view of the video is hidden or not in the player";
        }
        if (!surface.isValid()) {
            return "SURFACE LOST. The decoder shows frames on a surface that was destroyed";
        }
        if (video instanceof SurfaceView surfaceView && surface != surfaceView.getHolder().getSurface()) {
            return "OTHER SURFACE. The decoder shows frames on a surface that is not the one of the video view."
                    + " The app draws them on the video view itself (OpenGL), or a view that is not shown has them";
        }
        if (result != PixelCopy.SUCCESS) {
            return "EMPTY SURFACE. The decoder shows frames, but the surface of the video view has none";
        }
        return "BLACK FRAMES. The decoder shows black frames on the video view, or this part of the video is black";
    }

    private static String getSurface(@Nullable Surface surface) {
        return surface == null ? "none" : surface + (surface.isValid() ? " valid" : " not valid");
    }

    private static String getEvents() {
        synchronized (events) {
            return "\nEvents since the app was opened:\n" + String.join("\n", events);
        }
    }

    private static void appendVideoViews(StringBuilder builder, View view, @Nullable VideoDecoder decoder) {
        if (VideoSurfaces.isVideoSurface(view)) {
            appendView(builder, view);
            if (view instanceof SurfaceView surfaceView) {
                Surface surface = surfaceView.getHolder().getSurface();
                builder.append(" surface: ").append(getSurface(surface))
                        .append(" of the decoder: ").append(decoder != null && surface == decoder.surface);
            } else if (view instanceof TextureView textureView) {
                builder.append(" available: ").append(textureView.isAvailable());
            }
            // A parent can hide the video too.
            for (View parent = view; parent.getParent() instanceof View next; parent = next) {
                if (next.getVisibility() != View.VISIBLE || next.getAlpha() != 1) {
                    appendView(builder.append(" in"), next);
                }
            }
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                appendVideoViews(builder, group.getChildAt(i), decoder);
            }
        }
    }

    /**
     * @param state If the video was found, and the number of logged views.
     */
    private static void appendViewsOverVideo(StringBuilder builder, View view, View video, Rect area, int[] state) {
        if (view == video) {
            state[0] = 1;
            return;
        }
        if (view.getVisibility() != View.VISIBLE || view.getAlpha() == 0) return;

        Rect bounds = new Rect();
        // Views that only hold other views cover nothing.
        if (state[0] == 1 && (view.getBackground() != null || !(view instanceof ViewGroup))
                && view.getGlobalVisibleRect(bounds) && bounds.contains(area.centerX(), area.centerY())
                && state[1]++ < MAX_COVERING_VIEWS) {
            appendView(builder, view);
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                appendViewsOverVideo(builder, group.getChildAt(i), video, area, state);
            }
        }
    }

    private static void appendView(StringBuilder builder, View view) {
        int[] location = new int[2];
        view.getLocationInWindow(location);
        builder.append('\n').append(view.getClass().getName());
        if (view.getId() != View.NO_ID) {
            try {
                builder.append(" id: ").append(view.getResources().getResourceEntryName(view.getId()));
            } catch (Resources.NotFoundException ex) {
                // An id set by the app that is not a resource.
            }
        }
        builder.append(' ').append(view.getWidth()).append('x').append(view.getHeight())
                .append(" at ").append(Arrays.toString(location))
                .append(" visible: ").append(view.getVisibility() == View.VISIBLE)
                .append(" alpha: ").append(view.getAlpha());
        Drawable background = view.getBackground();
        if (background != null) {
            builder.append(" background: ").append(background instanceof ColorDrawable color
                    ? '#' + Integer.toHexString(color.getColor()) : background.getClass().getName());
        }
    }

    /**
     * @return The settings that are not the default. The values of texts are left out, as they can be private.
     */
    private static String getChangedSettings() {
        StringBuilder builder = new StringBuilder();
        for (Setting<?> setting : Setting.allLoadedSettings()) {
            // The others are kept by the app itself, such as what was migrated.
            if (setting.isSetToDefault() || setting.importExport == Setting.ImportExport.EXCLUDE) continue;
            Object value = setting.get();
            builder.append('\n').append(setting.key);
            if (!(value instanceof String)) builder.append(": ").append(value);
        }
        return builder.toString();
    }
}
