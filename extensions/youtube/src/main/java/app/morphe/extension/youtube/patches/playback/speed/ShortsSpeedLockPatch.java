/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6811
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.playback.speed;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.ActionMode;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.SearchEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Instagram Reels-style 2x playback speed controller for YouTube Shorts.
 *
 * <ul>
 *     <li>Hold left or right edge for fast speed (top pill + slide-down hint).</li>
 *     <li>Slide down and release to lock at fast speed.</li>
 *     <li>While locked, swipe down on either edge (or hold and slide down) and release
 *         to return to normal speed. Upward swipes remain native for browsing Shorts.</li>
 *     <li>Tapping the bottom hint directly while locked also unlocks immediately.</li>
 * </ul>
 */
@SuppressWarnings("unused")
public final class ShortsSpeedLockPatch {

    private enum State {
        NORMAL,
        HOLDING,
        LOCKED
    }

    private static final long HOLD_DELAY_MS = 220L;
    private static final long LOCKED_TOAST_MS = 1800L;
    private static final long UNLOCKED_TOAST_MS = 1600L;
    private static final long REAPPLY_LOCKED_MS = 150L;
    private static final long CONFIRM_UNLOCK_MS = 60L;
    private static final long PILL_FADE_IN_MS = 140L;
    private static final long PILL_FADE_OUT_MS = 180L;
    private static final long HINT_ANIM_MS = 120L;
    private static final long HINT_FADE_OUT_MS = 160L;

    private static final float EDGE_FRACTION = 0.30f;
    private static final float TOP_EXCLUDE_FRACTION = 0.08f;
    private static final float BOTTOM_EXCLUDE_FRACTION = 0.88f;
    private static final float DEFAULT_HOLD_SPEED = 2.0f;
    private static final float MAX_HOLD_SPEED = 8.0f;
    private static final float SPEED_EPSILON = 0.05f;
    private static final float SWIPE_DIRECTION_RATIO = 1.15f;
    private static final float HORIZONTAL_CANCEL_FACTOR = 1.5f;

    private static final float LOCK_SLIDE_DP = 42f;
    private static final float LOCK_HYSTERESIS_DP = 30f;
    private static final float UNLOCK_SLIDE_DP = 40f;
    private static final float UNLOCK_HYSTERESIS_DP = 26f;

    private static final int PILL_BG_COLOR = 0x9E1F1F1F;
    private static final int HINT_SHADOW_COLOR = 0xCC000000;
    private static final int PADLOCK_SHADOW_COLOR = 0xB3000000;

    private static final int PILL_PAD_H_DP = 18;
    private static final int PILL_PAD_V_DP = 10;
    private static final int PILL_CORNER_DP = 10;
    private static final int PILL_TOP_MARGIN_DP = 64;
    private static final float PILL_TEXT_SP = 13.5f;
    private static final int OVERLAY_ELEVATION_DP = 14;

    private static final int HINT_PAD_H_DP = 14;
    private static final int HINT_PAD_V_DP = 8;
    private static final int HINT_ICON_SIZE_DP = 13;
    private static final int HINT_ICON_MARGIN_DP = 6;
    private static final int HINT_BOTTOM_MARGIN_DP = 86;
    private static final float HINT_TEXT_SP = 12.5f;
    private static final float HINT_SHADOW_RADIUS_DP = 5f;
    private static final float HINT_STROKE_DP = 1.4f;
    private static final float HINT_ACTIVE_SCALE = 1.05f;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static volatile boolean shortsOpen;
    private static State state = State.NORMAL;

    private static boolean holdTimerArmed;
    private static boolean willLock;

    private static boolean unlockCandidate;
    private static boolean unlockTimerArmed;
    private static boolean unlockGestureActive;
    private static boolean willUnlock;

    private static float startX;
    private static float startY;
    private static long startTime;
    private static int pointerId = MotionEvent.INVALID_POINTER_ID;

    private static float normalSpeed = 1.0f;
    private static float fastSpeed = DEFAULT_HOLD_SPEED;

    private static WeakReference<Activity> activityRef = new WeakReference<>(null);
    private static WeakReference<TextView> topPillRef = new WeakReference<>(null);
    private static WeakReference<LinearLayout> bottomRowRef = new WeakReference<>(null);
    private static WeakReference<PadlockDrawable> bottomLockRef = new WeakReference<>(null);
    private static WeakReference<TextView> bottomTextRef = new WeakReference<>(null);

