/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7062
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

/** The few icons the patch needs, drawn on a 24 by 24 grid. */
final class SpectrogramIcon extends Drawable {
    static final int WAVES = 0, DOWN = 1, SLIDERS = 2, PREVIOUS = 3, PLAY = 4, PAUSE = 5, NEXT = 6;

    int type;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);

    SpectrogramIcon(int type, int color) {
        this.type = type;
        fill.setColor(color);
        line.setColor(color);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(2);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        canvas.save();
        canvas.translate(b.left, b.top);
        canvas.scale(b.width() / 24f, b.height() / 24f);
        Path path = new Path();
        if (type == WAVES) { // columns of blocks, like a small spectrogram
            int[] blocks = {2, 4, 3, 5, 2};
            for (int i = 0; i < blocks.length; i++) {
                for (int j = 0; j < blocks[i]; j++) {
                    float x = 3 + i * 4;
                    float y = 18 - j * 3.5f;
                    canvas.drawRect(x, y, x + 2.5f, y + 2.5f, fill);
                }
            }
        } else if (type == DOWN) {
            path.moveTo(5, 9);
            path.lineTo(12, 16);
            path.lineTo(19, 9);
            canvas.drawPath(path, line);
        } else if (type == SLIDERS) {
            float[] knobs = {8, 16, 10};
            for (int i = 0; i < 3; i++) {
                float y = 5 + i * 7;
                canvas.drawLine(3, y, 21, y, line);
                canvas.drawCircle(knobs[i], y, 2.5f, fill);
            }
        } else if (type == PAUSE) {
            canvas.drawRect(6, 5, 10, 19, fill);
            canvas.drawRect(14, 5, 18, 19, fill);
        } else {
            boolean back = type == PREVIOUS;
            if (back) canvas.scale(-1, 1, 12, 12);
            float left = type == PLAY ? 8 : 5;
            path.moveTo(left, 5);
            path.lineTo(left + 11, 12);
            path.lineTo(left, 19);
            path.close();
            canvas.drawPath(path, fill);
            if (type != PLAY) canvas.drawRect(17, 5, 19, 19, fill);
        }
        canvas.restore();
    }

    @Override
    public void setAlpha(int alpha) {
        fill.setAlpha(alpha);
        line.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(ColorFilter filter) {
        fill.setColorFilter(filter);
        line.setColorFilter(filter);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
