/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui.glass.liquid;

import android.graphics.RectF;
import android.os.SystemClock;

/**
 * Moves the bubble of the selected button with damped springs. The edge in front is faster than the edge behind it,
 * so the bubble stretches while it moves.
 */
final class LiquidGlassBubble {

    private static final float FRONT_STIFFNESS = 420;
    private static final float FRONT_DAMPING = 29;
    private static final float BACK_STIFFNESS = 250;
    private static final float BACK_DAMPING = 24;
    private static final float MIN_STEP_SECONDS = 0.001f;
    private static final float MAX_STEP_SECONDS = 0.033f;
    /**
     * How fast both edges together move when the bubble is stretched the most, in dp each second.
     */
    private static final float FULL_STRETCH_SPEED_DP = 900;
    private static final float SQUASH_DP = 2.2f;
    private static final float MIN_WIDTH_DP = 8;
    /**
     * How close and how slow an edge is when it is taken as arrived, in pixels.
     */
    private static final float ARRIVED_DISTANCE = 0.35f;
    private static final float ARRIVED_SPEED = 2;

    private boolean placed;
    private float left;
    private float right;
    private float leftSpeed;
    private float rightSpeed;
    private float stretch;
    private long lastStep;

    /**
     * Moves the bubble on its way to the bounds, for the time since it was last moved.
     *
     * @param bounds   Where the bubble goes. Set to where it is now.
     * @param minLeft  The bubble does not go past these edges.
     * @param maxRight See the minLeft parameter.
     * @return If the bubble still moves, and must be drawn again.
     */
    boolean move(RectF bounds, float minLeft, float maxRight, float density) {
        final long now = SystemClock.uptimeMillis();
        final boolean jumps = !placed || Math.abs(bounds.left - left) > maxRight - minLeft;
        boolean moving = false;
        if (!jumps) {
            final float seconds = Math.min(MAX_STEP_SECONDS, Math.max(MIN_STEP_SECONDS, (now - lastStep) / 1000f));
            final boolean toRight = bounds.left > left;
            leftSpeed += acceleration(bounds.left - left, leftSpeed, !toRight) * seconds;
            rightSpeed += acceleration(bounds.right - right, rightSpeed, toRight) * seconds;
            left = LiquidGlassEngine.clamp(left + leftSpeed * seconds, minLeft, maxRight);
            right = LiquidGlassEngine.clamp(right + rightSpeed * seconds,
                    Math.min(left + MIN_WIDTH_DP * density, maxRight), maxRight);
            moving = isMoving(bounds.left - left, leftSpeed) || isMoving(bounds.right - right, rightSpeed);
        }
        lastStep = now;
        placed = true;
        if (moving) {
            stretch = Math.min(1, (Math.abs(leftSpeed) + Math.abs(rightSpeed)) / (FULL_STRETCH_SPEED_DP * density));
        } else {
            left = bounds.left;
            right = bounds.right;
            leftSpeed = 0;
            rightSpeed = 0;
            stretch = 0;
        }

        final float squash = stretch * SQUASH_DP * density;
        bounds.set(left, bounds.top + squash, right, bounds.bottom - squash);
        return moving;
    }

    /**
     * Puts the bubble down where something else was dragged to, from where it moves on.
     */
    void startAt(float left, float right) {
        this.left = left;
        this.right = right;
        leftSpeed = 0;
        rightSpeed = 0;
        lastStep = SystemClock.uptimeMillis();
        placed = true;
    }

    private static float acceleration(float distance, float speed, boolean front) {
        return front
                ? distance * FRONT_STIFFNESS - speed * FRONT_DAMPING
                : distance * BACK_STIFFNESS - speed * BACK_DAMPING;
    }

    private static boolean isMoving(float distance, float speed) {
        return Math.abs(distance) >= ARRIVED_DISTANCE || Math.abs(speed) >= ARRIVED_SPEED;
    }

    /**
     * @return How much the bubble is stretched, from 0 to 1.
     */
    float getStretch() {
        return stretch;
    }
}