    private static boolean videoObserverAdded;

    private static final Runnable ENTER_HOLD = ShortsSpeedLockPatch::onHoldTimerFired;
    private static final Runnable ENTER_UNLOCK_HOLD = ShortsSpeedLockPatch::onUnlockHoldTimerFired;
    private static final Runnable HIDE_TOP_PILL = ShortsSpeedLockPatch::fadeOutTopPill;
    private static final Runnable CONFIRM_UNLOCK_SPEED = () -> {
        if (state == State.NORMAL && !VideoInformation.isLiveStream()) {
            RememberPlaybackSpeedPatch.setSpeedmasterActive(false);
            VideoInformation.setShortsPlaybackSpeed(normalSpeed);
        }
    };
    private static final Runnable REAPPLY_LOCKED_SPEED = () -> {
        if (shortsOpen && state == State.LOCKED && !VideoInformation.isLiveStream()) {
            RememberPlaybackSpeedPatch.setSpeedmasterActive(true);
            VideoInformation.setShortsPlaybackSpeed(fastSpeed);
        }
    };

    private ShortsSpeedLockPatch() {
    }

    /**
     * Injection point called from {@code ShortsPlayerState.setOpen(boolean)}.
     */
    public static void onShortsStateChanged(boolean open) {
        try {
            if (!open) {
                if (!shortsOpen && state == State.NORMAL && !holdTimerArmed && !unlockTimerArmed) {
                    return;
                }
                shortsOpen = false;
                MAIN.post(() -> forceReset(false));
                return;
            }
            if (!Settings.SHORTS_SPEED_LOCK.get()) {
                return;
            }
            shortsOpen = true;
            MAIN.post(() -> {
                if (!Settings.SHORTS_SPEED_LOCK.get()) {
                    return;
                }
                ensureVideoObserver();
                ensureWindowCallback();
            });
        } catch (Exception ex) {
            Logger.printException(() -> "onShortsStateChanged failure", ex);
        }
    }

    private static void ensureVideoObserver() {
        if (videoObserverAdded) {
            return;
        }
        videoObserverAdded = true;
        VideoInformation.onVideoIdChange.addObserver(id -> {
            if (shortsOpen && state == State.LOCKED && Settings.SHORTS_SPEED_LOCK.get()) {
                MAIN.removeCallbacks(REAPPLY_LOCKED_SPEED);
                MAIN.postDelayed(REAPPLY_LOCKED_SPEED, REAPPLY_LOCKED_MS);
            }
        });
    }

    private static void ensureWindowCallback() {
        try {
            Activity activity = Utils.getActivity();
            if (activity == null) {
                activity = activityRef.get();
            }
            if (activity == null || activity.isFinishing()) {
                return;
            }
            Window window = activity.getWindow();
            if (window == null) {
                return;
            }
            activityRef = new WeakReference<>(activity);
            Window.Callback current = window.getCallback();
            if (current != null && !(current instanceof SpeedLockWindowCallback)) {
                window.setCallback(new SpeedLockWindowCallback(current, activity));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "ensureWindowCallback failure", ex);
        }
    }

    private static float readCurrentSpeed() {
        final float speed = VideoInformation.getPlaybackSpeed();
        if (!Float.isNaN(speed) && speed > 0f) {
            return speed;
        }
        return 1.0f;
    }

    private static float readFastSpeed() {
        final float speed = CustomPlaybackSpeedPatch.getTapAndHoldSpeed();
        if (!Float.isNaN(speed) && speed > 1.0f && speed <= MAX_HOLD_SPEED) {
            return speed;
        }
        return DEFAULT_HOLD_SPEED;
    }

    private static void cancelTimers() {
        if (holdTimerArmed) {
            holdTimerArmed = false;
            MAIN.removeCallbacks(ENTER_HOLD);
        }
        if (unlockTimerArmed) {
            unlockTimerArmed = false;
            MAIN.removeCallbacks(ENTER_UNLOCK_HOLD);
        }
    }

