/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.shortsseekbar;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.DisplayMetrics;
import android.util.TypedValue;

/**
 * Minimal default YouTube seekbar preview helper and shared math helpers.
 */
public final class SeekbarRenderer {

    private static final Paint TRACK_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint PLAYED_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint THUMB_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);

    static {
        TRACK_PAINT.setStyle(Paint.Style.STROKE);
        TRACK_PAINT.setStrokeCap(Paint.Cap.ROUND);
        PLAYED_PAINT.setStyle(Paint.Style.STROKE);
        PLAYED_PAINT.setStrokeCap(Paint.Cap.ROUND);
        THUMB_PAINT.setStyle(Paint.Style.FILL);
    }

    private SeekbarRenderer() {
    }

    public static void drawDefaultYouTube(
            Canvas canvas,
            DisplayMetrics dm,
            float startX,
            float endX,
            float centerY,
            float fraction,
            boolean isDragging
    ) {
        if (endX <= startX) {
            return;
        }
        float thickness = dp(dm, isDragging ? 4.2f : 2.8f);
        float playedX = startX + (endX - startX) * clamp(fraction, 0f, 1f);

        TRACK_PAINT.setColor(0x55FFFFFF);
        TRACK_PAINT.setStrokeWidth(thickness);
        canvas.drawLine(startX, centerY, endX, centerY, TRACK_PAINT);

        PLAYED_PAINT.setColor(0xFFFF0033);
        PLAYED_PAINT.setStrokeWidth(thickness);
        if (playedX > startX) {
            canvas.drawLine(startX, centerY, playedX, centerY, PLAYED_PAINT);
        }

        THUMB_PAINT.setColor(0xFFFF0033);
        canvas.drawCircle(playedX, centerY, dp(dm, isDragging ? 6.8f : 4.6f), THUMB_PAINT);
    }

    public static float dp(DisplayMetrics dm, float val) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, val, dm);
    }

    public static float clamp(float val, float min, float max) {
        return Math.max(min, Math.min(max, val));
    }
}
