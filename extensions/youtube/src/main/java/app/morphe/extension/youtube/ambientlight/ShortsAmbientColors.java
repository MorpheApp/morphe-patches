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
    /** A row of the video this dark is a black bar of the video itself, above or below the picture. */
    private static final int MAX_BAR_CHANNEL = 18;
    /** The rows of the video, of its height, whose color is that of its top or bottom. */
    private static final float EDGE_FRACTION = 0.18f;
    /** The strength of the glow next to the video, and at the edge of the screen. */
    private static final int ALPHA_NEAR = 0xD0;
    private static final int ALPHA_FAR = 0x90;
    /** A black background this dark is one the glow is drawn over. */
    private static final int MAX_DARK_CHANNEL = 0x20;
    private static final String[] BAR_ID_NAMES = {"appbar_layout", "toolbar_container"};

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
    /** The black bars of the video itself, of its height, which the glow is drawn over. */
    private static float topBarFraction, bottomBarFraction;
    /** The bars of the last capture, which the next one has to show again. Worker thread. */
    private static int lastTopBars, lastBottomBars;

    private static boolean hasColors;
    private static int fromTop, fromBottom, toTop, toBottom;
    private static long fadeStart;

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

    private static final Rect windowRect = new Rect();
    private static final int[] windowLocation = new int[2];
    private static WeakReference<View> observedRef = new WeakReference<>(null);
    private static final ViewTreeObserver.OnPreDrawListener preDrawListener = () -> {
        try {
            View video = videoRef.get();
            if (open && video != null && video.isAttachedToWindow()) {
                if (!getWindowRect(video).equals(videoRect)) {
                    // The glow of the bars would be drawn over the picture of the other Short.
                    movedTime = SystemClock.uptimeMillis();
                    videoRect.set(windowRect);
                    if (topBarFraction != 0 || bottomBarFraction != 0) {
                        topBarFraction = bottomBarFraction = 0;
                        invalidateAll();
                    }
                }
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
        if (ShortsPlayerState.isOpen()) Utils.runOnMainThread(() -> setOpen(true));
    }

    /**
     * Main thread only.
     *
     * @return The view in window coordinates, in a rect that is reused by the next call.
     */
    private static Rect getWindowRect(View view) {
        view.getLocationInWindow(windowLocation);
        windowRect.set(windowLocation[0], windowLocation[1],
                windowLocation[0] + view.getWidth(), windowLocation[1] + view.getHeight());
        return windowRect;
    }

    private static boolean isSettled() {
        return SystemClock.uptimeMillis() - movedTime >= SETTLE_MS;
    }

    private static void setOpen(boolean isOpen) {
        open = isOpen && Settings.SHORTS_AMBIENT_MODE.get();
        handler.removeCallbacks(tickRunnable);
        if (open) {
            ticks = 0;
            handler.postDelayed(tickRunnable, START_DELAY_MS);
        } else {
            hasColors = false;
            videoRef = new WeakReference<>(null);
            View observed = observedRef.get();
            if (observed != null && observed.getViewTreeObserver().isAlive()) {
                observed.getViewTreeObserver().removeOnPreDrawListener(preDrawListener);
            }
            observedRef = new WeakReference<>(null);
            restoreScrims();
            invalidateAll();
        }
    }

    private static boolean isInactive() {
        return !open || !hasColors || !ShortsPlayerState.isOpen();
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
                    if (ticks++ % BACKGROUND_SCAN_TICKS == 0) wrapBackgrounds(decor, centerX, 0);
                    wrapStatusBarScrims(decor);
                    addStatusBarOverlay(decor);
                    addVideoOverlay(video);
                    // A Short that is still moving is read once it stopped.
                    if (!captureInFlight && isSettled()) capture(video);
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
            if (drawBars(canvas, glassPaint, bounds, barRect.left, barRect.top, bar.getRootView().getHeight(),
                    videoRect.top, videoRect.bottom)) {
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
            drawBars(canvas, paint, bounds, location[0], location[1], view.getRootView().getHeight(),
                    videoRect.top, videoRect.bottom);
            canvas.restoreToCount(layer);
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
        int[] pixels = new int[SAMPLE_WIDTH * SAMPLE_HEIGHT];
        bitmap.getPixels(pixels, 0, SAMPLE_WIDTH, 0, 0, SAMPLE_WIDTH, SAMPLE_HEIGHT);
        // A video narrower than the screen is shown with black bars of its own above and below.
        int topBars = 0;
        while (topBars < SAMPLE_HEIGHT && isBarRow(pixels, topBars)) topBars++;
        // All black, as while the video loads.
        if (topBars >= SAMPLE_HEIGHT - 4) return;
        int bottomBars = 0;
        while (bottomBars < SAMPLE_HEIGHT - topBars && isBarRow(pixels, SAMPLE_HEIGHT - 1 - bottomBars)) bottomBars++;
        // The bars of a video are as high above it as below it, and stay. A dark part of a
        // picture that fills the screen is no bar.
        if (topBars < 2 || bottomBars < 2
                || Math.abs(topBars - bottomBars) > Math.max(2, Math.max(topBars, bottomBars) / 4)) {
            topBars = bottomBars = 0;
        }
        final boolean steady = Math.abs(topBars - lastTopBars) <= 1 && Math.abs(bottomBars - lastBottomBars) <= 1;
        lastTopBars = topBars;
        lastBottomBars = bottomBars;
        if (!steady) topBars = bottomBars = 0;
        final int contentRows = SAMPLE_HEIGHT - topBars - bottomBars;
        final int rows = Math.max(2, Math.round(contentRows * EDGE_FRACTION));
        final int top = edgeColor(pixels, topBars, topBars + rows);
        final int bottom = edgeColor(pixels, SAMPLE_HEIGHT - bottomBars - rows, SAMPLE_HEIGHT - bottomBars);
        final float topFraction = topBars / (float) SAMPLE_HEIGHT;
        final float bottomFraction = bottomBars / (float) SAMPLE_HEIGHT;
        handler.post(() -> {
            if (topFraction != topBarFraction || bottomFraction != bottomBarFraction) {
                topBarFraction = topFraction;
                bottomBarFraction = bottomFraction;
                invalidateAll();
            }
            setColors(barColor(top), barColor(bottom));
        });
    }

    private static boolean isBarRow(int[] pixels, int row) {
        for (int x = 0; x < SAMPLE_WIDTH; x++) {
            int pixel = pixels[row * SAMPLE_WIDTH + x];
            if (Color.red(pixel) > MAX_BAR_CHANNEL || Color.green(pixel) > MAX_BAR_CHANNEL
                    || Color.blue(pixel) > MAX_BAR_CHANNEL) {
                return false;
            }
        }
        return true;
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

    /**
     * Draws the glow above and below the picture of the video, in a canvas whose origin is at the
     * window position given.
     *
     * @return If the glow is still fading.
     */
    private static boolean drawBars(Canvas canvas, Paint paint, Rect bounds, int viewWindowX, int viewWindowY,
                                    int windowBottom, int videoTop, int videoBottom) {
        final float fraction = fraction();
        final int top = mix(fromTop, toTop, fraction);
        final int bottom = mix(fromBottom, toBottom, fraction);
        final boolean settled = isSettled();
        final int height = videoBottom - videoTop;
        final int pictureTop = videoTop + (settled ? Math.round(height * topBarFraction) : 0);
        final int pictureBottom = videoBottom - (settled ? Math.round(height * bottomBarFraction) : 0);

        canvas.save();
        canvas.clipRect(bounds);
        canvas.translate(-viewWindowX, -viewWindowY);
        // Above the picture, strongest next to it.
        if (pictureTop > 0) {
            paint.setShader(new LinearGradient(0, pictureTop, 0, 0,
                    withAlpha(top, ALPHA_NEAR), withAlpha(top, ALPHA_FAR), Shader.TileMode.CLAMP));
            canvas.drawRect(viewWindowX + bounds.left, 0, viewWindowX + bounds.right, pictureTop, paint);
        }
        // Below it, down to the bottom of the screen behind the navigation bar.
        if (pictureBottom < windowBottom) {
            paint.setShader(new LinearGradient(0, pictureBottom, 0, windowBottom,
                    withAlpha(bottom, ALPHA_NEAR), withAlpha(bottom, ALPHA_FAR), Shader.TileMode.CLAMP));
            canvas.drawRect(viewWindowX + bounds.left, pictureBottom, viewWindowX + bounds.right, windowBottom, paint);
        }
        canvas.restore();
        return fraction < 1f;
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

    /** The status bar, black with the glow of the top of the video. */
    private static final class StatusBarLight extends Drawable {
        private final WeakReference<View> decorRef;
        private final Paint paint = new Paint(Paint.DITHER_FLAG);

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
            paint.setShader(new LinearGradient(0, inset, 0, 0,
                    withAlpha(top, ALPHA_NEAR), withAlpha(top, ALPHA_FAR), Shader.TileMode.CLAMP));
            canvas.drawRect(bounds.left, 0, bounds.right, inset, paint);
            if (fraction < 1f) invalidateSelf();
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
            if (drawBars(canvas, paint, getBounds(), location[0], location[1], video.getRootView().getHeight(),
                    location[1], location[1] + video.getHeight())) {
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

    /** The average color of the rows, where the more colorful pixels count more. */
    private static int edgeColor(int[] pixels, int fromRow, int toRow) {
        float weight = 0, red = 0, green = 0, blue = 0;
        float[] hsv = new float[3];
        for (int y = fromRow; y < toRow; y++) {
            for (int x = 0; x < SAMPLE_WIDTH; x++) {
                int pixel = pixels[y * SAMPLE_WIDTH + x];
                Color.colorToHSV(pixel, hsv);
                float w = 0.15f + hsv[1] * hsv[2];
                weight += w;
                red += Color.red(pixel) * w;
                green += Color.green(pixel) * w;
                blue += Color.blue(pixel) * w;
            }
        }
        if (weight <= 0) return Color.BLACK;
        return Color.rgb(Math.round(red / weight), Math.round(green / weight), Math.round(blue / weight));
    }

    /** A dark and rich color, which a gray video leaves gray. */
    private static int barColor(int color) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[1] = Math.min(0.85f, hsv[1] * 1.25f);
        hsv[2] = Math.max(0.1f, Math.min(0.5f, hsv[2] * 0.75f));
        return Color.HSVToColor(hsv);
    }

    private static void setColors(int top, int bottom) {
        if (!open) return;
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
        if (fraction >= 1f) return to;
        if (fraction <= 0f) return from;
        return Color.argb(
                Math.round(Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * fraction),
                Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * fraction),
                Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * fraction),
                Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * fraction));
    }

    private static int withAlpha(int color, int alpha) {
        alpha = Math.max(0, Math.min(255, alpha)) * Color.alpha(color) / 255;
        return (color & 0x00FFFFFF) | (alpha << 24);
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
            if (drawBars(canvas, paint, bounds, location[0], location[1], view.getRootView().getHeight(),
                    videoRect.top, videoRect.bottom)) {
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
