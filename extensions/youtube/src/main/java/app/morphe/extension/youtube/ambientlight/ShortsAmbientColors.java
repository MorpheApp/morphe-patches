/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.ambientlight;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.NavigationBar;
import app.morphe.extension.youtube.shared.NavigationBar.NavigationButton;
import app.morphe.extension.youtube.shared.ShortsPlayerState;

/**
 * Fills the black bars above and below a Short, and the bar behind the navigation bar, with the
 * colors of the top and the bottom of the video, as a glow coming from the video.
 */
public final class ShortsAmbientColors {
    private static final long START_DELAY_MS = 300;
    private static final long CAPTURE_INTERVAL_MS = 400;
    private static final long FADE_MS = 400;
    /** How long the video has to stay in place before its black bars are read again. */
    private static final long SETTLE_MS = 350;
    /** The whole view tree is searched for new backgrounds once every this many ticks. */
    private static final int BACKGROUND_SCAN_TICKS = 5;
    private static final int MAX_VIEW_DEPTH = 40;
    private static final int SAMPLE_WIDTH = 24;
    private static final int SAMPLE_HEIGHT = 96;
    /** The strength of the glow next to the video, and at the edge of the screen. */
    private static final int ALPHA_NEAR = 0xD0;
    private static final int ALPHA_FAR = 0x90;
    /** A black background this dark is one the glow is drawn over. */
    private static final int MAX_DARK_CHANNEL = 0x20;
    /**
     * A video smaller than this part of its full height was made small by a panel over the
     * Shorts, such as the comments, whose background is not a bar of the video.
     */
    private static final float MIN_SHOWN_HEIGHT_FRACTION = 0.9f;
    private static final String[] BAR_ID_NAMES = {"appbar_layout", "toolbar_container"};
    /**
     * The dark fades over the top of a Short, which darken the top bar. Some start at the top of
     * the window, under the status bar, others below the status bar.
     */
    private static final int SCRIM_TOP_ID = ResourceUtils.getIdentifier(ResourceType.ID, "reel_scrim_top");
    private static final int SCRIM_VERTICAL_TOP_ID = ResourceUtils.getIdentifier(ResourceType.ID, "reel_scrim_vertical_top");
    private static final int SCRIM_SHORTS_WHILE_TOP_ID = ResourceUtils.getIdentifier(ResourceType.ID, "reel_scrim_shorts_while_top");