    private static void onHoldTimerFired() {
        if (!shortsOpen || !holdTimerArmed || state != State.NORMAL
                || !Settings.SHORTS_SPEED_LOCK.get()) {
            return;
        }
        holdTimerArmed = false;
        if (VideoInformation.isLiveStream()) {
            return;
        }
        Activity activity = activityRef.get();
        if (activity == null || activity.isFinishing()) {
            return;
        }
        Window window = activity.getWindow();
        if (window == null) {
            return;
        }

        fastSpeed = readFastSpeed();
        final float currentSpeed = readCurrentSpeed();
        normalSpeed = (currentSpeed > 0f && !Float.isNaN(currentSpeed)
                && currentSpeed < fastSpeed - SPEED_EPSILON) ? currentSpeed : 1.0f;

        state = State.HOLDING;
        willLock = false;

        MAIN.removeCallbacks(CONFIRM_UNLOCK_SPEED);
        RememberPlaybackSpeedPatch.setSpeedmasterActive(true);
        VideoInformation.setShortsPlaybackSpeed(fastSpeed);

        cancelUnderlyingTouch(window);
        haptic(window, HapticFeedbackConstants.LONG_PRESS);

        String label = VideoInformation.formatSpeedStringX(fastSpeed, 0);
        showTopPill(activity, str("morphe_shorts_speed_lock_speed_pill", label), 0L);
        showBottomHint(activity, false, str("morphe_shorts_speed_lock_slide_to_lock", label),
                0.92f, false, false);
    }

    private static void onUnlockHoldTimerFired() {
        if (!shortsOpen || !unlockTimerArmed || state != State.LOCKED
                || !Settings.SHORTS_SPEED_LOCK.get()) {
            return;
        }
        unlockTimerArmed = false;
        if (unlockGestureActive) {
            return;
        }
        Activity activity = activityRef.get();
        if (activity == null || activity.isFinishing()) {
            return;
        }
        Window window = activity.getWindow();
        if (window == null) {
            return;
        }
        claimUnlockGesture(activity, window);
    }

    private static void claimUnlockGesture(Activity activity, Window window) {
        cancelTimers();
        unlockGestureActive = true;
        willUnlock = false;
        cancelUnderlyingTouch(window);
        haptic(window, HapticFeedbackConstants.CLOCK_TICK);
        showBottomHint(activity, true, str("morphe_shorts_speed_lock_slide_for_normal"),
                1.0f, false, false);
    }

    private static void updateHoldingSlide(Activity activity, float rawY) {
        final float down = rawY - startY;
        final float lockPx = dpF(activity, LOCK_SLIDE_DP);
        final float hysteresisPx = dpF(activity, LOCK_HYSTERESIS_DP);

        final boolean next = willLock ? (down >= hysteresisPx) : (down >= lockPx);
        if (next == willLock) {
            return;
        }
        willLock = next;
        haptic(activity.getWindow(), HapticFeedbackConstants.CLOCK_TICK);

        String label = VideoInformation.formatSpeedStringX(fastSpeed, 0);
        if (willLock) {
            showBottomHint(activity, true, str("morphe_shorts_speed_lock_release_to_lock", label),
                    1.0f, true, false);
        } else {
            showBottomHint(activity, false, str("morphe_shorts_speed_lock_slide_to_lock", label),
                    0.92f, false, false);
        }
    }

    private static void updateUnlockSlide(Activity activity, float rawY) {
        final float down = rawY - startY;
        final float unlockPx = dpF(activity, UNLOCK_SLIDE_DP);
        final float hysteresisPx = dpF(activity, UNLOCK_HYSTERESIS_DP);

        final boolean next = willUnlock ? (down >= hysteresisPx) : (down >= unlockPx);
        if (next == willUnlock) {
            return;
        }
        willUnlock = next;
        haptic(activity.getWindow(), HapticFeedbackConstants.CLOCK_TICK);

        if (willUnlock) {
            showBottomHint(activity, false, str("morphe_shorts_speed_lock_release_for_normal"),
                    1.0f, true, false);
        } else {
            showBottomHint(activity, true, str("morphe_shorts_speed_lock_slide_for_normal"),
                    0.95f, false, false);
        }
    }

