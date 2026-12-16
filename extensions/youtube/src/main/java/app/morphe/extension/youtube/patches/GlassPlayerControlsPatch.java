/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6539
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableWrapper;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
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

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.patches.ElementHostsPatch;
import app.morphe.extension.shared.patches.glassmenus.BlurRegion;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.GlassFinish;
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
     * @return The background drawn as glass, or the background itself if the glass is off or it already is glass.
     */
    public static Drawable toGlass(Drawable background) {
        if (!ENABLED || background instanceof GlassBackground) {
            return background;
        }
        return new GlassBackground(background);
    }

    /**
     * Injection point.
     *
     * @param container The container of the quick actions of the fullscreen player, such as the like and the
     *                  share buttons, and the more videos button.
     */
    public static void onQuickActionsContainer(View container) {
        try {
            if (!ENABLED || !(container instanceof ViewGroup)
                    || container.getBackground() instanceof QuickActionsGlass) {
                return;
            }
            container.setBackground(new QuickActionsGlass(container.getBackground()));
        } catch (Exception ex) {
            Logger.printException(() -> "onQuickActionsContainer failure", ex);
        }
    }

    /**
     * @return The alpha, faded with the view and the views it is drawn in up to the ancestor, such as while the
     *         controls fade out.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private static int getShownAlpha(int alpha, View view, @Nullable View ancestor) {
        float shown = alpha / 255f;
        while (view != null && view != ancestor) {
            shown *= view.getAlpha() * view.getTransitionAlpha();
            ViewParent parent = view.getParent();
            view = parent instanceof View parentView ? parentView : null;
        }
        return Math.round(shown * 255);
    }

    @RequiresApi(Build.VERSION_CODES.S)
    @Nullable
    private static Drawable createWindowBlur(View host) {
        Drawable blur = BlurRegion.create(host);
        if (blur != null) {
            final float density = host.getResources().getDisplayMetrics().density;
            BlurRegion.setBlurRadius(blur, Math.round(BLUR_RADIUS_DP * density));
        }
        return blur;
    }

    /**
     * @param radii The corner radii of the shape, as of {@link Path#addRoundRect(RectF, float[], Path.Direction)}.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private static void drawWindowBlur(Canvas canvas, Drawable blur, RectF shape, float[] radii, int alpha) {
        // Top left, top right, bottom left and bottom right.
        BlurRegion.setCornerRadii(blur, radii[0], radii[2], radii[6], radii[4]);
        blur.setBounds(Math.round(shape.left), Math.round(shape.top),
                Math.round(shape.right), Math.round(shape.bottom));
        blur.setAlpha(alpha);
        blur.draw(canvas);
    }

    /**
     * A background drawn over the blurred video, and drawn again when the glass changes but the view it is the
     * background of is not drawn again. Unlike what is drawn on the canvas, the window blur is not faded with the
     * views it is drawn in.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private abstract static class WatchedGlass extends DrawableWrapper {
        private final ViewTreeObserver.OnPreDrawListener watcher = this::onPreDraw;
        @Nullable
        private ViewTreeObserver watchedObserver;
        private WeakReference<View> surfaceRef = new WeakReference<>(null);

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

        private boolean onPreDraw() {
            try {
                View host = getCallback() instanceof View view ? view : null;
                if (host == null || !host.isAttachedToWindow() || host.getBackground() != this) {
                    ViewTreeObserver observer = watchedObserver;
                    if (observer != null && observer.isAlive()) {
                        observer.removeOnPreDrawListener(watcher);
                    }
                    watchedObserver = null;
                    return true;
                }
                if (hasChanged(host)) {
                    invalidateSelf();
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onPreDraw failure", ex);
            }
            return true;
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
                final int saveCount = canvas.save();
                canvas.clipPath(path);
                finish.draw(canvas, path, shape, getAlpha(), host.getResources().getDisplayMetrics().density);
                canvas.restoreToCount(saveCount);
            }
        }

        private boolean drawWindowBlur(Canvas canvas, View host) {
            Drawable blur = windowBlur;
            if (blur == null) {
                blur = createWindowBlur(host);
                if (blur == null) {
                    return false;
                }
                windowBlur = blur;
            }
            blurAlpha = getShownAlpha(getAlpha(), host, null);
            invalidatedAlpha = blurAlpha;
            GlassPlayerControlsPatch.drawWindowBlur(canvas, blur, shape, radii, blurAlpha);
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
            for (int i = 0, count = pills.size(); i < count; i++) {
                if (i == windowBlurs.size()) {
                    Drawable blur = createWindowBlur(container);
                    if (blur == null) {
                        return;
                    }
                    windowBlurs.add(blur);
                }
                Pill pill = pills.get(i);
                Arrays.fill(radii, Math.min(pill.shape.width(), pill.shape.height()) / 2);
                drawWindowBlur(canvas, windowBlurs.get(i), pill.shape, radii, pill.blurAlpha);

                path.reset();
                path.addRoundRect(pill.shape, radii, Path.Direction.CW);
                final int saveCount = canvas.save();
                canvas.clipPath(path);
                finish.draw(canvas, path, pill.shape, pill.finishAlpha, density);
                canvas.restoreToCount(saveCount);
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
                for (Drawable drawable : GlassThumbnailBadgesPatch.findMountedDrawables(host)) {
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
