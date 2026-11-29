/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5570
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.CornerPathEffect;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.ActionMode;
import android.view.KeyEvent;
import android.view.KeyboardShortcutGroup;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.SearchEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewGroupOverlay;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.animation.LinearInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import kotlin.jvm.functions.Function1;

/**
 * Allows double-tapping a post in the feed to upvote it and play an upvote animation.
 */
@SuppressWarnings("unused")
public final class DoubleTapUpvotePatch {

    /**
     * Score bar of a post in the feed. Interface added during patching.
     */
    public interface ScoreBar {
        // Methods are added during patching.
        String patch_getLinkId();

        boolean patch_isUpvoted();

        Object patch_newUpvoteEvent();
    }

    /**
     * Post click event in the feed. Interface added during patching.
     */
    public interface ClickEvent {
        // Methods are added during patching.
        String patch_getLinkId();

        @Nullable
        Object patch_getTransitionParams();

        @Nullable
        Object patch_getClickLocation();
    }

    /**
     * Transition bounds of a clicked feed post. Interface added during patching.
     */
    public interface TransitionParams {
        // Methods are added during patching.
        @Nullable
        RectF patch_getPostBounds();

        @Nullable
        RectF patch_getPostMediaBounds();
    }

    private static final int MAX_SCORE_BARS = 200;
    private static final int SCORE_BAR_MAP_CAPACITY = 256;
    private static final float SCORE_BAR_LOAD_FACTOR = 0.75f;
    private static final String GALLERY_CLICK_EVENT_NAME = "OnClickGalleryImage";

    private static final float ARROW_SIZE_DP = 72f;
    private static final float ARROW_CORNER_RADIUS_DP = 2f;
    private static final float ARROW_VIEWPORT_SIZE = 24f;
    private static final int REDDIT_ORANGE = 0xFFFF4500;
    private static final int FULL_ALPHA = 255;

