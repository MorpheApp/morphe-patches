/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches.captions;

import android.app.Activity;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.os.SystemClock;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.WeakHashMap;

import app.morphe.extension.reddit.patches.TabletGridFeedPatch;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Utils;

final class LiveCaptionsVideoFinder {

    private static final String FULL_SCREEN_ACTIVITY = "com.reddit.fullbleedplayer.common.FbpActivity";

    private static final float MIN_VISIBLE_FRACTION = 0.40f;
    private static final long SEARCH_INTERVAL_MS = 250L;
    private static final long PREV_SAMPLE_MAX_AGE_MS = 1000L;
    private static final long CHOSEN_STALE_MS = 3000L;

    private final WeakHashMap<TextureView, TimestampSample> lastTimestamps = new WeakHashMap<>();
    private final int[] location = new int[2];
    private final Rect frameRect = new Rect();

    @Nullable
    private WeakReference<View> videoRef;
    private long lastWalkMs;
    private long chosenVideoTimestamp = Long.MIN_VALUE;
    private long chosenLastChangedMs;
    private boolean gridEnabled;
    private long lastGridCheckMs;
    private int cachedHostWidth;
    private int cachedColumns;

    static boolean isFullScreen(@Nullable Activity activity) {
        return activity != null && FULL_SCREEN_ACTIVITY.equals(activity.getClass().getName());
    }

    void reset() {
        videoRef = null;
        lastWalkMs = 0L;
        chosenVideoTimestamp = Long.MIN_VALUE;
        chosenLastChangedMs = 0L;
        gridEnabled = false;
        lastGridCheckMs = 0L;
        cachedHostWidth = 0;
        cachedColumns = 0;
    }

    /**
     * @param allowSearch If the views can be searched for another playing video, at most every 250 ms.
     * @param outRect Set to the visible part of the video in the window.
     * @return View of the playing video, or null if none is visible enough.
     */
    @Nullable
    View resolve(View decor, boolean allowSearch, boolean fullScreen, Rect outRect) {
        final long now = SystemClock.elapsedRealtime();
        View video = videoRef != null ? videoRef.get() : null;
        boolean videoValid = isVideoCandidateValid(video, fullScreen, outRect);
        boolean chosenFresh = false;
        if (videoValid) {
            if (video instanceof TextureView tv) {
                SurfaceTexture st = tv.getSurfaceTexture();
                if (st != null) {
                    final long ts = st.getTimestamp();
                    if (ts != chosenVideoTimestamp) {
                        chosenVideoTimestamp = ts;
                        chosenLastChangedMs = now;
                    }
                    chosenFresh = chosenLastChangedMs > 0L && (now - chosenLastChangedMs) <= CHOSEN_STALE_MS;
                }
            } else {
                chosenFresh = true;
            }
        }

        if (allowSearch) {
            if (now - lastWalkMs >= SEARCH_INTERVAL_MS) {
                lastWalkMs = now;
                View found = findPlayingVideo(decor, fullScreen, now);
                if (found != null) {
                    video = found;
                    videoRef = new WeakReference<>(found);
                    if (found instanceof TextureView tv) {
                        TimestampSample sample = lastTimestamps.get(tv);
                        chosenVideoTimestamp = sample != null ? sample.timestamp : Long.MIN_VALUE;
                        chosenLastChangedMs = now;
                    } else {
                        chosenVideoTimestamp = Long.MIN_VALUE;
                        chosenLastChangedMs = now;
                    }
                    videoValid = isVideoCandidateValid(video, fullScreen, outRect);
                } else if (!videoValid || !chosenFresh) {
                    video = null;
                    videoRef = null;
                    chosenVideoTimestamp = Long.MIN_VALUE;
                    chosenLastChangedMs = 0L;
                    videoValid = false;
                }
            } else if (!videoValid || !chosenFresh) {
                if (!videoValid) {
                    video = null;
                    videoRef = null;
                    chosenVideoTimestamp = Long.MIN_VALUE;
                    chosenLastChangedMs = 0L;
                }
                videoValid = false;
            }
        }

        return videoValid ? video : null;
    }

    @Nullable
    private View findPlayingVideo(View root, boolean fullScreen, long now) {
        VideoSearch search = new VideoSearch();
        walkViews(root, fullScreen, now, search);
        if (search.bestChanged != null) {
            return search.bestChanged;
        }
        return search.sawTextureView ? null : search.bestSurface;
    }

    private void walkViews(View node, boolean fullScreen, long now, VideoSearch search) {
        // The parents are visible, otherwise the search would not get here.
        if (node == null || node.getVisibility() != View.VISIBLE) {
            return;
        }
        if (node instanceof TextureView tv) {
            search.sawTextureView = true;
            if (tv.isAvailable() && isVideoCandidateValid(tv, fullScreen, search.rect)) {
                final long area = (long) search.rect.width() * search.rect.height();
                boolean changed = false;
                SurfaceTexture st = tv.getSurfaceTexture();
                if (st != null) {
                    final long ts = st.getTimestamp();
                    TimestampSample prev = lastTimestamps.get(tv);
                    if (prev != null) {
                        final boolean recent = (now - prev.sampleTimeMs) <= PREV_SAMPLE_MAX_AGE_MS;
                        if (recent && ts != prev.timestamp) {
                            changed = true;
                        }
                        prev.timestamp = ts;
                        prev.sampleTimeMs = now;
                    } else {
                        lastTimestamps.put(tv, new TimestampSample(ts, now));
                    }
                }
                if (changed && area > search.bestChangedArea) {
                    search.bestChangedArea = area;
                    search.bestChanged = tv;
                }
            }
            return;
        }
        if (node instanceof SurfaceView) {
            if (isVideoCandidateValid(node, fullScreen, search.rect)) {
                final long area = (long) search.rect.width() * search.rect.height();
                if (area > search.bestSurfaceArea) {
                    search.bestSurfaceArea = area;
                    search.bestSurface = node;
                }
            }
            return;
        }
        if (node instanceof ViewGroup vg) {
            final int count = vg.getChildCount();
            for (int i = 0; i < count; i++) {
                walkViews(vg.getChildAt(i), fullScreen, now, search);
            }
        }
    }

