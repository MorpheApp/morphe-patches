/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5860
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.View;

import androidx.annotation.Nullable;

import java.io.IOException;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.libass.AssSession;
import app.morphe.extension.youtube.patches.VideoInformation;

/** Composes real libass image masks. At most one native frame is queued at a time. */
@SuppressLint("ViewConstructor")
final class NekoCapAssLayer extends View {
    private static final int NATIVE_UNAVAILABLE = -2;
    private static final int MAX_DIMENSION = 8192;
    private static final long MAX_PIXELS = 8L * 1024 * 1024;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect destination = new Rect();
    private final Script script;
    @Nullable private Bitmap front, spare;
    private final FrameState frames = new FrameState();
    private boolean busy, released;
    private long lastTime = Long.MIN_VALUE;
    private long submittedMs;
    private int lastWidth, lastHeight, lastStorageWidth, lastStorageHeight;

    // A generation prevents an in-flight frame from undoing a discarded viewport.
    static final class FrameState {
        private long generation;
        private boolean redraw = true;
        private boolean visible;
        private boolean presented;
        private int failures;

        boolean exhausted() { return failures >= 2; }

        // Permit a tick of sampling jitter. A seek can precede both layout and the next tick.
        static boolean discontinuity(long from, long now, long elapsedMs, float rate) {
            return now < from || now - from > (elapsedMs + NekoCapPlayback.ASS_TICK_MS) * Math.max(1f, rate);
        }

        long generation() { return generation; }
        boolean needsRedraw() { return redraw; }
        boolean visible() { return visible; }
        boolean presented() { return presented; }
        void discard() { generation++; redraw = true; visible = false; }
        boolean complete(long requestedGeneration, int result) {
            if (requestedGeneration != generation) return false;
            failures = result < 0 ? failures + 1 : 0;
            if (result < 0) discard();
            else {
                if (result == AssSession.CHANGED) presented = true;
                redraw = false;
                if (result != AssSession.UNCHANGED) visible = result == AssSession.CHANGED;
            }
            return true;
        }
    }

    static final class Script implements AutoCloseable {
        private final AssSession session;
        private boolean closed;
        Script(AssSession session) { this.session = session; }
        synchronized int frame(long time, Bitmap bitmap, int storageWidth, int storageHeight, boolean redraw) {
            // A track change can close the script while a frame is queued.
            if (closed) return AssSession.ERROR;
            if (!AssSession.isAvailable()) return NATIVE_UNAVAILABLE;
            if (redraw) session.invalidateFrame();
            return session.render(time, bitmap, storageWidth, storageHeight);
        }
        @Override public synchronized void close() {
            closed = true;
            session.close();
        }
    }

    static Script open(byte[] data) throws IOException {
        if (!AssSession.isAvailable())
            throw new NekoCap.LoadRejected(NekoCap.Rejection.RAW_FORMAT);
        return new Script(AssSession.open(data, new String[0], new byte[0][]));
    }

