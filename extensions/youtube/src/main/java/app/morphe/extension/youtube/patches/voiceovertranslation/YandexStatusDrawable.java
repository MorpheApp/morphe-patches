/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.voiceovertranslation;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.view.View;

import androidx.annotation.NonNull;

import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.TranslucentDrawable;
import app.morphe.extension.youtube.patches.GlassPlayerControlsPatch;

/**
 * A ring over the player button that fills while Yandex prepares the voice, and a badge while it speaks.
 */
public final class YandexStatusDrawable extends TranslucentDrawable {

    private static final int BADGE_COLOR = 0xFFFC3F1D;
    private static final String BADGE_TEXT = "Я";
    private static final float BADGE_TEXT_SIZE_OF_RADIUS = 1.4f;
    /**
     * Distance of the badge from the middle of the ring, in both directions.
     */
    private static final float BADGE_OFFSET_OF_RADIUS = 0.7f;
    private static final int RING_TRACK_ALPHA = 70;
    private static final int RING_ALPHA = 255;
    private static final float RING_START_DEGREES = -90;
    private static final long UPDATE_MILLISECONDS = 500;

    private static final Paint badgeCircle = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint badgeText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Rect badgeTextBounds = new Rect();

    static {
        badgeCircle.setColor(BADGE_COLOR);
        badgeText.setColor(Color.WHITE);
        badgeText.setTextAlign(Paint.Align.CENTER);
        badgeText.setTypeface(Typeface.DEFAULT_BOLD);
    }

    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF circle = new RectF();
    private final Runnable update = this::invalidateSelf;

    public YandexStatusDrawable() {
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeCap(Paint.Cap.ROUND);
        ring.setStrokeWidth(Dim.dp2);
        ring.setColor(Color.WHITE);
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        final boolean working = YandexVoiceOver.isWorking();
        final boolean speaking = YandexVoiceOver.isUsed();
        if ((!working && !speaking) || !(getCallback() instanceof View button)) {
            return;
        }
        findCircle(button);
        final float centerX = circle.centerX();
        final float centerY = circle.centerY();
        final float radius = (Math.min(circle.width(), circle.height()) - ring.getStrokeWidth()) / 2;

        if (working) {
            ring.setAlpha(RING_TRACK_ALPHA);
            canvas.drawCircle(centerX, centerY, radius, ring);
            ring.setAlpha(RING_ALPHA);
            canvas.drawArc(centerX - radius, centerY - radius, centerX + radius, centerY + radius,
                    RING_START_DEGREES, 360 * YandexVoiceOver.getProgress(), false, ring);
            // The button is also drawn while it fades, and each draw would keep its own updates going.
            unscheduleSelf(update);
            scheduleSelf(update, SystemClock.uptimeMillis() + UPDATE_MILLISECONDS);
        }
        if (speaking) {
            final float offset = radius * BADGE_OFFSET_OF_RADIUS;
            drawBadge(canvas, centerX + offset, centerY + offset, Dim.dp6);
        }
    }

    /**
     * The button is larger than its visible circle, which is not in the middle of it.
     */
    private void findCircle(View button) {
        GradientDrawable shape = GlassPlayerControlsPatch.findShape(button.getBackground());
        if (shape != null && !shape.getBounds().isEmpty()) {
            circle.set(shape.getBounds());
            return;
        }
        final float centerX = (button.getPaddingLeft() + button.getWidth() - button.getPaddingRight()) / 2f;
        final float centerY = (button.getPaddingTop() + button.getHeight() - button.getPaddingBottom()) / 2f;
        circle.set(centerX - Dim.dp20, centerY - Dim.dp20, centerX + Dim.dp20, centerY + Dim.dp20);
    }

    static void drawBadge(Canvas canvas, float centerX, float centerY, float radius) {
        canvas.drawCircle(centerX, centerY, radius, badgeCircle);

        badgeText.setTextSize(radius * BADGE_TEXT_SIZE_OF_RADIUS);
        badgeText.getTextBounds(BADGE_TEXT, 0, BADGE_TEXT.length(), badgeTextBounds);
        canvas.drawText(BADGE_TEXT, centerX, centerY - badgeTextBounds.exactCenterY(), badgeText);
    }
}
