/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6811
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.playback.speed;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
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
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.ElementHostsPatch;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.ui.WindowTouchInterceptor;
import app.morphe.extension.youtube.patches.ShortsActionButtonsPatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.EngagementPanel;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.ShortsPlayerState;

/**
 * Plays a Short at the tap and hold speed while its left or right side is held.
 * <ul>
 *     <li>The buttons and the texts of the Short do their own action when they are held.</li>
 *     <li>A slide down before the release keeps the speed for the following Shorts.</li>
 *     <li>While the speed is kept, a swipe down on either side (or a hold and a slide down),
 *         or a tap on the hint at the bottom, goes back to the normal speed.
 *         Swipes up still go to the next Short.</li>
 * </ul>
 */
@SuppressWarnings("unused")
public final class ShortsSpeedLockPatch {

    private enum State {
        NORMAL,
        HOLDING,
        LOCKED
    }

    /**
     * How long a side is held before the Short plays faster.
     * Shorter than the long press of the app, which then does not begin.
     */
    private static final long HOLD_DELAY_MS = 220;
    private static final long LOCKED_PILL_MS = 1800;
    private static final long UNLOCKED_PILL_MS = 1600;
    /**
     * Delay after a new Short starts before the locked speed is set on its player.
     */
    private static final long REAPPLY_LOCKED_SPEED_MS = 150;
    private static final long PILL_FADE_IN_MS = 140;
    private static final long PILL_FADE_OUT_MS = 180;
    private static final long HINT_ANIM_MS = 120;
    private static final long HINT_FADE_OUT_MS = 160;

    /**
     * Width of each side that can be held, as a fraction of the window width.
     */
    private static final float EDGE_FRACTION = 0.30f;
    /**
     * The top and the bottom of the window, with the toolbar, title and channel of the Short,
     * cannot be held.
     */
    private static final float TOP_EXCLUDE_FRACTION = 0.08f;
    private static final float BOTTOM_EXCLUDE_FRACTION = 0.88f;
    private static final float SWIPE_DIRECTION_RATIO = 1.15f;
    private static final float HORIZONTAL_CANCEL_FACTOR = 1.5f;

    private static final float LOCK_SLIDE_DP = 42;
    private static final float LOCK_HYSTERESIS_DP = 30;
    private static final float UNLOCK_SLIDE_DP = 40;
    private static final float UNLOCK_HYSTERESIS_DP = 26;

    private static final int PILL_BG_COLOR = 0x9E1F1F1F;
    private static final int HINT_SHADOW_COLOR = 0xCC000000;
    private static final int PADLOCK_SHADOW_COLOR = 0xB3000000;

    private static final float PILL_PAD_H_DP = 18;
    private static final float PILL_PAD_V_DP = 10;
    private static final float PILL_CORNER_DP = 10;
    private static final float PILL_TOP_MARGIN_DP = 64;
    private static final float PILL_TEXT_SP = 13.5f;
    private static final float OVERLAY_ELEVATION_DP = 14;

    private static final float HINT_PAD_H_DP = 14;
    private static final float HINT_PAD_V_DP = 8;
    private static final float HINT_ICON_SIZE_DP = 13;
    private static final float HINT_ICON_MARGIN_DP = 6;
    private static final float HINT_BOTTOM_MARGIN_DP = 86;
    private static final float HINT_TEXT_SP = 12.5f;
    private static final float HINT_SHADOW_RADIUS_DP = 5;
    private static final float HINT_SHADOW_OFFSET_DP = 1;
    private static final float HINT_STROKE_DP = 1.4f;
    private static final float HINT_ACTIVE_SCALE = 1.05f;
    private static final float HINT_ALPHA_IDLE = 0.9f;

    private static final Handler handler = new Handler(Looper.getMainLooper());

    private static volatile State state = State.NORMAL;
    /**
     * Speed while a side is held or the speed is locked.
     */
    private static volatile float fastSpeed;
    /**
     * Speed to go back to when the hold or the lock ends.
     */
    private static float normalSpeed;

