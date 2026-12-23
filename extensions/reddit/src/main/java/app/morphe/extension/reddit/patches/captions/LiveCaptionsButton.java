/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches.captions;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;

final class LiveCaptionsButton {

    private static final float TARGET_SIZE_DP = 44f;
    private static final float CIRCLE_SIZE_DP = 32f;
    private static final float TEXT_SIZE_SP = 12f;
    private static final float STROKE_WIDTH_DP = 1.5f;
    private static final float ELEVATION_DP = 20f;
    private static final float FULLSCREEN_RIGHT_MARGIN_DP = 52f;
    private static final float FULLSCREEN_CENTER_OFFSET_DP = 28f;
    private static final float FEED_RIGHT_INSET_DP = 4f;
    private static final float FEED_TOP_INSET_DP = 4f;
    private static final float FEED_TOP_FLOOR_FRACTION = 0.18f;
    private static final float FULLSCREEN_ALPHA = 0.7f;
    private static final float OFF_TEXT_ALPHA = 0.55f;
    private static final int CIRCLE_COLOR = 0x99000000;
    private static final long SOUND_ACTIVE_MS = 1500L;

    private final LiveCaptionsVideoFinder videoFinder = new LiveCaptionsVideoFinder();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Rect tmpRect = new Rect();
    private final Runnable onTap;

    private WeakReference<Activity> activityRef;
    private WeakReference<View> decorRef;
    private FrameLayout container;
    private TextView label;
    private GradientDrawable circleBg;
    private boolean preDrawRegistered;
    private boolean captionsEnabled;
    private boolean hiddenByOwnCaptions;
    private long lastSoundWriteMs;

    private final ViewTreeObserver.OnPreDrawListener preDrawListener = () -> {
        position(true);
        return true;
    };

    private final Runnable hideIdleRunnable = () -> {
        Activity activity = activityRef != null ? activityRef.get() : null;
        if (activity == null || LiveCaptionsVideoFinder.isFullScreen(activity)) {
            return;
        }
        FrameLayout frame = container;
        if (frame != null && frame.getVisibility() != View.INVISIBLE) {
            frame.setVisibility(View.INVISIBLE);
        }
    };

    LiveCaptionsButton(Runnable onTap) {
        this.onTap = onTap;
    }

    void onActivityResumed(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        Activity previous = activityRef != null ? activityRef.get() : null;
        if (previous != activity) {
            detachView();
            activityRef = new WeakReference<>(activity);
        }
        updateStyle();
    }

