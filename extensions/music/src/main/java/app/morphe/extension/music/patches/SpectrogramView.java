/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7062
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.media.AudioManager;
import android.view.MotionEvent;
import android.view.View;

/**
 * The picture. Two fingers side by side zoom time, two fingers above each other zoom pitch,
 * one finger moves up and down, double tap resets.
 */
final class SpectrogramView extends View {
    private static final int W = 540, H = 400;
    private final Bitmap bitmap = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
    private final int[] pixels = new int[W * H];
    private final int[] colors = new int[256];
    private final float[] edges = new float[H + 1];
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect target = new Rect();
    private final SpectrogramOptions settings;
    private final Path clip = new Path();
    private final Paint grid = new Paint();
    private final Paint shade = new Paint(Paint.ANTI_ALIAS_FLAG);

    private boolean zoomingTime;
    private float startSpan, startSeconds, startLow, startHigh, lastY;
    private long lastTap, shown;
    private final AudioManager audio;

    SpectrogramView(Context context, SpectrogramOptions settings) {
        super(context);
        this.settings = settings;
        audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        text.setColor(Color.WHITE);
        text.setTextSize(11 * getResources().getDisplayMetrics().density);
        grid.setColor(0x33FFFFFF);
        shade.setColor(0x99000000);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            lastY = e.getY();
            if (e.getEventTime() - lastTap < 300) settings.fullRange();
            lastTap = e.getEventTime();
        } else if (action == MotionEvent.ACTION_POINTER_DOWN && e.getPointerCount() == 2) {
            // Decide the direction once, so it cannot flip in the middle of a pinch.
            zoomingTime = Math.abs(e.getX(0) - e.getX(1)) > Math.abs(e.getY(0) - e.getY(1));
            startSpan = span(e);
            startSeconds = settings.seconds;
            startLow = settings.minHz;
            startHigh = settings.maxHz;
        } else if (action == MotionEvent.ACTION_MOVE && e.getPointerCount() >= 2) {
            float factor = Math.max(startSpan, 1) / Math.max(span(e), 1);
            if (zoomingTime) {
                settings.seconds = SpectrogramOptions.clamp(startSeconds * factor, 2, 30);
            } else {
                zoomPitch(factor, SpectrogramOptions.clamp(1 - (e.getY(0) + e.getY(1)) / 2 / getHeight(), 0, 1));
            }
        } else if (action == MotionEvent.ACTION_MOVE && lastY >= 0) {
            pan((e.getY() - lastY) / getHeight());
            lastY = e.getY();
        } else if (action == MotionEvent.ACTION_POINTER_UP) {
            lastY = -1; // no jump when one finger stays down
        } else if (action == MotionEvent.ACTION_UP) {
            settings.save();
        }
        return true;
    }

    /** Zooms around the frequency at the given height, which stays under the fingers. */
    private void zoomPitch(float factor, float at) {
        if (settings.log) {
            double ratio = Math.max(1.5, Math.min(1200, Math.pow(startHigh / startLow, factor)));
            double anchor = startLow * Math.pow(startHigh / startLow, at);
            double low = Math.max(20, Math.min(SpectrogramOptions.HIGHEST / ratio, anchor / Math.pow(ratio, at)));
            settings.setRange((float) low, (float) (low * ratio));
        } else {
            float width = SpectrogramOptions.clamp((startHigh - startLow) * factor, 200, 23980);
            float anchor = startLow + (startHigh - startLow) * at;
            float low = SpectrogramOptions.clamp(anchor - width * at, 20, SpectrogramOptions.HIGHEST - width);
            settings.setRange(low, low + width);
        }
    }

    /** Moves the range by a fraction of the height without changing the zoom. */
    private void pan(float amount) {
        if (settings.log) {
            double ratio = settings.maxHz / settings.minHz;
            double low = Math.max(20, Math.min(SpectrogramOptions.HIGHEST / ratio, settings.minHz * Math.pow(ratio, amount)));
            settings.setRange((float) low, (float) (low * ratio));
        } else {
            float width = settings.maxHz - settings.minHz;
            float low = SpectrogramOptions.clamp(settings.minHz + width * amount, 20, SpectrogramOptions.HIGHEST - width);
            settings.setRange(low, low + width);
        }
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        // No analysis while the app is in the background.
        SpectrogramAnalyzer.enabled = visibility == VISIBLE;
    }

    private float span(MotionEvent e) {
        float d = zoomingTime ? e.getX(0) - e.getX(1) : e.getY(0) - e.getY(1);
        return Math.abs(d);
    }

    /** Frequency at a height fraction, 0 being the bottom. */
    private float hzAt(float f) {
        float low = settings.minHz, high = Math.min(settings.maxHz, SpectrogramOptions.top());
        return settings.log ? (float) (low * Math.pow(high / low, f)) : low + (high - low) * f;
    }

    private void buildColors() {
        int[][] stops = settings.palette == 1
                ? new int[][]{{0, 0, 0}, {255, 255, 255}}
                : settings.palette == 2
                ? new int[][]{{20, 100, 220}, {0, 185, 200}, {110, 205, 100}, {255, 195, 45}, {255, 250, 60}}
                : new int[][]{{0, 0, 0}, {60, 10, 100}, {165, 30, 100}, {245, 110, 20}, {255, 245, 160}};
        for (int i = 0; i < 256; i++) {
            float at = i / 255f * (stops.length - 1);
            int n = Math.min((int) at, stops.length - 2);
            float f = at - n;
            colors[i] = Color.rgb((int) (stops[n][0] + (stops[n + 1][0] - stops[n][0]) * f),
                    (int) (stops[n][1] + (stops[n + 1][1] - stops[n][1]) * f),
                    (int) (stops[n][2] + (stops[n + 1][2] - stops[n][2]) * f));
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int count = SpectrogramAnalyzer.count, rate = SpectrogramAnalyzer.rate;
        // Holds still while paused. While playing it follows the clock, so it moves evenly.
        if (audio.isMusicActive() || shown == 0) shown = System.currentTimeMillis() - settings.delay;
        long now = shown;
        buildColors();
        java.util.Arrays.fill(pixels, colors[0]);
        for (int y = 0; y <= H; y++) edges[y] = hzAt((float) y / H);

        int newest = count - 1;
        int oldest = Math.max(0, count - SpectrogramAnalyzer.COLUMNS + 1);
        for (int x = W - 1; x >= 0 && rate > 0; x--) {
            long time = now - (long) ((W - 1 - x) * settings.seconds * 1000 / W);
            while (newest >= oldest && SpectrogramAnalyzer.times[newest % SpectrogramAnalyzer.COLUMNS] > time) newest--;
            if (newest < oldest) break;
            int slot = newest % SpectrogramAnalyzer.COLUMNS;
            byte[] column = SpectrogramAnalyzer.history[slot];
            if (column == null || time - SpectrogramAnalyzer.times[slot] > 200) continue;
            float binsPerHz = column.length * 2f / rate;
            for (int y = 0; y < H; y++) {
                float from = edges[y] * binsPerHz, to = edges[y + 1] * binsPerHz;
                int i = (int) from;
                if (i >= column.length - 1) break;
                float level;
                if (to - from < 1) { // zoomed past one bin: blend neighbours instead of blocks
                    float f = from - i;
                    level = (column[i] & 255) * (1 - f) + (column[i + 1] & 255) * f;
                } else {
                    level = 0;
                    for (; i < to && i < column.length; i++) level = Math.max(level, column[i] & 255);
                }
                float db = level / 2 - 120;
                float v = (db - settings.floor) / (-10 - settings.floor);
                pixels[(H - 1 - y) * W + x] = colors[(int) (SpectrogramOptions.clamp(v, 0, 1) * 255)];
            }
        }
        bitmap.setPixels(pixels, 0, W, 0, 0, W, H);
        target.set(0, 0, getWidth(), getHeight());
        float dp = getResources().getDisplayMetrics().density;
        clip.reset();
        clip.addRoundRect(0, 0, getWidth(), getHeight(), 16 * dp, 16 * dp, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clip);
        canvas.drawBitmap(bitmap, null, target, paint);

        for (int i = 1; i <= 3; i++) {
            float hz = hzAt(i / 4f);
            String label = hz >= 1000 ? Math.round(hz / 100) / 10f + " kHz" : (int) hz + " Hz";
            float y = getHeight() * (1 - i / 4f);
            canvas.drawRect(0, y, getWidth(), y + 1, grid);
            tag(canvas, label, 8 * dp, y, dp);
        }
        tag(canvas, "-" + Math.round(settings.seconds) + " s", 8 * dp, getHeight() - 16 * dp, dp);
        tag(canvas, str("morphe_music_spectrogram_now"), getWidth() - text.measureText(str("morphe_music_spectrogram_now")) - 14 * dp, getHeight() - 16 * dp, dp);
        if (count == 0) tag(canvas, str("morphe_music_spectrogram_waiting"), getWidth() / 4f, getHeight() / 2f, dp);
        canvas.restore();
        postInvalidateDelayed(33);
    }

    /** A label on a dark rounded background, centered on y. */
    private void tag(Canvas canvas, String value, float x, float y, float dp) {
        float half = text.getTextSize() / 2 + 3 * dp;
        canvas.drawRoundRect(x, y - half, x + text.measureText(value) + 12 * dp, y + half, half, half, shade);
        canvas.drawText(value, x + 6 * dp, y + text.getTextSize() * 0.35f, text);
    }
}
