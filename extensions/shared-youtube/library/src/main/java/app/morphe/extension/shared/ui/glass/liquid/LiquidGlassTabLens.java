/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui.glass.liquid;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ui.TranslucentDrawable;
import app.morphe.extension.shared.ui.glass.GlassBackdrop;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassEngine.Params;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassEngine.Style;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassEngine.Surface;

/**
 * Handles the touches of the liquid glass navigation bar: the search button next to the capsule, and holding or
 * dragging along the other buttons, which lifts a lens off the bar. The button under the lens is opened once the lens
 * is let go. The lens is larger than the bar, so it is drawn in the overlay of the window.
 */
final class LiquidGlassTabLens extends TranslucentDrawable {

    private static final long HOLD_MS = 110;
    /**
     * How far outside the search button a touch still counts.
     */
    private static final float SEARCH_PRESS_ROOM_DP = 6;
    private static final float SEARCH_HOLD_ROOM_DP = 16;

    private static final float MAX_WIDTH_DP = 96;
    private static final float MAX_WIDTH_FRACTION = 0.34f;
    private static final float MIN_WIDTH_DP = 68;
    private static final float TAB_PAD_DP = 10;
    private static final float START_LIFT = 0.12f;
    /**
     * Dual-spring liquid-droplet glide physics matching Apple's elastic sliding lens:
     * the leading edge accelerates faster than the trailing edge so the droplet stretches mid-flight
     * and settles smoothly onto the destination tab.
     */
    private static final float LIFT_SPEED = 9.5f;
    private static final float DROP_SPEED = 6.5f;
    private static final float FRONT_STIFFNESS = 460;
    private static final float FRONT_DAMPING = 28;
    private static final float BACK_STIFFNESS = 220;
    private static final float BACK_DAMPING = 22;
    private static final float FULL_STRETCH_SPEED_DP = 950;
    private static final float MAX_STRETCH_RATIO = 1.48f;
    private static final float MIN_STEP_SECONDS = 0.001f;
    private static final float MAX_STEP_SECONDS = 0.033f;
    /**
     * Subtle vertical lift matching the reference (~1.06x capsule height at rest/drag peak, gentle squash in motion).
     */
    private static final float OVERSHOOT = 0.55f;

    private static final int TINT_DARK = 0xFF1A1C22;
    private static final int TINT_LIGHT = 0xFFFFFFFF;

    private final LiquidGlassCapsule glass;
    /**
     * What the touches do, or null if the bar is never touched here.
     */
    @Nullable
    private final LiquidGlassPlace.TabActions actions;
    private final Surface surface = new Surface();
    private final Params params = new Params();
    private final RectF bounds = new RectF();
    private final Rect area = new Rect();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int[] barLocation = new int[2];
    private final int[] rootLocation = new int[2];
    private final List<View> buttons = new ArrayList<>();
    private final Runnable holdRunnable = this::onHold;
    private final Runnable drawAgainRunnable = this::invalidateSelf;
    private final Runnable removeRunnable = this::remove;

    /**
     * The navigation bar while it is touched or the lens is shown, otherwise null.
     */
    @Nullable
    private View bar;
    /**
     * The view whose overlay the lens is in, or null.
     */
    @Nullable
    private View root;
    private boolean searchTouched;
    private boolean pressed;
    private boolean dragging;
    /**
     * If the app was told that the touch of its button is over.
     */
    private boolean cancelSent;
    private float downX;
    private float downY;
    private float touchX;
    private float touchY;
    private float targetX;
    private float lensLeft;
    private float lensRight;
    private float leftSpeed;
    private float rightSpeed;
    private float stretch;
    private boolean lensPlaced;
    private float lift;
    private long lastStep;
    @Nullable
    private View hovered;

    LiquidGlassTabLens(LiquidGlassCapsule glass, @Nullable LiquidGlassPlace.TabActions actions) {
        this.glass = glass;
        this.actions = actions;
    }

    /**
     * @return If a button is pressed, and the lens is not lifted.
     */
    boolean isPressed() {
        return pressed && !dragging;
    }

