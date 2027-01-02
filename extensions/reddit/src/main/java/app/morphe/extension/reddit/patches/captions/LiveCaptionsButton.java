/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches.captions;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.graphics.Color;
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
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.ui.Dim;

/**
 * The CC button on the video, which shows or hides the captions.
 */
final class LiveCaptionsButton extends LiveCaptionsVideoView<FrameLayout> {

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

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable onTap;

    @Nullable
    private TextView label;
    @Nullable
    private GradientDrawable circleBg;
    private boolean captionsEnabled;
    private boolean hiddenByOwnCaptions;
    private long lastSoundWriteMs;

    private final Runnable hideIdleRunnable = () -> setVisible(false);

    LiveCaptionsButton(Runnable onTap) {
        this.onTap = onTap;
    }

    @Override
    void onPreDraw() {
        position(true);
    }

    void onSoundPlaying(Activity activity, long nowMs) {
        lastSoundWriteMs = nowMs;
        setActivity(activity);
        mainHandler.removeCallbacks(hideIdleRunnable);
        if (!isFullScreen()) {
            mainHandler.postDelayed(hideIdleRunnable, SOUND_ACTIVE_MS);
        }
        attachIfNeeded();
        position(true);
    }

    void setCaptionsEnabled(boolean enabled) {
        if (captionsEnabled == enabled) {
            return;
        }
        captionsEnabled = enabled;
        updateStyle();
    }

    void setHiddenByOwnCaptions(boolean hidden) {
        if (hiddenByOwnCaptions == hidden) {
            return;
        }
        hiddenByOwnCaptions = hidden;
        position(false);
    }

    @Override
    void detach() {
        super.detach();
        lastSoundWriteMs = 0L;
        hiddenByOwnCaptions = false;
    }

    @Override
    void createView(Activity activity, ViewGroup decor) {
        final int targetPx = Dim.dp(TARGET_SIZE_DP);
        final int circlePx = Dim.dp(CIRCLE_SIZE_DP);

        FrameLayout frame = new FrameLayout(activity);
        frame.setClickable(true);
        frame.setFocusable(false);
        frame.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        frame.setElevation(Dim.dp(ELEVATION_DP));
        frame.setVisibility(View.INVISIBLE);
        frame.setOnClickListener(v -> onTap.run());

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
        decor.addView(frame, frameLp);

        view = frame;
        label = tv;
        circleBg = bg;
        updateStyle();
        registerPreDraw();
    }

    @Override
    void detachView() {
        mainHandler.removeCallbacks(hideIdleRunnable);
        label = null;
        circleBg = null;
        super.detachView();
    }

    private void updateStyle() {
        FrameLayout frame = view;
        TextView tv = label;
        GradientDrawable bg = circleBg;
        if (frame == null || tv == null || bg == null) {
            return;
        }
        frame.setAlpha(isFullScreen() ? FULLSCREEN_ALPHA : 1f);
        if (captionsEnabled) {
            tv.setAlpha(1f);
            bg.setStroke(Math.max(1, Dim.dp(STROKE_WIDTH_DP)), Color.WHITE);
        } else {
            tv.setAlpha(OFF_TEXT_ALPHA);
            bg.setStroke(0, Color.TRANSPARENT);
        }
        frame.setContentDescription(str(captionsEnabled
                ? "morphe_auto_captions_button_hide"
                : "morphe_auto_captions_button_show"));
    }

    private void position(boolean allowSearch) {
        FrameLayout frame = view;
        View decor = getDecor();
        Activity activity = getActivity();
        if (frame == null || decor == null || activity == null) {
            return;
        }
        if (hiddenByOwnCaptions) {
            setVisible(false);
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
            size = Dim.dp(TARGET_SIZE_DP);
        }

        final boolean fullScreen = isFullScreen();
        final long now = SystemClock.elapsedRealtime();
        final boolean recentSound = lastSoundWriteMs > 0L && (now - lastSoundWriteMs <= SOUND_ACTIVE_MS);
        if (!fullScreen && !recentSound) {
            setVisible(false);
            return;
        }
        View video = videoFinder.resolve(decor, allowSearch && recentSound, fullScreen, videoRect);
        if (video == null) {
            setVisible(false);
            return;
        }
        final int left;
        final int top;
        if (fullScreen) {
            left = windowW - Dim.dp(FULLSCREEN_RIGHT_MARGIN_DP) - size;
            top = getTopInset(decor) + Dim.dp(FULLSCREEN_CENTER_OFFSET_DP) - size / 2;
            if (left < 0 || top < 0 || left + size > windowW || top + size > windowH) {
                setVisible(false);
                return;
            }
        } else {
            left = videoRect.right - Dim.dp(FEED_RIGHT_INSET_DP) - size;
            top = Math.max(
                    videoRect.top + Dim.dp(FEED_TOP_INSET_DP),
                    Math.round(windowH * FEED_TOP_FLOOR_FRACTION));
            final boolean fits = left >= videoRect.left
                    && left + size <= videoRect.right
                    && top >= videoRect.top
                    && top + size <= videoRect.bottom;
            if (!fits) {
                setVisible(false);
                return;
            }
        }

        showAt(left, top);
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
}
