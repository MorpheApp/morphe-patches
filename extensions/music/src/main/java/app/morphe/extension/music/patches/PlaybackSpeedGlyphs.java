/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.animation.LinearInterpolator;

/** Vector glyphs shared by the sheet and the player confirmation. */
final class PlaybackSpeedGlyphs {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bounds = new RectF();

    PlaybackSpeedGlyphs() {
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    static ValueAnimator timeline(long duration) {
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(duration);
        animator.setInterpolator(new LinearInterpolator());
        return animator;
    }

    static float lerp(float start, float end, float progress) {
        return start + (end - start) * progress;
    }

    static float phase(float progress, float start, float end) {
        return Math.max(0f, Math.min(1f, (progress - start) / (end - start)));
    }

    static float ease(float progress) {
        return progress * progress * (3f - 2f * progress);
    }

    void factor(Canvas canvas, float x, float y, float radius, boolean speed,
                float factor, float accent, int color, int alpha) {
        canvas.save();
        canvas.translate(x, y);
        canvas.scale(radius, radius);
        stroke(color, alpha, .12f);
        if (speed) {
            canvas.drawCircle(0, 0, .82f, paint);
            canvas.rotate((factor - 1f) * 95f + accent * 45f);
            canvas.drawLine(0, 0, 0, -.58f, paint);
            canvas.drawLine(0, 0, .42f, 0, paint);
        } else {
            float height = Math.max(.25f, Math.min(.93f, .58f + (factor - 1f) * .23f + accent * .35f));
            for (int i = -2; i <= 2; i++) {
                float half = height * (1f - Math.abs(i) * .23f);
                canvas.drawLine(i * .34f, -half, i * .34f, half, paint);
            }
        }
        canvas.restore();
    }

    void cuffs(Canvas canvas, float x1, float y1, float x2, float y2,
               float radius, float closure, int color, int alpha) {
        if (alpha <= 0 || radius <= 0) return;

        float dx = x2 - x1;
        float dy = y2 - y1;
        float distance = (float) Math.hypot(dx, dy);
        stroke(color, alpha, radius * .095f);
        canvas.save();
        canvas.translate(x1, y1);
        canvas.rotate((float) Math.toDegrees(Math.atan2(dy, dx)));
        float opening = lerp(104f, 5f, closure);
        cuff(canvas, 0, radius, opening, true);
        cuff(canvas, distance, radius, opening, false);
        float space = distance - 2f * radius;
        if (space > 0) {
            int links = Math.max(1, Math.min(8, Math.round(space / (radius * .48f))));
            float interval = space / links;
            for (int i = 0; i < links; i++) {
                float center = radius + interval * (i + .5f);
                float height = radius * (i % 2 == 0 ? .17f : .10f);
                canvas.drawOval(center - interval * .58f, -height, center + interval * .58f, height, paint);
            }
        }
        canvas.restore();
    }

    private void cuff(Canvas canvas, float center, float radius, float gap, boolean left) {
        bounds.set(center - radius, -radius, center + radius, radius);
        canvas.drawArc(bounds, (left ? 0f : 180f) + gap * .5f, 360f - gap, false, paint);
    }

    void sparkle(Canvas canvas, float x, float y, float radius, int color, int alpha) {
        if (radius <= 0 || alpha <= 0) return;
        stroke(color, alpha, radius * .15f);
        canvas.drawLine(x - radius, y, x + radius, y, paint);
        canvas.drawLine(x, y - radius, x, y + radius, paint);
    }

    void reset(Canvas canvas, float x, float y, float radius, float rotation, int color) {
        stroke(color, 255, radius * .16f);
        canvas.save();
        canvas.translate(x, y);
        canvas.rotate(rotation);
        bounds.set(-radius, -radius, radius, radius);
        canvas.drawArc(bounds, -90f, 290f, false, paint);
        canvas.drawLine(0, -radius, -.42f * radius, -radius * .60f, paint);
        canvas.drawLine(0, -radius, -.42f * radius, -radius * 1.40f, paint);
        canvas.restore();
    }

    private void stroke(int color, int alpha, float width) {
        paint.setColor(color);
        paint.setAlpha(alpha);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(width);
    }
}
