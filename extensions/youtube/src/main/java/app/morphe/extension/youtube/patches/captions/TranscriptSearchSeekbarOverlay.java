/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.TranslucentDrawable;
import app.morphe.extension.youtube.patches.ChaptersHookPatch;
import app.morphe.extension.youtube.patches.ChaptersHookPatch.TimelineMarker;
import app.morphe.extension.youtube.patches.captions.TranscriptSearchIndex.SearchHit;
import app.morphe.extension.youtube.patches.captions.TranscriptSearchIndex.SeekbarBins;
import app.morphe.extension.youtube.shared.PlayerControlsVisibility;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.ShortsPlayerState;

/**
 * Attaches a lightweight pointer-pin {@link Drawable} to the regular watch-player seekbar's
 * {@link android.view.ViewOverlay} only while a transcript search has active hits (adding zero
 * instructions to {@code Seekbar.onDraw}), and supports tap-to-jump and gentle slow-scrub marker
 * snapping that yields priority to native chapter boundaries and normal scrubbing.
 */
final class TranscriptSearchSeekbarOverlay {

    interface InteractionListener {
        void onHoverHitChanged(int hitIndex);

        void onJumpToHit(int hitIndex);
    }

    private static final int COLOR_MATCH_FILL = 0xFFFFC107;
    private static final int COLOR_ACTIVE_FILL = 0xFF00E676;
    private static final int COLOR_ACTIVE_GLOW = 0x4D00E676;
    private static final int COLOR_ACTIVE_CORE = 0xFFFFFFFF;
    private static final int COLOR_HALO = 0xBA000000;

    private static final long MAX_TAP_DURATION_MS = 320L;
    private static final float TAP_HIT_RADIUS_DP = 12f;
    private static final float TAP_MAX_ABOVE_BAR_DP = 12f;
    private static final float TAP_MAX_BELOW_BAR_DP = 12f;
    private static final float SCRUB_SNAP_ENTER_DP = 5.2f;
    private static final float SCRUB_SNAP_HOLD_DP = 6.4f;
    private static final float SCRUB_RELEASE_MAX_DP = 7.2f;
    private static final float CHAPTER_GUARD_RADIUS_DP = 7.5f;
    private static final float PRECISE_SEEK_VERTICAL_CANCEL_DP = 28f;

    private static final int ID_FLOATY_BAR_TIME_BAR = ResourceUtils.getIdentifier(
            ResourceType.ID, "floaty_bar_time_bar_view");
    private static final int ID_INLINE_PLAYBACK_TIME_BAR = ResourceUtils.getIdentifier(
            ResourceType.ID, "inline_playback_time_bar");

    private static final Map<View, Entry> entries = new WeakHashMap<>();
    private static SeekbarBins currentBins = SeekbarBins.EMPTY;
    private static List<SearchHit> currentHits = List.of();
    private static long currentVideoLengthMs;
    private static int currentActiveHitIndex = -1;
    private static int hoveredHitIndex = -1;
    private static int hoveredBinIndex = -1;
    private static boolean overlayEnabled;
    @Nullable
    private static InteractionListener interactionListener;

    private TranscriptSearchSeekbarOverlay() {
    }

    static void setInteractionListener(@Nullable InteractionListener listener) {
        interactionListener = listener;
    }