    private static final PorterDuffXfermode SRC_ATOP = new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP);

    private static final Handler handler = new Handler(Looper.getMainLooper());
    private static final Runnable tickRunnable = ShortsAmbientColors::tick;
    @Nullable
    private static Handler worker;

    private static boolean initialized;
    private static boolean open;
    private static volatile boolean captureInFlight;
    private static int ticks;
    @Nullable
    private static Bitmap readback;

    private static WeakReference<View> videoRef = new WeakReference<>(null);
    /** The video in window coordinates. */
    private static final Rect videoRect = new Rect();
    /** When the video last moved, as while the Shorts are swiped. Its bars are not known then. */
    private static long movedTime;
    /** If the video is seen in its full size, and not hidden by another page or made small by a panel. */
    private static boolean videoShown;
    /** The height of the video when no panel is over it, in a window of the width given. */
    private static int fullVideoHeight, fullVideoWindowWidth;
    /** The black bars of the video itself, of its height, which the glow is drawn over. */
    private static float topBarFraction, bottomBarFraction;
    /** Worker thread. */
    private static final int[] workerPixels = new int[SAMPLE_WIDTH * SAMPLE_HEIGHT];
    /** The bars of the last capture, which the next one has to show again. Worker thread. */
    private static final int[] lastBars = new int[2];
    private static final int[] analyzeResult = new int[4];
    /** The bars of the Shorts opened before are not those of these. */
    private static volatile boolean resetLastBars = true;

    private static boolean hasColors;
    private static int fromTop, fromBottom, toTop, toBottom;
    private static long fadeStart;

    /** The gradients of a drawable, made again only when they change, and not for every frame. */
    private static final class BarShaderCache {
        @Nullable
        private LinearGradient topShader;
        private int topPictureY = Integer.MIN_VALUE;
        private int topColor;
        @Nullable
        private LinearGradient bottomShader;
        private int bottomPictureY = Integer.MIN_VALUE;
        private int bottomWindowY = Integer.MIN_VALUE;
        private int bottomColor;

        LinearGradient top(int pictureTop, int color) {
            if (topShader == null || pictureTop != topPictureY || color != topColor) {
                topPictureY = pictureTop;
                topColor = color;
                topShader = new LinearGradient(0, pictureTop, 0, 0,
                        withAlpha(color, ALPHA_NEAR), withAlpha(color, ALPHA_FAR), Shader.TileMode.CLAMP);
            }
            return topShader;
        }

        LinearGradient bottom(int pictureBottom, int windowBottom, int color) {
            if (bottomShader == null || pictureBottom != bottomPictureY
                    || windowBottom != bottomWindowY || color != bottomColor) {
                bottomPictureY = pictureBottom;
                bottomWindowY = windowBottom;
                bottomColor = color;
                bottomShader = new LinearGradient(0, pictureBottom, 0, windowBottom,
                        withAlpha(color, ALPHA_NEAR), withAlpha(color, ALPHA_FAR), Shader.TileMode.CLAMP);
            }
            return bottomShader;
        }
    }

    /** Views whose drawables draw the glow. */
    private static final Map<View, Boolean> wrapped = new WeakHashMap<>();
    private static final Map<View, Drawable> videoOverlays = new WeakHashMap<>();
    /** The glass navigation bar over the Shorts, which draws the glow around its capsule. */
    private static WeakReference<View> glowBarRef = new WeakReference<>(null);
    /** The window, whose overlay draws the status bar over everything the app draws there. */
    private static WeakReference<View> statusBarDecorRef = new WeakReference<>(null);
    @Nullable
    private static StatusBarLight statusBarLight;
    @Nullable
    private static int[] barIds;
    /** The bar drawables of the Shorts, which are given back once the Shorts are closed. */
    private static final List<ScrimLight> scrimLights = new ArrayList<>();
    private static final Map<Class<?>, List<Field>> drawableFields = new HashMap<>();
    private static final Paint glassPaint = new Paint(Paint.DITHER_FLAG);
    private static final BarShaderCache glassShaders = new BarShaderCache();

    private static final Rect windowRect = new Rect();
    private static final int[] windowLocation = new int[2];
    private static WeakReference<View> observedRef = new WeakReference<>(null);
    private static final ViewTreeObserver.OnPreDrawListener preDrawListener = () -> {
        try {
            if (!open) return true;
            View video = videoRef.get();
            if (video != null && video.isAttachedToWindow()) {
                if (!getWindowRect(video).equals(videoRect)) {
                    // The glow of the bars would be drawn over the picture of the other Short.
                    movedTime = SystemClock.uptimeMillis();
                    videoRect.set(windowRect);
                    topBarFraction = bottomBarFraction = 0;
                    // The glow goes on from where the video is now.
                    invalidateAll();
                }
                if (statusBarLight != null) statusBarLight.updateTopScrim();
                updateVideoShown(video);
            } else {
                updateVideoShown(null);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onPreDraw failure", ex);
        }
        return true;
    };

    private ShortsAmbientColors() {
    }

    /**
     * Injection point.
     */
    public static void initialize() {
        if (initialized) return;
        initialized = true;
        ShortsPlayerState.getOnChange().addObserver(open -> Utils.runOnMainThread(() -> setOpen(open)));
        // The Shorts player is closed only some time after another page is shown.
        NavigationBar.addOnNavigationButtonChangedListener(button -> Utils.runOnMainThread(() -> {
            if (button == NavigationButton.SHORTS) {
                if (!open && ShortsPlayerState.isOpen()) setOpen(true);
            } else if (button != null && open) {
                setOpen(false);
            }
        }));
        if (ShortsPlayerState.isOpen()) Utils.runOnMainThread(() -> setOpen(true));
    }

    /**
     * Main thread only.
     *
     * @return The view in window coordinates, in a rect that is reused by the next call.
     */
    private static Rect getWindowRect(View view) {
        view.getLocationInWindow(windowLocation);
        float scaleX = 1, scaleY = 1;
        for (View parent = view; parent != null;
             parent = parent.getParent() instanceof View next ? next : null) {
            scaleX *= parent.getScaleX();
            scaleY *= parent.getScaleY();
        }
        windowRect.set(windowLocation[0], windowLocation[1],
                windowLocation[0] + Math.round(view.getWidth() * scaleX),
                windowLocation[1] + Math.round(view.getHeight() * scaleY));
        return windowRect;
    }

    /**
     * The glow is drawn only while the video is seen in its full size. Once it is seen again, as
     * when the panel over it is closed, the glow fades in.
     *
     * @param video The video, whose window rect is {@link #videoRect}, or null if none is seen.
     */
    private static void updateVideoShown(@Nullable View video) {
        boolean shown = false;
        if (video != null && video.isAttachedToWindow() && video.isShown()) {
            final int windowWidth = video.getRootView().getWidth();
            if (windowWidth != fullVideoWindowWidth) {
                fullVideoWindowWidth = windowWidth;
                fullVideoHeight = 0;
            }
            fullVideoHeight = Math.max(fullVideoHeight, videoRect.height());
            shown = videoRect.height() >= fullVideoHeight * MIN_SHOWN_HEIGHT_FRACTION;
        }
        if (shown == videoShown) return;
        videoShown = shown;
        if (shown && hasColors) {
            fromTop = toTop & 0x00FFFFFF;
            fromBottom = toBottom & 0x00FFFFFF;
            fadeStart = SystemClock.uptimeMillis();
        }
        invalidateAll();
    }

    private static boolean isSettled() {
        return SystemClock.uptimeMillis() - movedTime >= SETTLE_MS;
    }

    private static void setOpen(boolean isOpen) {
        open = isOpen && Settings.SHORTS_AMBIENT_MODE.get();
        handler.removeCallbacks(tickRunnable);
        resetLastBars = true;
        videoShown = false;
        fullVideoHeight = 0;
        if (open) {
            ticks = 0;
            handler.postDelayed(tickRunnable, START_DELAY_MS);
        } else {
            hasColors = false;
            topBarFraction = 0f;
            bottomBarFraction = 0f;
            videoRect.setEmpty();
            videoRef = new WeakReference<>(null);
            View observed = observedRef.get();
            if (observed != null && observed.getViewTreeObserver().isAlive()) {
                observed.getViewTreeObserver().removeOnPreDrawListener(preDrawListener);
            }
            observedRef = new WeakReference<>(null);
            restoreScrims();
            restoreOverlaysAndBackgrounds();
            invalidateAll();
        }
    }

    private static void restoreOverlaysAndBackgrounds() {
        View decor = statusBarDecorRef.get();
        if (decor != null && statusBarLight != null) {
            decor.getOverlay().remove(statusBarLight);
        }
        statusBarLight = null;
        statusBarDecorRef = new WeakReference<>(null);

        for (Map.Entry<View, Drawable> entry : videoOverlays.entrySet()) {
            View video = entry.getKey();
            Drawable overlay = entry.getValue();
            if (video != null && overlay != null) {
                video.getOverlay().remove(overlay);
            }
        }
        videoOverlays.clear();

        for (View view : wrapped.keySet()) {
            if (view != null && view.getBackground() instanceof BarLight barLight && barLight.original != null) {
                view.setBackground(barLight.original);
                view.invalidate();
            }
        }
        wrapped.clear();
    }

    private static boolean isInactive() {
        return !open || !hasColors || !videoShown || !ShortsPlayerState.isOpen();
    }

    private static void tick() {
        if (!open) return;
        try {
            Activity activity = Utils.getActivity();
            View decor = activity == null ? null : activity.getWindow().getDecorView();
            if (decor != null) {
                final int centerX = decor.getWidth() / 2;
                final int centerY = decor.getHeight() / 2;
                View video = videoRef.get();
                // The next Shorts are ready on surfaces of the same size off-screen.
                if (video == null || !video.isShown() || !getWindowRect(video).contains(centerX, centerY)) {
                    video = findVideo(decor, centerX, centerY, null);
                    videoRef = new WeakReference<>(video);
                    // The bars of the video before are not those of this one.
                    topBarFraction = bottomBarFraction = 0;
                }
                if (decor != observedRef.get() && decor.getViewTreeObserver().isAlive()) {
                    decor.getViewTreeObserver().addOnPreDrawListener(preDrawListener);
                    observedRef = new WeakReference<>(decor);
                }
                if (video != null) {
                    if (!getWindowRect(video).equals(videoRect)) {
                        movedTime = SystemClock.uptimeMillis();
                        videoRect.set(windowRect);
                    }
                    // The app sets some of these backgrounds again.
                    for (View parent = video; parent != null;
                         parent = parent.getParent() instanceof View view ? view : null) {
                        wrapBackground(parent);
                    }
                    final boolean scan = ticks++ % BACKGROUND_SCAN_TICKS == 0;
                    if (scan) wrapBackgrounds(decor, centerX, 0);
                    wrapStatusBarScrims(decor);
                    addStatusBarOverlay(decor);
                    statusBarLight.findTopScrim(decor, scan);
                    addVideoOverlay(video);
                    updateVideoShown(video);
                    // A Short that is still moving is read once it stopped.
                    if (!captureInFlight && isSettled()) capture(video);
                } else {
                    updateVideoShown(null);
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "tick failure", ex);
        }
        handler.postDelayed(tickRunnable, CAPTURE_INTERVAL_MS);
    }

    /** The largest video surface under the point given, in window coordinates. */
    @Nullable
    private static View findVideo(View view, int x, int y, @Nullable View best) {
        if (view.getVisibility() != View.VISIBLE) return best;
        if ((view instanceof SurfaceView && !(view instanceof LightSurface)) || view instanceof TextureView) {
            final long area = (long) view.getWidth() * view.getHeight();
            if (area > 0 && getWindowRect(view).contains(x, y)
                    && (best == null || area > (long) best.getWidth() * best.getHeight())) {
                best = view;
            }
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                best = findVideo(group.getChildAt(i), x, y, best);
            }
        }
        return best;
    }

    /**
     * The black backgrounds as wide as the screen that are seen above or below the video, as the
     * container of the Shorts player and the one behind the navigation bar.
     */
    private static void wrapBackgrounds(View view, int minWidth, int depth) {
        if (depth > MAX_VIEW_DEPTH || view.getVisibility() != View.VISIBLE || view.getWidth() < minWidth) return;
        wrapBackground(view);
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                wrapBackgrounds(group.getChildAt(i), minWidth, depth + 1);
            }
        }
    }

    private static void wrapBackground(View view) {
        if (view.getWidth() < videoRect.width() / 2) return;
        Drawable background = view.getBackground();
        if (background instanceof ColorDrawable color && isDark(color) && !(background instanceof BarLight)
                && reachesOutsideVideo(view)) {
            view.setBackground(new BarLight(view, color));
            wrapped.put(view, Boolean.TRUE);
        }
    }

    private static boolean isDark(ColorDrawable color) {
        final int value = color.getColor();
        return Color.alpha(value) == 255 && Color.red(value) <= MAX_DARK_CHANNEL
                && Color.green(value) <= MAX_DARK_CHANNEL && Color.blue(value) <= MAX_DARK_CHANNEL;
    }

    /** @return If the background is drawn with the glow of the Shorts. */
    static boolean isShortsLight(@Nullable Drawable background) {
        return background instanceof BarLight || background instanceof ScrimLight;
    }

    /**
     * The top bar of the Shorts draws the status bar with a dark color of its own, which is not its
     * background, as the status bar foreground of an AppBarLayout. These are drawn with the glow
     * over them.
     */
    private static void wrapStatusBarScrims(View decor) {
        if (barIds == null) {
            barIds = new int[BAR_ID_NAMES.length];
            for (int i = 0; i < BAR_ID_NAMES.length; i++) {
                barIds[i] = ResourceUtils.getIdentifier(ResourceType.ID, BAR_ID_NAMES[i]);
            }
        }
        for (int id : barIds) {
            View bar = id == 0 ? null : decor.findViewById(id);
            if (bar != null) wrapDrawableFields(bar);
        }
    }

    /**
     * The top bar is shared with the other pages, which hide its fills of the page color
     * themselves, and draw their own glow.
     */
    private static void restoreScrims() {
        for (ScrimLight light : scrimLights) {
            View bar = light.viewRef.get();
            if (bar == null) continue;
            try {
                if (light.field.get(bar) == light) {
                    light.field.set(bar, light.original);
                    light.original.setCallback(bar);
                    PageAmbientColors.checkScrimsAgain(bar);
                    bar.invalidate();
                }
            } catch (Exception ex) {
                Logger.printException(() -> "restoreScrims failure", ex);
            }
        }
        scrimLights.clear();
    }

    private static List<Field> drawableFieldsOf(Class<?> viewClass) {
        List<Field> fields = drawableFields.get(viewClass);
        if (fields != null) return fields;
        fields = new ArrayList<>();
        for (Class<?> type = viewClass; type != null && type != ViewGroup.class && type != View.class;
             type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                // Only fields that can hold the wrapper.
                if (Modifier.isStatic(field.getModifiers())
                        || field.getType() != Drawable.class) continue;
                field.setAccessible(true);
                fields.add(field);
            }
        }
        drawableFields.put(viewClass, fields);
        return fields;
    }

    private static void wrapDrawableFields(View bar) {
        try {
            for (Field field : drawableFieldsOf(bar.getClass())) {
                if (!(field.get(bar) instanceof Drawable drawable) || drawable == bar.getBackground()
                        || drawable instanceof ScrimLight) continue;
                ScrimLight light = new ScrimLight(bar, drawable, field);
                field.set(bar, light);
                scrimLights.add(light);
                wrapped.put(bar, Boolean.TRUE);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "wrapDrawableFields failure", ex);
        }
    }

    /**
     * Injection point, from the glass navigation bar over the Shorts player, which fills the bar
     * around its capsule.
     */
    public static void drawBarGlow(View bar, Canvas canvas, Rect bounds) {
        try {
            // Drawn again when the colors come, as the bar is otherwise not drawn again.
            if (glowBarRef.get() != bar) glowBarRef = new WeakReference<>(bar);
            if (isInactive()) return;
            Rect barRect = getWindowRect(bar);
            if (drawBars(canvas, glassPaint, glassShaders, bounds, barRect.left, barRect.top,
                    bar.getRootView().getHeight(), videoRect.top, videoRect.bottom)) {
                bar.invalidate();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "drawBarGlow failure", ex);
        }
    }

    /**
     * A drawable of a bar, such as the fill of the status bar, with the glow over what it draws.
     */
    private static final class ScrimLight extends Drawable implements Drawable.Callback {
        private final WeakReference<View> viewRef;
        private final Drawable original;
        private final Field field;
        private final Paint paint = new Paint(Paint.DITHER_FLAG);
        private final BarShaderCache shaders = new BarShaderCache();
        private final int[] location = new int[2];

        ScrimLight(View view, Drawable original, Field field) {
            viewRef = new WeakReference<>(view);
            this.original = original;
            this.field = field;
            setBounds(original.getBounds());
            original.setCallback(this);
            setCallback(view);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect bounds = getBounds();
            View view = viewRef.get();
            if (view == null || isInactive() || bounds.isEmpty()) {
                original.draw(canvas);
                return;
            }
            final int layer = canvas.saveLayer(bounds.left, bounds.top, bounds.right, bounds.bottom, null);
            original.draw(canvas);
            paint.setXfermode(SRC_ATOP);
            view.getLocationInWindow(location);
            final boolean fading = drawBars(canvas, paint, shaders, bounds, location[0], location[1],
                    view.getRootView().getHeight(), videoRect.top, videoRect.bottom);
            canvas.restoreToCount(layer);
            if (fading) invalidateSelf();
        }

        @Override
        protected void onBoundsChange(@NonNull Rect bounds) {
            original.setBounds(bounds);
        }

        @Override
        protected boolean onStateChange(@NonNull int[] state) {
            return original.setState(state);
        }

        @Override
        public boolean isStateful() {
            return original.isStateful();
        }

        @Override
        public boolean setVisible(boolean visible, boolean restart) {
            original.setVisible(visible, restart);
            return super.setVisible(visible, restart);
        }

        @Override
        public void setAlpha(int alpha) {
            original.setAlpha(alpha);
        }

        @Override
        public int getAlpha() {
            return original.getAlpha();
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
            original.setColorFilter(colorFilter);
        }

        @Override
        public void setTintList(@Nullable ColorStateList tint) {
            original.setTintList(tint);
        }

        @Deprecated
        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }

        @Override
        public int getIntrinsicWidth() {
            return original.getIntrinsicWidth();
        }

        @Override
        public int getIntrinsicHeight() {
            return original.getIntrinsicHeight();
        }

        @NonNull
        @Override
        public Drawable mutate() {
            original.mutate();
            return this;
        }

        @Override
        public void invalidateDrawable(@NonNull Drawable who) {
            invalidateSelf();
        }

        @Override
        public void scheduleDrawable(@NonNull Drawable who, @NonNull Runnable what, long when) {
            scheduleSelf(what, when);
        }

        @Override
        public void unscheduleDrawable(@NonNull Drawable who, @NonNull Runnable what) {
            unscheduleSelf(what);
        }
    }

    private static boolean reachesOutsideVideo(View view) {
        Rect rect = getWindowRect(view);
        return rect.top < videoRect.top || rect.bottom > videoRect.bottom;
    }

    private static Handler worker() {
        if (worker == null) {
            HandlerThread thread = new HandlerThread("ShortsAmbientColors", Process.THREAD_PRIORITY_BACKGROUND);
            thread.start();
            worker = new Handler(thread.getLooper());
        }
        return worker;
    }

    private static void capture(View video) {
        if (readback == null) {
            readback = Bitmap.createBitmap(SAMPLE_WIDTH, SAMPLE_HEIGHT, Bitmap.Config.ARGB_8888);
        }
        final Bitmap bitmap = readback;
        captureInFlight = true;
        if (video instanceof SurfaceView surface) {
            // Before Android 14 the request blocks until the copy is finished.
            worker().post(() -> {
                try {
                    if (!surface.getHolder().getSurface().isValid()) {
                        captureInFlight = false;
                        return;
                    }
                    PixelCopy.request(surface, bitmap, result -> {
                        if (result == PixelCopy.SUCCESS) analyze(bitmap);
                        captureInFlight = false;
                    }, worker());
                } catch (Exception ex) {
                    captureInFlight = false;
                    Logger.printException(() -> "PixelCopy failure", ex);
                }
            });
        } else {
            try {
                ((TextureView) video).getBitmap(bitmap);
                worker().post(() -> {
                    analyze(bitmap);
                    captureInFlight = false;
                });
            } catch (Exception ex) {
                captureInFlight = false;
                Logger.printException(() -> "TextureView getBitmap failure", ex);
            }
        }
    }

    /** Worker thread. */
    private static void analyze(Bitmap bitmap) {
        if (resetLastBars) {
            lastBars[0] = lastBars[1] = 0;
            resetLastBars = false;
        }
        bitmap.getPixels(workerPixels, 0, SAMPLE_WIDTH, 0, 0, SAMPLE_WIDTH, SAMPLE_HEIGHT);
        if (!AmbientColorMath.analyzeShortsFrame(
                workerPixels, SAMPLE_WIDTH, SAMPLE_HEIGHT, lastBars, analyzeResult)) {
            return;
        }
        final float topFraction = analyzeResult[0] / (float) SAMPLE_HEIGHT;
        final float bottomFraction = analyzeResult[1] / (float) SAMPLE_HEIGHT;
        final int topBarColor = analyzeResult[2];
        final int bottomBarColor = analyzeResult[3];
        handler.post(() -> {
            // Read while the video moved, or the Shorts closed since.
            if (!open || !isSettled()) return;
            if (topFraction != topBarFraction || bottomFraction != bottomBarFraction) {
                topBarFraction = topFraction;
                bottomBarFraction = bottomFraction;
                invalidateAll();
            }
            setColors(topBarColor, bottomBarColor);
        });
    }

    /**
     * The video surface shows through the window, and the views behind it are not seen. Its own
     * black bars are covered by the glow drawn over it.
     */
    private static void addVideoOverlay(View video) {
        Drawable overlay = videoOverlays.get(video);
        if (overlay == null) {
            overlay = new VideoBarsLight(video);
            video.getOverlay().add(overlay);
            videoOverlays.put(video, overlay);
        }
        if (overlay.getBounds().width() != video.getWidth() || overlay.getBounds().height() != video.getHeight()) {
            overlay.setBounds(0, 0, video.getWidth(), video.getHeight());
        }
    }

    /** The top of the picture of the video, below its own black bars once it stopped moving. */
    private static int pictureTop(int videoTop, int videoBottom) {
        return videoTop + (isSettled() ? Math.round((videoBottom - videoTop) * topBarFraction) : 0);
    }

    private static int pictureBottom(int videoTop, int videoBottom) {
        return videoBottom - (isSettled() ? Math.round((videoBottom - videoTop) * bottomBarFraction) : 0);
    }

    /**
     * Draws the glow above and below the picture of the video, in a canvas whose origin is at the
     * window position given.
     *
     * @return If the glow is still fading.
     */
    private static boolean drawBars(Canvas canvas, Paint paint, BarShaderCache shaders,
                                    Rect bounds, int viewWindowX, int viewWindowY,
                                    int windowBottom, int videoTop, int videoBottom) {
        final float fraction = fraction();
        final int top = mix(fromTop, toTop, fraction);
        final int bottom = mix(fromBottom, toBottom, fraction);
        final int pictureTop = pictureTop(videoTop, videoBottom);
        final int pictureBottom = pictureBottom(videoTop, videoBottom);

        canvas.save();
        canvas.clipRect(bounds);
        canvas.translate(-viewWindowX, -viewWindowY);
        // Above the picture, strongest next to it.
        if (pictureTop > 0) {
            paint.setShader(shaders.top(pictureTop, top));
            canvas.drawRect(viewWindowX + bounds.left, 0, viewWindowX + bounds.right, pictureTop, paint);
        }
        // Below it, down to the bottom of the screen behind the navigation bar.
        if (pictureBottom < windowBottom) {
            paint.setShader(shaders.bottom(pictureBottom, windowBottom, bottom));
            canvas.drawRect(viewWindowX + bounds.left, pictureBottom, viewWindowX + bounds.right, windowBottom, paint);
        }
        canvas.restore();
        return fraction < 1f && (fromTop != toTop || fromBottom != toBottom);
    }

    /**
     * The status bar is filled with a dark color by the top bar of the Shorts, which is not one of
     * the backgrounds the glow is drawn over. The overlay of the window is drawn after all its views.
     */
    private static void addStatusBarOverlay(View decor) {
        if (statusBarDecorRef.get() != decor || statusBarLight == null) {
            View previous = statusBarDecorRef.get();
            if (previous != null && statusBarLight != null) previous.getOverlay().remove(statusBarLight);
            statusBarLight = new StatusBarLight(decor);
            decor.getOverlay().add(statusBarLight);
            statusBarDecorRef = new WeakReference<>(decor);
        }
        if (statusBarLight.getBounds().width() != decor.getWidth()
                || statusBarLight.getBounds().height() != decor.getHeight()) {
            statusBarLight.setBounds(0, 0, decor.getWidth(), decor.getHeight());
        }
    }

    /**
     * The status bar, black with the glow of the top of the video. The glow goes on from where it
     * is below the status bar, as on the top bar of older targets, which is above the video.
     * The fade the app draws over the top of the Short, which darkens the top bar, goes on over it,
     * as this overlay covers the part under the status bar.
     */
    private static final class StatusBarLight extends Drawable {
        private final WeakReference<View> decorRef;
        private final Paint paint = new Paint(Paint.DITHER_FLAG);
        private final BarShaderCache shaders = new BarShaderCache();
        /** The fade over the top of the Short shown, and where and how strong it was last seen. */
        private WeakReference<View> scrimRef = new WeakReference<>(null);
        private int scrimTop;
        private float scrimAlpha;

        StatusBarLight(View decor) {
            decorRef = new WeakReference<>(decor);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            View decor = decorRef.get();
            if (decor == null || isInactive()) return;
            WindowInsets insets = decor.getRootWindowInsets();
            // No status bar, as in fullscreen.
            final int inset = statusBarTopInset(insets);
            if (inset <= 0) return;
            Rect bounds = getBounds();
            final float fraction = fraction();
            final int top = mix(fromTop, toTop, fraction);
            paint.setShader(null);
            paint.setColor(Color.BLACK);
            canvas.drawRect(bounds.left, 0, bounds.right, inset, paint);
            paint.setShader(shaders.top(Math.max(inset, pictureTop(videoRect.top, videoRect.bottom)), top));
            canvas.drawRect(bounds.left, 0, bounds.right, inset, paint);
            drawTopScrim(canvas, bounds, inset);
            if (fraction < 1f && fromTop != toTop) invalidateSelf();
        }

        private void drawTopScrim(Canvas canvas, Rect bounds, int inset) {
            View scrim = scrimRef.get();
            Drawable background = scrim == null ? null : scrim.getBackground();
            if (background == null || scrimAlpha <= 0) return;
            Rect rect = getWindowRect(scrim);
            if (rect.top > inset) return;
            final int save = canvas.saveLayerAlpha(bounds.left, 0, bounds.right, inset,
                    Math.round(scrimAlpha * 255));
            canvas.clipRect(bounds.left, 0, bounds.right, inset);
            canvas.translate(rect.left, 0);
            // A fade that starts below the status bar goes on over it with its top row, stretched.
            if (rect.top > 0) {
                canvas.save();
                canvas.scale(1, rect.top);
                canvas.clipRect(0, 0, rect.width(), 1);
                background.draw(canvas);
                canvas.restore();
            }
            canvas.translate(0, rect.top);
            background.draw(canvas);
            canvas.restoreToCount(save);
        }

        /**
         * Looks for the fade again if the one known is no longer at the status bar, as after a swipe.
         *
         * @param search If to look for one also when none is known.
         */
        void findTopScrim(View decor, boolean search) {
            View scrim = scrimRef.get();
            if (scrim == null ? !search : reachesStatusBar(scrim)) return;
            View found = findTopScrim(decor, 0);
            if (found != scrim) {
                scrimRef = new WeakReference<>(found);
                invalidateSelf();
            }
        }

        /** Draws again if the fade moved or faded. */
        void updateTopScrim() {
            View scrim = scrimRef.get();
            final float alpha = scrim == null ? 0 : shownAlpha(scrim);
            final int top = alpha > 0 ? getWindowRect(scrim).top : 0;
            if (alpha != scrimAlpha || top != scrimTop) {
                scrimAlpha = alpha;
                scrimTop = top;
                invalidateSelf();
            }
        }

        @Nullable
        private static View findTopScrim(View view, int depth) {
            if (depth > MAX_VIEW_DEPTH || view.getVisibility() != View.VISIBLE) return null;
            final int id = view.getId();
            if ((id == SCRIM_TOP_ID || id == SCRIM_VERTICAL_TOP_ID || id == SCRIM_SHORTS_WHILE_TOP_ID)
                    && reachesStatusBar(view)) {
                return view;
            }
            if (view instanceof ViewGroup group) {
                for (int i = 0, count = group.getChildCount(); i < count; i++) {
                    View scrim = findTopScrim(group.getChildAt(i), depth + 1);
                    if (scrim != null) return scrim;
                }
            }
            return null;
        }

        /** @return If the fade starts under the status bar, or right below it. */
        private static boolean reachesStatusBar(View view) {
            if (!view.isShown()) return false;
            final int inset = statusBarTopInset(view.getRootWindowInsets());
            Rect rect = getWindowRect(view);
            return inset > 0 && rect.top <= inset && rect.bottom > inset;
        }

        /** @return The alpha the view is drawn with, 0 if it is not shown. */
        private static float shownAlpha(View view) {
            if (!view.isShown()) return 0;
            float alpha = 1;
            for (View parent = view; parent != null;
                 parent = parent.getParent() instanceof View next ? next : null) {
                alpha *= parent.getAlpha();
            }
            return alpha;
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
        }

        @Deprecated
        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }

        private static int statusBarTopInset(@Nullable WindowInsets insets) {
            if (insets == null) return 0;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                return insets.getInsets(WindowInsets.Type.statusBars()).top;
            }
            return legacyTopInset(insets);
        }

        @SuppressWarnings("deprecation")
        private static int legacyTopInset(WindowInsets insets) {
            return insets.getSystemWindowInsetTop();
        }
    }

    /** The glow over the black bars of the video. */
    private static final class VideoBarsLight extends Drawable {
        private final WeakReference<View> videoRef;
        private final Paint paint = new Paint(Paint.DITHER_FLAG);
        private final BarShaderCache shaders = new BarShaderCache();
        private final int[] location = new int[2];

        VideoBarsLight(View video) {
            videoRef = new WeakReference<>(video);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            View video = videoRef.get();
            if (video == null || isInactive() || video != ShortsAmbientColors.videoRef.get()) return;
            if ((topBarFraction == 0 && bottomBarFraction == 0) || !isSettled()) return;
            video.getLocationInWindow(location);
            if (drawBars(canvas, paint, shaders, getBounds(), location[0], location[1],
                    video.getRootView().getHeight(), location[1], location[1] + video.getHeight())) {
                invalidateSelf();
            }
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
        }

        @Deprecated
        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    private static void setColors(int top, int bottom) {
        if (!open) return;
        if (!AmbientColorMath.shouldUpdateShortsColors(hasColors, toTop, toBottom, top, bottom)) {
            return;
        }
        final float fraction = fraction();
        if (hasColors) {
            fromTop = mix(fromTop, toTop, fraction);
            fromBottom = mix(fromBottom, toBottom, fraction);
        } else {
            fromTop = top & 0x00FFFFFF;
            fromBottom = bottom & 0x00FFFFFF;
        }
        toTop = top;
        toBottom = bottom;
        hasColors = true;
        fadeStart = SystemClock.uptimeMillis();
        invalidateAll();
    }

    private static float fraction() {
        return Math.min(1f, (SystemClock.uptimeMillis() - fadeStart) / (float) FADE_MS);
    }

    private static void invalidateAll() {
        for (View view : wrapped.keySet()) {
            if (view != null) view.invalidate();
        }
        for (Drawable overlay : videoOverlays.values()) {
            if (overlay != null) overlay.invalidateSelf();
        }
        if (statusBarLight != null) statusBarLight.invalidateSelf();
        View bar = glowBarRef.get();
        if (bar != null) bar.invalidate();
    }

    private static int mix(int from, int to, float fraction) {
        return AmbientColorMath.mix(from, to, fraction);
    }

    private static int withAlpha(int color, int alpha) {
        return AmbientColorMath.withAlpha(color, alpha);
    }

    /**
     * A black background with the glow of the video over it above and below the video.
     * It is still a ColorDrawable, and its color and alpha are those of the background it draws.
     */
    private static final class BarLight extends ColorDrawable implements Drawable.Callback {
        private final WeakReference<View> viewRef;
        @Nullable
        private final ColorDrawable original;
        private final Paint paint = new Paint(Paint.DITHER_FLAG);
        private final BarShaderCache shaders = new BarShaderCache();
        private final int[] location = new int[2];

        BarLight(View view, ColorDrawable background) {
            super(background.getColor());
            viewRef = new WeakReference<>(view);
            original = background;
            background.setCallback(this);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect bounds = getBounds();
            if (original != null) {
                original.setBounds(bounds);
                original.draw(canvas);
            }
            View view = viewRef.get();
            if (view == null || isInactive()) return;
            view.getLocationInWindow(location);
            if (drawBars(canvas, paint, shaders, bounds, location[0], location[1],
                    view.getRootView().getHeight(), videoRect.top, videoRect.bottom)) {
                invalidateSelf();
            }
        }

        @Override
        public void setColor(int color) {
            if (original == null) {
                super.setColor(color);
            } else {
                original.setColor(color);
            }
        }

        @Override
        public int getColor() {
            return original == null ? super.getColor() : original.getColor();
        }

        @Override
        public void setAlpha(int alpha) {
            if (original == null) {
                super.setAlpha(alpha);
            } else {
                original.setAlpha(alpha);
            }
        }

        @Override
        public int getAlpha() {
            return original == null ? super.getAlpha() : original.getAlpha();
        }

        @Override
        public void setTintList(@Nullable ColorStateList tint) {
            if (original == null) {
                super.setTintList(tint);
            } else {
                original.setTintList(tint);
            }
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
            if (original == null) {
                super.setColorFilter(colorFilter);
            } else {
                original.setColorFilter(colorFilter);
            }
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }

        @NonNull
        @Override
        public Drawable mutate() {
            return this;
        }

        @Override
        protected void onBoundsChange(@NonNull Rect bounds) {
            if (original != null) original.setBounds(bounds);
        }

        @Override
        public void invalidateDrawable(@NonNull Drawable who) {
            invalidateSelf();
        }

        @Override
        public void scheduleDrawable(@NonNull Drawable who, @NonNull Runnable what, long when) {
            scheduleSelf(what, when);
        }

        @Override
        public void unscheduleDrawable(@NonNull Drawable who, @NonNull Runnable what) {
            unscheduleSelf(what);
        }
    }
}
