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
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewGroupOverlay;
import android.view.animation.LinearInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.LinkedHashMap;
import java.util.Map;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import kotlin.jvm.functions.Function1;

/**
 * Upvotes a post in the feed when it is double-tapped. A single tap opens the post
 * after the double-tap timeout.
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
     * Post click event of the feed. Interface added during patching.
     */
    public interface ClickEvent {
        // Methods are added during patching.
        String patch_getLinkId();

        @Nullable
        Object patch_getTransitionParams();

        /**
         * @return The ClickLocation enum, or null for image clicks.
         */
        @Nullable
        Object patch_getClickLocation();
    }

    /**
     * Bounds of a clicked post. Interface added during patching.
     */
    public interface TransitionParams {
        // Methods are added during patching.
        @Nullable
        RectF patch_getPostBounds();

        @Nullable
        RectF patch_getPostMediaBounds();
    }

    /**
     * First tap on a post, which waits for a second tap before it is sent.
     */
    private static final class PendingClick {
        final String linkId;
        final Function1<Object, Object> onEvent;
        final Object event;
        @Nullable
        final RectF postBounds;
        final long time = SystemClock.uptimeMillis();

        PendingClick(String linkId, Function1<Object, Object> onEvent, Object event) {
            this.linkId = linkId;
            this.onEvent = onEvent;
            this.event = event;
            this.postBounds = getPostBounds(event);
        }
    }

    /**
     * Wraps the onEvent function of the feed, which receives all feed events.
     * Must be a named class (not a lambda) so the extension shrinker keeps invoke.
     */
    private static final class OnEventWrapper implements Function1<Object, Object> {
        private final Function1<Object, Object> onEvent;

        OnEventWrapper(Function1<Object, Object> onEvent) {
            this.onEvent = onEvent;
        }

        @Override
        public Object invoke(Object event) {
            try {
                if (Settings.DOUBLE_TAP_UPVOTE.get() && interceptPostClick(onEvent, event)) {
                    return null;
                }
            } catch (Exception ex) {
                Logger.printException(() -> "invoke failure", ex);
            }
            return onEvent.invoke(event);
        }
    }

    private static final int MAX_SCORE_BARS = 200;
    private static final float SCORE_BARS_LOAD_FACTOR = 0.75f;

    /**
     * Gallery clicks are debounced by 500 ms, so they wait twice the double-tap timeout.
     */
    private static final String GALLERY_CLICK_EVENT_NAME = "OnClickGalleryImage";
    private static final int GALLERY_TIMEOUT_MULTIPLIER = 2;

    private static final float ARROW_SIZE_DP = 72f;
    private static final float ARROW_CORNER_RADIUS_DP = 2f;
    private static final float ARROW_VIEWPORT_SIZE = 24f;
    private static final int REDDIT_ORANGE = 0xFFFF4500;
    private static final int FULL_ALPHA = 255;

    private static final long ANIMATION_DURATION_MS = 630L;
    private static final float INTRO_END_MS = 180f;
    private static final float OUTRO_START_MS = 430f;
    private static final float OUTRO_DURATION_MS = 200f;
    private static final float PEAK_PROGRESS = 0.65f;
    private static final float MIN_SCALE = 0.6f;
    private static final float SCALE_OVERSHOOT = 0.5f;
    private static final float MAX_SCALE = 1.1f;
    private static final float SETTLE_DELTA = 0.1f;

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    /**
     * Latest score bar of each post, by link id. Access ordered, so the posts not seen
     * for the longest time are removed first.
     */
    private static final Map<String, ScoreBar> SCORE_BARS =
            new LinkedHashMap<>(MAX_SCORE_BARS, SCORE_BARS_LOAD_FACTOR, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, ScoreBar> eldest) {
                    return size() > MAX_SCORE_BARS;
                }
            };

    private static final Runnable SEND_PENDING_CLICK = DoubleTapUpvotePatch::sendPendingClick;

    private static final int[] viewLocationInWindow = new int[2];

    // Fields below are only used on the main thread.

    @Nullable
    private static PendingClick pendingClick;

    /**
     * Second tap, tracked with touch events because a second tap on an image or gallery
     * sends no click event.
     */
    private static boolean trackingSecondTap;
    private static float secondTapDownX;
    private static float secondTapDownY;
    private static int touchSlop;
    @Nullable
    private static WeakReference<View> touchedView;

    /**
     * Post of a double tap found with touch events. The click event of its second tap is ignored.
     */
    @Nullable
    private static String doubleTappedLinkId;
    private static long doubleTappedUntil;

    @Nullable
    private static ValueAnimator activeAnimator;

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
    public static void onScoreBarCreated(ScoreBar scoreBar) {
        try {
            if (!Settings.DOUBLE_TAP_UPVOTE.get()) {
                return;
            }

            String linkId = scoreBar.patch_getLinkId();
            if (linkId != null) {
                synchronized (SCORE_BARS) {
                    SCORE_BARS.put(linkId, scoreBar);
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onScoreBarCreated failure", ex);
        }
    }

    /**
     * Injection point.
     */
    @SuppressWarnings("unchecked")
    public static Function1<?, ?> wrapOnEvent(Function1<?, ?> onEvent) {
        try {
            if (!Settings.DOUBLE_TAP_UPVOTE.get() || onEvent instanceof OnEventWrapper) {
                return onEvent;
            }

            return new OnEventWrapper((Function1<Object, Object>) onEvent);
        } catch (Exception ex) {
            Logger.printException(() -> "wrapOnEvent failure", ex);
            return onEvent;
        }
    }

    /**
     * Injection point. Called with every touch event that enters Compose.
     */
    public static void onComposeTouchEvent(View view, MotionEvent event) {
        try {
            PendingClick click = pendingClick;
            if (click == null) {
                // No tap waits for a second tap. Also always the case if the setting is off.
                return;
            }

            // Window coordinates, the same as the post bounds.
            view.getLocationInWindow(viewLocationInWindow);
            final float x = event.getX() + viewLocationInWindow[0];
            final float y = event.getY() + viewLocationInWindow[1];

            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    trackingSecondTap = true;
                    secondTapDownX = x;
                    secondTapDownY = y;
                    touchSlop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
                    touchedView = new WeakReference<>(view);
                }
                case MotionEvent.ACTION_MOVE -> {
                    if (isOutsideTouchSlop(x, y)) {
                        trackingSecondTap = false;
                    }
                }
                case MotionEvent.ACTION_UP -> {
                    if (!trackingSecondTap) {
                        return;
                    }
                    trackingSecondTap = false;

                    final long now = SystemClock.uptimeMillis();
                    if (now - click.time > ViewConfiguration.getDoubleTapTimeout()
                            || isOutsideTouchSlop(x, y)
                            || (click.postBounds != null && !click.postBounds.contains(x, y))) {
                        return;
                    }

                    MAIN_HANDLER.removeCallbacks(SEND_PENDING_CLICK);
                    pendingClick = null;
                    doubleTappedLinkId = click.linkId;
                    doubleTappedUntil = now + ViewConfiguration.getDoubleTapTimeout();
                    onDoubleTap(click);
                }
                case MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL ->
                        trackingSecondTap = false;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onComposeTouchEvent failure", ex);
        }
    }

    private static void sendPendingClick() {
        try {
            PendingClick click = pendingClick;
            pendingClick = null;
            if (click != null) {
                click.onEvent.invoke(click.event);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "sendPendingClick failure", ex);
        }
    }

    private static boolean isOutsideTouchSlop(float x, float y) {
        return Math.hypot(x - secondTapDownX, y - secondTapDownY) >= touchSlop;
    }

    /**
     * @return If the event is a post click that is delayed or ignored.
     */
    private static boolean interceptPostClick(Function1<Object, Object> onEvent, Object event) {
        String linkId = getPostClickLinkId(event);
        if (linkId == null) {
            return false;
        }

        String doubleTapped = doubleTappedLinkId;
        doubleTappedLinkId = null;
        if (linkId.equals(doubleTapped) && SystemClock.uptimeMillis() <= doubleTappedUntil) {
            // Click event of a second tap that was already handled.
            return true;
        }

        PendingClick click = pendingClick;
        if (click != null) {
            MAIN_HANDLER.removeCallbacks(SEND_PENDING_CLICK);
            if (linkId.equals(click.linkId)) {
                pendingClick = null;
                onDoubleTap(click);
                return true;
            }

            // Tap on another post. Send the first tap now.
            sendPendingClick();
        }

        pendingClick = new PendingClick(linkId, onEvent, event);
        trackingSecondTap = false;

        long timeout = ViewConfiguration.getDoubleTapTimeout();
        if (GALLERY_CLICK_EVENT_NAME.equals(event.getClass().getSimpleName())) {
            timeout *= GALLERY_TIMEOUT_MULTIPLIER;
        }
        MAIN_HANDLER.postDelayed(SEND_PENDING_CLICK, timeout);
        return true;
    }

    /**
     * @return The link id if the event is a click that opens a post, otherwise null.
     */
    @Nullable
    private static String getPostClickLinkId(Object event) {
        if (!(event instanceof ClickEvent clickEvent)) {
            return null;
        }

        Object location = clickEvent.patch_getClickLocation();
        if (location != null) {
            // Clicks on other parts of a post, such as the community name, are not delayed.
            String name = ((Enum<?>) location).name();
            if (!name.equals("TITLE") && !name.equals("BODY")
                    && !name.equals("MEDIA") && !name.equals("BACKGROUND")) {
                return null;
            }
        }

        return clickEvent.patch_getLinkId();
    }

    @Nullable
    private static RectF getPostBounds(Object event) {
        if (!(((ClickEvent) event).patch_getTransitionParams() instanceof TransitionParams params)) {
            return null;
        }

        RectF bounds = params.patch_getPostBounds();
        if (bounds == null || bounds.isEmpty()) {
            bounds = params.patch_getPostMediaBounds();
            if (bounds == null || bounds.isEmpty()) {
                return null;
            }
        }
        return new RectF(bounds);
    }

    private static void onDoubleTap(PendingClick click) {
        ScoreBar scoreBar;
        synchronized (SCORE_BARS) {
            scoreBar = SCORE_BARS.get(click.linkId);
        }
        if (scoreBar == null) {
            Logger.printDebug(() -> "No score bar found for: " + click.linkId);
            return;
        }

        if (!scoreBar.patch_isUpvoted()) {
            click.onEvent.invoke(scoreBar.patch_newUpvoteEvent());
        }

        View view = touchedView == null ? null : touchedView.get();
        if (view != null && ValueAnimator.areAnimatorsEnabled()
                && view.getRootView() instanceof ViewGroup rootView) {
            showUpvoteAnimation(rootView, click.postBounds);
        }
    }

    private static void showUpvoteAnimation(ViewGroup rootView, @Nullable RectF postBounds) {
        // Center of the visible part of the post.
        RectF area = new RectF(0, 0, rootView.getWidth(), rootView.getHeight());
        if (postBounds != null && !area.intersect(postBounds)) {
            area.set(postBounds);
        }

        final float density = rootView.getResources().getDisplayMetrics().density;
        final int halfSize = Math.round(ARROW_SIZE_DP * density) / 2;
        final int centerX = Math.round(area.centerX());
        final int centerY = Math.round(area.centerY());

        UpvoteArrowDrawable drawable = new UpvoteArrowDrawable(density);
        drawable.setBounds(centerX - halfSize, centerY - halfSize, centerX + halfSize, centerY + halfSize);

        if (activeAnimator != null) {
            activeAnimator.cancel();
        }
        ViewGroupOverlay overlay = rootView.getOverlay();
        overlay.add(drawable);

        ValueAnimator animator = ValueAnimator.ofFloat(0f, ANIMATION_DURATION_MS);
        animator.setDuration(ANIMATION_DURATION_MS);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(animation -> {
            final float time = (Float) animation.getAnimatedValue();
            float scale = 1f;
            float alpha = 1f;
            if (time <= INTRO_END_MS) {
                final float progress = time / INTRO_END_MS;
                alpha = 1f - (1f - progress) * (1f - progress);
                if (progress <= PEAK_PROGRESS) {
                    final float rest = 1f - progress / PEAK_PROGRESS;
                    scale = MIN_SCALE + SCALE_OVERSHOOT * (1f - rest * rest);
                } else {
                    scale = MAX_SCALE - SETTLE_DELTA * ((progress - PEAK_PROGRESS) / (1f - PEAK_PROGRESS));
                }
            } else if (time > OUTRO_START_MS) {
                final float progress = (time - OUTRO_START_MS) / OUTRO_DURATION_MS;
                alpha = 1f - progress * progress;
            }
            drawable.setProgress(scale, alpha);
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                overlay.remove(drawable);
                if (activeAnimator == animator) {
                    activeAnimator = null;
                }
            }
        });
        activeAnimator = animator;
        animator.start();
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
            // Upvote arrow in a 24x24 viewport.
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
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
            fillPaint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override
        @SuppressWarnings("deprecation")
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