    static void onSeekbarLayout(View seekbarView, @Nullable Rect barRect) {
        if (barRect == null || isExcludedSeekbar(seekbarView)) {
            detachEntry(seekbarView);
            return;
        }

        Entry entry = entries.get(seekbarView);
        if (entry == null) {
            entry = new Entry(seekbarView);
            entries.put(seekbarView, entry);
            final Entry created = entry;
            seekbarView.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View v) {
                    syncEntry(v, created);
                }

                @Override
                public void onViewDetachedFromWindow(View v) {
                    created.detach(v);
                }
            });
        }

        entry.barRect.set(barRect);
        entry.drawable.setBounds(0, 0, seekbarView.getWidth(), seekbarView.getHeight());
        syncEntry(seekbarView, entry);
    }

    static void onSeekbarTouchEvent(@Nullable View seekbarView, @Nullable MotionEvent event) {
        if (!overlayEnabled || seekbarView == null || event == null
                || currentHits.isEmpty() || currentVideoLengthMs <= 0L) {
            return;
        }
        Entry entry = entries.get(seekbarView);
        if (entry == null || !entry.attached || !seekbarView.isShown()
                || !seekbarView.isClickable() || isFullscreenSeekbarHidden()
                || entry.barRect.width() <= 0) {
            if (entry != null) entry.resetTouch();
            clearHoverState();
            return;
        }

        final int action = event.getActionMasked();
        if (event.getPointerCount() > 1 || action == MotionEvent.ACTION_POINTER_DOWN) {
            entry.resetTouch();
            clearHoverState();
            return;
        }

        seekbarView.getLocationOnScreen(entry.locationOnScreen);
        final float localX = event.getRawX() - entry.locationOnScreen[0];
        final float localY = event.getRawY() - entry.locationOnScreen[1];
        final int touchSlop = ViewConfiguration.get(seekbarView.getContext()).getScaledTouchSlop();

        switch (action) {
            case MotionEvent.ACTION_DOWN -> {
                if (localY < entry.barRect.top - Dim.dp(24) || localY > entry.barRect.bottom + Dim.dp(20)) {
                    entry.resetTouch();
                    clearHoverState();
                    return;
                }
                entry.trackingTouch = true;
                entry.isDragging = false;
                entry.exceededVerticalLimit = false;
                entry.downX = localX;
                entry.downY = localY;
                entry.downTimeMs = event.getEventTime();
                entry.lastMoveX = localX;
                entry.lastMoveTimeMs = entry.downTimeMs;
                entry.smoothedSpeedPxPerMs = 0f;
                entry.lastHapticHitIndex = -1;
                clearHoverState();
            }
            case MotionEvent.ACTION_MOVE -> {
                if (!entry.trackingTouch) return;

                final float totalDx = Math.abs(localX - entry.downX);
                final float totalDy = Math.abs(localY - entry.downY);
                if (totalDy > Dim.dp(PRECISE_SEEK_VERTICAL_CANCEL_DP)) {
                    // Yield 100% to YouTube's pull-up precise frame-by-frame seeking gesture.
                    entry.exceededVerticalLimit = true;
                    clearHoverState();
                    return;
                }
                if (!entry.isDragging && totalDx > touchSlop) {
                    entry.isDragging = true;
                }

                final long nowMs = event.getEventTime();
                final long dt = nowMs - entry.lastMoveTimeMs;
                if (dt > 0L) {
                    final float instSpeed = Math.abs(localX - entry.lastMoveX) / (float) dt;
                    final float keepWeight = (float) Math.exp(-dt / 45.0);
                    entry.smoothedSpeedPxPerMs = entry.smoothedSpeedPxPerMs == 0f
                            ? instSpeed
                            : (keepWeight * entry.smoothedSpeedPxPerMs + (1f - keepWeight) * instSpeed);
                    entry.lastMoveX = localX;
                    entry.lastMoveTimeMs = nowMs;
                }

                if (!entry.isDragging || entry.exceededVerticalLimit) {
                    return;
                }

                // Only soft-lock onto a marker when scrubbing slowly; normal/fast drags pass right over untouched.
                final float maxSlowSnapSpeedPxPerMs = Dim.dp(10) * 0.028f;
                if (entry.smoothedSpeedPxPerMs > maxSlowSnapSpeedPxPerMs) {
                    clearHoverState();
                    return;
                }

                final float snapRadiusPx = hoveredHitIndex >= 0
                        ? Dim.dp(SCRUB_SNAP_HOLD_DP)
                        : Dim.dp(SCRUB_SNAP_ENTER_DP);
                final int nearestIdx = findNearestHitAtX(localX, entry.barRect, snapRadiusPx);
                if (nearestIdx >= 0) {
                    final float hitDistPx = Math.abs(localX - hitXInBar(currentHits.get(nearestIdx), entry.barRect));
                    if (!shouldYieldToChapterBoundary(localX, hitDistPx, entry.barRect)) {
                        setHoverHit(seekbarView, entry, nearestIdx);
                        return;
                    }
                }
                clearHoverState();
            }
            case MotionEvent.ACTION_UP -> {
                if (!entry.trackingTouch) return;
                final boolean wasDragging = entry.isDragging;
                final boolean verticalCancelled = entry.exceededVerticalLimit;
                final long pressDurationMs = event.getEventTime() - entry.downTimeMs;
                final long dwellBeforeUpMs = event.getEventTime() - entry.lastMoveTimeMs;
                final float totalDx = Math.abs(localX - entry.downX);
                final float totalDy = Math.abs(localY - entry.downY);
                int activeHoverHit = hoveredHitIndex;
                if (wasDragging && !verticalCancelled && activeHoverHit < 0 && dwellBeforeUpMs >= 85L) {
                    activeHoverHit = findNearestHitAtX(localX, entry.barRect, Dim.dp(SCRUB_SNAP_ENTER_DP));
                }

                entry.resetTouch();
                clearHoverState();

                if (verticalCancelled) {
                    return;
                }

                if (wasDragging && activeHoverHit >= 0 && activeHoverHit < currentHits.size()) {
                    final float releaseDistPx = Math.abs(
                            localX - hitXInBar(currentHits.get(activeHoverHit), entry.barRect));
                    if (releaseDistPx <= Dim.dp(SCRUB_RELEASE_MAX_DP)
                            && !shouldYieldToChapterBoundary(localX, releaseDistPx, entry.barRect)) {
                        // Cancel YouTube's raw-pixel scrub commit via ACTION_CANCEL (closes preview cleanly)
                        // and jump straight to the exact spoken match timestamp.
                        event.setAction(MotionEvent.ACTION_CANCEL);
                        final int targetIdx = activeHoverHit;
                        seekbarView.post(() -> dispatchJump(targetIdx));
                    }
                    return;
                }

                if (!wasDragging
                        && pressDurationMs <= MAX_TAP_DURATION_MS
                        && totalDx <= touchSlop
                        && totalDy <= touchSlop
                        && entry.downY >= entry.barRect.top - Dim.dp(TAP_MAX_ABOVE_BAR_DP)
                        && entry.downY <= entry.barRect.bottom + Dim.dp(TAP_MAX_BELOW_BAR_DP)) {
                    final int tappedIdx = findTappedMarkerHit(localX, entry.barRect);
                    if (tappedIdx >= 0) {
                        seekbarView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                        event.setAction(MotionEvent.ACTION_CANCEL);
                        seekbarView.post(() -> dispatchJump(tappedIdx));
                    }
                }
            }
            case MotionEvent.ACTION_CANCEL -> {
                entry.resetTouch();
                clearHoverState();
            }
        }
    }

    private static void dispatchJump(int hitIndex) {
        InteractionListener listener = interactionListener;
        if (listener != null) {
            listener.onJumpToHit(hitIndex);
        }
    }

    private static void setHoverHit(View seekbarView, Entry entry, int hitIndex) {
        if (hoveredHitIndex == hitIndex) return;
        hoveredHitIndex = hitIndex;
        hoveredBinIndex = binIndexForHit(hitIndex);
        if (hitIndex != entry.lastHapticHitIndex) {
            entry.lastHapticHitIndex = hitIndex;
            seekbarView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
        entry.drawable.invalidateSelf();
        seekbarView.invalidate();
        InteractionListener listener = interactionListener;
        if (listener != null) {
            listener.onHoverHitChanged(hitIndex);
        }
    }

    private static void clearHoverState() {
        if (hoveredHitIndex < 0 && hoveredBinIndex < 0) return;
        hoveredHitIndex = -1;
        hoveredBinIndex = -1;
        invalidateAllAttached();
        InteractionListener listener = interactionListener;
        if (listener != null) {
            listener.onHoverHitChanged(-1);
        }
    }

    private static int binIndexForHit(int hitIndex) {
        if (hitIndex < 0 || hitIndex >= currentHits.size() || currentVideoLengthMs <= 0L) {
            return -1;
        }
        SeekbarBins bins = currentBins;
        final int binCount = bins.count();
        if (binCount <= 0) return -1;

        final float targetRatio = Math.max(0f, Math.min(1f,
                (float) currentHits.get(hitIndex).timeMs() / (float) currentVideoLengthMs));
        float[] centers = bins.centerRatios();
        int bestBin = 0;
        float bestDiff = Float.MAX_VALUE;
        for (int i = 0; i < binCount; i++) {
            final float diff = Math.abs(centers[i] - targetRatio);
            if (diff < bestDiff) {
                bestDiff = diff;
                bestBin = i;
            }
        }
        return bestBin;
    }

    private static float hitXInBar(SearchHit hit, Rect barRect) {
        final float ratio = Math.max(0f, Math.min(1f,
                (float) hit.timeMs() / (float) currentVideoLengthMs));
        return barRect.left + ratio * barRect.width();
    }

    private static int findNearestHitAtX(float localX, Rect barRect, float maxRadiusPx) {
        int bestIdx = -1;
        float bestDist = maxRadiusPx;
        for (int i = 0, size = currentHits.size(); i < size; i++) {
            final float dist = Math.abs(localX - hitXInBar(currentHits.get(i), barRect));
            if (dist <= bestDist) {
                bestDist = dist;
                bestIdx = i;
            }
        }
        return bestIdx;
    }

    private static int findTappedMarkerHit(float localX, Rect barRect) {
        final float tapRadiusPx = Dim.dp(TAP_HIT_RADIUS_DP);
        final int nearestIdx = findNearestHitAtX(localX, barRect, tapRadiusPx);
        if (nearestIdx < 0) return -1;

        final float nearestX = hitXInBar(currentHits.get(nearestIdx), barRect);
        final float nearestDist = Math.abs(localX - nearestX);
        if (shouldYieldToChapterBoundary(localX, nearestDist, barRect)) {
            return -1;
        }

        // If several matches sit inside the same tight visual pin cluster (~4dp) and one of them
        // is already selected, tapping the pin again cycles forward through that cluster.
        final float clusterRadiusPx = Dim.dp(4f);
        if (currentActiveHitIndex >= 0 && currentActiveHitIndex < currentHits.size()) {
            final float activeX = hitXInBar(currentHits.get(currentActiveHitIndex), barRect);
            if (Math.abs(activeX - nearestX) <= clusterRadiusPx) {
                int nextInCluster = currentActiveHitIndex + 1;
                if (nextInCluster < currentHits.size()
                        && Math.abs(hitXInBar(currentHits.get(nextInCluster), barRect) - nearestX) <= clusterRadiusPx) {
                    return nextInCluster;
                }
                int firstInCluster = currentActiveHitIndex;
                while (firstInCluster > 0
                        && Math.abs(hitXInBar(currentHits.get(firstInCluster - 1), barRect) - nearestX) <= clusterRadiusPx) {
                    firstInCluster--;
                }
                return firstInCluster;
            }
        }
        return nearestIdx;
    }

    private static boolean shouldYieldToChapterBoundary(float localX, float hitDistPx, Rect barRect) {
        TimelineMarker[] chapters = ChaptersHookPatch.getChapterMarkers();
        if (chapters == null || chapters.length <= 1 || currentVideoLengthMs <= 0L) {
            return false;
        }
        final int barWidth = barRect.width();
        final float guardPx = Dim.dp(CHAPTER_GUARD_RADIUS_DP);
        final float marginPx = Dim.dp(2.5f);

        for (TimelineMarker marker : chapters) {
            if (marker == null) continue;
            final long startMs = marker.patch_getStartMillis();
            if (startMs <= 0L || startMs >= currentVideoLengthMs) continue;
            final float chapterX = barRect.left + ((float) startMs / (float) currentVideoLengthMs) * barWidth;
            final float chapterDist = Math.abs(localX - chapterX);
            if (chapterDist <= guardPx && chapterDist + marginPx < hitDistPx) {
                return true;
            }
        }
        return false;
    }

    static void updateBins(
            SeekbarBins bins,
            List<SearchHit> hits,
            long videoLengthMs,
            int activeHitIndex
    ) {
        currentBins = bins;
        currentHits = hits;
        currentVideoLengthMs = videoLengthMs;
        currentActiveHitIndex = activeHitIndex;
        overlayEnabled = bins.count() > 0;
        if (!overlayEnabled || hoveredHitIndex >= hits.size()) {
            hoveredHitIndex = -1;
            hoveredBinIndex = -1;
        }
        syncAll();
    }

    static void syncAll() {
        for (Map.Entry<View, Entry> item : entries.entrySet()) {
            View view = item.getKey();
            Entry entry = item.getValue();
            if (view != null && entry != null) {
                syncEntry(view, entry);
            }
        }
    }

    private static void invalidateAllAttached() {
        for (Map.Entry<View, Entry> item : entries.entrySet()) {
            View view = item.getKey();
            Entry entry = item.getValue();
            if (view != null && entry != null && entry.attached) {
                entry.drawable.invalidateSelf();
                view.invalidate();
            }
        }
    }

    private static void detachEntry(View seekbarView) {
        Entry existing = entries.remove(seekbarView);
        if (existing != null) {
            existing.resetTouch();
            existing.detach(seekbarView);
        }
    }

    private static boolean isFullscreenSeekbarHidden() {
        return PlayerType.getCurrent() == PlayerType.WATCH_WHILE_FULLSCREEN
                && PlayerControlsVisibility.getCurrent()
                == PlayerControlsVisibility.PLAYER_CONTROLS_VISIBILITY_HIDDEN;
    }

    private static void syncEntry(View seekbarView, Entry entry) {
        final boolean shouldAttach = overlayEnabled
                && seekbarView.isAttachedToWindow()
                && PlayerType.getCurrent().isMaximizedOrFullscreen()
                && !ShortsPlayerState.isOpen()
                && !isFullscreenSeekbarHidden()
                && entry.barRect.width() > 0;

        if (shouldAttach) {
            entry.drawable.setBounds(0, 0, seekbarView.getWidth(), seekbarView.getHeight());
            entry.attach(seekbarView);
            entry.drawable.invalidateSelf();
            seekbarView.invalidate();
        } else {
            entry.resetTouch();
            entry.detach(seekbarView);
        }
    }

    private static boolean isExcludedSeekbar(View seekbarView) {
        for (ViewParent parent = seekbarView.getParent(); parent instanceof View parentView; parent = parentView.getParent()) {
            final int id = parentView.getId();
            if ((ID_FLOATY_BAR_TIME_BAR != 0 && id == ID_FLOATY_BAR_TIME_BAR)
                    || (ID_INLINE_PLAYBACK_TIME_BAR != 0 && id == ID_INLINE_PLAYBACK_TIME_BAR)) {
                return true;
            }
            String className = parentView.getClass().getName();
            if (className.contains("reel") || className.contains("Reel") || className.contains("Shorts")) {
                return true;
            }
        }
        return false;
    }

    private static final class Entry {
        final Rect barRect = new Rect();
        final TicksDrawable drawable;
        int[] locationOnScreen = new int[2];
        boolean attached;

        boolean trackingTouch;
        boolean isDragging;
        boolean exceededVerticalLimit;
        float downX;
        float downY;
        long downTimeMs;
        float lastMoveX;
        long lastMoveTimeMs;
        float smoothedSpeedPxPerMs;
        int lastHapticHitIndex = -1;

        Entry(View seekbarView) {
            this.drawable = new TicksDrawable(seekbarView, barRect);
        }

        void resetTouch() {
            trackingTouch = false;
            isDragging = false;
            exceededVerticalLimit = false;
            smoothedSpeedPxPerMs = 0f;
            lastHapticHitIndex = -1;
        }

        void attach(View view) {
            if (!attached) {
                view.getOverlay().add(drawable);
                attached = true;
            }
        }

        void detach(View view) {
            if (attached) {
                view.getOverlay().remove(drawable);
                attached = false;
                view.invalidate();
            }
        }
    }

    /**
     * Draws luminous pointer pins perched above the seekbar track so YouTube's chapter boundary
     * splits and SponsorBlock segments inside the track remain unobstructed and visually distinct.
     */
    private static final class TicksDrawable extends TranslucentDrawable {
        private final View hostView;
        private final Rect barRect;
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path pointerPath = new Path();

        TicksDrawable(View hostView, Rect barRect) {
            this.hostView = hostView;
            this.barRect = barRect;
            fillPaint.setStyle(Paint.Style.FILL);
            haloPaint.setStyle(Paint.Style.FILL);
            haloPaint.setColor(COLOR_HALO);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            // YouTube's seekbar calls setClickable(show) when toggled on/off (e.g. fullscreen controls fade).
            if (!overlayEnabled || !hostView.isShown() || !hostView.isClickable() || isFullscreenSeekbarHidden()) {
                return;
            }
            SeekbarBins bins = currentBins;
            final int binCount = bins.count();
            final int barWidth = barRect.width();
            if (binCount <= 0 || barWidth <= 0) {
                return;
            }

            final int viewHeight = hostView.getHeight();
            if (viewHeight <= 0) {
                return;
            }

            final float trackCenterY = barRect.exactCenterY();
            final float tipY = Math.min(viewHeight - Dim.dp1, trackCenterY + Dim.dp(0.8f));

            final float normalRadius = Dim.dp(2.3f);
            final float denseRadius = Dim.dp(2.85f);
            final float activeRadius = Dim.dp(3.4f);
            final float hoveredRadius = Dim.dp(3.9f);
            final float haloExpand = Dim.dp(0.95f);

            final float normalHeadY = Math.max(denseRadius + haloExpand + Dim.dp1, tipY - Dim.dp(6.4f));
            final float activeHeadY = Math.max(hoveredRadius + haloExpand + Dim.dp1, tipY - Dim.dp(8.1f));

            float[] ratios = bins.centerRatios();
            int[] counts = bins.hitCounts();
            final int activeIdx = bins.activeBin();
            final int hoverIdx = hoveredBinIndex;

            fillPaint.setColor(COLOR_MATCH_FILL);
            for (int i = 0; i < binCount; i++) {
                if (i == activeIdx || i == hoverIdx) continue;
                final float cx = barRect.left + ratios[i] * barWidth;
                final float r = counts[i] >= 3 ? denseRadius : normalRadius;
                drawPointerPin(canvas, cx, normalHeadY, tipY + haloExpand * 0.7f, r + haloExpand, haloPaint);
                drawPointerPin(canvas, cx, normalHeadY, tipY, r, fillPaint);
            }

            if (activeIdx >= 0 && activeIdx < binCount && activeIdx != hoverIdx) {
                final float cx = barRect.left + ratios[activeIdx] * barWidth;
                drawPointerPin(canvas, cx, activeHeadY, tipY + haloExpand, activeRadius + haloExpand * 1.15f, haloPaint);
                fillPaint.setColor(COLOR_ACTIVE_FILL);
                drawPointerPin(canvas, cx, activeHeadY, tipY, activeRadius, fillPaint);
                fillPaint.setColor(COLOR_ACTIVE_CORE);
                canvas.drawCircle(cx, activeHeadY, Dim.dp(1.25f), fillPaint);
            }

            if (hoverIdx >= 0 && hoverIdx < binCount) {
                final float cx = barRect.left + ratios[hoverIdx] * barWidth;
                fillPaint.setColor(COLOR_ACTIVE_GLOW);
                canvas.drawCircle(cx, activeHeadY, hoveredRadius + Dim.dp(3.0f), fillPaint);
                drawPointerPin(canvas, cx, activeHeadY, tipY + haloExpand, hoveredRadius + haloExpand * 1.2f, haloPaint);
                fillPaint.setColor(COLOR_ACTIVE_FILL);
                drawPointerPin(canvas, cx, activeHeadY, tipY, hoveredRadius, fillPaint);
                fillPaint.setColor(COLOR_ACTIVE_CORE);
                canvas.drawCircle(cx, activeHeadY, Dim.dp(1.4f), fillPaint);
            }
        }

        private void drawPointerPin(
                Canvas canvas,
                float cx,
                float headY,
                float tipY,
                float radius,
                Paint paint
        ) {
            canvas.drawCircle(cx, headY, radius, paint);
            if (tipY > headY + radius * 0.55f) {
                final float shoulderOffsetX = radius * 0.72f;
                final float shoulderY = headY + radius * 0.55f;
                pointerPath.rewind();
                pointerPath.moveTo(cx - shoulderOffsetX, shoulderY);
                pointerPath.lineTo(cx, tipY);
                pointerPath.lineTo(cx + shoulderOffsetX, shoulderY);
                pointerPath.close();
                canvas.drawPath(pointerPath, paint);
            }
        }

        @Override
        public void setAlpha(int alpha) {
            fillPaint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
            fillPaint.setColorFilter(colorFilter);
        }
    }
}
