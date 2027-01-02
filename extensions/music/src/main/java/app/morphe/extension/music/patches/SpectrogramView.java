/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7062
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.NonNull;

import java.util.Arrays;

import app.morphe.extension.music.patches.SpectrogramTrack.Column;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeFilterPatch;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.RoundedCorners;

/**
 * The picture. Two fingers side by side zoom time, two fingers above each other zoom pitch,
 * one finger moves up and down, and a double tap shows all pitches again.
 * <p>
 * The audio is analyzed only while this view is visible.
 */
@SuppressLint("ViewConstructor")
final class SpectrogramView extends View {
    private static final long FRAME_MILLIS = 33;

    /** Size of the picture, which is stretched to the size of the view. */
    private static final int WIDTH = 540;
    private static final int HEIGHT = 400;
    /** Wider than the picture, since it starts and ends in the middle of a pixel. */
    private static final int BITMAP_WIDTH = WIDTH + 2;

    private static final int LEVELS = 256;
    /** Sounds this loud have the last color. */
    private static final float LOUDEST_DB = -10;
    /** Longest time to show a column for if the next one is missing. */
    private static final double MAX_COLUMN_SECONDS = 0.2;
    /** Time to keep in addition to the longest time shown, for a delayed picture. */
    private static final double EXTRA_HISTORY_SECONDS = 1;
    private static final double MILLIS_PER_SECOND = 1000;

    private static final int LABELED_PARTS = 4;
    private static final int GRID_COLOR = 0x33FFFFFF;
    private static final int LABEL_BACKGROUND_COLOR = 0x99000000;

    private final SpectrogramTimeline timeline =
            new SpectrogramTimeline(SpectrogramRange.MAX_SECONDS + EXTRA_HISTORY_SECONDS);

    /** The pixel column of a time is always at the same place, so only new ones are drawn. */
    private final Bitmap bitmap = Bitmap.createBitmap(BITMAP_WIDTH, HEIGHT, Bitmap.Config.ARGB_8888);
    private final int[] pixels = new int[HEIGHT];
    private final int[] colors = new int[LEVELS];
    /** Pitch at the bottom of each pixel, and at the top of the last one. */
    private final float[] pixelHz = new float[HEIGHT + 1];

    private final Paint picturePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint gridPaint = new Paint();
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelBackgroundPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect source = new Rect();
    private final RectF target = new RectF();
    private final String nowLabel = str("morphe_music_spectrogram_now");
    private final String waitingLabel = str("morphe_music_spectrogram_waiting");

    private SpectrogramRange range = SpectrogramRange.load();
    private double delaySeconds;

    /** End of the picture, in pixels from the start of the timeline. */
    private double end;
    /** The last pixel column that does not change anymore. */
    private long finishedColumn;
    private double drawnColumnsEnd;
    private int drawnTrackChanges;
    /** If all pixels must be drawn again. */
    private boolean outdated;

    private final GestureDetector doubleTapDetector;
    private boolean zoomingTime;
    private boolean isPanning;
    private float startSpan;
    private float lastY;

    private final Runnable frameUpdater = new Runnable() {
        @Override
        public void run() {
            update();
            postDelayed(this, FRAME_MILLIS);
        }
    };