    boolean isLifted() {
        return dragging;
    }

    /**
     * @return The button under the lens while the lens is let down, or null.
     */
    @Nullable
    View getOpenedButton() {
        return root != null && !dragging ? hovered : null;
    }

    float getTouchX() {
        return touchX;
    }

    float getTouchY() {
        return touchY;
    }

    /**
     * @return The touch the navigation bar handles, or null if it was handled here and the bar does not get it.
     */
    @Nullable
    MotionEvent onTouch(View touchedBar, MotionEvent event) {
        if (actions == null) return event;
        final float x = event.getX();
        final float y = event.getY();
        final float density = touchedBar.getResources().getDisplayMetrics().density;

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                endTouch();
                if (contains(glass.search, x, y, SEARCH_PRESS_ROOM_DP * density)) {
                    searchTouched = true;
                    setSearchPressed(touchedBar, true);
                    touchedBar.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    return null;
                }
                if (actions.isTabDragEnabled() && glass.capsule.contains(x, y)) {
                    bar = touchedBar;
                    pressed = true;
                    downX = touchX = x;
                    downY = touchY = y;
                    touchedBar.invalidate();
                    // A button with a long press of its own only gets the lens with a drag.
                    if (!actions.hasTabLongPress(touchedBar, event)) {
                        touchedBar.postDelayed(holdRunnable, HOLD_MS);
                    }
                }
            }
            case MotionEvent.ACTION_MOVE -> {
                if (searchTouched) {
                    setSearchPressed(touchedBar, contains(glass.search, x, y, SEARCH_HOLD_ROOM_DP * density));
                    return null;
                }
                if (!pressed) return event;

                touchX = x;
                touchY = y;
                if (!dragging) {
                    final int slop = ViewConfiguration.get(touchedBar.getContext()).getScaledTouchSlop();
                    final float dragX = Math.abs(x - downX);
                    final float dragY = Math.abs(y - downY);
                    if (dragY > slop && (dragY >= dragX || !glass.capsule.contains(x, y))) {
                        endTouch();
                        return event;
                    }
                    if (dragX > slop) startDrag();
                }
                if (dragging) {
                    hoverNearestButton(touchedBar);
                    invalidateSelf();
                    return takeFromBar(event);
                }
            }
            case MotionEvent.ACTION_UP -> {
                if (searchTouched) {
                    searchTouched = false;
                    setSearchPressed(touchedBar, false);
                    if (contains(glass.search, x, y, SEARCH_HOLD_ROOM_DP * density)) {
                        actions.openSearch(touchedBar);
                    }
                    return null;
                }
                if (dragging) {
                    View button = hovered;
                    if (button != null) {
                        // After this touch is over. The lens follows a finger that left the bar, so the button
                        // under the lens is opened wherever the finger is.
                        button.post(button::performClick);
                    }
                    MotionEvent taken = takeFromBar(event);
                    endTouch();
                    return taken;
                }
                endTouch();
            }
            case MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                // The bar would press another button with the other finger.
                if (searchTouched) return null;
                if (dragging) return takeFromBar(event);
            }
            case MotionEvent.ACTION_CANCEL -> {
                if (searchTouched) {
                    searchTouched = false;
                    setSearchPressed(touchedBar, false);
                    return null;
                }
                endTouch();
            }
        }
        return event;
    }

    /**
     * The bar got the start of the touch, so it gets one cancel, and nothing after that.
     */
    @Nullable
    private MotionEvent takeFromBar(MotionEvent event) {
        if (cancelSent) return null;
        cancelSent = true;
        MotionEvent cancel = MotionEvent.obtain(event);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        return cancel;
    }

    private static boolean contains(RectF shape, float x, float y, float room) {
        return !shape.isEmpty() && x >= shape.left - room && x <= shape.right + room
                && y >= shape.top - room && y <= shape.bottom + room;
    }

    private void setSearchPressed(View touchedBar, boolean searchPressed) {
        if (glass.searchPressed != searchPressed) {
            glass.searchPressed = searchPressed;
            touchedBar.invalidate();
        }
    }

    private void onHold() {
        try {
            if (pressed && !dragging && glass.capsule.contains(touchX, touchY)) {
                startDrag();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onHold failure", ex);
        }
    }

    private void startDrag() {
        View touchedBar = bar;
        ViewGroup group = touchedBar == null || !touchedBar.isShown() ? null : LiquidGlassCapsule.getButtons(touchedBar);
        if (group == null) return;

        buttons.clear();
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View button = group.getChildAt(i);
            if (button.getVisibility() == View.VISIBLE && button.getWidth() > 0) {
                buttons.add(button);
            }
        }
        if (buttons.isEmpty()) return;

        touchedBar.removeCallbacks(holdRunnable);
        dragging = true;
        targetX = touchX;
        lensPlaced = false;
        leftSpeed = 0;
        rightSpeed = 0;
        stretch = 0;
        lift = START_LIFT;
        lastStep = SystemClock.uptimeMillis();
        hoverNearestButton(touchedBar);
        // The bubble is not drawn while the lens is lifted.
        touchedBar.invalidate();

        if (root == null) {
            View window = touchedBar.getRootView();
            root = window;
            setBounds(0, 0, window.getWidth(), window.getHeight());
            window.getOverlay().add(this);
        }
        touchedBar.removeCallbacks(removeRunnable);
        invalidateSelf();
    }

    private void hoverNearestButton(View touchedBar) {
        View nearest = null;
        float nearestDistance = Float.MAX_VALUE;
        for (View button : buttons) {
            // Not less than, as the center is NaN if the button is no longer shown.
            final float distance = Math.abs(touchX - glass.getButtonCenter(button, touchedBar));
            if (distance < nearestDistance) {
                nearestDistance = distance;
                nearest = button;
            }
        }
        if (nearest != null && nearest != hovered) {
            hovered = nearest;
            touchedBar.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
    }

    /**
     * Ends the touch. A lifted lens is let down, and removed once it is.
     */
    private void endTouch() {
        View touchedBar = bar;
        if (touchedBar != null) {
            touchedBar.removeCallbacks(holdRunnable);
            touchedBar.invalidate();
        }
        // The lens was moved there in place of the bubble, which is shown again.
        if (dragging && lensPlaced) glass.bubble.startAt(lensLeft, lensRight);
        searchTouched = false;
        pressed = false;
        dragging = false;
        cancelSent = false;
        View button = hovered;
        if (touchedBar != null && button != null) {
            final float btnCenter = glass.getButtonCenter(button, touchedBar);
            if (!Float.isNaN(btnCenter)) targetX = btnCenter;
        }
        if (root == null) {
            bar = null;
        } else {
            invalidateSelf();
        }
    }

    /**
     * Ends the touch and removes the lens, such as when the navigation bar is no longer shown.
     */
    void cancel() {
        if (bar == null && !searchTouched) return;
        glass.searchPressed = false;
        endTouch();
        remove();
    }

    private void remove() {
        // Lifted again since.
        if (dragging) return;

        View window = root;
        if (window != null) {
            root = null;
            window.getOverlay().remove(this);
        }
        buttons.clear();
        hovered = null;
        // The bubble moves on to the selected button, if the button under the lens was not opened.
        if (bar != null) bar.invalidate();
        // The bar can be touched again while the lens is let down.
        if (!pressed) bar = null;
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        try {
            View touchedBar = bar;
            View window = root;
            if (touchedBar == null || window == null) return;

            final boolean moves = step();
            if (lift <= 0) {
                // The overlay can not change while it is drawn.
                touchedBar.post(removeRunnable);
                return;
            }

            touchedBar.getLocationInWindow(barLocation);
            window.getLocationInWindow(rootLocation);
            final int saveCount = canvas.save();
            canvas.translate(barLocation[0] - rootLocation[0], barLocation[1] - rootLocation[1]);
            drawLens(canvas, touchedBar, touchedBar.getResources().getDisplayMetrics().density);
            canvas.restoreToCount(saveCount);

            if (moves) window.postOnAnimation(drawAgainRunnable);
        } catch (Exception ex) {
            Logger.printException(() -> "Lens draw failure", ex);
        }
    }

    /**
     * Advances lift and the dual front/back springs of the liquid droplet.
     *
     * @return If the lens still moves.
     */
    private boolean step() {
        final long now = SystemClock.uptimeMillis();
        final float seconds = LiquidGlassEngine.clamp((now - lastStep) / 1000f, MIN_STEP_SECONDS, MAX_STEP_SECONDS);
        lastStep = now;
        if (dragging) targetX = touchX;
        lift = dragging ? Math.min(1, lift + seconds * LIFT_SPEED) : lift - seconds * DROP_SPEED;

        View touchedBar = bar;
        final float density = touchedBar != null ? touchedBar.getResources().getDisplayMetrics().density : 1f;
        final boolean springsMoving = stepEdges(touchedBar, seconds, density);
        return !dragging || lift < 1 || springsMoving;
    }

    /**
     * @return The width of the lens while it does not move, a little wider than a button.
     */
    static float getWidth(float barWidth, int buttonCount, float density) {
        final float capMax = Math.max(1f, Math.min(barWidth * MAX_WIDTH_FRACTION, MAX_WIDTH_DP * density));
        final float scaledTabWidth = barWidth / Math.max(1, buttonCount) + TAB_PAD_DP * 1.4f * density;
        final float minW = Math.min(capMax, MIN_WIDTH_DP * density);
        return LiquidGlassEngine.clamp(scaledTabWidth, minW, capMax);
    }

    /**
     * The lens is as high as the bar at rest, and a little higher while it is lifted.
     *
     * @param lift How far the lens is lifted, from 0 to 1.
     */
    static float getHeight(float barHeight, float lift) {
        return barHeight * (0.95f + 0.11f * lift);
    }

    private boolean stepEdges(@Nullable View touchedBar, float seconds, float density) {
        if (touchedBar == null) return false;
        final RectF capsule = glass.capsule;
        final float baseWidth = getWidth(capsule.width(), buttons.size(), density);
        final float minLeft = capsule.left - 1.5f * density;
        final float maxRight = capsule.right + 1.5f * density;
        final float clampedCenter = LiquidGlassEngine.clamp(targetX, minLeft + baseWidth / 2f, maxRight - baseWidth / 2f);
        final float desiredLeft = clampedCenter - baseWidth / 2f;
        final float desiredRight = clampedCenter + baseWidth / 2f;

        if (!lensPlaced) {
            lensLeft = desiredLeft;
            lensRight = desiredRight;
            leftSpeed = 0;
            rightSpeed = 0;
            stretch = 0;
            lensPlaced = true;
            return false;
        }

        final boolean toRight = desiredLeft > lensLeft;
        leftSpeed += springAccel(desiredLeft - lensLeft, leftSpeed, !toRight) * seconds;
        rightSpeed += springAccel(desiredRight - lensRight, rightSpeed, toRight) * seconds;
        lensLeft = LiquidGlassEngine.clamp(lensLeft + leftSpeed * seconds, minLeft, maxRight - baseWidth * 0.65f);
        lensRight = LiquidGlassEngine.clamp(lensRight + rightSpeed * seconds,
                Math.min(lensLeft + baseWidth * 0.65f, maxRight), maxRight);

        // Keep horizontal droplet elongation capped so it never turns overly wide during flicks.
        final float maxWidth = Math.min(maxRight - minLeft, baseWidth * MAX_STRETCH_RATIO);
        final float curWidth = lensRight - lensLeft;
        if (curWidth > maxWidth) {
            final float excess = curWidth - maxWidth;
            if (toRight) {
                lensLeft += excess;
            } else {
                lensRight -= excess;
            }
        }
        final float speed = Math.abs(leftSpeed) + Math.abs(rightSpeed);
        stretch = Math.min(1f, speed / (FULL_STRETCH_SPEED_DP * density));
        return Math.abs(desiredLeft - lensLeft) > 0.35f || Math.abs(desiredRight - lensRight) > 0.35f
                || Math.abs(leftSpeed) > 2f || Math.abs(rightSpeed) > 2f;
    }

    private static float springAccel(float distance, float speed, boolean front) {
        return front
                ? distance * FRONT_STIFFNESS - speed * FRONT_DAMPING
                : distance * BACK_STIFFNESS - speed * BACK_DAMPING;
    }

    private void drawLens(Canvas canvas, View touchedBar, float density) {
        RectF capsule = glass.capsule;
        final boolean isDark = glass.isDark;
        final float raised = LiquidGlassEngine.clamp(overshoot(lift), 0f, 1.06f);
        // A stretched lens is squashed a little, so it keeps its volume.
        final float height = Math.max(1f, getHeight(capsule.height(), raised) * (1f - 0.045f * stretch));
        final float centerY = capsule.centerY();
        bounds.set(lensLeft, centerY - height / 2f, lensRight, centerY + height / 2f);
        final float radius = Math.min(bounds.width(), bounds.height()) / 2f;
        final float alpha = Math.min(1, lift * 1.35f);

        setLook(params, height, isDark, glass.rimScale > 0, density);
        params.setRadius(radius);
        params.alphaMul = alpha;
        params.stretchHint = stretch;
        params.getArea(bounds, density, area);
        final boolean drawn = surface.render(canvas, bounds, area, density, params, backdrop -> {
            glass.drawBackdrop(backdrop);
            drawBarTint(backdrop, isDark);
            ViewGroup group = LiquidGlassCapsule.getButtons(touchedBar);
            if (LiquidGlassEngine.SUPPORTED && group != null) GlassBackdrop.drawLive(backdrop, group, null);
        });
        if (!drawn) {
            paint.setShader(null);
            paint.setColor(LiquidGlassEngine.withAlpha(params.tintColor, (isDark ? 0.36f : 0.72f) * alpha));
            canvas.drawRoundRect(bounds, radius, radius, paint);
            LiquidGlassEngine.drawFinish(canvas, bounds, radius, isDark, false, 0.85f, params.rimScale, alpha, density);
        }
    }

    /**
     * Match the outer bar's frosted glass plane behind the crisp live icons/labels
     * so the optical droplet refracts clean icons instead of a raw un-tinted page cutout.
     */
    static void drawBarTint(Canvas backdrop, boolean isDark) {
        backdrop.drawColor(LiquidGlassEngine.withAlpha(
                isDark ? LiquidGlassCapsule.TINT_DARK : LiquidGlassCapsule.TINT_LIGHT,
                (isDark ? 0.48f : 0.68f) * LiquidGlass.getReadabilityTint()));
    }

    /**
     * Crystal-clear Apple Liquid Glass droplet optics: zero blur, strong curved meniscus refraction
     * that bends and mirrors the live icons/labels beneath it, crisp 5-tap dispersion on letter edges,
     * specular Fresnel catchlights, and a delicate floating shadow.
     */
    static void setLook(Params params, float height, boolean isDark, boolean hasEdge, float density) {
        params.setLook(Style.BAR, height, density);
        params.lensMode = true;
        params.isDark = isDark;
        params.tintColor = isDark ? TINT_DARK : TINT_LIGHT;
        params.tintAlpha = (isDark ? 0.09f : 0.05f) * LiquidGlass.getReadabilityTint();
        params.shiftPx = 19.0f * density;
        params.dispPx = 3.2f * density;
        params.frostPx = 0f;
        params.bandPx = height * 0.44f;
        params.glossScale = 0.92f;
        params.vibrance = 1.24f;
        params.rimScale = hasEdge ? 1.0f : 0;
        params.shadowAlpha = isDark ? 0.34f : 0.16f;
        params.shadowBlurPx = 12 * density;
        params.shadowOffsetY = 3.5f * density;
    }

    private static float overshoot(float fraction) {
        final float rest = fraction - 1;
        return 1 + (OVERSHOOT + 1) * rest * rest * rest + OVERSHOOT * rest * rest;
    }
}
