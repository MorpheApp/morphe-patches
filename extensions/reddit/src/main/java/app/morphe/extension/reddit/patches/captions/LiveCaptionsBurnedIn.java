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

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.assistant.captions.CaptionEngines;
import app.morphe.extension.assistant.captions.CaptionTextRecognizer;
import app.morphe.extension.assistant.captions.CaptionTextRecognizer.Failure;
import app.morphe.extension.assistant.captions.CaptionTextRecognizer.TextLine;
import app.morphe.extension.shared.Utils;

/**
 * Reads the text in the picture of the playing video, to find out if it already has subtitles.
 */
final class LiveCaptionsBurnedIn {

    private static final long SAMPLE_INTERVAL_MS = 700L;
    private static final long UNAVAILABLE_RETRY_MS = 10000L;
    private static final int MAX_SAMPLES_PER_VIDEO = 40;
    private static final int MAX_BITMAP_WIDTH = 640;
    private static final int MAX_KNOWN_KEYS = 200;

    private final Runnable onFound;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final Object stateLock = new Object();
    private final LiveCaptionsBurnedInRules rules = new LiveCaptionsBurnedInRules();
    /**
     * Has its own lock, because the audio threads read it and must not wait for the rules.
     */
    private final Set<String> knownKeys = Collections.synchronizedSet(
            Collections.newSetFromMap(new LinkedHashMap<>() {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                    return size() > MAX_KNOWN_KEYS;
                }
            }));

    // Main thread only.
    private final int[] viewLocation = new int[2];
    private final Rect viewRect = new Rect();
    private final Rect srcCropRect = new Rect();
    private final Rect dstCropRect = new Rect();

    @Nullable
    private CaptionTextRecognizer recognizer;
    @Nullable
    private Bitmap fullBitmap;
    @Nullable
    private Bitmap cropBitmap;

    /**
     * If the phone has no Google Play services, which have the text recognition model.
     */
    private volatile boolean unsupported;

    // Guarded by stateLock.
    private int videoGen;
    private boolean inFlight;
    /**
     * Bitmap the recognizer reads, which must not be changed or recycled meanwhile.
     */
    @Nullable
    private Bitmap readingBitmap;
    private int sampleCount;
    private long lastSampleStartMs;
    private long modelRetryAfterMs;
    @Nullable
    private String lastVideoKey;

    LiveCaptionsBurnedIn(Runnable onFound) {
        this.onFound = onFound;
    }

    boolean isKnownBurnedIn(String videoKey) {
        return knownKeys.contains(videoKey);
    }

    void onVideoChanged() {
        synchronized (stateLock) {
            videoGen++;
            inFlight = false;
            // Keep readingBitmap, because it can still be read.
            sampleCount = 0;
            lastSampleStartMs = 0L;
            lastVideoKey = null;
            rules.reset();
        }
    }

    void onSpokenText(String text) {
        if (unsupported) {
            return;
        }
        synchronized (stateLock) {
            if (isFoundLocked()) {
                return;
            }
            rules.onSpoken(text, SystemClock.elapsedRealtime());
            if (isFoundLocked()) {
                onFoundLocked(lastVideoKey);
            }
        }
    }

    private boolean isFoundLocked() {
        return !LiveCaptionsBurnedInRules.FOUND_NONE.equals(rules.getFoundReason());
    }

    private void onFoundLocked(@Nullable String videoKey) {
        if (videoKey != null) {
            knownKeys.add(videoKey);
        }
        mainHandler.post(onFound);
    }

    void onFrameTick(View video, Rect visibleRect, @Nullable String videoKey) {
        if (unsupported || !(video instanceof TextureView tv) || !tv.isAvailable()) {
            return;
        }
        final long now = SystemClock.elapsedRealtime();
        final int currentGen;
        synchronized (stateLock) {
            if (isFoundLocked() || inFlight || readingBitmap != null || sampleCount >= MAX_SAMPLES_PER_VIDEO) {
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

        Bitmap bmp = captureFrame(tv, visibleRect);
        if (bmp == null) {
            synchronized (stateLock) {
                if (currentGen == videoGen) {
                    inFlight = false;
                }
            }
            return;
        }

        if (recognizer == null) {
            recognizer = CaptionEngines.createTextRecognizer();
        }
        synchronized (stateLock) {
            readingBitmap = bmp;
        }
        recognizer.process(tv.getContext(), bmp, Utils::runOnBackgroundThread, new CaptionTextRecognizer.Callback() {
            @Override
            public void onResult(List<TextLine> result) {
                onTextRead(currentGen, bmp, videoKey, result);
            }

            @Override
            public void onFailure(Failure failure) {
                onReadFailed(currentGen, bmp, failure);
            }
        });
    }

    /**
     * Frees the recognizer and the bitmaps when captions are turned off. They are created again if needed.
     */
    void release() {
        onVideoChanged();
        if (recognizer != null) {
            recognizer.close();
            recognizer = null;
        }
        // Not recycled, because the recognizer can still read them.
        fullBitmap = null;
        cropBitmap = null;
        synchronized (stateLock) {
            readingBitmap = null;
        }
    }

    @Nullable
    private Bitmap captureFrame(TextureView tv, Rect visibleRect) {
        final int viewW = tv.getWidth();
        final int viewH = tv.getHeight();
        if (viewW <= 0 || viewH <= 0) {
            return null;
        }
        final int targetW = Math.min(viewW, MAX_BITMAP_WIDTH);
        final int targetH = Math.max(1, Math.round((float) viewH * targetW / viewW));
        if (fullBitmap == null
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
                || cropBitmap.getWidth() != cw
                || cropBitmap.getHeight() != ch) {
            if (cropBitmap != null) {
                cropBitmap.recycle();
            }
            cropBitmap = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888);
        }
        srcCropRect.set(sx, sy, sr, sb);
        dstCropRect.set(0, 0, cw, ch);
        new Canvas(cropBitmap).drawBitmap(captured, srcCropRect, dstCropRect, null);
        return cropBitmap;
    }

    private void onTextRead(int gen, Bitmap bitmap, @Nullable String videoKey, List<TextLine> result) {
        synchronized (stateLock) {
            if (!finishReadLocked(gen, bitmap) || isFoundLocked()) {
                return;
            }
            List<LiveCaptionsBurnedInRules.Line> lines = new ArrayList<>(result.size());
            for (TextLine line : result) {
                lines.add(new LiveCaptionsBurnedInRules.Line(
                        line.text(), line.centerX(), line.centerY(), line.height()));
            }
            rules.onSample(lines, SystemClock.elapsedRealtime());
            if (isFoundLocked()) {
                onFoundLocked(videoKey);
            }
        }
    }

    private void onReadFailed(int gen, Bitmap bitmap, Failure failure) {
        synchronized (stateLock) {
            if (failure == Failure.NO_PLAY_SERVICES) {
                unsupported = true;
            }
            if (finishReadLocked(gen, bitmap) && failure == Failure.MODEL_UNAVAILABLE) {
                // Google Play services download the model.
                sampleCount--;
                modelRetryAfterMs = SystemClock.elapsedRealtime() + UNAVAILABLE_RETRY_MS;
            }
        }
    }

    /**
     * @return If the read is of the current video.
     */
    private boolean finishReadLocked(int gen, Bitmap bitmap) {
        if (readingBitmap == bitmap) {
            readingBitmap = null;
        }
        if (gen != videoGen) {
            return false;
        }
        inFlight = false;
        return true;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
