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

import java.io.IOException;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.libass.AssSession;

/** Composes real libass image masks. At most one native frame is queued at a time. */
@SuppressLint("ViewConstructor")
final class NekoCapAssLayer extends View {
    private static final int NATIVE_UNAVAILABLE = -2;
    private static final int MAX_DIMENSION = 8192;
    private static final long MAX_PIXELS = 8L * 1024 * 1024;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect destination = new Rect();
    private final Script script;
    private Bitmap front, spare;
    private final FrameState frames = new FrameState();
    private boolean busy, released, hasLoggedFrame;
    private long lastTime = Long.MIN_VALUE;
    private int lastWidth, lastHeight, lastStorageWidth, lastStorageHeight;

    // A generation prevents an in-flight frame from undoing a discarded viewport.
    static final class FrameState {
        private long generation;
        private boolean redraw = true;

        long generation() { return generation; }
        boolean needsRedraw() { return redraw; }
        void discard() { generation++; redraw = true; }
        boolean complete(long requestedGeneration, int result) {
            if (requestedGeneration != generation) return false;
            if (result < 0) discard();
            else redraw = false;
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
        if (width <= 0 || height <= 0 || time < 0) {
            front = null;
            frames.discard();
            lastTime = Long.MIN_VALUE;
            invalidate();
            return;
        }
        if (released || busy || lastTime == time && lastWidth == width && lastHeight == height
                && lastStorageWidth == storageWidth && lastStorageHeight == storageHeight && !frames.needsRedraw()) return;
        lastTime = time;
        lastWidth = width;
        lastHeight = height;
        lastStorageWidth = storageWidth;
        lastStorageHeight = storageHeight;
        float scale = Math.min(1f, Math.min(MAX_DIMENSION / (float) Math.max(width, height),
                (float) Math.sqrt(MAX_PIXELS / (double) ((long) width * height))));
        int renderWidth = Math.max(1, Math.round(width * scale));
        int renderHeight = Math.max(1, Math.min(Math.round(height * scale), (int) (MAX_PIXELS / renderWidth)));
        Bitmap previous = spare;
        spare = null;
        long generation = frames.generation();
        boolean redraw = frames.needsRedraw();
        busy = true;
        Utils.runOnBackgroundThread(() -> {
            Bitmap target;
            int result;
            try {
                target = previous != null && previous.getWidth() == renderWidth && previous.getHeight() == renderHeight
                        ? previous : Bitmap.createBitmap(renderWidth, renderHeight, Bitmap.Config.ARGB_8888);
                result = script.frame(time, target, storageWidth > 0 ? storageWidth : width,
                        storageHeight > 0 ? storageHeight : height, redraw);
            } catch (RuntimeException | OutOfMemoryError ex) {
                Logger.printException(() -> "ASS frame failure", ex);
                Utils.runOnMainThread(() -> publish(null, AssSession.ERROR, generation));
                return;
            }
            Utils.runOnMainThread(() -> publish(target, result, generation));
        });
    }

    private void publish(Bitmap target, int result, long generation) {
        busy = false;
        if (released) return;
        if (!frames.complete(generation, result)) {
            spare = target;
            return;
        }
        if (result == NATIVE_UNAVAILABLE) {
            NekoCapPlayback.onAssUnavailable(this);
            return;
        }
        if (result == AssSession.CHANGED) {
            spare = front;
            front = target;
            if (!hasLoggedFrame) {
                hasLoggedFrame = true;
                NekoCap.trace("ass-frame-composed");
            }
        } else {
            spare = target;
            if (result != AssSession.UNCHANGED) front = null;
            if (result < 0) NekoCap.trace("ass-frame-rejected");
        }
        if (result != AssSession.UNCHANGED) invalidate();
    }

    void release() {
        released = true;
        front = null;
        spare = null;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (front == null) return;
        destination.set(0, 0, getWidth(), getHeight());
        canvas.drawBitmap(front, null, destination, paint);
    }

}
