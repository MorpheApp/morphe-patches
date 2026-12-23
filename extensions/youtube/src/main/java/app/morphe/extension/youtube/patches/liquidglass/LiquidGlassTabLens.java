/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.liquidglass;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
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
import app.morphe.extension.youtube.patches.NavigationBarPatch;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassEngine.Params;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassEngine.Style;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassEngine.Surface;

/**
 * Handles the touches of the liquid glass navigation bar: the search button next to the capsule, and holding or
 * dragging along the other buttons, which lifts a lens off the bar. The button under the lens is opened once the lens
 * is let go. The lens is larger than the bar, so it is drawn in the overlay of the window.
 */
final class LiquidGlassTabLens extends TranslucentDrawable {

    private static final long HOLD_MS = 180;
    /**
     * How far outside the search button and the capsule a touch still counts.
     */
    private static final float SEARCH_PRESS_ROOM_DP = 6;
    private static final float SEARCH_HOLD_ROOM_DP = 16;
    private static final float RELEASE_ROOM_DP = 40;

    private static final float MAX_WIDTH_DP = 108;
    private static final float MAX_WIDTH_FRACTION = 0.42f;
    private static final float START_LIFT = 0.08f;
    /**
     * How fast the lens is lifted, let down and follows the finger, in parts of the way each second.
     */
    private static final float LIFT_SPEED = 7.5f;
    private static final float DROP_SPEED = 6.5f;
    private static final float FOLLOW_SPEED = 22;
    private static final float MIN_STEP_SECONDS = 0.001f;
    private static final float MAX_STEP_SECONDS = 0.05f;
    /**
     * How far the lift goes past its end before it settles.
     */
    private static final float OVERSHOOT = 1.25f;
    private static final float BUTTON_SCALE = 1.12f;

    private static final int TINT_DARK = 0xFF0A0D12;
    private static final int TINT_LIGHT = 0xFFFDFEFF;

    private final LiquidGlassCapsule glass;
    private final Surface surface = new Surface();
    private final Params params = new Params();
    private final RectF bounds = new RectF();
    private final Rect area = new Rect();
    private final Path clip = new Path();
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
    private float lensX;
    private float lift;
    private long lastStep;
    @Nullable
    private View hovered;