    private static void completeHolding(boolean userReleased) {
        cancelTimers();
        pointerId = MotionEvent.INVALID_POINTER_ID;
        if (state != State.HOLDING) {
            return;
        }
        final boolean lockNow = userReleased && willLock;
        willLock = false;

        Activity activity = activityRef.get();
        if (lockNow) {
            state = State.LOCKED;
            RememberPlaybackSpeedPatch.setSpeedmasterActive(true);
            VideoInformation.setShortsPlaybackSpeed(fastSpeed);
            if (activity != null && !activity.isFinishing()) {
                String label = VideoInformation.formatSpeedStringX(fastSpeed, 0);
                showTopPill(activity, str("morphe_shorts_speed_lock_locked_pill", label),
                        LOCKED_TOAST_MS);
                showBottomHint(activity, true, str("morphe_shorts_speed_lock_slide_for_normal"),
                        0.88f, false, true);
            }
        } else {
            state = State.NORMAL;
            RememberPlaybackSpeedPatch.setSpeedmasterActive(false);
            VideoInformation.setShortsPlaybackSpeed(normalSpeed);
            fadeOutTopPill();
            fadeOutBottomHint();
        }
    }

    private static void completeUnlock(boolean userReleased) {
        cancelTimers();
        pointerId = MotionEvent.INVALID_POINTER_ID;
        unlockCandidate = false;
        final boolean wasActive = unlockGestureActive;
        final boolean doUnlock = userReleased && willUnlock;
        unlockGestureActive = false;
        willUnlock = false;

        if (!wasActive) {
            return;
        }

        if (doUnlock) {
            forceReset(true);
        } else if (state == State.LOCKED) {
            Activity activity = activityRef.get();
            if (activity != null && !activity.isFinishing()) {
                showBottomHint(activity, true, str("morphe_shorts_speed_lock_slide_for_normal"),
                        0.88f, false, true);
            }
        }
    }

    private static void forceReset(boolean showUnlockedPill) {
        cancelTimers();
        MAIN.removeCallbacks(REAPPLY_LOCKED_SPEED);
        pointerId = MotionEvent.INVALID_POINTER_ID;
        willLock = false;
        unlockCandidate = false;
        unlockGestureActive = false;
        willUnlock = false;

        final boolean wasActive = state != State.NORMAL;
        state = State.NORMAL;

        fadeOutBottomHint();

        if (wasActive) {
            final float restore = (normalSpeed > 0f && !Float.isNaN(normalSpeed)
                    && normalSpeed < fastSpeed - SPEED_EPSILON)
                    ? normalSpeed
                    : 1.0f;
            normalSpeed = restore;
            RememberPlaybackSpeedPatch.setSpeedmasterActive(false);
            VideoInformation.setShortsPlaybackSpeed(restore);

            // Re-apply once in case YouTube's internal speed listener overwrites the reset.
            MAIN.removeCallbacks(CONFIRM_UNLOCK_SPEED);
            MAIN.postDelayed(CONFIRM_UNLOCK_SPEED, CONFIRM_UNLOCK_MS);

            Activity activity = activityRef.get();
            if (showUnlockedPill && activity != null && !activity.isFinishing()) {
                haptic(activity.getWindow(), HapticFeedbackConstants.CLOCK_TICK);
                showTopPill(activity, str("morphe_shorts_speed_lock_normal_pill"),
                        UNLOCKED_TOAST_MS);
                return;
            }
        }
        fadeOutTopPill();
    }

    private static void cancelUnderlyingTouch(Window window) {
        Window.Callback cb = window.getCallback();
        if (cb instanceof SpeedLockWindowCallback wrappedCb) {
            final long now = SystemClock.uptimeMillis();
            MotionEvent cancel = MotionEvent.obtain(
                    startTime, now, MotionEvent.ACTION_CANCEL, startX, startY, 0);
            try {
                wrappedCb.wrapped.dispatchTouchEvent(cancel);
            } finally {
                cancel.recycle();
            }
        }
    }

    private static void haptic(@Nullable Window window, int type) {
        if (window != null && window.getDecorView() != null) {
            window.getDecorView().performHapticFeedback(type);
        }
    }