    SpectrogramView(Context context) {
        super(context);
        gridPaint.setColor(GRID_COLOR);
        labelPaint.setColor(Color.WHITE);
        labelPaint.setTextSize(Dim.dp(11));
        labelBackgroundPaint.setColor(LABEL_BACKGROUND_COLOR);
        RoundedCorners.clip(this, Dim.dp16);

        // The light theme inverts the colors of the window.
        float[] photoMatrix = ThemeFilterPatch.createCurrentPhotoMatrix();
        if (photoMatrix != null) ThemeFilterPatch.setLayerMatrix(this, photoMatrix);

        doubleTapDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(@NonNull MotionEvent event) {
                range.showAllPitches();
                onRangeChanged();
                return true;
            }
        });
        doubleTapDetector.setIsLongpressEnabled(false);
        loadColors();
    }

    /**
     * Draws the picture again with the changed settings.
     */
    void onSettingsChanged() {
        range = SpectrogramRange.load();
        loadColors();
        if (getWindowVisibility() == VISIBLE) {
            SpectrogramPatch.startAnalysis(Settings.SPECTROGRAM_QUALITY.get());
        }
        onRangeChanged();
    }

    private void onRangeChanged() {
        outdated = true;
        update();
    }

    private void loadColors() {
        delaySeconds = Settings.SPECTROGRAM_SYNC.get() / MILLIS_PER_SECOND;
        final float quietestDb = Settings.SPECTROGRAM_FLOOR.get();
        SpectrogramColors scheme = Settings.SPECTROGRAM_COLORS.get();
        for (int level = 0; level < LEVELS; level++) {
            final float loudness = (SpectrogramAnalyzer.toDb(level) - quietestDb) / (LOUDEST_DB - quietestDb);
            colors[level] = scheme.getColor(Utils.clamp(loudness, 0, 1));
        }
    }

    /**
     * Also called when the view is attached or detached, such as when the activity is destroyed.
     */
    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        removeCallbacks(frameUpdater);
        if (visibility == VISIBLE) {
            SpectrogramPatch.startAnalysis(Settings.SPECTROGRAM_QUALITY.get());
            outdated = true;
            frameUpdater.run();
        } else {
            SpectrogramPatch.stopAnalysis();
        }
    }

    // region Gestures.

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        doubleTapDetector.onTouchEvent(event);

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                isPanning = true;
                lastY = event.getY();
            }
            case MotionEvent.ACTION_POINTER_DOWN -> {
                isPanning = false;
                if (event.getPointerCount() == 2) {
                    // Decided once, so it does not change in the middle of a pinch.
                    zoomingTime = Math.abs(event.getX(0) - event.getX(1)) > Math.abs(event.getY(0) - event.getY(1));
                    startSpan = getSpan(event);
                    range.startPinch();
                }
            }
            case MotionEvent.ACTION_MOVE -> {
                if (event.getPointerCount() >= 2) {
                    final float factor = startSpan / getSpan(event);
                    if (zoomingTime) {
                        range.zoomTime(factor);
                    } else {
                        final float middle = (event.getY(0) + event.getY(1)) / 2;
                        range.zoomPitch(factor, Utils.clamp(1 - middle / getHeight(), 0, 1));
                    }
                    onRangeChanged();
                } else if (isPanning) {
                    range.pan((event.getY() - lastY) / getHeight());
                    lastY = event.getY();
                    onRangeChanged();
                }
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> range.save();
        }
        return true;
    }

    /**
     * @return Distance between the fingers in the direction of the pinch, at least one pixel.
     */
    private float getSpan(MotionEvent event) {
        final float span = zoomingTime
                ? event.getX(0) - event.getX(1)
                : event.getY(0) - event.getY(1);
        return Math.max(1, Math.abs(span));
    }

    // endregion

    // region Drawing.

    /**
     * Draws the audio that was heard since the last update.
     */
    private void update() {
        timeline.update(SpectrogramPatch.getTracks());
        if (drawnTrackChanges != timeline.getTrackChanges()) {
            drawnTrackChanges = timeline.getTrackChanges();
            outdated = true;
        }

        final double columnSeconds = range.getSeconds() / WIDTH;
        final double newEnd = (timeline.getNow() - delaySeconds) / columnSeconds;
        final double columnsEnd = timeline.getEnd();
        // Nothing plays, and no columns were missing.
        if (!outdated && newEnd == end && columnsEnd == drawnColumnsEnd) return;
        end = newEnd;
        drawnColumnsEnd = columnsEnd;

        final long lastColumn = (long) Math.floor(end);
        Column newest = timeline.getColumn(columnsEnd);
        if (newest != null && range.setSampleRate(Math.round(newest.hzPerBin() * newest.levels().length * 2))) {
            outdated = true;
        }
        if (outdated) {
            outdated = false;
            for (int y = 0; y <= HEIGHT; y++) {
                pixelHz[y] = range.getHz((double) y / HEIGHT);
            }
            finishedColumn = Long.MIN_VALUE;
        }

        for (long x = Math.max(finishedColumn + 1, lastColumn - BITMAP_WIDTH + 1); x <= lastColumn; x++) {
            final double time = x * columnSeconds;
            drawColumn(time);
            bitmap.setPixels(pixels, 0, 1, Math.floorMod(x, BITMAP_WIDTH), 0, 1, HEIGHT);
            // The audio at a later time can be analyzed too late for this update.
            if (time <= columnsEnd) finishedColumn = x;
        }
        invalidate();
    }

    /**
     * Sets {@link #pixels} to the audio of a time.
     */
    private void drawColumn(double time) {
        Arrays.fill(pixels, colors[0]);
        Column column = timeline.getColumn(time);
        if (column == null || time - column.time() > MAX_COLUMN_SECONDS) return;

        byte[] levels = column.levels();
        final float binsPerHz = 1 / column.hzPerBin();
        for (int y = 0; y < HEIGHT; y++) {
            final float from = pixelHz[y] * binsPerHz;
            final float to = pixelHz[y + 1] * binsPerHz;
            int bin = (int) from;
            if (bin >= levels.length - 1) break;

            int level = levels[bin] & 0xFF;
            if (to - from < 1) {
                // Several pixels for each level.
                final int next = levels[bin + 1] & 0xFF;
                level = Math.round(level + (next - level) * (from - bin));
            } else {
                while (++bin < to && bin < levels.length) {
                    level = Math.max(level, levels[bin] & 0xFF);
                }
            }
            pixels[HEIGHT - 1 - y] = colors[level];
        }
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        final int width = getWidth();
        final int height = getHeight();

        // The bitmap has no start or end, so the picture can be in two parts.
        final long firstColumn = (long) Math.floor(end) - BITMAP_WIDTH + 1;
        final int firstX = Math.floorMod(firstColumn, BITMAP_WIDTH);
        final float columnWidth = (float) width / WIDTH;
        final float left = (float) (width - (end - firstColumn) * columnWidth);
        final float split = left + (BITMAP_WIDTH - firstX) * columnWidth;
        source.set(firstX, 0, BITMAP_WIDTH, HEIGHT);
        target.set(left, 0, split, height);
        canvas.drawBitmap(bitmap, source, target, picturePaint);
        if (firstX > 0) {
            source.set(0, 0, firstX, HEIGHT);
            target.set(split, 0, split + firstX * columnWidth, height);
            canvas.drawBitmap(bitmap, source, target, picturePaint);
        }

        for (int i = 1; i < LABELED_PARTS; i++) {
            final float part = (float) i / LABELED_PARTS;
            final float y = height * (1 - part);
            canvas.drawRect(0, y, width, y + 1, gridPaint);
            drawLabel(canvas, formatHz(range.getHz(part)), Dim.dp8, y);
        }
        final float bottom = height - Dim.dp16;
        drawLabel(canvas, "-" + Math.round(range.getSeconds()) + " s", Dim.dp8, bottom);
        drawLabel(canvas, nowLabel, width - Dim.dp8 - getLabelWidth(nowLabel), bottom);
        if (timeline.isEmpty()) {
            drawLabel(canvas, waitingLabel, (width - getLabelWidth(waitingLabel)) / 2, height / 2f);
        }
    }

    private static String formatHz(float hz) {
        return hz >= 1000
                ? Math.round(hz / 100) / 10f + " kHz"
                : Math.round(hz) + " Hz";
    }

    private float getLabelWidth(String label) {
        return labelPaint.measureText(label) + 2 * Dim.dp6;
    }

    /**
     * @param y Middle of the label.
     */
    private void drawLabel(Canvas canvas, String label, float x, float y) {
        final float radius = labelPaint.getTextSize() / 2 + Dim.dp(3);
        canvas.drawRoundRect(x, y - radius, x + getLabelWidth(label), y + radius,
                radius, radius, labelBackgroundPaint);
        final float baseline = y - (labelPaint.ascent() + labelPaint.descent()) / 2;
        canvas.drawText(label, x + Dim.dp6, baseline, labelPaint);
    }

    // endregion
}
