/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3114
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.series;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

import app.morphe.extension.shared.ui.TranslucentDrawable;

/** Density-independent toolbar glyphs, with the host foreground color. */
final class UiIcon extends TranslucentDrawable {
    static final int MORE = 0,
            ADD = 1,
            BACK = 2,
            PLAY = 3,
            EXPAND = 4,
            CHECK = 5,
            SEARCH = 6,
            CLOSE = 7;
    /** The triangle of the play icon, in the 24 by 24 grid of the icons. */
    private static final Path PLAY_TRIANGLE = new Path();

    static {
        PLAY_TRIANGLE.moveTo(8, 5);
        PLAY_TRIANGLE.lineTo(19, 12);
        PLAY_TRIANGLE.lineTo(8, 19);
        PLAY_TRIANGLE.close();
    }

    private final int kind, size;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    UiIcon(int kind, int color, int size) {
        this.kind = kind;
        this.size = size;
        paint.setColor(color);
        paint.setStrokeWidth(1.8f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        if (kind == SEARCH) {
            paint.setStyle(Paint.Style.STROKE);
        }
        setBounds(0, 0, size, size);
    }

    @Override
    public void draw(Canvas canvas) {
        canvas.save();
        canvas.translate(getBounds().left, getBounds().top);
        canvas.scale(getBounds().width() / 24f, getBounds().height() / 24f);
        if (kind == MORE) {
            canvas.drawCircle(12, 5, 1.7f, paint);
            canvas.drawCircle(12, 12, 1.7f, paint);
            canvas.drawCircle(12, 19, 1.7f, paint);
        } else if (kind == ADD) {
            canvas.drawLine(5, 12, 19, 12, paint);
            canvas.drawLine(12, 5, 12, 19, paint);
        } else if (kind == EXPAND) {
            canvas.drawLine(7, 10, 12, 15, paint);
            canvas.drawLine(12, 15, 17, 10, paint);
        } else if (kind == CHECK) {
            canvas.drawLine(5, 12, 10, 17, paint);
            canvas.drawLine(10, 17, 20, 7, paint);
        } else if (kind == CLOSE) {
            canvas.drawLine(6, 6, 18, 18, paint);
            canvas.drawLine(6, 18, 18, 6, paint);
        } else if (kind == SEARCH) {
            canvas.drawCircle(10.5f, 10.5f, 7.5f, paint);
            canvas.drawLine(16, 16, 21, 21, paint);
        } else if (kind == PLAY) {
            canvas.drawPath(PLAY_TRIANGLE, paint);
        } else {
            canvas.drawLine(5, 12, 20, 12, paint);
            canvas.drawLine(5, 12, 12, 5, paint);
            canvas.drawLine(5, 12, 12, 19, paint);
        }
        canvas.restore();
    }

    @Override
    public int getIntrinsicWidth() {
        return size;
    }

    @Override
    public int getIntrinsicHeight() {
        return size;
    }
}