    NekoCapAssLayer(Context context, Script script) {
        super(context);
        this.script = script;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void sample(long time, int width, int height, int storageWidth, int storageHeight) {
        if (released) return;
        if (width <= 0 || height <= 0 || time < 0) {
            discardFrame();
            return;
        }
        final int sourceWidth = storageWidth > 0 ? storageWidth : width;
        final int sourceHeight = storageHeight > 0 ? storageHeight : height;
        if (lastWidth != width || lastHeight != height
                || lastStorageWidth != sourceWidth || lastStorageHeight != sourceHeight) {
            discardFrame();
            lastWidth = width;
            lastHeight = height;
            lastStorageWidth = sourceWidth;
            lastStorageHeight = sourceHeight;
        }
        if (jumped(time)) discardFrame();
        if (busy || lastTime == time && !frames.needsRedraw()) return;
        lastTime = time;
        submittedMs = android.os.SystemClock.elapsedRealtime();
        float scale = Math.min(1f, Math.min(MAX_DIMENSION / (float) Math.max(width, height),
                (float) Math.sqrt(MAX_PIXELS / (double) ((long) width * height))));
        int renderWidth = Math.max(1, Math.round(width * scale));
        int renderHeight = Math.max(1, Math.min(Math.round(height * scale), (int) (MAX_PIXELS / renderWidth)));
        Bitmap previous = spare;
        spare = null;
        long generation = frames.generation();
        boolean redraw = frames.needsRedraw();
        final boolean awaitingPicture = !frames.presented();
        busy = true;
        Utils.runOnBackgroundThread(() -> {
            Bitmap target;
            int result;
            try {
                target = previous != null && previous.getWidth() == renderWidth && previous.getHeight() == renderHeight
                        ? previous : Bitmap.createBitmap(renderWidth, renderHeight, Bitmap.Config.ARGB_8888);
                final int rendered = script.frame(time, target, sourceWidth, sourceHeight, redraw);
                result = awaitingPicture && rendered == AssSession.CHANGED && !hasCoverage(target)
                        ? AssSession.EMPTY : rendered;
            } catch (RuntimeException | OutOfMemoryError ex) {
                Logger.printException(() -> "ASS frame failure", ex);
                Utils.runOnMainThread(() -> publish(null, AssSession.ERROR, generation));
                return;
            }
            Utils.runOnMainThread(() -> publish(target, result, generation));
        });
    }

    /** A clipped or fully transparent libass image can still report CHANGED.
     * Inspect only changed worker-owned frames until the first visible handoff. */
    static boolean hasCoverage(Bitmap bitmap) {
        final int width = bitmap.getWidth(), height = bitmap.getHeight();
        final int rows = Math.min(height, Math.max(1, MAX_DIMENSION / width));
        int[] pixels = new int[width * rows];
        // Search both title and dialogue edges first, still checking every pixel before yielding.
        int top = 0, bottom = height;
        while (top < bottom) {
            final int count = Math.min(bottom - top, rows);
            final int y;
            if (height - bottom <= top) {
                bottom -= count;
                y = bottom;
            } else {
                y = top;
                top += count;
            }
            bitmap.getPixels(pixels, 0, width, 0, y, width, count);
            for (int i = 0; i < width * count; i++) {
                if ((pixels[i] >>> 24) != 0) return true;
            }
        }
        return false;
    }

    private boolean jumped(long now) {
        return lastTime != Long.MIN_VALUE && now != lastTime && FrameState.discontinuity(lastTime, now,
                android.os.SystemClock.elapsedRealtime() - submittedMs, VideoInformation.getPlaybackSpeed());
    }

    boolean presented() { return frames.presented(); }

    private void publish(Bitmap target, int result, long generation) {
        busy = false;
        if (released) return;
        if (generation == frames.generation() && (jumped(VideoInformation.localPlaybackTime())
                || !NekoCapPlayback.canPublish(this))) discardFrame();
        final boolean first = !presented();
        if (!frames.complete(generation, result)) {
            spare = target;
            return;
        }
        if (result == NATIVE_UNAVAILABLE || frames.exhausted()) {
            NekoCapPlayback.onAssUnavailable(this);
            return;
        }
        if (result == AssSession.CHANGED) {
            spare = front;
            front = target;
            if (first) {
                CaptionVideoGeometry.requestCaptionLayout();
                NekoCap.trace("ass-frame-composed");
            }
        } else {
            spare = target;
            // An empty frame retires visibility, not the reusable front buffer.
            if (result < 0) NekoCap.trace("ass-frame-rejected");
        }
        if (result != AssSession.UNCHANGED) invalidate();
    }

    void release() {
        released = true;
        front = null;
        spare = null;
    }

    /** Clear the displayed mask and reject a queued render for the previous viewport. */
    void discardFrame() {
        if (lastTime == Long.MIN_VALUE) return;
        lastTime = Long.MIN_VALUE;
        frames.discard();
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        // Layout can precede the next sample. Never stretch a mask from a different video aperture.
        if (!frames.visible() || front == null || getWidth() != lastWidth || getHeight() != lastHeight) return;
        destination.set(0, 0, lastWidth, lastHeight);
        canvas.drawBitmap(front, null, destination, paint);
    }

}