    @Nullable
    private static TextView ensureTopPill(Activity activity) {
        View decor = activity.getWindow().getDecorView();
        if (!(decor instanceof ViewGroup root)) {
            return null;
        }
        TextView pill = topPillRef.get();
        if (pill != null && pill.getParent() == root) {
            return pill;
        }

        pill = new TextView(activity);
        pill.setTextColor(Color.WHITE);
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, PILL_TEXT_SP);
        pill.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        pill.setGravity(Gravity.CENTER);
        pill.setSingleLine(true);
        pill.setPadding(
                dp(activity, PILL_PAD_H_DP),
                dp(activity, PILL_PAD_V_DP),
                dp(activity, PILL_PAD_H_DP),
                dp(activity, PILL_PAD_V_DP)
        );
        pill.setClickable(false);
        pill.setFocusable(false);
        pill.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        pill.setElevation(dp(activity, OVERLAY_ELEVATION_DP));
        pill.setVisibility(View.GONE);

        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setColor(PILL_BG_COLOR);
        bg.setCornerRadius(dpF(activity, PILL_CORNER_DP));
        pill.setBackground(bg);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL
        );
        lp.topMargin = dp(activity, PILL_TOP_MARGIN_DP);
        root.addView(pill, lp);
        topPillRef = new WeakReference<>(pill);
        return pill;
    }

    private static void showTopPill(Activity activity, String text, long autoHideMs) {
        try {
            MAIN.removeCallbacks(HIDE_TOP_PILL);
            TextView pill = ensureTopPill(activity);
            if (pill == null) {
                return;
            }
            pill.setText(text);
            pill.bringToFront();

            pill.animate().cancel();
            if (pill.getVisibility() != View.VISIBLE || pill.getAlpha() < 0.99f) {
                pill.setVisibility(View.VISIBLE);
                pill.setAlpha(0f);
                pill.animate()
                        .alpha(1f)
                        .setDuration(PILL_FADE_IN_MS)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();
            }

            if (autoHideMs > 0L) {
                MAIN.postDelayed(HIDE_TOP_PILL, autoHideMs);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "showTopPill failure", ex);
        }
    }

    private static void fadeOutTopPill() {
        MAIN.removeCallbacks(HIDE_TOP_PILL);
        TextView pill = topPillRef.get();
        if (pill == null || pill.getVisibility() == View.GONE) {
            return;
        }
        pill.animate().cancel();
        pill.animate()
                .alpha(0f)
                .setDuration(PILL_FADE_OUT_MS)
                .withEndAction(() -> pill.setVisibility(View.GONE))
                .start();
    }

    @Nullable
    private static LinearLayout ensureBottomRow(Activity activity) {
        View decor = activity.getWindow().getDecorView();
        if (!(decor instanceof ViewGroup root)) {
            return null;
        }
        LinearLayout row = bottomRowRef.get();
        if (row != null && row.getParent() == root) {
            return row;
        }

        row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(
                dp(activity, HINT_PAD_H_DP),
                dp(activity, HINT_PAD_V_DP),
                dp(activity, HINT_PAD_H_DP),
                dp(activity, HINT_PAD_V_DP)
        );
        row.setElevation(dp(activity, OVERLAY_ELEVATION_DP));
        row.setVisibility(View.GONE);

        ImageView icon = new ImageView(activity);
        PadlockDrawable padlock = new PadlockDrawable(Color.WHITE, true, dpF(activity, HINT_STROKE_DP));
        icon.setImageDrawable(padlock);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(
                dp(activity, HINT_ICON_SIZE_DP), dp(activity, HINT_ICON_SIZE_DP));
        iconLp.rightMargin = dp(activity, HINT_ICON_MARGIN_DP);
        row.addView(icon, iconLp);

        TextView text = new TextView(activity);
        text.setTextColor(Color.WHITE);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, HINT_TEXT_SP);
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        text.setShadowLayer(dpF(activity, HINT_SHADOW_RADIUS_DP), 0f, dpF(activity, 1f), HINT_SHADOW_COLOR);
        text.setSingleLine(true);
        row.addView(text, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL
        );
        lp.bottomMargin = dp(activity, HINT_BOTTOM_MARGIN_DP);
        root.addView(row, lp);

        bottomRowRef = new WeakReference<>(row);
        bottomLockRef = new WeakReference<>(padlock);
        bottomTextRef = new WeakReference<>(text);
        return row;
    }

    private static void showBottomHint(
            Activity activity,
            boolean closedLock,
            String message,
            float alpha,
            boolean emphasize,
            boolean tapToUnlock
    ) {
        try {
            LinearLayout row = ensureBottomRow(activity);
            if (row == null) {
                return;
            }
            PadlockDrawable padlock = bottomLockRef.get();
            TextView text = bottomTextRef.get();
            if (padlock != null) {
                padlock.setLocked(closedLock);
            }
            if (text != null) {
                text.setText(message);
            }

            if (tapToUnlock) {
                row.setClickable(true);
                row.setFocusable(true);
                row.setOnClickListener(v -> forceReset(true));
            } else {
                row.setClickable(false);
                row.setFocusable(false);
                row.setOnClickListener(null);
            }

            final float scale = emphasize ? HINT_ACTIVE_SCALE : 1.0f;
            row.bringToFront();
            row.animate().cancel();
            if (row.getVisibility() != View.VISIBLE) {
                row.setVisibility(View.VISIBLE);
                row.setAlpha(0f);
                row.setScaleX(1f);
                row.setScaleY(1f);
            }
            row.animate()
                    .alpha(alpha)
                    .scaleX(scale)
                    .scaleY(scale)
                    .setDuration(HINT_ANIM_MS)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
        } catch (Exception ex) {
            Logger.printException(() -> "showBottomHint failure", ex);
        }
    }

    private static void fadeOutBottomHint() {
        LinearLayout row = bottomRowRef.get();
        if (row == null || row.getVisibility() == View.GONE) {
            return;
        }
        row.setClickable(false);
        row.setFocusable(false);
        row.setOnClickListener(null);
        row.animate().cancel();
        row.animate()
                .alpha(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(HINT_FADE_OUT_MS)
                .withEndAction(() -> row.setVisibility(View.GONE))
                .start();
    }

    private static int dp(Activity activity, float value) {
        return Math.round(dpF(activity, value));
    }

    private static float dpF(Activity activity, float value) {
        return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                value,
                activity.getResources().getDisplayMetrics()
        );
    }

    private static boolean inEdgeZone(View decor, float rawX, float rawY) {
        final int w = decor.getWidth();
        final int h = decor.getHeight();
        if (w <= 0 || h <= 0) {
            return false;
        }
        final boolean sideEdge = rawX <= w * EDGE_FRACTION || rawX >= w * (1f - EDGE_FRACTION);
        final boolean verticalBody = rawY >= h * TOP_EXCLUDE_FRACTION && rawY <= h * BOTTOM_EXCLUDE_FRACTION;
        return sideEdge && verticalBody;
    }

    private static final class PadlockDrawable extends Drawable {
        private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint shackle = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF bodyRect = new RectF();
        private final RectF shackleRect = new RectF();
        private boolean locked;
        private int alpha = 255;

        PadlockDrawable(int color, boolean locked, float strokePx) {
            this.locked = locked;
            body.setColor(color);
            body.setStyle(Paint.Style.FILL);
            body.setShadowLayer(strokePx * 2f, 0f, strokePx * 0.6f, PADLOCK_SHADOW_COLOR);
            shackle.setColor(color);
            shackle.setStyle(Paint.Style.STROKE);
            shackle.setStrokeWidth(strokePx);
            shackle.setStrokeCap(Paint.Cap.ROUND);
        }

        void setLocked(boolean locked) {
            if (this.locked != locked) {
                this.locked = locked;
                invalidateSelf();
            }
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            final float w = b.width();
            final float h = b.height();
            final float l = b.left;
            final float t = b.top;

            body.setAlpha(alpha);
            shackle.setAlpha(alpha);

            final float bw = w * 0.72f;
            final float bh = h * 0.48f;
            final float bl = l + (w - bw) / 2f;
            final float bt = t + h * 0.45f;
            bodyRect.set(bl, bt, bl + bw, bt + bh);
            canvas.drawRoundRect(bodyRect, w * 0.14f, w * 0.14f, body);

            final float sw = w * 0.42f;
            final float sl = l + (w - sw) / 2f;
            final float st = locked ? (t + h * 0.14f) : (t + h * 0.05f);
            final float sb = st + h * 0.40f;
            shackleRect.set(sl, st, sl + sw, sb);
            canvas.drawArc(shackleRect, 180f, 180f, false, shackle);

            final float stemTop = st + (sb - st) * 0.5f;
            canvas.drawLine(sl, stemTop, sl, bt + 1f, shackle);
            if (locked) {
                canvas.drawLine(sl + sw, stemTop, sl + sw, bt + 1f, shackle);
            } else {
                canvas.drawLine(sl + sw, stemTop, sl + sw, bt - h * 0.12f, shackle);
            }
        }

        @Override
        public void setAlpha(int alpha) {
            this.alpha = alpha;
            invalidateSelf();
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
            body.setColorFilter(colorFilter);
            shackle.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override
        @SuppressWarnings("deprecation")
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    private static final class SpeedLockWindowCallback implements Window.Callback {
        final Window.Callback wrapped;
        private final WeakReference<Activity> hostRef;
        private final int touchSlop;

        SpeedLockWindowCallback(Window.Callback wrapped, Activity activity) {
            this.wrapped = wrapped;
            this.hostRef = new WeakReference<>(activity);
            this.touchSlop = ViewConfiguration.get(activity).getScaledTouchSlop();
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent event) {
            if (!shortsOpen || !Settings.SHORTS_SPEED_LOCK.get()) {
                if (state != State.NORMAL || holdTimerArmed || unlockTimerArmed) {
                    forceReset(false);
                }
                return wrapped.dispatchTouchEvent(event);
            }

            Activity activity = hostRef.get();
            if (activity == null) {
                return wrapped.dispatchTouchEvent(event);
            }
            Window window = activity.getWindow();
            View decor = window != null ? window.getDecorView() : null;
            if (decor == null) {
                return wrapped.dispatchTouchEvent(event);
            }

            final int action = event.getActionMasked();
            switch (action) {
                case MotionEvent.ACTION_DOWN -> {
                    cancelTimers();
                    unlockCandidate = false;
                    unlockGestureActive = false;
                    willUnlock = false;

                    final float rawX = event.getRawX();
                    final float rawY = event.getRawY();
                    if (inEdgeZone(decor, rawX, rawY)) {
                        startX = rawX;
                        startY = rawY;
                        startTime = event.getDownTime();
                        pointerId = event.getPointerId(0);

                        if (state == State.NORMAL) {
                            holdTimerArmed = true;
                            MAIN.postDelayed(ENTER_HOLD, HOLD_DELAY_MS);
                        } else if (state == State.LOCKED) {
                            unlockCandidate = true;
                            unlockTimerArmed = true;
                            MAIN.postDelayed(ENTER_UNLOCK_HOLD, HOLD_DELAY_MS);
                        }
                    }
                    return wrapped.dispatchTouchEvent(event);
                }

                case MotionEvent.ACTION_MOVE -> {
                    if (state == State.HOLDING) {
                        updateHoldingSlide(activity, event.getRawY());
                        return true;
                    }

                    if (unlockGestureActive) {
                        updateUnlockSlide(activity, event.getRawY());
                        return true;
                    }

                    if (holdTimerArmed) {
                        final int idx = event.findPointerIndex(pointerId);
                        if (idx >= 0) {
                            final float dx = event.getRawX() - startX;
                            final float dy = event.getRawY() - startY;
                            if (Math.hypot(dx, dy) > touchSlop) {
                                cancelTimers();
                            }
                        }
                        return wrapped.dispatchTouchEvent(event);
                    }

                    if (unlockCandidate) {
                        final int idx = event.findPointerIndex(pointerId);
                        if (idx >= 0) {
                            final float dx = event.getRawX() - startX;
                            final float dy = event.getRawY() - startY;
                            final float absDx = Math.abs(dx);
                            // Claim downward swipe before Shorts ViewPager scrolls back.
                            if (dy > touchSlop && dy > absDx * SWIPE_DIRECTION_RATIO) {
                                claimUnlockGesture(activity, window);
                                updateUnlockSlide(activity, event.getRawY());
                                return true;
                            }
                            if (dy < -touchSlop && Math.abs(dy) > absDx * SWIPE_DIRECTION_RATIO
                                    || absDx > touchSlop * HORIZONTAL_CANCEL_FACTOR) {
                                unlockCandidate = false;
                                cancelTimers();
                            }
                        }
                        return wrapped.dispatchTouchEvent(event);
                    }

                    return wrapped.dispatchTouchEvent(event);
                }

                case MotionEvent.ACTION_POINTER_DOWN -> {
                    cancelTimers();
                    if (state == State.HOLDING) {
                        completeHolding(false);
                    } else if (unlockGestureActive) {
                        completeUnlock(false);
                    }
                    unlockCandidate = false;
                    return wrapped.dispatchTouchEvent(event);
                }

                case MotionEvent.ACTION_UP -> {
                    if (state == State.HOLDING) {
                        completeHolding(true);
                        return true;
                    }
                    if (unlockGestureActive) {
                        completeUnlock(true);
                        return true;
                    }
                    cancelTimers();
                    unlockCandidate = false;
                    return wrapped.dispatchTouchEvent(event);
                }

                case MotionEvent.ACTION_CANCEL -> {
                    if (state == State.HOLDING) {
                        completeHolding(false);
                        return true;
                    }
                    if (unlockGestureActive) {
                        completeUnlock(false);
                        return true;
                    }
                    cancelTimers();
                    unlockCandidate = false;
                    return wrapped.dispatchTouchEvent(event);
                }

                default -> {
                    return wrapped.dispatchTouchEvent(event);
                }
            }
        }

        @Override
        public boolean dispatchKeyEvent(KeyEvent event) {
            return wrapped.dispatchKeyEvent(event);
        }

        @Override
        public boolean dispatchKeyShortcutEvent(KeyEvent event) {
            return wrapped.dispatchKeyShortcutEvent(event);
        }

        @Override
        public boolean dispatchTrackballEvent(MotionEvent event) {
            return wrapped.dispatchTrackballEvent(event);
        }

        @Override
        public boolean dispatchGenericMotionEvent(MotionEvent event) {
            return wrapped.dispatchGenericMotionEvent(event);
        }

        @Override
        public boolean dispatchPopulateAccessibilityEvent(AccessibilityEvent event) {
            return wrapped.dispatchPopulateAccessibilityEvent(event);
        }

        @Override
        @Nullable
        public View onCreatePanelView(int featureId) {
            return wrapped.onCreatePanelView(featureId);
        }

        @Override
        public boolean onCreatePanelMenu(int featureId, Menu menu) {
            return wrapped.onCreatePanelMenu(featureId, menu);
        }

        @Override
        public boolean onPreparePanel(int featureId, @Nullable View view, Menu menu) {
            return wrapped.onPreparePanel(featureId, view, menu);
        }

        @Override
        public boolean onMenuOpened(int featureId, Menu menu) {
            return wrapped.onMenuOpened(featureId, menu);
        }

        @Override
        public boolean onMenuItemSelected(int featureId, MenuItem item) {
            return wrapped.onMenuItemSelected(featureId, item);
        }

        @Override
        public void onWindowAttributesChanged(WindowManager.LayoutParams attrs) {
            wrapped.onWindowAttributesChanged(attrs);
        }

        @Override
        public void onContentChanged() {
            wrapped.onContentChanged();
        }

        @Override
        public void onWindowFocusChanged(boolean hasFocus) {
            if (!hasFocus) {
                if (state == State.HOLDING) {
                    completeHolding(false);
                } else if (unlockGestureActive) {
                    completeUnlock(false);
                } else {
                    cancelTimers();
                }
            }
            wrapped.onWindowFocusChanged(hasFocus);
        }

        @Override
        public void onAttachedToWindow() {
            wrapped.onAttachedToWindow();
        }

        @Override
        public void onDetachedFromWindow() {
            if (state != State.NORMAL || holdTimerArmed || unlockTimerArmed) {
                forceReset(false);
            }
            wrapped.onDetachedFromWindow();
        }

        @Override
        public void onPanelClosed(int featureId, Menu menu) {
            wrapped.onPanelClosed(featureId, menu);
        }

        @Override
        public boolean onSearchRequested() {
            return wrapped.onSearchRequested();
        }

        @Override
        public boolean onSearchRequested(SearchEvent searchEvent) {
            return wrapped.onSearchRequested(searchEvent);
        }

        @Override
        @Nullable
        public ActionMode onWindowStartingActionMode(ActionMode.Callback callback) {
            return wrapped.onWindowStartingActionMode(callback);
        }

        @Override
        @Nullable
        public ActionMode onWindowStartingActionMode(ActionMode.Callback callback, int type) {
            return wrapped.onWindowStartingActionMode(callback, type);
        }

        @Override
        public void onActionModeStarted(ActionMode mode) {
            wrapped.onActionModeStarted(mode);
        }

        @Override
        public void onActionModeFinished(ActionMode mode) {
            wrapped.onActionModeFinished(mode);
        }
    }
}
