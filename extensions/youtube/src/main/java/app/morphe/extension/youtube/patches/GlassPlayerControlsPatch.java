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
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableWrapper;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;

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

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.patches.ElementHostsPatch;
import app.morphe.extension.shared.patches.glassmenus.BlurRegion;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.GlassFinish;
import app.morphe.extension.youtube.shared.LithoMountedDrawables;
import app.morphe.extension.youtube.shared.VideoSurfaces;

/**
 * Draws the dark backgrounds of the player control buttons, of the video time and of the quick actions of the
 * fullscreen player as frosted glass.
 * <p>
 * The video is a surface below the window, so it is blurred within each background by the window blur
 * ({@link BlurRegion}). The background of the app is drawn over the blur as its tint, which keeps its ripple and
 * the opacity of the settings, and the sheen and the rim of the glass are drawn over it. If the window blur is off,
 * or the video is drawn by the window itself, only the background of the app is drawn.
 */
@SuppressWarnings("unused")
public final class GlassPlayerControlsPatch {

    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.S)
    public static final boolean ENABLED = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            && isPatchIncluded()
            && Settings.GLASS_PLAYER_CONTROL_BUTTONS.get()
            && !Settings.HIDE_PLAYER_CONTROL_BUTTONS_BACKGROUND.get();

    /** The tint of the glass that is the custom color. */
    public static final String TINT_CUSTOM = "custom";
    /** The tint of the glass that is the colors of the video. */
    public static final String TINT_AMBIENT = "ambient";

    private static final float BLUR_RADIUS_DP = 12;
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
    public static Drawable toGlass(Drawable background) {
        if (!ENABLED || background instanceof GlassBackground) {
            return background;
        }
        return new GlassBackground(background);
    }

    /**
     * @return The background of the app the glass is drawn over, or the background itself if it is not glass.
     */
    public static Drawable withoutGlass(Drawable background) {
        return background instanceof GlassBackground glass ? glass.getDrawable() : background;
    }

    /**
     * Injection point.
     *
     * @param container The container of the quick actions of the fullscreen player, such as the like and the
     *                  share buttons, and the more videos button.
     */
    public static void onQuickActionsContainer(ViewGroup container) {
        try {
            if (!ENABLED || container.getBackground() instanceof QuickActionsGlass) {
                return;
            }
            container.setBackground(new QuickActionsGlass(container.getBackground()));
        } catch (Exception ex) {
            Logger.printException(() -> "onQuickActionsContainer failure", ex);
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
        final String tint = Settings.GLASS_PLAYER_CONTROL_BUTTONS_TINT.get();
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
        return (color & 0xFFFFFF) | (Math.round(intensity * 2.55f) << 24);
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
            try {
                PixelCopy.request(video, bitmap, VideoTint::onSampled, handler);
            } catch (IllegalArgumentException ex) {
                sampling = false;
            }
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
     * @return The alpha, faded with the view and the views it is drawn in up to the ancestor, such as while the
     *         controls fade out.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private static int getShownAlpha(int alpha, View view, @Nullable View ancestor) {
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
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private abstract static class WatchedGlass extends DrawableWrapper {
        private final ViewTreeObserver.OnPreDrawListener watcher = () -> {
            onPreDraw();
            return true;
        };
        @Nullable
        private ViewTreeObserver watchedObserver;
        private WeakReference<View> surfaceRef = new WeakReference<>(null);
        /** The tint the glass was last drawn with. */
        private int drawnTint;

        WatchedGlass(@Nullable Drawable background) {
            super(background);
        }

        /**
         * @return If the glass would be drawn other than it was last drawn. Called before each frame, once the glass
         *         is drawn.
         */
        abstract boolean hasChanged(View host);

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
                final int tint = getTint(null, surfaceRef.get());
                final boolean tintChanged = tint != drawnTint;
                // Once, even if the glass is then not drawn.
                drawnTint = tint;
                if (hasChanged(host) || tintChanged) {
                    invalidateSelf();
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onPreDraw failure", ex);
            }
        }

        /**
         * The window blur only shows the video where it is a surface below the window.
         */
        final boolean isOverVideoSurface(View host) {
            View surface = surfaceRef.get();
            if (surface == null || !surface.isAttachedToWindow() || !surface.isShown() || surface.getAlpha() == 0) {
                surface = VideoSurfaces.findVideoSurface(host, MAX_VIDEO_ANCESTORS);
                surfaceRef = new WeakReference<>(surface);
            }
            return surface instanceof SurfaceView;
        }

        /**
         * @return The tint to draw the glass with, once it can be drawn.
         */
        final int tint() {
            final int tint = getTint(this, surfaceRef.get());
            drawnTint = tint;
            return tint;
        }

        final boolean canDrawGlass(Canvas canvas, View host) {
            return canvas.isHardwareAccelerated() && isOverVideoSurface(host) && BlurRegion.isWindowBlurEnabled(host);
        }
    }

    /**
     * A background of the app, drawn over the blurred video.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private static final class GlassBackground extends WatchedGlass {
        private final GlassFinish finish = new GlassFinish();
        private final Path path = new Path();
        private final RectF shape = new RectF();
        /** The corner radii of the shape, as of {@link Path#addRoundRect(RectF, float[], Path.Direction)}. */
        private final float[] radii = new float[8];
        @Nullable
        private GlassState state;
        /** The window blur behind the shape. Null until the background is first drawn as glass. */
        @Nullable
        private Drawable windowBlur;
        /** How opaque the window blur was last drawn. */
        private int blurAlpha = -1;
        /** The alpha the blur was last invalidated for, so a view that is not drawn is not invalidated again. */
        private int invalidatedAlpha = -1;

        GlassBackground(Drawable background) {
            super(background);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            View host = getCallback() instanceof View view ? view : null;
            final boolean glass = host != null && setShape() && canDrawGlass(canvas, host)
                    && drawWindowBlur(canvas, host);

            super.draw(canvas);

            if (glass) {
                finish.drawClipped(canvas, path, shape, getAlpha(), host.getResources().getDisplayMetrics().density,
                        tint());
            }
        }

        private boolean drawWindowBlur(Canvas canvas, View host) {
            Drawable blur = windowBlur;
            if (blur == null) {
                blur = BlurRegion.create(host, BLUR_RADIUS_DP);
                if (blur == null) {
                    return false;
                }
                windowBlur = blur;
            }
            blurAlpha = getShownAlpha(getAlpha(), host, null);
            invalidatedAlpha = blurAlpha;
            BlurRegion.draw(canvas, blur, shape, radii, blurAlpha);
            watch(host);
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
         * @return The shape the app background is drawn in, such as the circle inside its ripple.
         */
        @Nullable
        private static GradientDrawable findShape(@Nullable Drawable drawable) {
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
                state = new GlassState(backgroundState);
            }
            return state;
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private static final class GlassState extends Drawable.ConstantState {
        private final Drawable.ConstantState background;

        GlassState(Drawable.ConstantState background) {
            this.background = background;
        }

        @NonNull
        @Override
        public Drawable newDrawable() {
            return new GlassBackground(background.newDrawable());
        }

        @NonNull
        @Override
        public Drawable newDrawable(@Nullable Resources res) {
            return new GlassBackground(background.newDrawable(res));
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
        private final GlassFinish finish = new GlassFinish();
        private final Path path = new Path();
        private final float[] radii = new float[8];
        /** The window blurs behind the pills, in the order of the pills. */
        private final List<Drawable> windowBlurs = new ArrayList<>();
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
            List<Pill> pills = canDrawGlass(canvas, container) ? findPills(container) : Collections.emptyList();
            drawnPills = pills;
            invalidatedPills = pills;
            if (pills.isEmpty()) {
                return;
            }
            final float density = container.getResources().getDisplayMetrics().density;
            final int tint = tint();
            for (int i = 0, count = pills.size(); i < count; i++) {
                if (i == windowBlurs.size()) {
                    Drawable blur = BlurRegion.create(container, BLUR_RADIUS_DP);
                    if (blur == null) {
                        return;
                    }
                    windowBlurs.add(blur);
                }
                Pill pill = pills.get(i);
                Arrays.fill(radii, Math.min(pill.shape.width(), pill.shape.height()) / 2);
                BlurRegion.draw(canvas, windowBlurs.get(i), pill.shape, radii, pill.blurAlpha);

                path.reset();
                path.addRoundRect(pill.shape, radii, Path.Direction.CW);
                finish.drawClipped(canvas, path, pill.shape, pill.finishAlpha, density, tint);
            }
            watch(container);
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
                        || !(host instanceof ElementHostsPatch.LithoHostInterface)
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
}
