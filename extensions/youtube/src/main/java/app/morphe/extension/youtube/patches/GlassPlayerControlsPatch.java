/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6539
 * https://github.com/MorpheApp/morphe-patches/pull/6551
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Picture;
import android.graphics.RecordingCanvas;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableWrapper;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.ImageView;

import androidx.annotation.ChecksSdkIntAtLeast;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Supplier;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.LithoHostsPatch;
import app.morphe.extension.shared.patches.glassmenus.BlurRegion;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.preference.ColorListPreference;
import app.morphe.extension.shared.ui.WindowListeners;
import app.morphe.extension.shared.ui.glass.GlassBackdrop;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassBadges;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassEngine;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassHeatmap;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassSettings;
import app.morphe.extension.youtube.patches.utils.BackgroundHandler;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.GlassFinish;
import app.morphe.extension.youtube.shared.LithoMountedDrawables;
import app.morphe.extension.youtube.shared.VideoSurfaces;

/**
 * Draws the dark backgrounds of the player control buttons, of the video time, of the texts of the seekbar
 * thumbnail, of the quick actions of the fullscreen player, of the SponsorBlock skip buttons and of the swipe
 * controls overlay, and the heatmap shown while seeking, as frosted glass.
 * <p>
 * The video is a surface below the window, so it is blurred within each background by the window blur
 * ({@link BlurRegion}). As the other glass of the app, the glass does not depend on the window blur: while the system
 * does not blur behind the window, such as with the battery saver on or on a device without the blur, or while the
 * video is drawn by the window itself, a small copy of the video is blurred within each background instead
 * ({@link VideoCopy}), as the glass menus then blur a copy of the app. The background of the app is drawn over the
 * blur as its tint, which keeps its ripple and the opacity of the settings, and the sheen and the rim of the glass are
 * drawn over it. The copy is also used where the window blur is lost once the controls fade
 * ({@link #WINDOW_BLUR_LOST_AFTER_FADE}). If the video cannot be copied either, such as a video with DRM, only the background of the app is
 * drawn.
 * <p>
 * If the liquid glass of the buttons is on, it replaces the blur. It bends the copy of the video, and is also drawn
 * for the buttons of the miniplayer.
 */