    void onSoundPlaying(Activity activity, long nowMs) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        lastSoundWriteMs = nowMs;
        Activity previous = activityRef != null ? activityRef.get() : null;
        if (previous != activity) {
            detachView();
            activityRef = new WeakReference<>(activity);
        }
        mainHandler.removeCallbacks(hideIdleRunnable);
        if (!LiveCaptionsVideoFinder.isFullScreen(activity)) {
            mainHandler.postDelayed(hideIdleRunnable, SOUND_ACTIVE_MS);
        }
        attachIfNeeded();
        if (container != null) {
            updateStyle();
            position(true);
        }
    }

    void setCaptionsEnabled(boolean enabled) {
        captionsEnabled = enabled;
        updateStyle();
    }

    void setHiddenByOwnCaptions(boolean hidden) {
        if (hiddenByOwnCaptions == hidden) {
            return;
        }
        hiddenByOwnCaptions = hidden;
        if (container != null) {
            if (hidden) {
                container.setVisibility(View.INVISIBLE);
            } else {
                position(false);
            }
        }
    }

    void detach() {
        detachView();
        activityRef = null;
        lastSoundWriteMs = 0L;
        hiddenByOwnCaptions = false;
    }

    void hideAndDetach() {
        detachView();
        lastSoundWriteMs = 0L;
        hiddenByOwnCaptions = false;
    }

    private void attachIfNeeded() {
        Activity activity = activityRef != null ? activityRef.get() : null;
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        Window window = activity.getWindow();
        if (window == null) {
            return;
        }
        View decor = window.getDecorView();
        if (!(decor instanceof ViewGroup decorGroup)) {
            return;
        }
        if (container != null && container.getParent() == decorGroup) {
            registerPreDraw();
            return;
        }
        detachView();

        final int targetPx = dp(activity, TARGET_SIZE_DP);
        final int circlePx = dp(activity, CIRCLE_SIZE_DP);

        FrameLayout frame = new FrameLayout(activity);
        frame.setClickable(true);
        frame.setFocusable(false);
        frame.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        frame.setElevation(dp(activity, ELEVATION_DP));
        frame.setVisibility(View.INVISIBLE);
        frame.setOnClickListener(v -> {
            if (onTap != null) {
                onTap.run();
            }
        });

        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(CIRCLE_COLOR);

        TextView tv = new TextView(activity);
        tv.setText("CC");
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, TEXT_SIZE_SP);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setIncludeFontPadding(false);
        tv.setBackground(bg);
        tv.setClickable(false);
        tv.setFocusable(false);
        tv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

        FrameLayout.LayoutParams circleLp = new FrameLayout.LayoutParams(
                circlePx,
                circlePx,
                Gravity.CENTER);
        frame.addView(tv, circleLp);

        FrameLayout.LayoutParams frameLp = new FrameLayout.LayoutParams(
                targetPx,
                targetPx,
                Gravity.TOP | Gravity.LEFT);
        decorGroup.addView(frame, frameLp);
        decorGroup.bringChildToFront(frame);

        container = frame;
        label = tv;
        circleBg = bg;
        decorRef = new WeakReference<>(decorGroup);
        updateStyle();
        registerPreDraw();
    }

    private void detachView() {
        mainHandler.removeCallbacks(hideIdleRunnable);
        unregisterPreDraw();
        videoFinder.reset();
        decorRef = null;
        FrameLayout frame = container;
        container = null;
        label = null;
        circleBg = null;
        if (frame != null) {
            ViewParent parent = frame.getParent();
            if (parent instanceof ViewGroup vg) {
                vg.removeView(frame);
            }
        }
    }

    private void registerPreDraw() {
        if (preDrawRegistered) {
            return;
        }
        View decor = decorRef != null ? decorRef.get() : null;
        if (decor == null) {
            return;
        }
        ViewTreeObserver vto = decor.getViewTreeObserver();
        if (vto != null && vto.isAlive()) {
            vto.addOnPreDrawListener(preDrawListener);
            preDrawRegistered = true;
        }
    }

    private void unregisterPreDraw() {
        if (!preDrawRegistered) {
            return;
        }
        preDrawRegistered = false;
        View decor = decorRef != null ? decorRef.get() : null;
        if (decor == null) {
            return;
        }
        ViewTreeObserver vto = decor.getViewTreeObserver();
        if (vto != null && vto.isAlive()) {
            vto.removeOnPreDrawListener(preDrawListener);
        }
    }

    private void updateStyle() {
        FrameLayout frame = container;
        TextView tv = label;
        GradientDrawable bg = circleBg;
        if (frame == null || tv == null || bg == null) {
            return;
        }
        Context ctx = frame.getContext();
        Activity activity = activityRef != null ? activityRef.get() : null;
        final boolean fullScreen = LiveCaptionsVideoFinder.isFullScreen(activity);
        frame.setAlpha(fullScreen ? FULLSCREEN_ALPHA : 1f);
        if (captionsEnabled) {
            tv.setAlpha(1f);
            bg.setStroke(Math.max(1, dp(ctx, STROKE_WIDTH_DP)), Color.WHITE);
        } else {
            tv.setAlpha(OFF_TEXT_ALPHA);
            bg.setStroke(0, Color.TRANSPARENT);
        }
        frame.setContentDescription(str(captionsEnabled
                ? "morphe_auto_captions_button_hide"
                : "morphe_auto_captions_button_show"));
    }

    private void position(boolean allowSearch) {
        FrameLayout frame = container;
        View decor = decorRef != null ? decorRef.get() : null;
        Activity activity = activityRef != null ? activityRef.get() : null;
        if (frame == null || decor == null || activity == null) {
            return;
        }
        if (hiddenByOwnCaptions) {
            if (frame.getVisibility() != View.INVISIBLE) {
                frame.setVisibility(View.INVISIBLE);
            }
            return;
        }
        int windowW = decor.getWidth();
        int windowH = decor.getHeight();
        if (windowW <= 0 || windowH <= 0) {
            DisplayMetrics dm = activity.getResources().getDisplayMetrics();
            windowW = dm.widthPixels;
            windowH = dm.heightPixels;
        }
        int size = frame.getWidth();
        if (size <= 0) {
            size = dp(activity, TARGET_SIZE_DP);
        }

        final boolean fullScreen = LiveCaptionsVideoFinder.isFullScreen(activity);
        final long now = SystemClock.elapsedRealtime();
        final boolean recentSound = lastSoundWriteMs > 0L && (now - lastSoundWriteMs <= SOUND_ACTIVE_MS);
        if (!fullScreen && !recentSound) {
            if (frame.getVisibility() != View.INVISIBLE) {
                frame.setVisibility(View.INVISIBLE);
            }
            return;
        }
        View video = videoFinder.resolve(decor, allowSearch && recentSound, fullScreen, tmpRect);
        if (video == null) {
            if (frame.getVisibility() != View.INVISIBLE) {
                frame.setVisibility(View.INVISIBLE);
            }
            return;
        }
        final int left;
        final int top;
        if (fullScreen) {
            left = windowW - dp(activity, FULLSCREEN_RIGHT_MARGIN_DP) - size;
            top = getTopInset(decor) + dp(activity, FULLSCREEN_CENTER_OFFSET_DP) - size / 2;
            if (left < 0 || top < 0 || left + size > windowW || top + size > windowH) {
                if (frame.getVisibility() != View.INVISIBLE) {
                    frame.setVisibility(View.INVISIBLE);
                }
                return;
            }
        } else {
            left = tmpRect.right - dp(activity, FEED_RIGHT_INSET_DP) - size;
            top = Math.max(
                    tmpRect.top + dp(activity, FEED_TOP_INSET_DP),
                    Math.round(windowH * FEED_TOP_FLOOR_FRACTION));
            final boolean fits = left >= tmpRect.left
                    && left + size <= tmpRect.right
                    && top >= tmpRect.top
                    && top + size <= tmpRect.bottom;
            if (!fits) {
                if (frame.getVisibility() != View.INVISIBLE) {
                    frame.setVisibility(View.INVISIBLE);
                }
                return;
            }
        }

        if (Math.abs(frame.getTranslationX() - left) > 0.5f) {
            frame.setTranslationX(left);
        }
        if (Math.abs(frame.getTranslationY() - top) > 0.5f) {
            frame.setTranslationY(top);
        }
        if (frame.getVisibility() != View.VISIBLE) {
            frame.setVisibility(View.VISIBLE);
        }
    }

    @SuppressWarnings("deprecation")
    private static int getTopInset(View decor) {
        WindowInsets insets = decor.getRootWindowInsets();
        if (insets == null) {
            return 0;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return insets.getInsets(WindowInsets.Type.systemBars()).top;
        }
        return insets.getSystemWindowInsetTop();
    }

    private static int dp(Context context, float value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, context.getResources().getDisplayMetrics()));
    }
}
