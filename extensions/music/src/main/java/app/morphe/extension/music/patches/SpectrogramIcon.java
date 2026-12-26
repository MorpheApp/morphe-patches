/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7062
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;

import androidx.annotation.NonNull;

import app.morphe.extension.shared.ui.SinglePaintDrawable;

/**
 * Icons of the spectrogram. White, unless the view that shows one has a color filter.
 */
final class SpectrogramIcon extends SinglePaintDrawable {

    enum Type {
        SPECTROGRAM,
        CLOSE,
        SETTINGS,
        PREVIOUS,
        PLAY,
        PAUSE,
        NEXT
    }

    /** The icons are drawn on a grid of this size. */
    private static final float GRID_SIZE = 24;
    private static final float LINE_WIDTH = 2;

    private static final int[] SPECTROGRAM_BLOCKS = {2, 4, 3, 5, 2};
    private static final float SPECTROGRAM_BLOCK_SIZE = 2.5f;
    private static final float[] SETTINGS_KNOBS = {8, 16, 10};

    private final Path path = new Path();
    private Type type;

    SpectrogramIcon(Type type) {
        this.type = type;
        paint.setColor(Color.WHITE);
        paint.setStrokeWidth(LINE_WIDTH);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    void setType(Type newType) {
        if (type == newType) return;
        type = newType;
        invalidateSelf();
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        Rect bounds = getBounds();
        canvas.save();
        canvas.translate(bounds.left, bounds.top);
        canvas.scale(bounds.width() / GRID_SIZE, bounds.height() / GRID_SIZE);
        paint.setStyle(Paint.Style.FILL);

        switch (type) {
            case SPECTROGRAM -> drawSpectrogram(canvas);
            case CLOSE -> drawArrowDown(canvas);
            case SETTINGS -> drawSliders(canvas);
            case PREVIOUS -> {
                canvas.scale(-1, 1, GRID_SIZE / 2, GRID_SIZE / 2);
                drawNext(canvas);
            }
            case PLAY -> drawTriangle(canvas, 8);
            case PAUSE -> {
                canvas.drawRect(6, 5, 10, 19, paint);
                canvas.drawRect(14, 5, 18, 19, paint);
            }
            case NEXT -> drawNext(canvas);
        }
        canvas.restore();
    }

    private void drawSpectrogram(Canvas canvas) {
        for (int column = 0; column < SPECTROGRAM_BLOCKS.length; column++) {
            final float x = 3 + column * 4;
            for (int block = 0; block < SPECTROGRAM_BLOCKS[column]; block++) {
                final float y = 18 - block * 3.5f;
                canvas.drawRect(x, y, x + SPECTROGRAM_BLOCK_SIZE, y + SPECTROGRAM_BLOCK_SIZE, paint);
            }
        }
    }

    private void drawArrowDown(Canvas canvas) {
        paint.setStyle(Paint.Style.STROKE);
        path.rewind();
        path.moveTo(5, 9);
        path.lineTo(12, 16);
        path.lineTo(19, 9);
        canvas.drawPath(path, paint);
    }

    private void drawSliders(Canvas canvas) {
        for (int i = 0; i < SETTINGS_KNOBS.length; i++) {
            final float y = 5 + i * 7;
            canvas.drawLine(3, y, 21, y, paint);
            canvas.drawCircle(SETTINGS_KNOBS[i], y, 2.5f, paint);
        }
    }

    private void drawNext(Canvas canvas) {
        drawTriangle(canvas, 5);
        canvas.drawRect(17, 5, 19, 19, paint);
    }

    private void drawTriangle(Canvas canvas, float left) {
        path.rewind();
        path.moveTo(left, 5);
        path.lineTo(left + 11, 12);
        path.lineTo(left, 19);
        path.close();
        canvas.drawPath(path, paint);
    }
}