    LiquidGlassTabLens(LiquidGlassCapsule glass) {
        this.glass = glass;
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
                if (LiquidGlassSettings.holdDragTabs && glass.capsule.contains(x, y)) {
                    bar = touchedBar;
                    pressed = true;
                    downX = touchX = x;
                    downY = touchY = y;
                    touchedBar.invalidate();
                    // A button with a long press of its own only gets the lens with a drag.
                    if (!NavigationBarPatch.hasTabLongPress(touchedBar, event)) {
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
                        NavigationBarPatch.openSearch(touchedBar);
                    }
                    return null;
                }
                if (dragging) {
                    View button = hovered;
                    if (button != null && contains(glass.capsule, x, y, RELEASE_ROOM_DP * density)) {
                        // After this touch is over.
                        button.post(button::performClick);
                    }
                    MotionEvent taken = takeFromBar(event);
                    endTouch();
                    return taken;
                }
                endTouch();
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
        lensX = touchX;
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
        searchTouched = false;
        pressed = false;
        dragging = false;
        cancelSent = false;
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
     * Moves the lens for the time since it was last drawn.
     *
     * @return If the lens still moves.
     */
    private boolean step() {
        final long now = SystemClock.uptimeMillis();
        final float seconds = LiquidGlassEngine.clamp((now - lastStep) / 1000f, MIN_STEP_SECONDS, MAX_STEP_SECONDS);
        lastStep = now;
        lift = dragging ? Math.min(1, lift + seconds * LIFT_SPEED) : lift - seconds * DROP_SPEED;
        lensX += (touchX - lensX) * Math.min(1, seconds * FOLLOW_SPEED);
        return !dragging || lift < 1 || Math.abs(touchX - lensX) > 0.5f;
    }

    private void drawLens(Canvas canvas, View touchedBar, float density) {
        RectF capsule = glass.capsule;
        final boolean isDark = glass.isDark;
        final float raised = overshoot(lift);
        final float width = Math.min(capsule.width() * MAX_WIDTH_FRACTION, MAX_WIDTH_DP * density)
                * (0.86f + 0.24f * raised);
        final float height = capsule.height() * (0.90f + 0.48f * raised);
        // The lens can go a little past the ends of the capsule.
        final float centerX = LiquidGlassEngine.clamp(lensX, capsule.left + width * 0.38f, capsule.right - width * 0.38f);
        final float centerY = capsule.centerY();
        bounds.set(centerX - width / 2, centerY - height / 2, centerX + width / 2, centerY + height / 2);
        // The corners follow the corners of the bar, which are less round or fully round.
        final float radius = height * LiquidGlassEngine.clamp(glass.cornerRadius / capsule.height(), 0.30f, 0.50f);
        final float alpha = Math.min(1, lift * 1.15f);

        setLook(params, height, isDark, glass.rimScale > 0, density);
        params.setRadius(radius);
        params.alphaMul = alpha;
        params.getArea(bounds, density, area);
        final boolean drawn = surface.render(canvas, bounds, area, density, params, backdrop -> {
            glass.drawBackdrop(backdrop);
            ViewGroup group = LiquidGlassCapsule.getButtons(touchedBar);
            if (group != null) GlassBackdrop.drawLive(backdrop, group, null);
        });
        if (!drawn) {
            paint.setShader(null);
            paint.setColor(LiquidGlassEngine.withAlpha(params.tintColor, 0.92f * alpha));
            canvas.drawRoundRect(bounds, radius, radius, paint);
            LiquidGlassEngine.drawFinish(canvas, bounds, radius, isDark, false, 1, params.rimScale, alpha, density);
        }

        clip.rewind();
        clip.addRoundRect(bounds, radius, radius, Path.Direction.CW);
        final int saveCount = canvas.save();
        canvas.clipPath(clip);
        // The light at the top and the bottom belongs to the edge, which can be turned off.
        if (drawn && glass.rimScale > 0) {
            final float lightHeight = height * 0.24f;
            LiquidGlassEngine.setFadeDown(paint, bounds.top, bounds.top + lightHeight, (isDark ? 0.48f : 0.72f) * alpha);
            canvas.drawRect(bounds.left, bounds.top, bounds.right, bounds.top + lightHeight, paint);
            LiquidGlassEngine.setFadeDown(paint, bounds.bottom, bounds.bottom - lightHeight,
                    (isDark ? 0.42f : 0.58f) * alpha);
            canvas.drawRect(bounds.left, bounds.bottom - lightHeight, bounds.right, bounds.bottom, paint);
        }
        View button = hovered;
        if (button != null) {
            canvas.translate(centerX, centerY);
            canvas.scale(BUTTON_SCALE, BUTTON_SCALE);
            // The button is drawn where it is in its parent.
            canvas.translate(-(button.getLeft() + button.getWidth() / 2f), -(button.getTop() + button.getHeight() / 2f));
            GlassBackdrop.drawLive(canvas, button, null);
        }
        canvas.restoreToCount(saveCount);
    }

    /**
     * The lens looks the same with all settings of the glass, except for its edge.
     */
    static void setLook(Params params, float height, boolean isDark, boolean hasEdge, float density) {
        params.setLook(Style.BAR, height, density);
        params.isDark = isDark;
        params.tintColor = isDark ? TINT_DARK : TINT_LIGHT;
        params.tintAlpha = isDark ? 0.14f : 0.12f;
        params.shiftPx = 22 * density;
        params.dispPx = 3.8f * density;
        params.frostPx = 0.8f * density;
        params.bandPx = height * 0.42f;
        params.glossScale = 1;
        params.vibrance = 1.45f;
        params.rimScale = hasEdge ? 1.15f : 0;
        params.shadowAlpha = isDark ? 0.38f : 0.22f;
        params.shadowBlurPx = 14 * density;
        params.shadowOffsetY = 4 * density;
    }

    private static float overshoot(float fraction) {
        final float rest = fraction - 1;
        return 1 + (OVERSHOOT + 1) * rest * rest * rest + OVERSHOOT * rest * rest;
    }
}