    private boolean isVideoCandidateValid(@Nullable View v, boolean fullScreen, Rect outRect) {
        if (v == null || !v.isAttachedToWindow() || !v.isShown()) {
            return false;
        }
        if (v instanceof TextureView tv && !tv.isAvailable()) {
            return false;
        }
        final int w = v.getWidth();
        final int h = v.getHeight();
        if (w <= 0 || h <= 0) {
            return false;
        }
        if (!v.getGlobalVisibleRect(outRect)) {
            return false;
        }
        long totalArea = (long) w * h;
        // Compose crops tall feed videos to a centred 3:4 frame without reporting it to the View.
        if (!fullScreen) {
            int frameH = h;
            final int maxFrameH = (int) ((long) w * 4 / 3);
            if (h > maxFrameH) {
                v.getLocationInWindow(location);
                final int frameTop = location[1] + (h - maxFrameH) / 2;
                frameRect.set(location[0], frameTop, location[0] + w, frameTop + maxFrameH);
                if (!outRect.intersect(frameRect)) {
                    return false;
                }
                frameH = maxFrameH;
                totalArea = (long) w * frameH;
            }
            // In the tablet grid feed Compose also crops wide videos to the column width.
            if (isGridEnabled()) {
                ViewParent parent = v.getParent();
                View host = null;
                while (parent instanceof View p) {
                    if (p.getWidth() > w) {
                        host = p;
                        break;
                    }
                    parent = p.getParent();
                }
                if (host != null) {
                    final int hostW = host.getWidth();
                    final float density = v.getResources().getDisplayMetrics().density;
                    final int dp16 = Math.round(16f * density);
                    final int dp32 = Math.round(32f * density);
                    final int dp64 = Math.round(64f * density);
                    final int available = hostW - dp32;
                    final int n = columnsForHostWidth(hostW, available);
                    if (n >= 2) {
                        final float lane = (available + dp16) / (float) n;
                        final int maxFrameW = Math.round(lane - dp16);
                        if (maxFrameW > 0 && w > maxFrameW + 2 && w < hostW - dp64) {
                            v.getLocationInWindow(location);
                            final int videoCentre = location[0] + w / 2;
                            host.getLocationInWindow(location);
                            final int hostLeft = location[0];
                            boolean aligned = false;
                            for (int i = 0; i < n; i++) {
                                final float laneCentre = hostLeft + dp16 + (lane - dp16) / 2f + lane * i;
                                if (Math.abs(videoCentre - laneCentre) <= 4f) {
                                    aligned = true;
                                    break;
                                }
                            }
                            if (aligned) {
                                final int frameW = Math.min(maxFrameW, Math.round(h * 8f / 9f));
                                if (frameW > 0) {
                                    final int frameLeft = videoCentre - frameW / 2;
                                    frameRect.set(frameLeft, outRect.top, frameLeft + frameW, outRect.bottom);
                                    if (!outRect.intersect(frameRect)) {
                                        return false;
                                    }
                                    totalArea = (long) frameW * frameH;
                                }
                            }
                        }
                    }
                }
            }
        }
        final long visArea = (long) outRect.width() * outRect.height();
        return visArea > 0 && visArea >= totalArea * MIN_VISIBLE_FRACTION;
    }

    private boolean isGridEnabled() {
        final long now = SystemClock.elapsedRealtime();
        if (lastGridCheckMs == 0L || now - lastGridCheckMs >= SEARCH_INTERVAL_MS) {
            lastGridCheckMs = now;
            cachedHostWidth = 0;
            gridEnabled = TabletGridFeedPatch.isPatchIncluded()
                    && Settings.TABLET_GRID_FEED.get()
                    && Utils.isTablet();
        }
        return gridEnabled;
    }

    private int columnsForHostWidth(int hostW, int available) {
        if (hostW != cachedHostWidth) {
            cachedHostWidth = hostW;
            cachedColumns = TabletGridFeedPatch.getGridColumns(available, 2);
        }
        return cachedColumns;
    }

    private static final class TimestampSample {
        long timestamp;
        long sampleTimeMs;

        TimestampSample(long timestamp, long sampleTimeMs) {
            this.timestamp = timestamp;
            this.sampleTimeMs = sampleTimeMs;
        }
    }

    private static final class VideoSearch {
        final Rect rect = new Rect();
        boolean sawTextureView;
        @Nullable
        View bestChanged;
        long bestChangedArea;
        @Nullable
        View bestSurface;
        long bestSurfaceArea;
    }
}