    /**
     * Set from when the touch is taken until the finger is lifted. The views get no touches meanwhile.
     */
    private static boolean ownsTouch;
    private static boolean holdTimerArmed;
    private static boolean willLock;
    private static boolean unlockCandidate;
    private static boolean unlockGestureActive;
    private static boolean willUnlock;

    private static float startX;
    private static float startY;
    private static long downTime;
    private static int pointerId = MotionEvent.INVALID_POINTER_ID;
    private static int touchSlop;

    private static WeakReference<Window> windowRef = new WeakReference<>(null);
    @Nullable
    private static WindowTouchInterceptor interceptor;
    private static boolean observersAdded;

    private static WeakReference<TextView> topPillRef = new WeakReference<>(null);
    private static WeakReference<LinearLayout> bottomRowRef = new WeakReference<>(null);
    private static WeakReference<PadlockDrawable> bottomLockRef = new WeakReference<>(null);
    private static WeakReference<TextView> bottomTextRef = new WeakReference<>(null);

    private static final Runnable onHoldDelay = ShortsSpeedLockPatch::onHoldDelay;
    private static final Runnable onUnlockHoldDelay = ShortsSpeedLockPatch::onUnlockHoldDelay;
    private static final Runnable hideTopPill = ShortsSpeedLockPatch::fadeOutTopPill;
    private static final Runnable reapplyLockedSpeed = ShortsSpeedLockPatch::reapplyLockedSpeed;

    private ShortsSpeedLockPatch() {
    }

    /**
     * Injection point.
     * <p>
     * The Shorts player keeps the window callback it finds when a Short opens, and sets it again
     * when the Short closes. An interceptor installed after that is lost, so it is installed here.
     */
    public static void initialize(Activity activity) {
        try {
            if (!Settings.SHORTS_SPEED_LOCK.get()) return;

            Window window = activity.getWindow();
            windowRef = new WeakReference<>(window);
            touchSlop = ViewConfiguration.get(activity).getScaledTouchSlop();
            interceptor = WindowTouchInterceptor.install(window,
                    ShortsSpeedLockPatch::onWindowTouchEvent, null);

            if (observersAdded) return;
            observersAdded = true;

            ShortsPlayerState.getOnChange().addObserver(open -> {
                if (!open) reset();
            });
            VideoInformation.onVideoIdChange.addObserver(videoId -> {
                if (state == State.LOCKED) {
                    // The player of the new Short can still play at the speed it was prepared with.
                    handler.removeCallbacks(reapplyLockedSpeed);
                    handler.postDelayed(reapplyLockedSpeed, REAPPLY_LOCKED_SPEED_MS);
                }
            });
            // Called before the selected speed is set, which then replaces the locked speed.
            VideoInformation.onUserSelectedPlaybackSpeed.addObserver(speed -> {
                if (state != State.NORMAL) reset();
            });
        } catch (Exception ex) {
            Logger.printException(() -> "initialize failure", ex);
        }
    }

    /**
     * Called by {@link RememberPlaybackSpeedPatch} for every speed the Shorts player sets.
     *
     * @return The speed the Short is held or locked at, or 0 if it plays at its normal speed.
     */
    static float getHeldSpeed() {
        return state != State.NORMAL && isShortPlaying() ? fastSpeed : 0;
    }

    /**
     * The regular player is already minimized and sets the speed of its video a moment before
     * the Shorts player closes. It is maximized over the Shorts player if a Short opens a regular video.
     *
     * @return If the Shorts player is open, and the regular player is not the one that plays.
     */
    private static boolean isShortPlaying() {
        return VideoInformation.isShortsPlayerInFront()
                && PlayerType.getCurrent() != PlayerType.WATCH_WHILE_MINIMIZED;
    }

    private static void reapplyLockedSpeed() {
        if (state == State.LOCKED) {
            setShortsSpeed(fastSpeed);
        }
    }

