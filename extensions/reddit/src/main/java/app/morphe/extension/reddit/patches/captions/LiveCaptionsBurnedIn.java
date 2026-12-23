/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches.captions;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.TextureView;
import android.view.View;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.morphe.extension.assistant.captions.CaptionEngines;
import app.morphe.extension.assistant.captions.CaptionTextRecognizer;
import app.morphe.extension.assistant.captions.CaptionTextRecognizer.Failure;
import app.morphe.extension.assistant.captions.CaptionTextRecognizer.TextLine;
import app.morphe.extension.shared.Logger;

final class LiveCaptionsBurnedIn {

    interface Listener {
        void onBurnedInFound(String videoKey);
    }

    private static final long SAMPLE_INTERVAL_MS = 700L;
    private static final long UNAVAILABLE_RETRY_MS = 10000L;
    private static final int MAX_SAMPLES_PER_VIDEO = 40;
    private static final int MAX_BITMAP_WIDTH = 640;
    private static final int MAX_KNOWN_KEYS = 200;

    private final Listener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService ocrExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "live-captions-ocr");
        t.setDaemon(true);
        return t;
    });

    private final Object stateLock = new Object();
    private final LiveCaptionsBurnedInRules rules = new LiveCaptionsBurnedInRules();
    private final Map<String, Boolean> knownBurnedInKeys = new LinkedHashMap<>(
            16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
            return size() > MAX_KNOWN_KEYS;
        }
    };
    private final int[] viewLocation = new int[2];
    private final Rect viewRect = new Rect();
    private final Rect srcCropRect = new Rect();
    private final Rect dstCropRect = new Rect();

    private CaptionTextRecognizer recognizer;
    private Bitmap fullBitmap;
    private Bitmap cropBitmap;
    private Canvas cropCanvas;
    private volatile boolean disabledForProcess;
    private volatile boolean closed;

    // Guarded by stateLock.
    private int videoGen;
    private boolean inFlight;
    private boolean reading;
    private int sampleCount;
    private long lastSampleStartMs;
    private long modelRetryAfterMs;
    private String lastVideoKey;

    LiveCaptionsBurnedIn(Listener listener) {
        this.listener = listener;
    }

    boolean isKnownBurnedIn(String videoKey) {
        if (videoKey == null || videoKey.isEmpty()) {
            return false;
        }
        synchronized (stateLock) {
            return knownBurnedInKeys.containsKey(videoKey);
        }
    }

    void onVideoChanged() {
        synchronized (stateLock) {
            videoGen++;
            inFlight = false;
            // Do not clear reading here; ML Kit may still read the reused bitmap.
            sampleCount = 0;
            lastSampleStartMs = 0L;
            lastVideoKey = null;
            rules.reset();
        }
    }

    void onSpokenText(String text) {
        if (text == null || text.isEmpty() || disabledForProcess || closed) {
            return;
        }
        final long now = SystemClock.elapsedRealtime();
        String newlyFound = null;
        String videoKey = null;
        synchronized (stateLock) {
            String before = rules.getFoundReason();
            rules.onSpoken(text, now);
            String after = rules.getFoundReason();
            if (LiveCaptionsBurnedInRules.FOUND_NONE.equals(before)
                    && !LiveCaptionsBurnedInRules.FOUND_NONE.equals(after)) {
                newlyFound = after;
                videoKey = lastVideoKey;
                if (videoKey != null && !videoKey.isEmpty()) {
                    knownBurnedInKeys.put(videoKey, Boolean.TRUE);
                }
            }
        }
        if (newlyFound != null) {
            notifyFound(videoKey);
        }
    }

    void onFrameTick(View video, Rect visibleRect, String videoKey) {
        if (closed || disabledForProcess || !(video instanceof TextureView tv) || visibleRect == null) {
            return;
        }
        if (!tv.isAvailable()) {
            return;
        }
        final long now = SystemClock.elapsedRealtime();
        final int currentGen;
        synchronized (stateLock) {
            if (!LiveCaptionsBurnedInRules.FOUND_NONE.equals(rules.getFoundReason())) {
                return;
            }
            if (inFlight || reading || sampleCount >= MAX_SAMPLES_PER_VIDEO) {
                return;
            }
            if (modelRetryAfterMs > 0L && now < modelRetryAfterMs) {
                return;
            }
            if (lastSampleStartMs > 0L && now - lastSampleStartMs < SAMPLE_INTERVAL_MS) {
                return;
            }
            inFlight = true;
            lastSampleStartMs = now;
            lastVideoKey = videoKey;
            sampleCount++;
            currentGen = videoGen;
        }

        Bitmap bmp;
        try {
            bmp = captureFrame(tv, visibleRect);
        } catch (Throwable t) {
            Logger.printDebug(() -> "LiveCaptionsBurnedIn captureFrame failed: " + t);
            finishSampleFailure(currentGen, Failure.OTHER, false);
            return;
        }
        if (bmp == null) {
            synchronized (stateLock) {
                if (currentGen == videoGen) {
                    inFlight = false;
                }
            }
            return;
        }

        CaptionTextRecognizer client = ensureRecognizer();
        synchronized (stateLock) {
            reading = true;
        }
        client.process(tv.getContext(), bmp, ocrExecutor, new CaptionTextRecognizer.Callback() {
            @Override
            public void onResult(List<TextLine> result) {
                onOcrSuccess(currentGen, videoKey, result);
            }

            @Override
            public void onFailure(Failure failure) {
                finishSampleFailure(currentGen, failure, true);
            }
        });
    }

    void close() {
        closed = true;
        CaptionTextRecognizer client = recognizer;
        recognizer = null;
        if (client != null) {
            client.close();
        }
        ocrExecutor.shutdownNow();
        final boolean canRecycle;
        synchronized (stateLock) {
            canRecycle = !reading;
        }
        if (canRecycle) {
            recycleBitmaps();
        }
    }

    private void recycleBitmaps() {
        if (fullBitmap != null) {
            fullBitmap.recycle();
            fullBitmap = null;
        }
        if (cropBitmap != null) {
            cropBitmap.recycle();
            cropBitmap = null;
        }
        cropCanvas = null;
    }

    private CaptionTextRecognizer ensureRecognizer() {
        if (recognizer == null) {
            recognizer = CaptionEngines.createTextRecognizer();
        }
        return recognizer;
    }

    private Bitmap captureFrame(TextureView tv, Rect visibleRect) {
        final int viewW = tv.getWidth();
        final int viewH = tv.getHeight();
        if (viewW <= 0 || viewH <= 0) {
            return null;
        }
        final int targetW = Math.min(viewW, MAX_BITMAP_WIDTH);
        final int targetH = Math.max(1, Math.round((float) viewH * targetW / viewW));
        if (fullBitmap == null
                || fullBitmap.isRecycled()
                || fullBitmap.getWidth() != targetW
                || fullBitmap.getHeight() != targetH) {
            if (fullBitmap != null) {
                fullBitmap.recycle();
            }
            fullBitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888);
        }
        Bitmap captured = tv.getBitmap(fullBitmap);
        if (captured == null) {
            return null;
        }

        tv.getLocationInWindow(viewLocation);
        viewRect.set(viewLocation[0], viewLocation[1], viewLocation[0] + viewW, viewLocation[1] + viewH);
        if (!viewRect.intersect(visibleRect)) {
            return null;
        }
        final int cropLeftPx = viewRect.left - viewLocation[0];
        final int cropTopPx = viewRect.top - viewLocation[1];
        final int cropRightPx = viewRect.right - viewLocation[0];
        final int cropBottomPx = viewRect.bottom - viewLocation[1];
        if (cropLeftPx <= 0 && cropTopPx <= 0 && cropRightPx >= viewW && cropBottomPx >= viewH) {
            return captured;
        }

        final float scaleX = (float) targetW / viewW;
        final float scaleY = (float) targetH / viewH;
        final int sx = clamp(Math.round(cropLeftPx * scaleX), 0, targetW - 1);
        final int sy = clamp(Math.round(cropTopPx * scaleY), 0, targetH - 1);
        final int sr = clamp(Math.round(cropRightPx * scaleX), sx + 1, targetW);
        final int sb = clamp(Math.round(cropBottomPx * scaleY), sy + 1, targetH);
        final int cw = sr - sx;
        final int ch = sb - sy;
        if (cw <= 0 || ch <= 0) {
            return captured;
        }
        if (cropBitmap == null
                || cropBitmap.isRecycled()
                || cropBitmap.getWidth() != cw
                || cropBitmap.getHeight() != ch) {
            if (cropBitmap != null) {
                cropBitmap.recycle();
            }
            cropBitmap = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888);
            cropCanvas = new Canvas(cropBitmap);
        } else if (cropCanvas == null) {
            cropCanvas = new Canvas(cropBitmap);
        }
        srcCropRect.set(sx, sy, sr, sb);
        dstCropRect.set(0, 0, cw, ch);
        cropCanvas.drawBitmap(captured, srcCropRect, dstCropRect, null);
        return cropBitmap;
    }

    private void onOcrSuccess(
            int currentGen,
            String videoKey,
            List<TextLine> result) {
        String newlyFound = null;
        boolean recycleAfter = false;
        synchronized (stateLock) {
            reading = false;
            if (closed) {
                recycleAfter = true;
            }
            if (currentGen != videoGen) {
                if (recycleAfter) {
                    recycleBitmaps();
                }
                return;
            }
            inFlight = false;
            if (!LiveCaptionsBurnedInRules.FOUND_NONE.equals(rules.getFoundReason())) {
                if (recycleAfter) {
                    recycleBitmaps();
                }
                return;
            }

            List<LiveCaptionsBurnedInRules.Line> lines = new ArrayList<>();
            if (result != null) {
                for (int i = 0; i < result.size(); i++) {
                    TextLine line = result.get(i);
                    lines.add(new LiveCaptionsBurnedInRules.Line(
                            line.text(),
                            line.centerX(),
                            line.centerY(),
                            line.height()));
                }
            }

            String outcome = rules.onSample(lines, SystemClock.elapsedRealtime());
            if (!LiveCaptionsBurnedInRules.FOUND_NONE.equals(outcome)) {
                newlyFound = outcome;
                if (videoKey != null && !videoKey.isEmpty()) {
                    knownBurnedInKeys.put(videoKey, Boolean.TRUE);
                }
            }
            if (recycleAfter) {
                recycleBitmaps();
            }
        }

        if (newlyFound != null) {
            notifyFound(videoKey);
        }
    }

    private void finishSampleFailure(
            int currentGen,
            Failure failure,
            boolean clearReading) {
        boolean recycleAfter = false;
        synchronized (stateLock) {
            if (clearReading) {
                reading = false;
                if (closed) {
                    recycleAfter = true;
                }
            }
            if (currentGen != videoGen) {
                if (recycleAfter) {
                    recycleBitmaps();
                }
                return;
            }
            inFlight = false;
            if (failure == Failure.MODEL_UNAVAILABLE) {
                if (sampleCount > 0) {
                    sampleCount--;
                }
                modelRetryAfterMs = SystemClock.elapsedRealtime() + UNAVAILABLE_RETRY_MS;
            } else if (failure == Failure.NO_PLAY_SERVICES) {
                disabledForProcess = true;
            }
            if (recycleAfter) {
                recycleBitmaps();
            }
        }
    }

    private void notifyFound(String videoKey) {
        Listener cb = listener;
        if (cb != null) {
            mainHandler.post(() -> cb.onBurnedInFound(videoKey));
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
