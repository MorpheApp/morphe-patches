/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5741
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.View;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

import app.morphe.extension.shared.Utils;

/** Composes real libass image masks. At most one native frame is queued at a time. */
final class NekoCapAssLayer extends View {
    private static final int MAX_DIMENSION = 2048;
    private static final int MAX_FONT_BYTES = 512 * 1024;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect destination = new Rect();
    private final Script script;
    private Bitmap front, spare;
    private boolean busy, released, hasLoggedFrame;
    private long lastTime = Long.MIN_VALUE;
    private int lastWidth, lastHeight, lastStorageWidth, lastStorageHeight;

    static final class Script implements AutoCloseable {
        private long handle;

        Script(long handle) { this.handle = handle; }

        synchronized int frame(long time, Bitmap bitmap, int storageWidth, int storageHeight) {
            return handle == 0 ? -1 : render(handle, time, bitmap, storageWidth, storageHeight);
        }

        @Override
        public synchronized void close() {
            if (handle == 0) return;
            destroy(handle);
            handle = 0;
        }
    }

    private static final class Library {
        static final boolean AVAILABLE = load();

        private static boolean load() {
            try {
                System.loadLibrary("morphe_nekocap_ass");
                return true;
            } catch (LinkageError | SecurityException ex) {
                return false;
            }
        }
    }

    static Script open(Context context, byte[] data) throws IOException {
        if (!Library.AVAILABLE) throw new NekoCap.LoadRejected(NekoCap.Rejection.RAW_FORMAT);
        byte[] font;
        try (var input = context.getAssets().open("morphe/nekocap-ass/playfair-display.ttf")) {
            var bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (count <= 0 || bytes.size() + count > MAX_FONT_BYTES) throw new IOException("Invalid ASS font resource");
                bytes.write(buffer, 0, count);
            }
            font = bytes.toByteArray();
        }
        long handle = create(data, font);
        if (handle == 0) throw new NekoCap.LoadRejected(NekoCap.Rejection.CONTENT);
        return new Script(handle);
    }

    NekoCapAssLayer(Context context, Script script) {
        super(context);
        this.script = script;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void sample(long time, int width, int height, int storageWidth, int storageHeight) {
        if (width <= 0 || height <= 0 || time < 0) {
            front = null;
            lastTime = Long.MIN_VALUE;
            invalidate();
            return;
        }
        if (released || busy || lastTime == time && lastWidth == width && lastHeight == height
                && lastStorageWidth == storageWidth && lastStorageHeight == storageHeight) return;
        lastTime = time;
        lastWidth = width;
        lastHeight = height;
        lastStorageWidth = storageWidth;
        lastStorageHeight = storageHeight;
        float scale = Math.min(1f, MAX_DIMENSION / (float) Math.max(width, height));
        int renderWidth = Math.max(1, Math.round(width * scale));
        int renderHeight = Math.max(1, Math.round(height * scale));
        Bitmap previous = spare;
        spare = null;
        busy = true;
        Utils.runOnBackgroundThread(() -> {
            Bitmap target;
            int result;
            try {
                target = previous != null && previous.getWidth() == renderWidth && previous.getHeight() == renderHeight
                        ? previous : Bitmap.createBitmap(renderWidth, renderHeight, Bitmap.Config.ARGB_8888);
                target.eraseColor(0);
                result = script.frame(time, target, storageWidth, storageHeight);
            } catch (RuntimeException | OutOfMemoryError ex) {
                Utils.runOnMainThread(() -> publish(null, -1));
                return;
            }
            Utils.runOnMainThread(() -> publish(target, result));
        });
    }

    private void publish(Bitmap target, int result) {
        busy = false;
        if (released) return;
        if (result == 1) {
            spare = front;
            front = target;
            if (!hasLoggedFrame) {
                hasLoggedFrame = true;
                NekoCap.trace("ass-frame-composed");
            }
        } else {
            spare = target;
            if (result != 0) front = null;
            if (result < 0) NekoCap.trace("ass-frame-rejected");
        }
        if (result != 0) invalidate();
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

    private static native long create(byte[] script, byte[] font);
    private static native int render(long handle, long timeMs, Bitmap frame, int storageWidth, int storageHeight);
    private static native void destroy(long handle);
}