    /**
     * Sets the speed of the Short, unless it is a live stream.
     */
    private static void setShortsSpeed(float speed) {
        if (isShortPlaying() && !VideoInformation.isLiveStream()) {
            VideoInformation.setShortsPlaybackSpeed(speed);
        }
    }

    // region touch

    private static boolean onWindowTouchEvent(WindowTouchInterceptor source, MotionEvent event) {
        try {
            // The window of an earlier activity can still get events.
            if (source != interceptor) return false;

            if (!isShortPlaying()) {
                if (state != State.NORMAL || holdTimerArmed) reset();
                return false;
            }
            return handleTouch(event);
        } catch (Exception ex) {
            Logger.printException(() -> "onWindowTouchEvent failure", ex);
            return false;
        }
    }

    private static boolean handleTouch(MotionEvent event) {
        final int action = event.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN -> {
                onDown(event);
                return false;
            }
            case MotionEvent.ACTION_MOVE -> onMove(event);
            case MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> endGesture(false);
            case MotionEvent.ACTION_UP -> endGesture(true);
            default -> {
            }
        }

        final boolean owned = ownsTouch;
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            ownsTouch = false;
        }
        return owned;
    }

    private static void onDown(MotionEvent event) {
        cancelTimers();
        ownsTouch = false;
        unlockCandidate = false;
        unlockGestureActive = false;
        willUnlock = false;

        // The comments and other panels of the Shorts player can be touched as usual.
        if (EngagementPanel.getLastOpenedShortsPanelId() != null) return;

        Window window = windowRef.get();
        if (window == null || !inEdgeZone(window.getDecorView(), event.getX(), event.getY())) return;

        startX = event.getX();
        startY = event.getY();
        downTime = event.getDownTime();
        pointerId = event.getPointerId(0);

        // A held button does its own action, such as the Save button that shows the playlists.
        View button = findButton(window.getDecorView(), startX, startY, false);
        Logger.printDebug(() -> "Side of the Short touched at: " + startX + ',' + startY + " state: " + state
                + (button == null ? " no button" : " button: " + button
                + " element: " + RenderNextElementsPatch.getElementKeyPath(button)));

        if (state == State.NORMAL) {
            if (button == null) {
                holdTimerArmed = true;
                handler.postDelayed(onHoldDelay, HOLD_DELAY_MS);
            }
        } else if (state == State.LOCKED) {
            // A swipe down that starts on a button still unlocks the speed.
            unlockCandidate = true;
            if (button == null) {
                handler.postDelayed(onUnlockHoldDelay, HOLD_DELAY_MS);
            }
        }
    }

    private static void onMove(MotionEvent event) {
        final int index = event.findPointerIndex(pointerId);
        if (index < 0) return;

        final float dx = event.getX(index) - startX;
        final float dy = event.getY(index) - startY;

        if (state == State.HOLDING) {
            updateLockSlide(dy);
        } else if (unlockGestureActive) {
            updateUnlockSlide(dy);
        } else if (holdTimerArmed) {
            if (Math.hypot(dx, dy) > touchSlop) {
                cancelTimers();
            }
        } else if (unlockCandidate) {
            final float absDx = Math.abs(dx);
            if (dy > touchSlop && dy > absDx * SWIPE_DIRECTION_RATIO) {
                // Taken before the Shorts pager scrolls back to the previous Short.
                claimUnlockGesture();
                updateUnlockSlide(dy);
            } else if ((dy < -touchSlop && -dy > absDx * SWIPE_DIRECTION_RATIO)
                    || absDx > touchSlop * HORIZONTAL_CANCEL_FACTOR) {
                unlockCandidate = false;
                cancelTimers();
            }
        }
    }

    private static void endGesture(boolean released) {
        cancelTimers();
        unlockCandidate = false;
        if (state == State.HOLDING) {
            completeHolding(released);
        } else if (unlockGestureActive) {
            completeUnlock(released);
        }
    }

    private static void cancelTimers() {
        holdTimerArmed = false;
        handler.removeCallbacks(onHoldDelay);
        handler.removeCallbacks(onUnlockHoldDelay);
    }

    /**
     * Ends the touch for the views, which saw it begin and now get nothing more of it.
     */
    private static void takeTouch() {
        ownsTouch = true;
        final WindowTouchInterceptor current = interceptor;
        if (current == null) return;

        final MotionEvent cancel = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(),
                MotionEvent.ACTION_CANCEL, startX, startY, 0);
        cancel.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        current.dispatchToViews(cancel);
        cancel.recycle();
    }

    private static boolean inEdgeZone(View decor, float x, float y) {
        final int width = decor.getWidth();
        final int height = decor.getHeight();
        if (width <= 0 || height <= 0) return false;

        final boolean onSide = x <= width * EDGE_FRACTION || x >= width * (1 - EDGE_FRACTION);
        return onSide && y >= height * TOP_EXCLUDE_FRACTION && y <= height * BOTTOM_EXCLUDE_FRACTION;
    }

    /**
     * Litho and the added buttons use a clickable view for each button. RenderNext handles the touches
     * of its elements in its root view, so its buttons are found by what it draws.
     *
     * @param x         Position in the view.
     * @param inOverlay If the view is in the overlay of a Short. The other views are not buttons of the Short.
     * @return The view of the button or the text of the Short at the position, or null if only the video is there.
     */
    @Nullable
    private static View findButton(View view, float x, float y, boolean inOverlay) {
        if (view.getVisibility() != View.VISIBLE || view.getAlpha() == 0
                || x < 0 || y < 0 || x >= view.getWidth() || y >= view.getHeight()) {
            return null;
        }

        if (inOverlay) {
            if (view.isClickable() || view.isLongClickable()) {
                return view;
            }
            if (RenderNextElementsPatch.isRenderNextView(view)) {
                String keyPath = RenderNextElementsPatch.getElementKeyPath(view);
                if (keyPath != null && keyPath.contains(ShortsActionButtonsPatch.ACTION_BAR_KEY)) {
                    return view;
                }
                for (Rect bounds : ElementHostsPatch.getDrawnBounds(view)) {
                    if (bounds.contains((int) x, (int) y)) {
                        return view;
                    }
                }
            }
        }

        if (view instanceof ViewGroup group) {
            final boolean childInOverlay = inOverlay || view.getId() == ShortsActionButtonsPatch.OVERLAY_CONTAINER_ID;
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                View child = group.getChildAt(i);
                View button = findButton(child, x + group.getScrollX() - child.getX(),
                        y + group.getScrollY() - child.getY(), childInOverlay);
                if (button != null) {
                    return button;
                }
            }
        }
        return null;
    }

    // endregion

    // region gesture

    private static void onHoldDelay() {
        try {
            holdTimerArmed = false;
            Window window = windowRef.get();
            if (window == null || !isShortPlaying() || state != State.NORMAL
                    || VideoInformation.isLiveStream()) {
                return;
            }

            fastSpeed = CustomPlaybackSpeedPatch.getTapAndHoldSpeed();
            normalSpeed = VideoInformation.getPlaybackSpeed();
            willLock = false;
            state = State.HOLDING;
            VideoInformation.setShortsPlaybackSpeed(fastSpeed);

            takeTouch();
            haptic(HapticFeedbackConstants.LONG_PRESS);

            final String speed = formatFastSpeed();
            showTopPill(str("morphe_shorts_speed_lock_speed_pill", speed), 0);
            showBottomHint(false, str("morphe_shorts_speed_lock_slide_to_lock", speed), false, false);
        } catch (Exception ex) {
            Logger.printException(() -> "onHoldDelay failure", ex);
        }
    }

    private static void onUnlockHoldDelay() {
        try {
            if (state != State.LOCKED || unlockGestureActive) return;

            claimUnlockGesture();
        } catch (Exception ex) {
            Logger.printException(() -> "onUnlockHoldDelay failure", ex);
        }
    }

    private static void claimUnlockGesture() {
        cancelTimers();
        unlockCandidate = false;
        unlockGestureActive = true;
        willUnlock = false;
        takeTouch();
        haptic(HapticFeedbackConstants.CLOCK_TICK);
        showBottomHint(true, str("morphe_shorts_speed_lock_slide_for_normal"), false, false);
    }

    private static void updateLockSlide(float slideDown) {
        final boolean next = slideDown >= dp(willLock ? LOCK_HYSTERESIS_DP : LOCK_SLIDE_DP);
        if (next == willLock) return;

        willLock = next;
        haptic(HapticFeedbackConstants.CLOCK_TICK);
        final String speed = formatFastSpeed();
        if (willLock) {
            showBottomHint(true, str("morphe_shorts_speed_lock_release_to_lock", speed), true, false);
        } else {
            showBottomHint(false, str("morphe_shorts_speed_lock_slide_to_lock", speed), false, false);
        }
    }

    private static void updateUnlockSlide(float slideDown) {
        final boolean next = slideDown >= dp(willUnlock ? UNLOCK_HYSTERESIS_DP : UNLOCK_SLIDE_DP);
        if (next == willUnlock) return;

        willUnlock = next;
        haptic(HapticFeedbackConstants.CLOCK_TICK);
        if (willUnlock) {
            showBottomHint(false, str("morphe_shorts_speed_lock_release_for_normal"), true, false);
        } else {
            showBottomHint(true, str("morphe_shorts_speed_lock_slide_for_normal"), false, false);
        }
    }

    private static void completeHolding(boolean released) {
        final boolean lock = released && willLock;
        willLock = false;
        if (lock) {
            state = State.LOCKED;
            showTopPill(str("morphe_shorts_speed_lock_locked_pill", formatFastSpeed()), LOCKED_PILL_MS);
            showBottomHint(true, str("morphe_shorts_speed_lock_slide_for_normal"), false, true);
        } else {
            reset();
            setShortsSpeed(normalSpeed);
        }
    }

    private static void completeUnlock(boolean released) {
        final boolean unlock = released && willUnlock;
        unlockGestureActive = false;
        willUnlock = false;
        if (unlock) {
            unlock();
        } else if (state == State.LOCKED) {
            showBottomHint(true, str("morphe_shorts_speed_lock_slide_for_normal"), false, true);
        }
    }

    /**
     * Ends any hold or lock, and leaves the speed of the player as is.
     */
    private static void reset() {
        cancelTimers();
        handler.removeCallbacks(reapplyLockedSpeed);
        willLock = false;
        unlockCandidate = false;
        unlockGestureActive = false;
        willUnlock = false;

        state = State.NORMAL;
        fadeOutBottomHint();
        fadeOutTopPill();
    }

    private static void unlock() {
        reset();
        setShortsSpeed(normalSpeed);
        haptic(HapticFeedbackConstants.CLOCK_TICK);
        showTopPill(str("morphe_shorts_speed_lock_normal_pill"), UNLOCKED_PILL_MS);
    }

    private static String formatFastSpeed() {
        return VideoInformation.formatSpeedStringX(fastSpeed, 0);
    }

    private static void haptic(int feedback) {
        Window window = windowRef.get();
        if (window != null) {
            window.getDecorView().performHapticFeedback(feedback);
        }
    }

    // endregion

    // region views

    @Nullable
    private static ViewGroup getDecorRoot() {
        Window window = windowRef.get();
        return window != null && window.getDecorView() instanceof ViewGroup root ? root : null;
    }

    @Nullable
    private static TextView ensureTopPill() {
        ViewGroup root = getDecorRoot();
        if (root == null) return null;

        TextView pill = topPillRef.get();
        if (pill != null && pill.getParent() == root) return pill;

        Context context = root.getContext();
        pill = new TextView(context);
        pill.setTextColor(Color.WHITE);
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, PILL_TEXT_SP);
        pill.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        pill.setGravity(Gravity.CENTER);
        pill.setSingleLine(true);
        pill.setPadding(dpInt(PILL_PAD_H_DP), dpInt(PILL_PAD_V_DP), dpInt(PILL_PAD_H_DP), dpInt(PILL_PAD_V_DP));
        pill.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        pill.setElevation(dp(OVERLAY_ELEVATION_DP));
        pill.setVisibility(View.GONE);

        GradientDrawable background = new GradientDrawable();
        background.setColor(PILL_BG_COLOR);
        background.setCornerRadius(dp(PILL_CORNER_DP));
        pill.setBackground(background);

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        params.topMargin = dpInt(PILL_TOP_MARGIN_DP);
        root.addView(pill, params);
        topPillRef = new WeakReference<>(pill);
        return pill;
    }

    /**
     * @param autoHideMs 0 to keep the pill shown.
     */
    private static void showTopPill(String text, long autoHideMs) {
        handler.removeCallbacks(hideTopPill);
        TextView pill = ensureTopPill();
        if (pill == null) return;

        pill.setText(text);
        pill.bringToFront();
        pill.animate().cancel();
        if (pill.getVisibility() != View.VISIBLE || pill.getAlpha() < 1) {
            pill.setVisibility(View.VISIBLE);
            pill.setAlpha(0);
            pill.animate()
                    .alpha(1)
                    .setDuration(PILL_FADE_IN_MS)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
        }
        if (autoHideMs > 0) {
            handler.postDelayed(hideTopPill, autoHideMs);
        }
    }

    private static void fadeOutTopPill() {
        handler.removeCallbacks(hideTopPill);
        TextView pill = topPillRef.get();
        if (pill == null || pill.getVisibility() == View.GONE) return;

        pill.animate().cancel();
        pill.animate()
                .alpha(0)
                .setDuration(PILL_FADE_OUT_MS)
                .withEndAction(() -> pill.setVisibility(View.GONE))
                .start();
    }

    @Nullable
    private static LinearLayout ensureBottomRow() {
        ViewGroup root = getDecorRoot();
        if (root == null) return null;

        LinearLayout row = bottomRowRef.get();
        if (row != null && row.getParent() == root) return row;

        Context context = root.getContext();
        row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dpInt(HINT_PAD_H_DP), dpInt(HINT_PAD_V_DP), dpInt(HINT_PAD_H_DP), dpInt(HINT_PAD_V_DP));
        row.setElevation(dp(OVERLAY_ELEVATION_DP));
        row.setVisibility(View.GONE);

        ImageView icon = new ImageView(context);
        PadlockDrawable padlock = new PadlockDrawable(Color.WHITE, dp(HINT_STROKE_DP));
        icon.setImageDrawable(padlock);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(
                dpInt(HINT_ICON_SIZE_DP), dpInt(HINT_ICON_SIZE_DP));
        iconParams.setMarginEnd(dpInt(HINT_ICON_MARGIN_DP));
        row.addView(icon, iconParams);

        TextView text = new TextView(context);
        text.setTextColor(Color.WHITE);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, HINT_TEXT_SP);
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        text.setShadowLayer(dp(HINT_SHADOW_RADIUS_DP), 0, dp(HINT_SHADOW_OFFSET_DP), HINT_SHADOW_COLOR);
        text.setSingleLine(true);
        row.addView(text, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        params.bottomMargin = dpInt(HINT_BOTTOM_MARGIN_DP);
        root.addView(row, params);

        bottomRowRef = new WeakReference<>(row);
        bottomLockRef = new WeakReference<>(padlock);
        bottomTextRef = new WeakReference<>(text);
        return row;
    }

    /**
     * @param emphasize   If the release now does something, which shows the hint larger.
     * @param tapToUnlock If a tap on the hint goes back to the normal speed.
     */
    private static void showBottomHint(boolean closedLock, String message,
                                       boolean emphasize, boolean tapToUnlock) {
        LinearLayout row = ensureBottomRow();
        if (row == null) return;

        PadlockDrawable padlock = bottomLockRef.get();
        if (padlock != null) {
            padlock.setLocked(closedLock);
        }
        TextView text = bottomTextRef.get();
        if (text != null) {
            text.setText(message);
        }

        row.setOnClickListener(tapToUnlock ? v -> unlock() : null);
        row.setClickable(tapToUnlock);

        final float scale = emphasize ? HINT_ACTIVE_SCALE : 1;
        row.bringToFront();
        row.animate().cancel();
        if (row.getVisibility() != View.VISIBLE) {
            row.setVisibility(View.VISIBLE);
            row.setAlpha(0);
            row.setScaleX(1);
            row.setScaleY(1);
        }
        row.animate()
                .alpha(emphasize ? 1 : HINT_ALPHA_IDLE)
                .scaleX(scale)
                .scaleY(scale)
                .setDuration(HINT_ANIM_MS)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    private static void fadeOutBottomHint() {
        LinearLayout row = bottomRowRef.get();
        if (row == null || row.getVisibility() == View.GONE) return;

        row.setOnClickListener(null);
        row.setClickable(false);
        row.animate().cancel();
        row.animate()
                .alpha(0)
                .scaleX(1)
                .scaleY(1)
                .setDuration(HINT_FADE_OUT_MS)
                .withEndAction(() -> row.setVisibility(View.GONE))
                .start();
    }

    private static float dp(float value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                Utils.getContext().getResources().getDisplayMetrics());
    }

    private static int dpInt(float value) {
        return Math.round(dp(value));
    }

    // endregion

    /**
     * Padlock icon of the hint, closed while the speed is or will be locked.
     */
    private static final class PadlockDrawable extends Drawable {
        private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint shackle = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF bodyRect = new RectF();
        private final RectF shackleRect = new RectF();
        private boolean locked = true;
        private int alpha = 255;

        PadlockDrawable(int color, float strokePx) {
            body.setColor(color);
            body.setStyle(Paint.Style.FILL);
            body.setShadowLayer(strokePx * 2, 0, strokePx * 0.6f, PADLOCK_SHADOW_COLOR);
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
            Rect bounds = getBounds();
            final float width = bounds.width();
            final float height = bounds.height();
            final float left = bounds.left;
            final float top = bounds.top;

            body.setAlpha(alpha);
            shackle.setAlpha(alpha);

            final float bodyWidth = width * 0.72f;
            final float bodyLeft = left + (width - bodyWidth) / 2;
            final float bodyTop = top + height * 0.45f;
            bodyRect.set(bodyLeft, bodyTop, bodyLeft + bodyWidth, bodyTop + height * 0.48f);
            canvas.drawRoundRect(bodyRect, width * 0.14f, width * 0.14f, body);

            // An open shackle is raised, and its right side does not reach the body.
            final float shackleWidth = width * 0.42f;
            final float shackleLeft = left + (width - shackleWidth) / 2;
            final float shackleRight = shackleLeft + shackleWidth;
            final float shackleTop = top + height * (locked ? 0.14f : 0.05f);
            final float shackleBottom = shackleTop + height * 0.40f;
            shackleRect.set(shackleLeft, shackleTop, shackleRight, shackleBottom);
            canvas.drawArc(shackleRect, 180, 180, false, shackle);

            final float sideTop = (shackleTop + shackleBottom) / 2;
            canvas.drawLine(shackleLeft, sideTop, shackleLeft, bodyTop + 1, shackle);
            canvas.drawLine(shackleRight, sideTop, shackleRight,
                    locked ? bodyTop + 1 : bodyTop - height * 0.12f, shackle);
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
}