@SuppressWarnings("unused")
public final class GlassPlayerControlsPatch {

    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.S)
    private static final boolean ENABLED = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            && isPatchIncluded() && Settings.GLASS_PLAYER_CONTROL_BUTTONS.get()
            && !Settings.HIDE_PLAYER_CONTROL_BUTTONS_BACKGROUND.get();

    /**
     * Where the glass is drawn. Each place has a setting for the glass and one for the liquid glass.
     */
    public enum Surface {
        /** The control buttons, the video time, the other pills of the player and the texts of the seekbar thumbnail. */
        PLAYER_BUTTONS(Settings.GLASS_PLAYER_CONTROLS_PLAYER_BUTTONS, Settings.LIQUID_GLASS_PLAYER_BUTTONS),
        MINIPLAYER_BUTTONS(Settings.GLASS_PLAYER_CONTROLS_MINIPLAYER_BUTTONS, Settings.LIQUID_GLASS_MINIPLAYER_BUTTONS),
        QUICK_ACTIONS(Settings.GLASS_PLAYER_CONTROLS_QUICK_ACTIONS, Settings.LIQUID_GLASS_QUICK_ACTIONS),
        SKIP_BUTTONS(Settings.GLASS_PLAYER_CONTROLS_SKIP_BUTTONS, Settings.LIQUID_GLASS_SKIP_BUTTONS),
        SWIPE_OVERLAY(Settings.GLASS_PLAYER_CONTROLS_SWIPE_OVERLAY, Settings.LIQUID_GLASS_SWIPE_OVERLAY),
        HEATMAP(Settings.GLASS_PLAYER_CONTROLS_HEATMAP, Settings.LIQUID_GLASS_HEATMAP);

        private static final Surface[] SURFACES = values();

        private final BooleanSetting glass;
        private final BooleanSetting liquidGlass;

        Surface(BooleanSetting glass, BooleanSetting liquidGlass) {
            this.glass = glass;
            this.liquidGlass = liquidGlass;
        }

        /**
         * @return If the glass is drawn here, blurred or as liquid glass.
         */
        @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.S)
        public boolean isGlass() {
            return ENABLED && glass.get();
        }

        /**
         * @return If the glass drawn here is liquid glass.
         */
        private boolean isLiquidGlass() {
            return LiquidGlassSettings.isActive(liquidGlass);
        }
    }

    /** The tint of the glass that is the custom color. */
    public static final String TINT_CUSTOM = ColorListPreference.CUSTOM_COLOR;
    /** The tint of the glass that is the colors of the video. */
    public static final String TINT_AMBIENT = "ambient";

    private static final float BLUR_RADIUS_DP = 12;
    /**
     * If the window blur does not come back once it was drawn faded. HyperOS reports the blur as on and creates it,
     * but blurs only behind the buttons that were never faded, so the glass looks other each time the controls show.
     */
    private static final boolean WINDOW_BLUR_LOST_AFTER_FADE = "Xiaomi".equalsIgnoreCase(Build.MANUFACTURER);

    /** How many layouts above a control are searched for the video, as the controls are deep in the player. */
    private static final int MAX_VIDEO_ANCESTORS = 14;
    /** How much the sides of a circle can differ, as when it is inset by an odd number of pixels. */
    private static final int MAX_CIRCLE_SIDES_DIFFERENCE_PX = 2;

    private GlassPlayerControlsPatch() {
    }

    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * @return The background drawn as glass, or the background itself if the glass is off, or if it already
     *         is glass.
     */
    public static Drawable toGlass(Drawable background, Surface surface) {
        if (!surface.isGlass() || background instanceof GlassBackground) {
            return background;
        }
        return new GlassBackground(background, surface, true, false, null);
    }

    /**
     * @param behind What is behind the background, if it's not in the player, such as in a popup: a view of the
     *               player whose video is behind it, or an image view whose image is.
     * @return The background drawn as glass, or the background itself if the glass is off.
     */
    public static Drawable toGlass(Drawable background, Surface surface, Supplier<View> behind) {
        return surface.isGlass() ? new GlassBackground(background, surface, true, false, behind) : background;
    }

    /**
     * Draws the background of a button of the miniplayer as liquid glass, also if the app sets it later.
     * The background is drawn as before while the liquid glass of the buttons is off, or if their glass
     * is turned off.
     *
     * @param replaced If the liquid glass is drawn without the background, except while the button is pressed.
     */
    public static void setLiquidGlass(View button, boolean replaced) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !LiquidGlassSettings.isPatchIncluded()
                || !isPatchIncluded() || !Settings.GLASS_PLAYER_CONTROL_BUTTONS.get()
                || !Surface.MINIPLAYER_BUTTONS.glass.get()) {
            return;
        }
        ViewTreeObserver.OnPreDrawListener listener = () -> {
            Drawable background = button.getBackground();
            if (background != null && !(background instanceof GlassBackground)
                    && Surface.MINIPLAYER_BUTTONS.isLiquidGlass()) {
                // The padding of the background replaces the one of the button, which sets the size of its icon.
                final int left = button.getPaddingLeft();
                final int top = button.getPaddingTop();
                final int right = button.getPaddingRight();
                final int bottom = button.getPaddingBottom();
                button.setBackground(new GlassBackground(background, Surface.MINIPLAYER_BUTTONS, false, replaced, null));
                button.setPadding(left, top, right, bottom);
            }
            return true;
        };
        WindowListeners.addWhileAttached(button,
                observer -> observer.addOnPreDrawListener(listener),
                observer -> observer.removeOnPreDrawListener(listener));
    }

    /**
     * @return If the copy of the video, which every glass over the player shares, can be drawn as liquid glass.
     */
    private static boolean isLiquidGlassDrawnWithCopy() {
        if (LiquidGlassEngine.SUPPORTED) {
            for (Surface surface : Surface.SURFACES) {
                if (surface.isLiquidGlass()) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * @return The background of the app the glass is drawn over, or the background itself if it is not glass.
     */
    public static Drawable withoutGlass(Drawable background) {
        return background instanceof GlassBackground glass ? glass.getDrawable() : background;
    }

    /**
     * @return The shape a background of the app is drawn in, such as the circle inside its ripple.
     */
    @Nullable
    public static GradientDrawable findShape(@Nullable Drawable drawable) {
        if (drawable instanceof GradientDrawable gradient) {
            return gradient;
        }
        if (drawable instanceof LayerDrawable layers) {
            for (int i = 0, count = layers.getNumberOfLayers(); i < count; i++) {
                // The mask of a ripple is not drawn.
                if (layers.getId(i) == android.R.id.mask) {
                    continue;
                }
                GradientDrawable gradient = findShape(layers.getDrawable(i));
                if (gradient != null) {
                    return gradient;
                }
            }
        } else if (drawable instanceof DrawableWrapper wrapper) {
            // The bottom buttons have the circle in an inset.
            return findShape(wrapper.getDrawable());
        }
        return null;
    }

    /**
     * Injection point.
     *
     * @param container The container of the quick actions of the fullscreen player, such as the like and the
     *                  share buttons, and the more videos button.
     */
    public static void onQuickActionsContainer(ViewGroup container) {
        try {
            if (!Surface.QUICK_ACTIONS.isGlass() || container.getBackground() instanceof QuickActionsGlass) {
                return;
            }
            container.setBackground(new QuickActionsGlass(container.getBackground()));
        } catch (Exception ex) {
            Logger.printException(() -> "onQuickActionsContainer failure", ex);
        }
    }

    /**
     * The views that show a thumbnail over the video, such as the ones of each player.
     */
    private static final Set<ImageView> videoCovers = Collections.newSetFromMap(new WeakHashMap<>());
    /**
     * Next to the thumbnail of the next video in the miniplayer. 21.16+ can show an element in it, and then hides
     * the thumbnail.
     */
    private static final int MINIPLAYER_ELEMENT_COVER_ID =
            ResourceUtils.getIdentifier(ResourceType.ID, "mini_element_renderer_container");

    /**
     * Injection point.
     *
     * @param cover The view the player shows the thumbnail with, over the video while the video has no frame,
     *              such as after the app returns from the background with the video paused, or the view the
     *              miniplayer shows the thumbnail of the next video with, over the last frame of the ended video.
     */
    public static void onVideoCoverCreated(ImageView cover) {
        if (Settings.GLASS_PLAYER_CONTROL_BUTTONS.get()) {
            videoCovers.add(cover);
        }
    }

    /**
     * @return What is shown behind the host: what covers the video, see {@link #isCover(View)}, or the video itself.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private static View findCoverOrVideo(View host, View video) {
        for (ImageView thumbnail : videoCovers) {
            View cover = thumbnail;
            if (thumbnail.getVisibility() != View.VISIBLE && MINIPLAYER_ELEMENT_COVER_ID != 0
                    && thumbnail.getParent() instanceof ViewGroup layout
                    && layout.findViewById(MINIPLAYER_ELEMENT_COVER_ID) instanceof ViewGroup element
                    && element.getChildCount() > 0) {
                cover = element;
            }
            if (!cover.isShown() || cover.getWidth() == 0 || cover.getHeight() == 0
                    || getShownAlpha(255, cover, null) == 0
                    // Without the thumbnail, the video can be seen through the view.
                    || (cover == thumbnail && thumbnail.getDrawable() == null
                    && !(cover.getBackground() instanceof ColorDrawable color && color.getAlpha() == 255))) {
                continue;
            }
            // The closest layout that holds the host and the video is of the player, as another player has its own cover.
            ViewParent player = host.getParent();
            while (player != null && !isInside(video, player)) {
                player = player.getParent();
            }
            if (player != null && isInside(cover, player)) {
                return cover;
            }
        }
        // The app covers the last frame of a video with a black view next to it, until the next video has a frame.
        if (video.getParent() instanceof ViewGroup layout) {
            for (int i = layout.indexOfChild(video) + 1, count = layout.getChildCount(); i < count; i++) {
                View view = layout.getChildAt(i);
                if (view.getVisibility() == View.VISIBLE && view.getAlpha() == 1
                        && view.getBackground() instanceof ColorDrawable color && color.getColor() == Color.BLACK
                        && view.getLeft() <= video.getLeft() && view.getTop() <= video.getTop()
                        && view.getRight() >= video.getRight() && view.getBottom() >= video.getBottom()) {
                    return view;
                }
            }
        }
        return video;
    }

    /**
     * @return If the view covers the video, with a thumbnail, an element or in black, and does not show the video
     *         itself.
     */
    private static boolean isCover(View video) {
        return !(video instanceof SurfaceView || video instanceof TextureView);
    }

    private static boolean isInside(View view, ViewParent layout) {
        for (ViewParent parent = view.getParent(); parent != null; parent = parent.getParent()) {
            if (parent == layout) {
                return true;
            }
        }
        return false;
    }

    /**
     * The glass of the heatmap that is being drawn, or null. Used only on the main thread.
     */
    @Nullable
    private static HeatmapGlass drawnHeatmap;

    /**
     * Injection point.
     * <p>
     * Called before the heatmap draws its shapes.
     */
    public static void onDrawHeatmap(View heatmap) {
        if (!Surface.HEATMAP.isGlass()) {
            return;
        }
        try {
            drawnHeatmap = heatmap.getBackground() instanceof HeatmapGlass glass ? glass : null;
            if (drawnHeatmap != null) {
                drawnHeatmap.startDrawing();
            } else {
                // The background cannot be changed while the view is drawn.
                heatmap.post(() -> {
                    if (!(heatmap.getBackground() instanceof HeatmapGlass)) {
                        heatmap.setBackground(new HeatmapGlass(heatmap.getBackground()));
                    }
                });
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onDrawHeatmap failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * Called in place of {@link Canvas#drawPath} for each shape of the heatmap.
     */
    public static void drawHeatmapShape(Canvas canvas, Path path, Paint paint) {
        if (Surface.HEATMAP.isGlass() && drawnHeatmap != null) {
            try {
                if (drawnHeatmap.drawShape(canvas, path, paint)) {
                    return;
                }
            } catch (Exception ex) {
                Logger.printException(() -> "drawHeatmapShape failure", ex);
            }
        }
        canvas.drawPath(path, paint);
    }

    /**
     * Injection point.
     * <p>
     * Called in place of {@link Canvas#drawRect} for the room between the heatmap and the seekbar, which the glass
     * of the heatmap covers as well.
     */
    public static void drawHeatmapBase(Canvas canvas, float left, float top, float right, float bottom, Paint paint) {
        if (!Surface.HEATMAP.isGlass() || drawnHeatmap == null || !drawnHeatmap.isDrawn()) {
            canvas.drawRect(left, top, right, bottom, paint);
        }
    }

    /**
     * @param drawn   The glass the tint is drawn on, which is drawn again as the colors of the video change,
     *                or null to only get the tint.
     * @param surface The video below the glass.
     * @return The color the glass is tinted with, as strong as the intensity of the settings, or transparent.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private static int getTint(@Nullable WatchedGlass drawn, @Nullable View surface) {
        if (!ENABLED) {
            // The tint cannot be changed in the settings.
            return Color.TRANSPARENT;
        }
        String tint = Settings.GLASS_PLAYER_CONTROL_BUTTONS_TINT.get();
        final int color;
        if (TINT_AMBIENT.equals(tint)) {
            if (!(surface instanceof SurfaceView video)) {
                return Color.TRANSPARENT;
            }
            color = drawn == null ? VideoTint.get() : VideoTint.get(drawn, video);
        } else {
            String value = TINT_CUSTOM.equals(tint) ? Settings.GLASS_PLAYER_CONTROL_BUTTONS_TINT_CUSTOM_COLOR.get() : tint;
            if (!value.startsWith("#")) {
                return Color.TRANSPARENT;
            }
            try {
                color = Color.parseColor(value);
            } catch (IllegalArgumentException ex) {
                return Color.TRANSPARENT;
            }
        }
        if (Color.alpha(color) == 0) {
            return Color.TRANSPARENT;
        }
        final int intensity = Math.max(0, Math.min(100, Settings.GLASS_PLAYER_CONTROL_BUTTONS_TINT_INTENSITY.get()));
        return Utils.withAlpha(color, Math.round(intensity * 2.55f));
    }

    /**
     * The colors of the video, copied from its surface at times while the glass is drawn with them.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private static final class VideoTint {
        private static final long SAMPLE_INTERVAL_MS = 500;
        private static final int SAMPLE_WIDTH = 16;
        private static final int SAMPLE_HEIGHT = 9;
        /** How far the color goes toward the new colors of the video each frame. */
        private static final float STEP = 0.12f;
        private static final long STEP_INTERVAL_MS = 12;

        private static final Handler handler = new Handler(Looper.getMainLooper());
        private static final Runnable sampleAgain = VideoTint::sample;
        /** The glass drawn since the colors were last copied, drawn again when they change. */
        private static final Set<WatchedGlass> drawnGlass = Collections.newSetFromMap(new WeakHashMap<>());
        private static WeakReference<SurfaceView> videoRef = new WeakReference<>(null);
        @Nullable
        private static Bitmap sample;
        private static boolean sampling;
        private static long lastSample;
        private static long lastDrawn;
        private static long lastStep;
        /** The color the glass is drawn with, which goes toward the colors of the video. */
        private static int current = Color.TRANSPARENT;
        private static int target = Color.TRANSPARENT;

        static int get() {
            return current;
        }

        static int get(WatchedGlass glass, SurfaceView video) {
            drawnGlass.add(glass);
            videoRef = new WeakReference<>(video);
            lastDrawn = SystemClock.uptimeMillis();
            if (!sampling && lastDrawn - lastSample >= SAMPLE_INTERVAL_MS) {
                sample();
            }
            return current;
        }

        /**
         * Goes toward the colors of the video. Called before each frame of the glass.
         */
        static void step() {
            final long now = SystemClock.uptimeMillis();
            if (current == target || now - lastStep < STEP_INTERVAL_MS) {
                return;
            }
            lastStep = now;
            final int blended = Color.rgb(
                    Math.round(Color.red(current) + (Color.red(target) - Color.red(current)) * STEP),
                    Math.round(Color.green(current) + (Color.green(target) - Color.green(current)) * STEP),
                    Math.round(Color.blue(current) + (Color.blue(target) - Color.blue(current)) * STEP));
            current = blended == current ? target : blended;
        }

        /**
         * Goes toward the colors of the thumbnail that covers the video.
         */
        static void setCover(Bitmap cover) {
            target = colorOf(Bitmap.createScaledBitmap(cover, SAMPLE_WIDTH, SAMPLE_HEIGHT, true));
            if (current == Color.TRANSPARENT) {
                current = target;
            }
        }

        private static void sample() {
            SurfaceView video = videoRef.get();
            // Stops once the glass is not drawn, as when the controls are hidden.
            if (sampling || video == null || !video.isAttachedToWindow()
                    || SystemClock.uptimeMillis() - lastDrawn > 2 * SAMPLE_INTERVAL_MS
                    || !video.getHolder().getSurface().isValid()) {
                return;
            }
            Bitmap bitmap = sample;
            if (bitmap == null) {
                bitmap = Bitmap.createBitmap(SAMPLE_WIDTH, SAMPLE_HEIGHT, Bitmap.Config.ARGB_8888);
                sample = bitmap;
            }
            sampling = true;
            Bitmap target = bitmap;
            // Before Android 14 the request blocks until the copy is finished.
            VideoCopy.worker.get().post(() -> {
                try {
                    if (video.getHolder().getSurface().isValid()) {
                        VideoSurfaces.requestCopy(video.getHolder().getSurface(), target, VideoTint::onSampled, handler);
                        return;
                    }
                } catch (IllegalArgumentException ex) {
                    // The surface went away during the copy.
                }
                handler.post(() -> onSampled(PixelCopy.ERROR_SOURCE_INVALID));
            });
        }

        private static void onSampled(int result) {
            sampling = false;
            lastSample = SystemClock.uptimeMillis();
            Bitmap bitmap = sample;
            if (result == PixelCopy.SUCCESS && bitmap != null) {
                final int color = colorOf(bitmap);
                if (color != target) {
                    target = color;
                    if (current == Color.TRANSPARENT) {
                        current = color;
                    }
                    for (WatchedGlass glass : drawnGlass) {
                        glass.invalidateSelf();
                    }
                    drawnGlass.clear();
                }
            }
            handler.removeCallbacks(sampleAgain);
            handler.postDelayed(sampleAgain, SAMPLE_INTERVAL_MS);
        }

        /**
         * @return The color of the video, mostly of its vivid parts, as bright as a tint shows.
         */
        private static int colorOf(Bitmap bitmap) {
            float[] hsv = new float[3];
            float red = 0, green = 0, blue = 0, total = 0;
            for (int y = 0; y < SAMPLE_HEIGHT; y++) {
                for (int x = 0; x < SAMPLE_WIDTH; x++) {
                    final int pixel = bitmap.getPixel(x, y);
                    Color.colorToHSV(pixel, hsv);
                    final float weight = 0.05f + hsv[1] * hsv[2];
                    red += Color.red(pixel) * weight;
                    green += Color.green(pixel) * weight;
                    blue += Color.blue(pixel) * weight;
                    total += weight;
                }
            }
            Color.colorToHSV(Color.rgb(Math.round(red / total), Math.round(green / total), Math.round(blue / total)), hsv);
            // A gray video is a white tint, a colored one its hue.
            if (hsv[1] > 0.1f) {
                hsv[1] = Math.max(hsv[1], 0.5f);
            }
            hsv[2] = Math.max(hsv[2], 0.8f);
            return Color.HSVToColor(hsv);
        }
    }

    /**
     * A small copy of the video, for the glass while the window blur does not show the video. The video is copied
     * again at times while glass is drawn with the copy, and a surface view is copied on a worker thread, as the
     * ambient light copies the video.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    static final class VideoCopy {
        /**
         * What is drawn with the copy.
         */
        interface User {
            /**
             * Called when the video was copied again.
             */
            void onVideoCopied();
        }

        /** The copy of the video of the player, for the player controls. */
        static final VideoCopy PLAYER = new VideoCopy(false);
        /** The copy of the video that plays in the feed, for the badges over it. */
        static final VideoCopy FEED = new VideoCopy(true);
        /** The copy of the image behind a glass that is over an image, such as the thumbnail of the seekbar preview. */
        static final VideoCopy IMAGE = new VideoCopy(false);
        /** The copy of the video behind a snackbar, which can be shown over any player and over the feed. */
        static final VideoCopy SNACKBAR = new VideoCopy(true);

        private static final long COPY_INTERVAL_MS = 66;
        /** After failed copies, such as of a video with DRM, the video is copied less often. */
        private static final long FAILED_COPY_INTERVAL_MS = 1_000;
        private static final int FAILED_COPIES_BEFORE_BACKOFF = 3;
        /** The width of the copy. The blur hides that it is small. */
        private static final int COPY_WIDTH = 160;
        /** Liquid glass is not blurred, so its copy is sharper and follows the video more closely. */
        private static final int LIQUID_GLASS_COPY_WIDTH = 720;
        private static final long LIQUID_GLASS_COPY_INTERVAL_MS = 33;
        /** What an element shows can change at any time, such as when its image is loaded. */
        private static final long ELEMENT_COPY_INTERVAL_MS = 250;
        /** Most of the video in the feed is not behind the badges. */
        private static final int FEED_COPY_WIDTH = 480;
        /** After this time without glass over the video of the feed, the same view can show another video. */
        private static final long FEED_COPY_OUTDATED_MS = 500;

        private static final Handler handler = new Handler(Looper.getMainLooper());
        /** The copy is waited for, so the thread has the priority of drawing. */
        private static final BackgroundHandler worker = new BackgroundHandler("GlassPlayerControls",
                Process.THREAD_PRIORITY_DISPLAY);
        private static final Matrix paintMatrix = new Matrix();
        private static final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);

        private final boolean feed;
        private final Runnable copyAgain = this::copy;
        private final Runnable updateGlass = this::updateDrawnGlass;
        /** The glass drawn since the last new copy, drawn again with the next one. */
        private final Set<User> drawnGlass = Collections.newSetFromMap(new WeakHashMap<>());
        private WeakReference<View> videoRef = new WeakReference<>(null);
        /** The copy the glass is drawn with. */
        @Nullable
        private Bitmap shown;
        /** The copy the video is copied to next, which the glass does not draw. */
        @Nullable
        private Bitmap next;
        /** What was copied from the thumbnail that covers the video, or null if the shown copy is of the video. */
        @Nullable
        private Cover shownCover;
        /** The thumbnail as last read from the graphics memory, which is slow, or null if it was not needed. */
        @Nullable
        private ReadableCover readableCover;
        private boolean copying;
        private int failedCopies;
        private long copyStarted;
        /** When the video can be copied again. */
        private long nextCopyTime;
        private long lastShown;

        /**
         * What the view of a thumbnail showed when it was copied. It is the same at any size of the view, such as
         * while the player is minimized, as long as the same part of the thumbnail is seen.
         *
         * @param image  The bitmap of the thumbnail, as an image view can show another one with the same drawable.
         * @param area   Where the thumbnail is on the copy.
         * @param height The height of the copy.
         * @param time   When an element was copied, in steps of {@link #ELEMENT_COPY_INTERVAL_MS}, otherwise 0.
         */
        private record Cover(@Nullable Drawable drawable, @Nullable Bitmap image, Rect area, int height, long time) {
        }

        private record ReadableCover(Bitmap hardware, @Nullable Bitmap readable) {
        }

        private VideoCopy(boolean feed) {
            this.feed = feed;
        }

        /**
         * @return The last copy of the video, or null until the video is copied.
         */
        @Nullable
        Bitmap get(User glass, View video) {
            keepCopying(glass, video);
            return shown;
        }

        /**
         * Copies the video again at times, while the glass is shown with the copy.
         */
        void keepCopying(User glass, View video) {
            drawnGlass.add(glass);
            final long now = SystemClock.uptimeMillis();
            if (videoRef.get() != video || (feed && now - lastShown > FEED_COPY_OUTDATED_MS)) {
                videoRef = new WeakReference<>(video);
                if (shownCover == null) {
                    // Not a copy of another video.
                    shown = null;
                }
                // Otherwise the thumbnail is shown until the video it covered is copied.
                failedCopies = 0;
                nextCopyTime = 0;
            }
            lastShown = now;
            if (isCover(video)) {
                copyCover(video);
                return;
            }
            if (!copying && lastShown >= nextCopyTime) {
                handler.removeCallbacks(copyAgain);
                copy();
            }
        }

        private long interval() {
            return failedCopies >= FAILED_COPIES_BEFORE_BACKOFF ? FAILED_COPY_INTERVAL_MS
                    : !feed && isLiquidGlassDrawnWithCopy() ? LIQUID_GLASS_COPY_INTERVAL_MS : COPY_INTERVAL_MS;
        }

        private int copyWidth(int width) {
            return feed ? Math.min(FEED_COPY_WIDTH, width)
                    : isLiquidGlassDrawnWithCopy() ? Math.min(LIQUID_GLASS_COPY_WIDTH, width) : COPY_WIDTH;
        }

        /**
         * Copies the thumbnail or the element that covers the video, or the black view, if it is not the copy
         * already shown.
         */
        private void copyCover(View view) {
            final int width = view.getWidth();
            final int height = view.getHeight();
            if (width <= 0 || height <= 0) {
                return;
            }
            ImageView thumbnail = view instanceof ImageView image ? image : null;
            Drawable drawable = thumbnail == null ? null : thumbnail.getDrawable();
            // Not smaller with the view, or the thumbnail is copied again in each frame while the player is minimized.
            final int copyWidth = copyWidth(Integer.MAX_VALUE);
            final int copyHeight = Math.max(1, Math.round(copyWidth * (float) height / width));
            RectF area = new RectF();
            if (drawable != null) {
                area.set(drawable.getBounds());
                thumbnail.getImageMatrix().mapRect(area);
                area.offset(view.getPaddingLeft(), view.getPaddingTop());
                final float scaleX = copyWidth / (float) width;
                final float scaleY = copyHeight / (float) height;
                area.set(area.left * scaleX, area.top * scaleY, area.right * scaleX, area.bottom * scaleY);
            }
            Rect copyArea = new Rect();
            area.round(copyArea);
            Bitmap bitmap = drawable instanceof BitmapDrawable image ? image.getBitmap() : null;
            Cover cover = new Cover(drawable, bitmap, copyArea, copyHeight,
                    view instanceof ViewGroup ? lastShown / ELEMENT_COPY_INTERVAL_MS : 0);
            if (cover.equals(shownCover)) {
                return;
            }
            Picture picture = view instanceof ViewGroup ? new Picture() : null;
            // Not the bitmap the video can still be copied to.
            Bitmap copy = picture == null
                    ? Bitmap.createBitmap(copyWidth, copyHeight, Bitmap.Config.ARGB_8888) : null;
            Canvas canvas = picture == null ? new Canvas(copy) : picture.beginRecording(copyWidth, copyHeight);
            // The app shows the thumbnail on black.
            canvas.drawColor(Color.BLACK);
            if (picture != null) {
                // The images of an element can be in the graphics memory, which only a picture can draw on a bitmap.
                canvas.scale(copyWidth / (float) width, copyHeight / (float) height);
                view.draw(canvas);
                picture.endRecording();
                copy = Bitmap.createBitmap(picture, copyWidth, copyHeight, Bitmap.Config.ARGB_8888);
                handler.removeCallbacks(updateGlass);
                handler.postDelayed(updateGlass, ELEMENT_COPY_INTERVAL_MS);
            } else if (bitmap != null && bitmap.getConfig() == Bitmap.Config.HARDWARE) {
                // Cannot be drawn on a bitmap.
                if (readableCover == null || readableCover.hardware != bitmap) {
                    readableCover = new ReadableCover(bitmap, bitmap.copy(Bitmap.Config.ARGB_8888, false));
                }
                if (readableCover.readable != null) {
                    canvas.drawBitmap(readableCover.readable, null, copyArea, new Paint(Paint.FILTER_BITMAP_FLAG));
                }
            } else if (drawable != null && !drawable.getBounds().isEmpty()) {
                Rect bounds = drawable.getBounds();
                canvas.translate(copyArea.left, copyArea.top);
                canvas.scale(copyArea.width() / (float) bounds.width(), copyArea.height() / (float) bounds.height());
                canvas.translate(-bounds.left, -bounds.top);
                drawable.draw(canvas);
            }
            shown = copy;
            shownCover = cover;
            if (this == PLAYER) {
                VideoTint.setCover(copy);
                Logger.printDebug(() -> "Player controls glass shows what covers the video");
            }
            updateDrawnGlass();
        }

        private void updateDrawnGlass() {
            for (User glass : drawnGlass) {
                glass.onVideoCopied();
            }
            drawnGlass.clear();
        }

        private void copy() {
            View video = videoRef.get();
            // Stops once the glass is not shown with the copy, such as when the controls are hidden.
            if (copying || video == null || isCover(video) || !video.isAttachedToWindow()
                    || SystemClock.uptimeMillis() - lastShown > 2 * interval()) {
                return;
            }
            final int width = video.getWidth();
            final int height = video.getHeight();
            if (width <= 0 || height <= 0) {
                return;
            }
            final int copyWidth = copyWidth(width);
            final int copyHeight = Math.max(1, Math.round(copyWidth * (float) height / width));
            Bitmap bitmap = next;
            if (bitmap == null || bitmap.getWidth() != copyWidth || bitmap.getHeight() != copyHeight) {
                bitmap = Bitmap.createBitmap(copyWidth, copyHeight, Bitmap.Config.ARGB_8888);
                next = bitmap;
            }
            copying = true;
            copyStarted = SystemClock.uptimeMillis();
            Bitmap target = bitmap;
            // Not called while the glass is drawn.
            VideoSurfaces.copy(video, target, shownCover == null ? shown : null, worker.get(),
                    (copied, same) -> onCopied(video, copied, same, target));
        }

        /**
         * @param same If the copy is the same as the copy of the video shown when it was started.
         */
        private void onCopied(View video, boolean copied, boolean same, Bitmap bitmap) {
            copying = false;
            final long now = SystemClock.uptimeMillis();
            final long copyTime = now - copyStarted;
            if (video != videoRef.get()) {
                // The thumbnail or another video is shown since the copy was started.
                nextCopyTime = now;
                return;
            }
            if (copied) {
                failedCopies = 0;
                // The glass over a still video is not drawn again.
                if (shown == null || shownCover != null || !same) {
                    next = shownCover == null ? shown : null;
                    shown = bitmap;
                    shownCover = null;
                    readableCover = null;
                    updateDrawnGlass();
                }
            } else {
                failedCopies++;
                if (shownCover != null) {
                    // The thumbnail is no longer shown.
                    shown = null;
                    shownCover = null;
                    readableCover = null;
                    updateDrawnGlass();
                }
            }
            handler.removeCallbacks(copyAgain);
            // The time the copy took is part of the interval, or the glass falls behind the video. A slow device
            // still gets a pause between the copies, as it is busy with the video.
            long delay = Math.max(interval() - copyTime, copyTime / 2);
            nextCopyTime = now + delay;
            handler.postDelayed(copyAgain, delay);
        }

        /**
         * Fills the canvas with the copy of the video. Beside the video it goes on with the colors of the edge of
         * the video, as the ambient light does, or a glass over the edge of the video is black there.
         *
         * @param videoRect Where the video is, relative to the canvas.
         */
        static void paint(Canvas canvas, Bitmap copy, RectF videoRect) {
            paintMatrix.setScale(videoRect.width() / copy.getWidth(), videoRect.height() / copy.getHeight());
            paintMatrix.postTranslate(videoRect.left, videoRect.top);
            BitmapShader shader = new BitmapShader(copy, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            shader.setLocalMatrix(paintMatrix);
            paint.setShader(shader);
            canvas.drawPaint(paint);
        }

        /**
         * Sets the rect to where the video is, relative to the host.
         */
        static void getVideoRect(View host, View video, Matrix matrix, RectF rect) {
            // Zooming the video scales a parent of the surface, and the surface keeps its size.
            matrix.reset();
            video.transformMatrixToGlobal(matrix);
            host.transformMatrixToLocal(matrix);
            rect.set(0, 0, video.getWidth(), video.getHeight());
            matrix.mapRect(rect);
        }
    }

    /**
     * Draws the copy of the video blurred within a shape of the glass, as the glass menus blur a copy of the app
     * while the system does not blur behind them, and as the glass of the thumbnail badges blurs the thumbnail.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private static final class BlurredVideoCopy {
        private final RenderNode node = new RenderNode("GlassPlayerControl");
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Rect area = new Rect();
        private float blurRadius;

        /**
         * @param video Where the video is on the canvas.
         * @param shape The shape of the glass on the canvas, which the canvas is clipped to.
         */
        void draw(Canvas canvas, Bitmap copy, RectF video, RectF shape, Path clip, int alpha, float density) {
            final float radius = BLUR_RADIUS_DP * density;
            // The blur near the edges of the shape also uses the video around it.
            final int margin = Math.round(radius * 2);
            shape.roundOut(area);
            // Only up to the edges of the video, or of the shape if it is not fully over the video, so the blur
            // fades out at the edge of the video instead of being cut off.
            area.set(Math.max(area.left - margin, Math.min(area.left, Math.round(video.left))),
                    Math.max(area.top - margin, Math.min(area.top, Math.round(video.top))),
                    Math.min(area.right + margin, Math.max(area.right, Math.round(video.right))),
                    Math.min(area.bottom + margin, Math.max(area.bottom, Math.round(video.bottom))));
            if (radius != blurRadius) {
                blurRadius = radius;
                setRenderEffect();
            }
            node.setPosition(0, 0, area.width(), area.height());
            RecordingCanvas recording = node.beginRecording(area.width(), area.height());
            try {
                recording.translate(-area.left, -area.top);
                recording.drawBitmap(copy, null, video, paint);
            } finally {
                node.endRecording();
            }
            if (GlassBackdrop.RENEW_BLUR_AFTER_RECORDING) {
                setRenderEffect();
            }

            final int saveCount = canvas.save();
            canvas.clipPath(clip);
            canvas.translate(area.left, area.top);
            node.setAlpha(alpha / 255f);
            canvas.drawRenderNode(node);
            canvas.restoreToCount(saveCount);
        }

        private void setRenderEffect() {
            // Only blurred, as the window blur.
            node.setRenderEffect(RenderEffect.createBlurEffect(blurRadius, blurRadius, Shader.TileMode.CLAMP));
        }
    }

    /**
     * The window blur behind a shape of the glass.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private static final class WindowBlur {
        @Nullable
        private Drawable blur;
        private int width;
        private int height;

        /**
         * @return If the blur was drawn, which it is not if the window blur is not available.
         */
        boolean draw(Canvas canvas, View host, RectF shape, float[] radii, int alpha) {
            final int shapeWidth = Math.round(shape.width());
            final int shapeHeight = Math.round(shape.height());
            // The window blur of One UI keeps blurring the area the blur had when it was first drawn, so the blur is
            // created again when the size changes, as for the glass menus. The new blur blurs from the next frame on,
            // which is not seen when a button changes its size, such as a skip button that shows another text.
            if (blur != null && (shapeWidth != width || shapeHeight != height)
                    && BlurRegion.isSamsungWindowBlurSupported()) {
                BlurRegion.setBlurRadius(blur, 0);
                blur = null;
            }
            if (blur == null) {
                blur = BlurRegion.create(host, BLUR_RADIUS_DP);
                if (blur == null) {
                    return false;
                }
            }
            width = shapeWidth;
            height = shapeHeight;
            BlurRegion.draw(canvas, blur, shape, radii, alpha);
            return true;
        }
    }

    @Nullable
    private static String loggedGlassMode;

    /**
     * Logs how the glass shows the video, when it changes.
     */
    private static void logGlassMode(String mode) {
        if (!Logger.isDebugEnabled() || mode.equals(loggedGlassMode)) {
            return;
        }
        loggedGlassMode = mode;
        Logger.printDebug(() -> "Player controls glass: " + mode);
    }

    /**
     * @return The alpha, faded with the view and the views it is drawn in up to the ancestor, such as while the
     *         controls fade out.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    static int getShownAlpha(int alpha, View view, @Nullable View ancestor) {
        float shown = alpha / 255f;
        while (view != null && view != ancestor && shown > 0) {
            shown *= view.getAlpha() * view.getTransitionAlpha();
            ViewParent parent = view.getParent();
            view = parent instanceof View parentView ? parentView : null;
        }
        return Math.round(shown * 255);
    }

    /**
     * A background drawn over the blurred video, and drawn again when the glass changes but the view it is the
     * background of is not drawn again. Unlike what is drawn on the canvas, the window blur is not faded with the
     * views it is drawn in.
     * <p>
     * The window blur shows the video only where it is a surface below the window, and only while the system blurs
     * behind the window, which it can stop at any time, such as with the battery saver. Otherwise the glass blurs a
     * copy of the video.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private abstract static class WatchedGlass extends DrawableWrapper implements VideoCopy.User {
        private final ViewTreeObserver.OnPreDrawListener watcher = () -> {
            onPreDraw();
            return true;
        };
        @Nullable
        private ViewTreeObserver watchedObserver;
        private WeakReference<View> surfaceRef = new WeakReference<>(null);
        /** The video or the thumbnail over it, when the glass was last drawn. */
        private WeakReference<View> drawnVideoRef = new WeakReference<>(null);
        /** Where the video is, relative to the host. Updated while the glass is drawn with the copy of the video. */
        final RectF videoRect = new RectF();
        private final RectF newVideoRect = new RectF();
        private final Matrix videoMatrix = new Matrix();
        /** The tint the glass was last drawn with. */
        private int drawnTint;
        /** If the system blurred behind the window when the glass was last drawn. */
        private boolean drawnWindowBlurEnabled;
        /** If the glass was last drawn with the copy of the video, which is then copied again while it is shown. */
        private boolean drawnWithCopy;
        /** If the glass was last not drawn, as it was not over the video. */
        private boolean drawnBesideVideo;
        /** See {@link #toGlass(Drawable, Surface, Supplier)}, or null if the glass is in the player. */
        @Nullable
        final Supplier<View> behind;

        WatchedGlass(@Nullable Drawable background) {
            this(background, null);
        }

        WatchedGlass(@Nullable Drawable background, @Nullable Supplier<View> behind) {
            super(background);
            this.behind = behind;
        }

        /**
         * @return If the glass would be drawn other than it was last drawn. Called before each frame, once the glass
         *         is drawn.
         */
        abstract boolean hasChanged(View host);

        @Override
        public final void onVideoCopied() {
            invalidateSelf();
        }

        final void watch(View host) {
            ViewTreeObserver observer = watchedObserver;
            if (observer != null && observer.isAlive()) {
                return;
            }
            observer = host.getViewTreeObserver();
            observer.addOnPreDrawListener(watcher);
            watchedObserver = observer;
        }

        private void onPreDraw() {
            try {
                View host = getCallback() instanceof View view ? view : null;
                if (host == null || !host.isAttachedToWindow() || host.getBackground() != this) {
                    ViewTreeObserver observer = watchedObserver;
                    if (observer != null && observer.isAlive()) {
                        observer.removeOnPreDrawListener(watcher);
                    }
                    watchedObserver = null;
                    return;
                }
                VideoTint.step();
                View surface = surfaceRef.get();
                View player = behind == null ? host : behind.get();
                View video = surface == null || player == null ? null : findCoverOrVideo(player, surface);
                final boolean videoChanged = video != null && video != drawnVideoRef.get();
                if (videoChanged) {
                    // Once, even if the glass is then not drawn.
                    drawnVideoRef = new WeakReference<>(video);
                }
                final int tint = getTint(null, surface);
                final boolean tintChanged = tint != drawnTint;
                // Once, even if the glass is then not drawn.
                drawnTint = tint;
                final boolean windowBlurChanged = BlurRegion.isWindowBlurEnabled(host) != drawnWindowBlurEnabled;
                boolean videoMoved = false;
                if (drawnWithCopy && video != null && host.isShown() && getShownAlpha(255, host, null) > 0) {
                    // The video changes while the controls are shown, but they are not drawn again.
                    copyOf(surface).keepCopying(this, video);
                    videoMoved = updateVideoRect(host, video);
                } else if (drawnBesideVideo && video != null) {
                    // The video can move below the glass, such as when it is zoomed.
                    videoMoved = updateVideoRect(host, video);
                }
                if (hasChanged(host) || tintChanged || windowBlurChanged || videoMoved || videoChanged) {
                    invalidateSelf();
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onPreDraw failure", ex);
            }
        }

        /**
         * @return The view the video below the glass is drawn on, or what covers it, or null if not found.
         */
        @Nullable
        final View findVideo(View host) {
            View surface = surfaceRef.get();
            View player = behind == null ? host : behind.get();
            if (player == null) {
                return null;
            }
            if (surface == null || !surface.isAttachedToWindow() || !surface.isShown() || surface.getAlpha() == 0) {
                // Without a view behind the glass, the player is the button itself, which can be an image view.
                surface = behind != null && player instanceof ImageView ? player
                        : VideoSurfaces.findVideoSurface(player, MAX_VIDEO_ANCESTORS);
                surfaceRef = new WeakReference<>(surface);
            }
            if (surface == null) {
                logGlassMode("no video found");
                return null;
            }
            View video = findCoverOrVideo(player, surface);
            if (video != drawnVideoRef.get()) {
                drawnVideoRef = new WeakReference<>(video);
            }
            return video;
        }

        /**
         * @return If the window blur shows the video: the video is a surface below the window, and the system blurs
         *         behind the window, also while the controls fade.
         */
        final boolean showsWindowBlur(View host, View video) {
            final boolean enabled = BlurRegion.isWindowBlurEnabled(host);
            drawnWindowBlurEnabled = enabled;
            BlurRegion.logBlurEnabled(host.getContext(), enabled);
            // The window blur belongs to the window it was created for, and a popup has another one each time it's shown.
            return enabled && !WINDOW_BLUR_LOST_AFTER_FADE && behind == null && video instanceof SurfaceView;
        }

        /**
         * @return If no part of the shape is over the video. The window blur is black there, and would hide what the
         *         app draws beside the video, such as the ambient light.
         */
        final boolean isBesideVideo(View host, View video, RectF shape) {
            updateVideoRect(host, video);
            drawnBesideVideo = !RectF.intersects(videoRect, shape);
            if (drawnBesideVideo) {
                drawnWithCopy = false;
            }
            return drawnBesideVideo;
        }

        /**
         * Remembers how the glass was drawn, which is logged when it changes.
         *
         * @param windowBlur If the glass was drawn with the window blur, otherwise with the copy of the video.
         */
        final void onDrawn(View video, boolean windowBlur) {
            drawnWithCopy = !windowBlur;
            logGlassMode(windowBlur ? "window blur"
                    : !drawnWindowBlurEnabled ? "blurred copy of the video, the window blur is off"
                    : isCover(video) ? "blurred copy of what covers the video"
                    : video instanceof SurfaceView ? "blurred copy of the video, the window blur is not available"
                    : "blurred copy of the video, the video is drawn by the window");
        }

        /**
         * @return The copy of the video, or null until it is copied.
         */
        @Nullable
        final Bitmap videoCopy(View video) {
            drawnWithCopy = true;
            return copyOf(surfaceRef.get()).get(this, video);
        }

        /**
         * @param surface The surface of the video, or the image view that is behind the glass.
         */
        private static VideoCopy copyOf(@Nullable View surface) {
            return surface instanceof ImageView ? VideoCopy.IMAGE : VideoCopy.PLAYER;
        }

        /**
         * Draws the copy of the video as liquid glass within a shape.
         *
         * @param key The shape, which keeps its own glass.
         * @return If the glass was drawn, which it is not until the video is copied, before Android 13 and beside
         *         the video.
         */
        final boolean drawLiquidGlass(Canvas canvas, View host, View video, Object key, RectF shape, float[] radii,
                                      int alpha) {
            if (!LiquidGlassEngine.SUPPORTED) {
                return false;
            }
            updateVideoRect(host, video);
            if (!RectF.intersects(videoRect, shape)) {
                return false;
            }
            Bitmap copy = videoCopy(video);
            if (copy == null || !LiquidGlassBadges.drawButton(key, canvas, shape, radii, tint(), alpha,
                    host.getResources().getDisplayMetrics().density,
                    backdrop -> VideoCopy.paint(backdrop, copy, videoRect))) {
                return false;
            }
            drawnWindowBlurEnabled = BlurRegion.isWindowBlurEnabled(host);
            logGlassMode("liquid glass");
            return true;
        }

        /**
         * @return If the video is elsewhere below the host than before, such as after it was zoomed.
         */
        final boolean updateVideoRect(View host, View video) {
            VideoCopy.getVideoRect(host, video, videoMatrix, newVideoRect);
            if (newVideoRect.equals(videoRect)) {
                return false;
            }
            videoRect.set(newVideoRect);
            return true;
        }

        /**
         * @return The tint to draw the glass with, once it can be drawn.
         */
        final int tint() {
            final int tint = getTint(this, surfaceRef.get());
            drawnTint = tint;
            return tint;
        }
    }

    /**
     * A background of the app, drawn over the blurred video.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private static final class GlassBackground extends WatchedGlass {
        private final GlassFinish finish = new GlassFinish(Settings.GLASS_PLAYER_CONTROL_BUTTONS_EDGE.get());
        private final Path path = new Path();
        private final RectF shape = new RectF();
        /** The corner radii of the shape, as of {@link Path#addRoundRect(RectF, float[], Path.Direction)}. */
        private final float[] radii = new float[8];
        /** What the background belongs to. */
        private final Surface surface;
        /** If the background is blurred while it is not drawn as liquid glass. */
        private final boolean blur;
        /**
         * If the liquid glass is drawn without the background, such as the dark circles of the miniplayer, which
         * would hide the glass and which the app fades out after some seconds. While the button is pressed the
         * background is drawn as well, as the touch feedback.
         */
        private final boolean replaced;
        @Nullable
        private GlassState state;
        /** The window blur behind the shape, created when the background is first drawn with it. */
        @Nullable
        private WindowBlur windowBlur;
        /** The copy of the video blurred within the shape, created when the background is first drawn with it. */
        @Nullable
        private BlurredVideoCopy blurredCopy;
        /** How opaque the window blur was last drawn. */
        private int blurAlpha = -1;
        /** The alpha the blur was last invalidated for, so a view that is not drawn is not invalidated again. */
        private int invalidatedAlpha = -1;

        GlassBackground(Drawable background, Surface surface, boolean blur, boolean replaced,
                        @Nullable Supplier<View> behind) {
            super(background, behind);
            this.surface = surface;
            this.blur = blur;
            this.replaced = replaced;
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            View host = getCallback() instanceof View view ? view : null;
            final boolean liquid = surface.isLiquidGlass();
            final boolean shaped = (liquid || blur) && host != null && canvas.isHardwareAccelerated() && setShape();
            if (shaped && liquid) {
                View video = findVideo(host);
                if (video != null && drawLiquidGlass(canvas, host, video, this, shape, radii, getAlpha())) {
                    // Drawn on the canvas of the view and not on the glass, as the ripple of a pressed button
                    // can be animated only on a view, and crashes the app if it's drawn on a node of its own.
                    if (!replaced || host.isPressed()) {
                        super.draw(canvas);
                    }
                    blurAlpha = getShownAlpha(getAlpha(), host, null);
                    invalidatedAlpha = blurAlpha;
                    watch(host);
                    return;
                }
            }
            final boolean glass = shaped && drawBlur(canvas, host);

            super.draw(canvas);

            if (shaped && liquid) {
                LiquidGlassBadges.drawButtonFinish(canvas, shape, radii[0], tint(), getAlpha(),
                        host.getResources().getDisplayMetrics().density);
            } else if (glass) {
                finish.drawClipped(canvas, path, shape, getAlpha(), host.getResources().getDisplayMetrics().density,
                        tint());
            }
        }

        /**
         * Draws the video blurred within the shape.
         *
         * @return If the blur was drawn.
         */
        private boolean drawBlur(Canvas canvas, View host) {
            View video = findVideo(host);
            if (video == null) {
                return false;
            }
            blurAlpha = getShownAlpha(getAlpha(), host, null);
            invalidatedAlpha = blurAlpha;
            final boolean showsWindowBlur = showsWindowBlur(host, video);
            if (isBesideVideo(host, video, shape)) {
                watch(host);
                return false;
            }
            final boolean drawn;
            if (showsWindowBlur && drawWindowBlur(canvas, host)) {
                onDrawn(video, true);
                drawn = true;
            } else {
                onDrawn(video, false);
                drawn = drawVideoCopy(canvas, host, video);
            }
            if (drawn) {
                watch(host);
            }
            return drawn;
        }

        private boolean drawWindowBlur(Canvas canvas, View host) {
            WindowBlur blur = windowBlur;
            if (blur == null) {
                blur = new WindowBlur();
                windowBlur = blur;
            }
            return blur.draw(canvas, host, shape, radii, blurAlpha);
        }

        private boolean drawVideoCopy(Canvas canvas, View host, View video) {
            Bitmap copy = videoCopy(video);
            if (copy == null) {
                return false;
            }
            BlurredVideoCopy blurred = blurredCopy;
            if (blurred == null) {
                blurred = new BlurredVideoCopy();
                blurredCopy = blurred;
            }
            updateVideoRect(host, video);
            // The canvas is faded with the views the background is drawn in.
            blurred.draw(canvas, copy, videoRect, shape, path, getAlpha(),
                    host.getResources().getDisplayMetrics().density);
            return true;
        }

        @Override
        boolean hasChanged(View host) {
            final int alpha = getShownAlpha(getAlpha(), host, null);
            if (alpha != blurAlpha && alpha != invalidatedAlpha) {
                invalidatedAlpha = alpha;
                return true;
            }
            return false;
        }

        /**
         * Sets the shape of the glass to the shape the app background is drawn in.
         *
         * @return If the shape is one the window blur can be drawn in.
         */
        private boolean setShape() {
            GradientDrawable gradient = findShape(getDrawable());
            if (gradient == null) {
                return false;
            }
            Rect bounds = gradient.getBounds();
            if (bounds.isEmpty()) {
                return false;
            }
            shape.set(bounds);
            // As the app background, the corners are at most half as large as the shape.
            final float maxRadius = Math.min(shape.width(), shape.height()) / 2;
            switch (gradient.getShape()) {
                case GradientDrawable.OVAL -> {
                    // The window blur has rounded corners, so the oval must be a circle.
                    if (Math.abs(bounds.width() - bounds.height()) > MAX_CIRCLE_SIDES_DIFFERENCE_PX) {
                        return false;
                    }
                    Arrays.fill(radii, maxRadius);
                }
                case GradientDrawable.RECTANGLE -> {
                    float[] corners = gradient.getCornerRadii();
                    if (corners != null) {
                        for (int i = 0; i < radii.length; i++) {
                            radii[i] = Math.min(corners[i], maxRadius);
                        }
                    } else {
                        Arrays.fill(radii, Math.min(gradient.getCornerRadius(), maxRadius));
                    }
                }
                default -> {
                    return false;
                }
            }
            path.reset();
            path.addRoundRect(shape, radii, Path.Direction.CW);
            return true;
        }

        /**
         * The bottom overlay buttons copy the background of the fullscreen button with its state,
         * and the opacity of the settings is applied once to each background, as its state is kept.
         */
        @Nullable
        @Override
        public ConstantState getConstantState() {
            Drawable background = getDrawable();
            ConstantState backgroundState = background == null ? null : background.getConstantState();
            if (backgroundState == null) {
                return null;
            }
            if (state == null || state.background != backgroundState) {
                state = new GlassState(backgroundState, surface, blur, replaced, behind);
            }
            return state;
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private static final class GlassState extends Drawable.ConstantState {
        private final Drawable.ConstantState background;
        private final Surface surface;
        private final boolean blur;
        private final boolean replaced;
        @Nullable
        private final Supplier<View> behind;

        GlassState(Drawable.ConstantState background, Surface surface, boolean blur, boolean replaced,
                   @Nullable Supplier<View> behind) {
            this.background = background;
            this.surface = surface;
            this.blur = blur;
            this.replaced = replaced;
            this.behind = behind;
        }

        @NonNull
        @Override
        public Drawable newDrawable() {
            return new GlassBackground(background.newDrawable(), surface, blur, replaced, behind);
        }

        @NonNull
        @Override
        public Drawable newDrawable(@Nullable Resources res) {
            return new GlassBackground(background.newDrawable(res), surface, blur, replaced, behind);
        }

        @Override
        public int getChangingConfigurations() {
            return background.getChangingConfigurations();
        }
    }

    /**
     * A pill of the quick actions, in the coordinates of their container.
     *
     * @param blurAlpha   How opaque the window blur is drawn, faded with every view the pill is drawn in.
     * @param finishAlpha How opaque the sheen and the rim are drawn, faded with the views between the pill and
     *                    the container, as the canvas of the container is faded with the views above it.
     */
    private record Pill(RectF shape, int blurAlpha, int finishAlpha) {
    }

    /**
     * The background of the container of the quick actions, which draws the glass below their pills.
     * <p>
     * Litho draws the pills as the backgrounds of the buttons, and reuses its hosts, so the glass is drawn by the
     * container of the host. The pills are found as the drawables Litho mounts on the host that contain its buttons.
     * Their radius has no public method, so they are drawn fully round, as the app draws them.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private static final class QuickActionsGlass extends WatchedGlass {
        private final GlassFinish finish = new GlassFinish(Settings.GLASS_PLAYER_CONTROL_BUTTONS_EDGE.get());
        private final Path path = new Path();
        private final float[] radii = new float[8];
        /** The window blurs behind the pills, in the order of the pills. */
        private final List<WindowBlur> windowBlurs = new ArrayList<>();
        /** The copies of the video blurred within the pills, in the order of the pills. */
        private final List<BlurredVideoCopy> blurredCopies = new ArrayList<>();
        /** What keeps the liquid glass of each pill, in the order of the pills. */
        private final List<Object> liquidGlassKeys = new ArrayList<>();
        private List<Pill> drawnPills = Collections.emptyList();
        /** The pills the glass was last invalidated for, so a view that is not drawn is not invalidated again. */
        private List<Pill> invalidatedPills = Collections.emptyList();

        QuickActionsGlass(@Nullable Drawable background) {
            super(background);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            super.draw(canvas);

            if (!(getCallback() instanceof ViewGroup container)) {
                return;
            }
            final boolean liquid = Surface.QUICK_ACTIONS.isLiquidGlass();
            View video = canvas.isHardwareAccelerated() ? findVideo(container) : null;
            List<Pill> pills = video != null ? findPills(container) : Collections.emptyList();
            drawnPills = pills;
            invalidatedPills = pills;
            if (video == null || pills.isEmpty()) {
                return;
            }
            final boolean windowBlur = showsWindowBlur(container, video);
            final float density = container.getResources().getDisplayMetrics().density;
            final int tint = tint();
            boolean drawn = false;
            for (int i = 0, count = pills.size(); i < count; i++) {
                Pill pill = pills.get(i);
                Arrays.fill(radii, Math.min(pill.shape.width(), pill.shape.height()) / 2);
                path.reset();
                path.addRoundRect(pill.shape, radii, Path.Direction.CW);
                if (liquid) {
                    if (i == liquidGlassKeys.size()) {
                        liquidGlassKeys.add(new Object());
                    }
                    if (drawLiquidGlass(canvas, container, video, liquidGlassKeys.get(i), pill.shape, radii,
                            pill.finishAlpha)) {
                        drawn = true;
                        continue;
                    }
                }
                if (drawBlur(canvas, container, video, windowBlur, i, pill)) {
                    if (liquid) {
                        LiquidGlassBadges.drawButtonFinish(canvas, pill.shape, radii[0], tint, pill.finishAlpha,
                                density);
                        drawn = true;
                        continue;
                    }
                    finish.drawClipped(canvas, path, pill.shape, pill.finishAlpha, density, tint);
                    drawn = true;
                }
            }
            if (drawn) {
                watch(container);
            }
        }

        /**
         * Draws the video blurred within the pill.
         *
         * @param index The index of the pill.
         * @return If the blur was drawn.
         */
        private boolean drawBlur(Canvas canvas, ViewGroup container, View video, boolean windowBlur,
                                 int index, Pill pill) {
            if (windowBlur) {
                // The pills before this one can be drawn as liquid glass, which adds nothing to the lists.
                while (index >= windowBlurs.size()) {
                    windowBlurs.add(new WindowBlur());
                }
                if (windowBlurs.get(index).draw(canvas, container, pill.shape, radii, pill.blurAlpha)) {
                    onDrawn(video, true);
                    return true;
                }
            }
            onDrawn(video, false);
            Bitmap copy = videoCopy(video);
            if (copy == null) {
                return false;
            }
            while (index >= blurredCopies.size()) {
                blurredCopies.add(new BlurredVideoCopy());
            }
            updateVideoRect(container, video);
            // The canvas of the container is faded with the views above it.
            blurredCopies.get(index).draw(canvas, copy, videoRect, pill.shape, path, pill.finishAlpha,
                    container.getResources().getDisplayMetrics().density);
            return true;
        }

        @Override
        boolean hasChanged(View host) {
            if (!host.isShown() || !(host instanceof ViewGroup container)) {
                return false;
            }
            List<Pill> pills = findPills(container);
            if (!pills.equals(drawnPills) && !pills.equals(invalidatedPills)) {
                invalidatedPills = pills;
                return true;
            }
            return false;
        }

        private static List<Pill> findPills(ViewGroup container) {
            List<Pill> pills = new ArrayList<>();
            for (int i = 0, count = container.getChildCount(); i < count; i++) {
                if (!(container.getChildAt(i) instanceof ViewGroup host)
                        || !(host instanceof LithoHostsPatch.LithoHostInterface)
                        || host.getVisibility() != View.VISIBLE) {
                    continue;
                }
                for (Drawable drawable : LithoMountedDrawables.find(host)) {
                    Rect bounds = drawable.getBounds();
                    if (!drawable.isVisible() || bounds.isEmpty() || !containsButton(host, bounds)) {
                        continue;
                    }
                    RectF shape = new RectF(bounds);
                    shape.offset(host.getLeft() + host.getTranslationX() - container.getScrollX(),
                            host.getTop() + host.getTranslationY() - container.getScrollY());
                    final int alpha = drawable.getAlpha();
                    pills.add(new Pill(shape, getShownAlpha(alpha, host, null),
                            getShownAlpha(alpha, host, container)));
                }
            }
            return pills;
        }

        /**
         * @return If a button of the host is inside the bounds, as a pill is drawn below its buttons.
         */
        private static boolean containsButton(ViewGroup host, Rect bounds) {
            for (int i = 0, count = host.getChildCount(); i < count; i++) {
                View child = host.getChildAt(i);
                if (child.getVisibility() == View.VISIBLE
                        && bounds.contains(child.getLeft(), child.getTop(), child.getRight(), child.getBottom())) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * The background of the heatmap shown above the seekbar, which draws the glass below its shapes.
     * <p>
     * The heatmap has one shape, or one for each chapter. The window blur has rounded corners, so the shapes are
     * always drawn with the copy of the video.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private static final class HeatmapGlass extends WatchedGlass {
        /** How much of the color of the app is drawn over the glass, which would hide it. */
        private static final float COLOR_SHARE = 0.5f;

        private final GlassFinish finish = new GlassFinish(Settings.GLASS_PLAYER_CONTROL_BUTTONS_EDGE.get());
        private final RectF shape = new RectF();
        private final Rect clip = new Rect();
        private final Path glassPath = new Path();
        private final Paint colorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        /** The copies of the video blurred within the shapes, in the order of the shapes. */
        private final List<BlurredVideoCopy> blurredCopies = new ArrayList<>();
        /** The liquid glass of the shapes, in the order of the shapes. Empty before Android 13. */
        private final List<LiquidGlassHeatmap> liquidGlass = new ArrayList<>();
        private int drawnShapes;
        /** Where the last shape ends. */
        private float drawnRight;

        HeatmapGlass(@Nullable Drawable background) {
            super(background);
        }

        void startDrawing() {
            drawnShapes = 0;
            drawnRight = Float.NEGATIVE_INFINITY;
        }

        /**
         * @return If a shape was drawn as glass since the heatmap started to draw.
         */
        boolean isDrawn() {
            return drawnShapes > 0;
        }

        /**
         * @return If the shape was drawn as glass. If not, the app draws it.
         */
        boolean drawShape(Canvas canvas, Path path, Paint paint) {
            if (!(getCallback() instanceof View host) || !canvas.isHardwareAccelerated()) {
                return false;
            }
            path.computeBounds(shape, true);
            // The app can also draw the whole heatmap for each chapter, clipped to the chapter.
            if (!canvas.getClipBounds(clip)
                    || !shape.intersect(clip.left, clip.top, clip.right, clip.bottom)) {
                return false;
            }
            // The shapes are drawn from the start to the end. A shape over the last one is not glass, such as the
            // line at the playback position.
            if (shape.left < drawnRight) {
                return false;
            }
            View video = findVideo(host);
            if (video == null || isBesideVideo(host, video, shape)) {
                return false;
            }
            drawnRight = shape.right;
            glassPath.reset();
            // The shape of the whole heatmap ends above the seekbar. The shapes of the chapters go down to it, or end
            // above it while the chapter is raised.
            if (shape.width() >= host.getWidth() && shape.bottom < host.getHeight()) {
                glassPath.addRect(shape.left, shape.bottom - 1, shape.right, host.getHeight(), Path.Direction.CW);
                shape.bottom = host.getHeight();
            }
            // One outline, as the rim would also be drawn where the parts of the shape touch.
            glassPath.op(path, Path.Op.UNION);
            // Not drawn, but the glass is drawn again when the window blur is turned on or off.
            showsWindowBlur(host, video);
            watch(host);
            Bitmap copy = videoCopy(video);
            if (copy == null) {
                return false;
            }

            final int index = drawnShapes++;
            final float density = host.getResources().getDisplayMetrics().density;
            colorPaint.setColor(paint.getColor());
            colorPaint.setAlpha(Math.round(paint.getAlpha() * COLOR_SHARE));
            if (Surface.HEATMAP.isLiquidGlass() && LiquidGlassEngine.SUPPORTED) {
                while (index >= liquidGlass.size()) {
                    liquidGlass.add(new LiquidGlassHeatmap());
                }
                if (liquidGlass.get(index).draw(canvas, glassPath, shape, tint(), density,
                        backdrop -> VideoCopy.paint(backdrop, copy, videoRect))) {
                    canvas.drawPath(glassPath, colorPaint);
                    return true;
                }
            }
            while (index >= blurredCopies.size()) {
                blurredCopies.add(new BlurredVideoCopy());
            }
            blurredCopies.get(index).draw(canvas, copy, videoRect, shape, glassPath, 255, density);
            canvas.drawPath(glassPath, colorPaint);
            finish.drawClipped(canvas, glassPath, shape, 255, density, tint());
            return true;
        }

        @Override
        boolean hasChanged(View host) {
            return false;
        }
    }
}