    private static final long ANIMATION_DURATION_MS = 630L;
    private static final float ANIMATION_END_VALUE = 630f;
    private static final float INTRO_END_MS = 180f;
    private static final float OUTRO_START_MS = 430f;
    private static final float OUTRO_DURATION_MS = 200f;
    private static final float PEAK_PROGRESS = 0.65f;
    private static final float MIN_SCALE = 0.6f;
    private static final float SCALE_OVERSHOOT = 0.5f;
    private static final float MAX_SCALE = 1.1f;
    private static final float SETTLE_DELTA = 0.1f;

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private static final Map<String, ScoreBar> SCORE_BARS =
            new LinkedHashMap<>(SCORE_BAR_MAP_CAPACITY, SCORE_BAR_LOAD_FACTOR, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, ScoreBar> eldest) {
                    return size() > MAX_SCORE_BARS;
                }
            };

    @Nullable
    private static WeakReference<Activity> currentActivityRef;

    @Nullable
    private static String pendingLinkId;
    @Nullable
    private static Function1<Object, Object> pendingOrig;
    @Nullable
    private static Object pendingEvent;
    @Nullable
    private static RectF pendingRect;
    private static long pendingTapTime;
    private static boolean downValid;
    private static float downX;
    private static float downY;
    @Nullable
    private static String swallowLinkId;
    private static long swallowUntil;
    @Nullable
    private static ValueAnimator activeAnimator;

    private static final Runnable PENDING_RUNNABLE = () -> {
        Function1<Object, Object> orig = pendingOrig;
        Object event = pendingEvent;
        clearPending();
        if (orig != null && event != null) {
            orig.invoke(event);
        }
    };

    private DoubleTapUpvotePatch() {
    }

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     */
    public static void onMainActivityResumed(@Nullable Activity activity) {
        try {
            if (activity == null || !Settings.DOUBLE_TAP_UPVOTE.get()) {
                return;
            }
            currentActivityRef = new WeakReference<>(activity);
            installWindowCallback(activity);
        } catch (Exception ex) {
            Logger.printException(() -> "onMainActivityResumed failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onMainActivityPaused() {
        try {
            if (!Settings.DOUBLE_TAP_UPVOTE.get()) {
                return;
            }
            currentActivityRef = null;
            if (activeAnimator != null) {
                activeAnimator.cancel();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onMainActivityPaused failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void registerScoreBar(@Nullable ScoreBar bar) {
        try {
            if (bar == null || !Settings.DOUBLE_TAP_UPVOTE.get()) {
                return;
            }
            String linkId = bar.patch_getLinkId();
            if (linkId != null) {
                synchronized (SCORE_BARS) {
                    SCORE_BARS.put(linkId, bar);
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "registerScoreBar failure", ex);
        }
    }

    /**
     * Injection point.
     */
    @SuppressWarnings("unchecked")
    @Nullable
    public static Function1<?, ?> wrapFeedSink(@Nullable Function1<?, ?> orig) {
        try {
            if (orig == null || orig instanceof FeedSinkWrapper || !Settings.DOUBLE_TAP_UPVOTE.get()) {
                return orig;
            }
            return new FeedSinkWrapper((Function1<Object, Object>) orig);
        } catch (Exception ex) {
            Logger.printException(() -> "wrapFeedSink failure", ex);
            return orig;
        }
    }

    // Must be a named class (not a lambda) so the extension shrinker keeps invoke.
    private static final class FeedSinkWrapper implements Function1<Object, Object> {
        private final Function1<Object, Object> orig;

        FeedSinkWrapper(Function1<Object, Object> orig) {
            this.orig = orig;
        }

        @Override
        public Object invoke(Object event) {
            if (event == null || !Settings.DOUBLE_TAP_UPVOTE.get()) {
                return orig.invoke(event);
            }
            String linkId = extractSupportedLinkId(event);
            if (linkId == null) {
                return orig.invoke(event);
            }
            if (swallowLinkId != null
                    && linkId.equals(swallowLinkId)
                    && SystemClock.uptimeMillis() <= swallowUntil) {
                swallowLinkId = null;
                return null;
            }
            swallowLinkId = null;
            if (pendingLinkId != null && linkId.equals(pendingLinkId)) {
                MAIN_HANDLER.removeCallbacks(PENDING_RUNNABLE);
                clearPending();
                handleDoubleTap(orig, linkId, event);
                return null;
            }
            if (pendingLinkId != null) {
                MAIN_HANDLER.removeCallbacks(PENDING_RUNNABLE);
                PENDING_RUNNABLE.run();
            }
            pendingLinkId = linkId;
            pendingOrig = orig;
            pendingEvent = event;
            pendingRect = extractRect(event);
            pendingTapTime = SystemClock.uptimeMillis();
            downValid = false;
            // Galleries debounce clicks by 500 ms, so wait twice the double-tap timeout.
            final long timeout = GALLERY_CLICK_EVENT_NAME.equals(event.getClass().getSimpleName())
                    ? 2L * ViewConfiguration.getDoubleTapTimeout()
                    : ViewConfiguration.getDoubleTapTimeout();
            MAIN_HANDLER.postDelayed(PENDING_RUNNABLE, timeout);
            return null;
        }
    }

    private static void clearPending() {
        pendingLinkId = null;
        pendingOrig = null;
        pendingEvent = null;
        pendingRect = null;
        pendingTapTime = 0L;
        downValid = false;
    }

    private static void installWindowCallback(Activity activity) {
        Window window = activity.getWindow();
        if (window == null) {
            return;
        }
        Window.Callback orig = window.getCallback();
        if (orig == null || orig instanceof DoubleTapWindowCallback) {
            return;
        }
        window.setCallback(new DoubleTapWindowCallback(orig));
    }

    private static int touchSlop() {
        WeakReference<Activity> ref = currentActivityRef;
        Activity activity = ref != null ? ref.get() : null;
        Context context = activity != null ? activity : Utils.getContext();
        return ViewConfiguration.get(context).getScaledTouchSlop();
    }

    private static void onWindowTouch(MotionEvent ev) {
        if (pendingLinkId == null || !Settings.DOUBLE_TAP_UPVOTE.get()) {
            return;
        }
        final int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (ev.getPointerCount() == 1) {
                downX = ev.getX();
                downY = ev.getY();
                downValid = true;
            } else {
                downValid = false;
            }
            return;
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_CANCEL) {
            downValid = false;
            return;
        }
        if (action == MotionEvent.ACTION_MOVE && downValid) {
            if (Math.hypot(ev.getX() - downX, ev.getY() - downY) >= touchSlop()) {
                downValid = false;
            }
            return;
        }
        if (action == MotionEvent.ACTION_UP && downValid) {
            downValid = false;
            if (SystemClock.uptimeMillis() - pendingTapTime > ViewConfiguration.getDoubleTapTimeout()) {
                return;
            }
            if (Math.hypot(ev.getX() - downX, ev.getY() - downY) >= touchSlop()) {
                return;
            }
            if (pendingRect != null && !pendingRect.contains(ev.getX(), ev.getY())) {
                return;
            }
            Function1<Object, Object> orig = pendingOrig;
            String linkId = pendingLinkId;
            Object event = pendingEvent;
            if (orig == null || linkId == null || event == null) {
                return;
            }
            MAIN_HANDLER.removeCallbacks(PENDING_RUNNABLE);
            clearPending();
            // Reddit debounces image/gallery clicks by 500 ms; swallow a delayed second click event.
            swallowLinkId = linkId;
            swallowUntil = SystemClock.uptimeMillis() + ViewConfiguration.getDoubleTapTimeout();
            handleDoubleTap(orig, linkId, event);
        }
    }

    @Nullable
    private static String extractSupportedLinkId(Object event) {
        try {
            if (!(event instanceof ClickEvent clickEvent)) {
                return null;
            }
            Object location = clickEvent.patch_getClickLocation();
            if (location != null) {
                if (!(location instanceof Enum<?> enumLocation)) {
                    return null;
                }
                String name = enumLocation.name();
                if (!"MEDIA".equals(name)
                        && !"BACKGROUND".equals(name)
                        && !"TITLE".equals(name)
                        && !"BODY".equals(name)) {
                    return null;
                }
            }
            return clickEvent.patch_getLinkId();
        } catch (Exception ex) {
            Logger.printException(() -> "extractSupportedLinkId failure", ex);
            return null;
        }
    }

    private static void handleDoubleTap(Function1<Object, Object> orig, String linkId, Object event) {
        ScoreBar bar;
        synchronized (SCORE_BARS) {
            bar = SCORE_BARS.get(linkId);
        }
        if (bar == null) {
            return;
        }
        try {
            if (!bar.patch_isUpvoted()) {
                orig.invoke(bar.patch_newUpvoteEvent());
            }
        } catch (Exception ex) {
            Logger.printException(() -> "handleDoubleTap failure", ex);
            return;
        }
        playUpvoteAnimation(event);
    }

    private static void playUpvoteAnimation(Object event) {
        if (!ValueAnimator.areAnimatorsEnabled()) {
            return;
        }
        WeakReference<Activity> ref = currentActivityRef;
        Activity activity = ref != null ? ref.get() : null;
        if (activity == null || activity.isFinishing() || activity.isDestroyed() || activity.getWindow() == null) {
            return;
        }
        View decor = activity.getWindow().getDecorView();
        if (!(decor instanceof ViewGroup group)) {
            return;
        }

        float[] center = resolveCenter(event, group);
        final float density = group.getResources().getDisplayMetrics().density;
        final int size = Math.round(ARROW_SIZE_DP * density);
        UpvoteArrowDrawable drawable = new UpvoteArrowDrawable(density);
        drawable.setBounds(
                Math.round(center[0]) - size / 2,
                Math.round(center[1]) - size / 2,
                Math.round(center[0]) + size / 2,
                Math.round(center[1]) + size / 2
        );
        if (activeAnimator != null) {
            activeAnimator.cancel();
        }
        ViewGroupOverlay overlay = group.getOverlay();
        overlay.add(drawable);

        ValueAnimator anim = ValueAnimator.ofFloat(0f, ANIMATION_END_VALUE);
        anim.setDuration(ANIMATION_DURATION_MS);
        anim.setInterpolator(new LinearInterpolator());
        anim.addUpdateListener(a -> {
            final float t = (Float) a.getAnimatedValue();
            float scale = 1f;
            float alpha = 1f;
            if (t <= INTRO_END_MS) {
                final float p = t / INTRO_END_MS;
                alpha = 1f - (1f - p) * (1f - p);
                scale = p <= PEAK_PROGRESS
                        ? MIN_SCALE + SCALE_OVERSHOOT * (1f - (1f - p / PEAK_PROGRESS) * (1f - p / PEAK_PROGRESS))
                        : MAX_SCALE - SETTLE_DELTA * ((p - PEAK_PROGRESS) / (1f - PEAK_PROGRESS));
            } else if (t > OUTRO_START_MS) {
                final float p = (t - OUTRO_START_MS) / OUTRO_DURATION_MS;
                alpha = 1f - p * p;
            }
            drawable.setProgress(scale, alpha);
        });
        anim.addListener(new AnimatorListenerAdapter() {
            private void remove() {
                try {
                    overlay.remove(drawable);
                } catch (Exception ex) {
                    Logger.printException(() -> "Failed to remove upvote arrow overlay", ex);
                }
                if (activeAnimator == anim) {
                    activeAnimator = null;
                }
            }

            @Override
            public void onAnimationEnd(Animator a) {
                remove();
            }

            @Override
            public void onAnimationCancel(Animator a) {
                remove();
            }
        });
        activeAnimator = anim;
        anim.start();
    }

    private static float[] resolveCenter(Object event, ViewGroup group) {
        float cx = group.getWidth() / 2f;
        float cy = group.getHeight() / 2f;
        RectF rect = extractRect(event);
        if (rect != null) {
            RectF visible = new RectF(rect);
            final boolean hit = visible.intersect(0f, 0f, group.getWidth(), group.getHeight()) && !visible.isEmpty();
            cx = hit ? visible.centerX() : rect.centerX();
            cy = hit ? visible.centerY() : rect.centerY();
        }
        return new float[]{cx, cy};
    }

    @Nullable
    private static RectF extractRect(Object event) {
        try {
            if (!(event instanceof ClickEvent clickEvent)) {
                return null;
            }
            if (!(clickEvent.patch_getTransitionParams() instanceof TransitionParams params)) {
                return null;
            }
            RectF postBounds = params.patch_getPostBounds();
            if (postBounds != null && !postBounds.isEmpty()) {
                return new RectF(postBounds);
            }
            RectF mediaBounds = params.patch_getPostMediaBounds();
            if (mediaBounds != null && !mediaBounds.isEmpty()) {
                return new RectF(mediaBounds);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "extractRect failure", ex);
        }
        return null;
    }

    private static final class DoubleTapWindowCallback implements Window.Callback {
        private final Window.Callback original;

        DoubleTapWindowCallback(Window.Callback original) {
            this.original = original;
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent event) {
            try {
                onWindowTouch(event);
            } catch (Exception ex) {
                Logger.printException(() -> "onWindowTouch failure", ex);
            }
            return original.dispatchTouchEvent(event);
        }

        @Override
        public boolean dispatchKeyEvent(KeyEvent event) {
            return original.dispatchKeyEvent(event);
        }

        @Override
        public boolean dispatchKeyShortcutEvent(KeyEvent event) {
            return original.dispatchKeyShortcutEvent(event);
        }

        @Override
        public boolean dispatchTrackballEvent(MotionEvent event) {
            return original.dispatchTrackballEvent(event);
        }

        @Override
        public boolean dispatchGenericMotionEvent(MotionEvent event) {
            return original.dispatchGenericMotionEvent(event);
        }

        @Override
        public boolean dispatchPopulateAccessibilityEvent(AccessibilityEvent event) {
            return original.dispatchPopulateAccessibilityEvent(event);
        }

        @Nullable
        @Override
        public View onCreatePanelView(int featureId) {
            return original.onCreatePanelView(featureId);
        }

        @Override
        public boolean onCreatePanelMenu(int featureId, @NonNull Menu menu) {
            return original.onCreatePanelMenu(featureId, menu);
        }

        @Override
        public boolean onPreparePanel(int featureId, @Nullable View view, @NonNull Menu menu) {
            return original.onPreparePanel(featureId, view, menu);
        }

        @Override
        public boolean onMenuOpened(int featureId, @NonNull Menu menu) {
            return original.onMenuOpened(featureId, menu);
        }

        @Override
        public boolean onMenuItemSelected(int featureId, @NonNull MenuItem item) {
            return original.onMenuItemSelected(featureId, item);
        }

        @Override
        public void onWindowAttributesChanged(WindowManager.LayoutParams attrs) {
            original.onWindowAttributesChanged(attrs);
        }

        @Override
        public void onContentChanged() {
            original.onContentChanged();
        }

        @Override
        public void onWindowFocusChanged(boolean hasFocus) {
            original.onWindowFocusChanged(hasFocus);
        }

        @Override
        public void onAttachedToWindow() {
            original.onAttachedToWindow();
        }

        @Override
        public void onDetachedFromWindow() {
            original.onDetachedFromWindow();
        }

        @Override
        public void onPanelClosed(int featureId, @NonNull Menu menu) {
            original.onPanelClosed(featureId, menu);
        }

        @Override
        public boolean onSearchRequested() {
            return original.onSearchRequested();
        }

        @Override
        public boolean onSearchRequested(SearchEvent searchEvent) {
            return original.onSearchRequested(searchEvent);
        }

        @Nullable
        @Override
        public ActionMode onWindowStartingActionMode(ActionMode.Callback callback) {
            return original.onWindowStartingActionMode(callback);
        }

        @Nullable
        @Override
        public ActionMode onWindowStartingActionMode(ActionMode.Callback callback, int type) {
            return original.onWindowStartingActionMode(callback, type);
        }

        @Override
        public void onActionModeStarted(ActionMode mode) {
            original.onActionModeStarted(mode);
        }

        @Override
        public void onActionModeFinished(ActionMode mode) {
            original.onActionModeFinished(mode);
        }

        @Override
        public void onProvideKeyboardShortcuts(List<KeyboardShortcutGroup> data, @Nullable Menu menu, int deviceId) {
            original.onProvideKeyboardShortcuts(data, menu, deviceId);
        }

        @Override
        public void onPointerCaptureChanged(boolean hasCapture) {
            original.onPointerCaptureChanged(hasCapture);
        }
    }

    private static final class UpvoteArrowDrawable extends Drawable {
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path arrowPath = new Path();
        private float scale = MIN_SCALE;
        private int currentAlpha;

        UpvoteArrowDrawable(float density) {
            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(REDDIT_ORANGE);
            fillPaint.setPathEffect(new CornerPathEffect(ARROW_CORNER_RADIUS_DP * density));
        }

        void setProgress(float scale, float alpha) {
            this.scale = scale;
            this.currentAlpha = Math.max(0, Math.min(FULL_ALPHA, Math.round(alpha * FULL_ALPHA)));
            invalidateSelf();
        }

        @Override
        protected void onBoundsChange(@NonNull Rect bounds) {
            arrowPath.reset();
            arrowPath.moveTo(12f, 2.5f);
            arrowPath.lineTo(21.5f, 12.5f);
            arrowPath.lineTo(15.5f, 12.5f);
            arrowPath.lineTo(15.5f, 21f);
            arrowPath.lineTo(8.5f, 21f);
            arrowPath.lineTo(8.5f, 12.5f);
            arrowPath.lineTo(2.5f, 12.5f);
            arrowPath.close();
            Matrix matrix = new Matrix();
            matrix.setScale(bounds.width() / ARROW_VIEWPORT_SIZE, bounds.height() / ARROW_VIEWPORT_SIZE);
            matrix.postTranslate(bounds.left, bounds.top);
            arrowPath.transform(matrix);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            if (currentAlpha <= 0) {
                return;
            }
            Rect bounds = getBounds();
            fillPaint.setAlpha(currentAlpha);
            canvas.save();
            canvas.scale(scale, scale, bounds.exactCenterX(), bounds.exactCenterY());
            canvas.drawPath(arrowPath, fillPaint);
            canvas.restore();
        }

        @Override
        public void setAlpha(int alpha) {
            currentAlpha = alpha;
            invalidateSelf();
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter cf) {
            fillPaint.setColorFilter(cf);
            invalidateSelf();
        }

        @Override
        @SuppressWarnings("deprecation")
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
