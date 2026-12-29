/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4566
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

import app.morphe.extension.music.patches.lyrics.derive.LyricsTuningConfig;
import app.morphe.extension.music.patches.lyrics.model.LyricsRetiming;
import app.morphe.extension.music.patches.lyrics.ui.SpringEasing.LyricsScrollStagger;
import app.morphe.extension.music.patches.lyrics.ui.SpringEasing.LyricsSpring;

/**
 * Scrolls the lyrics with a spring, and moves every row from where it was drawn to where the
 * new layout put it (FLIP), each row a little later than the one before it. Rows also glide
 * when the layout above them changes, such as a gap or a background vocal opening or closing.
 */
final class LyricsScrollEngine {

    interface Callback {
        boolean isUserScrolling();

        void setProgrammaticScrolling(boolean isProgrammatic);

        void onRecomputeAndScroll(int referenceIndex);

        /** {@return where to scroll to keep this row in place after a reflow, or -1} */
        int computeReflowScrollTarget(@Nullable View targetRow);
    }

    private static int FORCED_SCROLL_MS = 500;
    /** A scroll further than this many screens jumps instead of cascading every row. */
    private static float FAR_JUMP_VIEWPORTS = 2.0f;
    private static int PLAIN_SCROLL_MIN_MS = 250;
    private static int PLAIN_SCROLL_MAX_MS = 400;

    private static long SUPPRESS_TAIL_MS = 250L;
    private static long DEFAULT_FLIP_DURATION_MS = 400L;
    private static final float MIN_FLIP_DISTANCE_PX = 0.5f;

    static void onTuningChanged() {
        LyricsTuningConfig.Scroll s = LyricsTuningConfig.get().scroll();
        FORCED_SCROLL_MS = (int) s.forcedScrollMs();
        FAR_JUMP_VIEWPORTS = s.farJumpViewports();
        PLAIN_SCROLL_MIN_MS = (int) s.plainScrollMinMs();
        PLAIN_SCROLL_MAX_MS = (int) s.plainScrollMaxMs();
        SUPPRESS_TAIL_MS = s.suppressTailMs();
        DEFAULT_FLIP_DURATION_MS = s.flipDurationMs();
    }

    private record FlipLayer(float offset, float startMs, float waitMs, float remainingMs,
                             float skipMs, LyricsSpring spring) {

        float progress(float nowMs) {
            float elapsed = nowMs - startMs;
            if (elapsed <= waitMs) return 0f;
            float active = elapsed - waitMs;
            if (active >= remainingMs) return 1f;
            float f = active / Math.max(1f, remainingMs);
            return spring.value(skipMs + f * remainingMs);
        }

        boolean isDone(float nowMs) {
            return (nowMs - startMs) >= (waitMs + remainingMs);
        }

        float translation(float nowMs) {
            return offset * (1f - progress(nowMs));
        }
    }

    static final class LyricsItemFlip {
        float lastTop = Float.NaN;
        long seenShiftSeq = 0L;
        final List<FlipLayer> layers = new ArrayList<>(4);

        float translation(float nowMs) {
            if (layers.isEmpty()) return 0f;
            float sum = 0f;
            for (int i = layers.size() - 1; i >= 0; i--) {
                FlipLayer layer = layers.get(i);
                if (layer.isDone(nowMs)) {
                    layers.remove(i);
                } else {
                    sum += layer.translation(nowMs);
                }
            }
            return sum;
        }

        boolean hasActiveLayers(float nowMs) {
            if (layers.isEmpty()) return false;
            for (int i = layers.size() - 1; i >= 0; i--) {
                if (layers.get(i).isDone(nowMs)) {
                    layers.remove(i);
                }
            }
            return !layers.isEmpty();
        }

        void reset(float top) {
            lastTop = top;
            layers.clear();
        }

        private void add(float nowMs, float offset, float delayMs, LyricsSpring spring) {
            if (Math.abs(offset) < MIN_FLIP_DISTANCE_PX) return;
            float skip = Math.max(0f, (float) 0.0 - delayMs);
            float wait = Math.max(0f, delayMs - (float) 0.0);
            if (skip >= spring.totalMs) return;
            float remaining = Math.max(1f, spring.totalMs - skip);
            layers.add(new FlipLayer(offset, nowMs, wait, remaining, skip, spring));
        }

        private static final int MAX_ACTIVE_LAYERS = 8;

        /** Adds a spring for a new move on top of those still running, so each keeps its own motion. */
        void addAdditive(float nowMs, float delta, float delayMs, LyricsSpring spring) {
            if (Math.abs(delta) < MIN_FLIP_DISTANCE_PX) return;
            for (int i = layers.size() - 1; i >= 0; i--) {
                if (layers.get(i).isDone(nowMs)) {
                    layers.remove(i);
                }
            }
            if (layers.size() >= MAX_ACTIVE_LAYERS) {
                // Only collapse into a single spring under extreme rapid scrub/seek bursts.
                replaceWithSingleSpring(nowMs, delta, delayMs, spring);
                return;
            }
            add(nowMs, delta, delayMs, spring);
        }

        /**
         * Replaces any in-flight spring layers with a single C0-continuous spring layer
         * starting from the element's exact current visual offset (delta + inFlight).
         */
        void replaceWithSingleSpring(float nowMs, float layoutDelta, float delayMs, LyricsSpring spring) {
            float inFlight = translation(nowMs);
            float totalDelta = layoutDelta + inFlight;
            layers.clear();
            if (Math.abs(totalDelta) < MIN_FLIP_DISTANCE_PX) return;
            add(nowMs, totalDelta, delayMs, spring);
        }
    }

    private final ScrollView scrollView;
    private final LinearLayout linesContainer;
    private final View footerContainer;
    private final Callback callback;
    private final WeakHashMap<View, LyricsItemFlip> itemFlips = new WeakHashMap<>();

    private final long originNano = SystemClock.elapsedRealtimeNanos();
    private float suppressedUntilMs = 0f;
    @Nullable
    private LyricsScrollStagger currentStagger = null;
    private float txStartMs = 0f;
    private float txEndMs = 0f;
    private long lastDurationMs = DEFAULT_FLIP_DURATION_MS;
    private long lastTimeGapMs = 0L;

    private final LayoutShiftRing shiftRing = new LayoutShiftRing();
    private int pendingGapCloseRowIdx = -1;

    private int lastTotalRowsHeight = -1;
    private int lastContainerHeight = -1;
    private int lastViewportHeight = -1;
    private long lastReflowShiftSeq = 0L;
    private boolean pendingScrollSync = false;
    private boolean pendingRebuildReflow = false;

    private boolean springScrollEnabled = true;
    private boolean hasPendingUpdate = false;
    private int pendingTargetIndex = -1;
    private int lastTargetRowIdx = -1;
    @Nullable
    private WeakReference<View> lastTargetRowRef = null;
    private boolean isPreDrawAttached = false;
    private boolean frameCallbackScheduled = false;

    @Nullable
    private ValueAnimator forcedScrollAnimator = null;

    private final Choreographer.FrameCallback frameCallback = frameTimeNanos -> {
        frameCallbackScheduled = false;
        updateFlipTranslations();
    };

    private final ViewTreeObserver.OnPreDrawListener preDrawListener = () -> {
        handlePreDrawReflowAndSync();
        return true;
    };

    LyricsScrollEngine(ScrollView scrollView, LinearLayout linesContainer,
                       View footerContainer, Callback callback) {
        this.scrollView = scrollView;
        this.linesContainer = linesContainer;
        this.footerContainer = footerContainer;
        this.callback = callback;
        attach();
    }

    void setSpringScrollEnabled(boolean enabled) {
        if (this.springScrollEnabled == enabled) {
            return;
        }
        this.springScrollEnabled = enabled;
        if (!enabled) {
            reset();
        } else {
            syncPlacedPositions(false, collectValidRows());
        }
    }

    private float nowMs() {
        return (SystemClock.elapsedRealtimeNanos() - originNano) / 1_000_000f;
    }

    long getScrollDurationMs() {
        return lastDurationMs;
    }

    private LyricsSpring currentSpringFor(long durationMs) {
        final boolean isRelax = LyricsViewSupport.isRelaxScrollEnabled();
        return SpringEasing.springFor(durationMs, lastTimeGapMs, isRelax);
    }

    private boolean isForcedScrollRunning() {
        return forcedScrollAnimator != null && forcedScrollAnimator.isRunning();
    }

    private void cancelForcedScroll() {
        if (forcedScrollAnimator != null) {
            forcedScrollAnimator.cancel();
            forcedScrollAnimator = null;
        }
    }

    private void programmaticScrollTo(int y) {
        callback.setProgrammaticScrolling(true);
        scrollView.scrollTo(0, y);
        callback.setProgrammaticScrolling(false);
    }

    void rememberTarget(int rowIdx, @Nullable View targetView) {
        if (rowIdx >= 0) {
            lastTargetRowIdx = rowIdx;
            lastTargetRowRef = targetView != null ? new WeakReference<>(targetView) : null;
        }
    }

    /**
     * {@return how much later the line at the scroll anchor starts moving than the first line
     * on screen, so the scroll can start that much earlier}
     */
    long computeStaggerLeadMs(long scrollLookAheadMs, int anchorPx) {
        if (scrollView.getHeight() <= 0 || linesContainer.getChildCount() <= 0) return 0L;
        int visibleTop = scrollView.getScrollY();
        List<View> validRows = collectValidRows();
        int stepsAboveAnchor = 0;
        for (int i = 0; i < validRows.size(); i++) {
            View row = validRows.get(i);
            if (row instanceof GapLineView || row == footerContainer) continue;
            int top = row.getTop();
            int size = row.getHeight();
            if (top + size > visibleTop && top + size / 2 < visibleTop + anchorPx) {
                stepsAboveAnchor++;
            }
        }
        int clampedSteps = Math.min(LyricsScrollStagger.MAX_STAGGER_STEPS, stepsAboveAnchor);
        boolean isRelax = LyricsViewSupport.isRelaxScrollEnabled();
        long durationMs = LyricsRetiming.calculateScrollDuration(scrollLookAheadMs, isRelax);
        float delayInc = LyricsRetiming.calculateScrollDelayIncrement(durationMs, isRelax);
        return (long) (clampedSteps * delayInc);
    }

    /** Stops rows from gliding for a while, for layout changes that should land in place. */
    void suppress(long forMs) {
        suppressedUntilMs = nowMs() + forMs + SUPPRESS_TAIL_MS;
        currentStagger = null;
        pendingScrollSync = false;
        pendingGapCloseRowIdx = -1;
    }

    /** Records that this view grew or shrank, so the rows below it glide to their new place. */
    void recordLayoutShift(View sourceView, float delta) {
        if (Math.abs(delta) < MIN_FLIP_DISTANCE_PX) return;
        final int rowIdx = indexOfRow(collectValidRows(), sourceView);
        if (rowIdx < 0) return;
        if (sourceView instanceof GapLineView && delta < 0f) {
            pendingGapCloseRowIdx = rowIdx;
        }
        shiftRing.record(rowIdx, delta);
    }

    private float consumeLayoutShift(LyricsItemFlip flip, int index) {
        final float sum = shiftRing.consume(index, flip.seenShiftSeq);
        flip.seenShiftSeq = shiftRing.currentSeq();
        return sum;
    }

    private float remainingStaggerMs(int index, float now) {
        LyricsScrollStagger st = currentStagger;
        if (st == null || now >= txEndMs) return 0f;
        return Math.max(0f, st.steps(index) * st.delayIncrementMs - (now - txStartMs));
    }

    void onInnerPlaced(LyricsItemFlip flip, int rowIndex, float topInParent,
                       boolean enabled, boolean useScrollStagger) {
        float now = nowMs();
        if (!enabled || now < suppressedUntilMs) {
            flip.reset(topInParent);
            flip.seenShiftSeq = shiftRing.currentSeq();
            return;
        }
        float last = flip.lastTop;
        flip.lastTop = topInParent;
        if (Float.isNaN(last)) {
            flip.seenShiftSeq = shiftRing.currentSeq();
            return;
        }
        float delta = last - topInParent;
        if (Math.abs(delta) < MIN_FLIP_DISTANCE_PX) return;
        LyricsScrollStagger running = (currentStagger != null && now < txEndMs) ? currentStagger : null;
        long dur = (running != null) ? running.durationMs : lastDurationMs;
        float delayMs = useScrollStagger ? remainingStaggerMs(rowIndex, now) : 0f;
        flip.addAdditive(now, delta, delayMs, currentSpringFor(dur));
    }

    private void arm(LyricsScrollStagger stagger) {
        lastDurationMs = stagger.durationMs;
        float now = nowMs();
        if (now < suppressedUntilMs) return;
        this.currentStagger = stagger;
        this.txStartMs = now;
        this.txEndMs = now
                + LyricsScrollStagger.MAX_STAGGER_STEPS * stagger.delayIncrementMs
                + currentSpringFor(stagger.durationMs).totalMs;
    }

    private final List<LyricsItemFlip> rebuildSnapshotFlips = new ArrayList<>();

    /**
     * Snapshots the placed positions of all children in linesContainer before lines are rebuilt,
     * so that the rebuilt rows can smoothly FLIP glide to their new positions.
     */
    void snapshotContainerFlips() {
        rebuildSnapshotFlips.clear();
        int childCount = linesContainer.getChildCount();
        int scrollY = scrollView.getScrollY();
        for (int i = 0; i < childCount; i++) {
            View child = linesContainer.getChildAt(i);
            if (child.getHeight() > 0) {
                LyricsItemFlip copy = new LyricsItemFlip();
                copy.lastTop = (float) (child.getTop() - scrollY) + child.getTranslationY();
                copy.seenShiftSeq = shiftRing.currentSeq();
                rebuildSnapshotFlips.add(copy);
                visitLineViews(child, LyricsLineView::snapshotInnerFlips);
            } else {
                rebuildSnapshotFlips.add(null);
            }
        }
    }

    /**
     * Restores placed positions to rebuilt children so they know where they were before the rebuild.
     */
    void restoreContainerFlips() {
        if (rebuildSnapshotFlips.isEmpty()) return;
        int childCount = linesContainer.getChildCount();
        int count = Math.min(childCount, rebuildSnapshotFlips.size());
        for (int i = 0; i < count; i++) {
            LyricsItemFlip snap = rebuildSnapshotFlips.get(i);
            if (snap != null) {
                View child = linesContainer.getChildAt(i);
                itemFlips.put(child, snap);
            }
        }
        rebuildSnapshotFlips.clear();
        pendingRebuildReflow = true;
    }

    void requestRebuildReflow() {
        pendingRebuildReflow = true;
    }

    /** Stops every running scroll and glide, and leaves each row where its layout puts it. */
    void reset() {
        cancelForcedScroll();
        if (frameCallbackScheduled) {
            Choreographer.getInstance().removeFrameCallback(frameCallback);
            frameCallbackScheduled = false;
        }
        hasPendingUpdate = false;
        pendingTargetIndex = -1;
        lastTargetRowIdx = -1;
        lastTargetRowRef = null;
        lastTotalRowsHeight = -1;
        lastContainerHeight = -1;
        lastViewportHeight = -1;
        currentStagger = null;
        pendingScrollSync = false;
        pendingGapCloseRowIdx = -1;

        int scrollY = scrollView.getScrollY();
        int childCount = linesContainer.getChildCount();
        for (int i = 0; i < childCount; i++) {
            View child = linesContainer.getChildAt(i);
            child.setTranslationY(0f);
            LyricsItemFlip flip = itemFlips.get(child);
            if (flip != null) {
                flip.reset(child.getTop() - scrollY);
                flip.seenShiftSeq = shiftRing.currentSeq();
            }
            resetInnerFlips(child);
        }
    }

    void attach() {
        if (!isPreDrawAttached) {
            linesContainer.getViewTreeObserver().addOnPreDrawListener(preDrawListener);
            isPreDrawAttached = true;
        }
    }

    void cleanup() {
        reset();
        if (isPreDrawAttached) {
            ViewTreeObserver vto = linesContainer.getViewTreeObserver();
            if (vto.isAlive()) {
                vto.removeOnPreDrawListener(preDrawListener);
            }
            isPreDrawAttached = false;
        }
    }

    private interface LineViewVisitor {
        void visit(LyricsLineView view);
    }

    private static void visitLineViews(View row, LineViewVisitor visitor) {
        if (row instanceof LyricsLineView llv) {
            visitor.visit(llv);
        } else if (row instanceof ViewGroup vg) {
            for (int c = 0; c < vg.getChildCount(); c++) {
                View child = vg.getChildAt(c);
                if (child instanceof LyricsLineView llv) {
                    visitor.visit(llv);
                }
            }
        }
    }

    private static void resetInnerFlips(View row) {
        visitLineViews(row, LyricsLineView::resetInnerFlips);
    }

    private LyricsItemFlip flipFor(View view) {
        LyricsItemFlip flip = itemFlips.get(view);
        if (flip == null) {
            flip = new LyricsItemFlip();
            itemFlips.put(view, flip);
        }
        return flip;
    }

    private List<View> collectValidRows() {
        int childCount = linesContainer.getChildCount();
        List<View> validRows = new ArrayList<>(childCount);
        for (int i = 0; i < childCount; i++) {
            View child = linesContainer.getChildAt(i);
            if (child.getVisibility() == View.GONE) continue;
            validRows.add(child);
        }
        return validRows;
    }

    private static int[] buildLinesBefore(List<View> validRows) {
        int[] out = new int[validRows.size() + 1];
        for (int i = 0; i < validRows.size(); i++) {
            boolean isLine = !(validRows.get(i) instanceof GapLineView);
            out[i + 1] = out[i] + (isLine ? 1 : 0);
        }
        return out;
    }

    private void armStagger(List<View> validRows, boolean scrollingDown, int referenceIndex,
                            int staggerAfterIndex, long durationMs) {
        final boolean isRelax = LyricsViewSupport.isRelaxScrollEnabled();
        arm(new LyricsScrollStagger(scrollingDown, referenceIndex, staggerAfterIndex, durationMs,
                LyricsRetiming.calculateScrollDelayIncrement(durationMs, isRelax),
                isRelax,
                buildLinesBefore(validRows)));
    }

    private void handlePreDrawReflowAndSync() {
        if ((!springScrollEnabled && !pendingRebuildReflow)
                || scrollView.getHeight() <= 0 || linesContainer.getChildCount() <= 0)
            return;
        if (nowMs() < suppressedUntilMs) {
            return;
        }

        int viewportH = scrollView.getHeight();
        int linesH = linesContainer.getHeight();
        if (!pendingRebuildReflow && shiftRing.currentSeq() == lastReflowShiftSeq && !pendingScrollSync
                && pendingGapCloseRowIdx < 0
                && linesH == lastContainerHeight && viewportH == lastViewportHeight) {
            return;
        }

        List<View> validRows = collectValidRows();
        int totalH = 0;
        for (int i = 0; i < validRows.size(); i++) {
            totalH += validRows.get(i).getHeight();
        }
        boolean rebuildReflow = pendingRebuildReflow;
        pendingRebuildReflow = false;
        boolean layoutDriven = shiftRing.currentSeq() != lastReflowShiftSeq;
        boolean sizeChanged = rebuildReflow || layoutDriven
                || (lastTotalRowsHeight >= 0 && totalH != lastTotalRowsHeight)
                || (lastViewportHeight >= 0 && viewportH != lastViewportHeight);
        boolean wasPendingScroll = pendingScrollSync;
        int gapCloseIdx = pendingGapCloseRowIdx;
        lastTotalRowsHeight = totalH;
        lastContainerHeight = linesH;
        lastViewportHeight = viewportH;
        lastReflowShiftSeq = shiftRing.currentSeq();
        pendingScrollSync = false;
        pendingGapCloseRowIdx = -1;

        boolean userScrolling = callback.isUserScrolling();
        boolean armedGapCloseStagger = false;
        if (!userScrolling && !rebuildReflow && gapCloseIdx >= 0 && (currentStagger == null || nowMs() >= txEndMs)) {
            // A closing gap, even the intro gap at scroll position 0, cascades the lines below
            // it although the scroll position may not change.
            armStagger(validRows, true, gapCloseIdx, gapCloseIdx, lastDurationMs);
            armedGapCloseStagger = true;
        }

        if (rebuildReflow) {
            cancelForcedScroll();
            currentStagger = null;
            lastDurationMs = DEFAULT_FLIP_DURATION_MS;
        }

        if ((rebuildReflow || ((sizeChanged || wasPendingScroll) && !userScrolling)) && !isForcedScrollRunning()) {
            View targetRow = lastTargetRowRef != null ? lastTargetRowRef.get() : null;
            int resolvedRowIdx = targetRow != null ? indexOfRow(validRows, targetRow) : -1;
            if (resolvedRowIdx < 0 && lastTargetRowIdx >= 0 && lastTargetRowIdx < validRows.size()) {
                resolvedRowIdx = lastTargetRowIdx;
            }
            if (resolvedRowIdx >= 0) {
                targetRow = validRows.get(resolvedRowIdx);
                lastTargetRowIdx = resolvedRowIdx;
                int desiredTargetY = callback.computeReflowScrollTarget(targetRow);
                if (desiredTargetY >= 0) {
                    float offset = desiredTargetY - scrollView.getScrollY();
                    final boolean moves = Math.abs(offset) > MIN_FLIP_DISTANCE_PX;
                    if (!rebuildReflow && !layoutDriven && !wasPendingScroll) {
                        armStagger(validRows, !moves || offset >= 0f, resolvedRowIdx, resolvedRowIdx,
                                lastDurationMs);
                    }
                    if (moves) {
                        programmaticScrollTo(desiredTargetY);
                        linesContainer.invalidate();
                        scrollView.invalidate();
                    }
                }
            } else {
                int desiredTargetY = callback.computeReflowScrollTarget(null);
                if (desiredTargetY >= 0) {
                    float offset = desiredTargetY - scrollView.getScrollY();
                    final boolean moves = Math.abs(offset) > MIN_FLIP_DISTANCE_PX;
                    if (moves) {
                        programmaticScrollTo(desiredTargetY);
                        linesContainer.invalidate();
                        scrollView.invalidate();
                    }
                }
            }
        }

        final boolean useScrollStagger = !layoutDriven || wasPendingScroll || armedGapCloseStagger;
        syncPlacedPositions(rebuildReflow || !userScrolling, validRows, useScrollStagger);
    }

    private void syncPlacedPositions(boolean enabled, List<View> validRows) {
        syncPlacedPositions(enabled, validRows, true);
    }

    private void syncPlacedPositions(boolean enabled, List<View> validRows, boolean useScrollStagger) {
        final int viewportH = scrollView.getHeight();
        if (viewportH <= 0 || validRows.isEmpty()) return;
        float now = nowMs();
        int scrollY = scrollView.getScrollY();
        final int minVis = -viewportH / 3;
        final int maxVis = viewportH + viewportH / 3;
        boolean anyActive = false;

        for (int i = 0; i < validRows.size(); i++) {
            View row = validRows.get(i);
            LyricsItemFlip flip = flipFor(row);
            float visualTop = row.getTop() - scrollY;
            float visualBottom = row.getBottom() - scrollY;
            boolean nowOutside = visualBottom < minVis || visualTop > maxVis;
            boolean prevOutside = Float.isNaN(flip.lastTop)
                    || flip.lastTop > maxVis
                    || flip.lastTop + row.getHeight() < minVis;
            if (nowOutside && prevOutside) {
                flip.reset(visualTop);
                flip.seenShiftSeq = shiftRing.currentSeq();
                if (row.getTranslationY() != 0f) {
                    row.setTranslationY(0f);
                }
                resetInnerFlips(row);
                continue;
            }

            if (!enabled) {
                boolean wasUnplaced = Float.isNaN(flip.lastTop);
                flip.lastTop = visualTop;
                if (wasUnplaced) {
                    flip.seenShiftSeq = shiftRing.currentSeq();
                } else {
                    float shift = consumeLayoutShift(flip, i);
                    if (Math.abs(shift) >= MIN_FLIP_DISTANCE_PX) {
                        flip.addAdditive(now, -shift, 0f, currentSpringFor(lastDurationMs));
                    }
                }
            } else if (now < suppressedUntilMs) {
                flip.reset(visualTop);
                flip.seenShiftSeq = shiftRing.currentSeq();
            } else {
                float last = flip.lastTop;
                flip.lastTop = visualTop;
                if (Float.isNaN(last)) {
                    flip.seenShiftSeq = shiftRing.currentSeq();
                } else {
                    float delta = last - visualTop;
                    if (Math.abs(delta) >= MIN_FLIP_DISTANCE_PX) {
                        LyricsScrollStagger running = (currentStagger != null && now < txEndMs) ? currentStagger : null;
                        long dur = (running != null) ? running.durationMs : lastDurationMs;
                        float delayMs = useScrollStagger ? remainingStaggerMs(i, now) : 0f;
                        flip.addAdditive(now, delta, delayMs, currentSpringFor(dur));
                    }
                }
            }

            float trans = flip.translation(now);
            if (row.getTranslationY() != trans) {
                row.setTranslationY(trans);
            }
            if (flip.hasActiveLayers(now)) {
                anyActive = true;
            }
            if (syncInnerFlips(row, i, enabled, now, useScrollStagger)) {
                anyActive = true;
            }
        }

        if (anyActive && !frameCallbackScheduled) {
            frameCallbackScheduled = true;
            Choreographer.getInstance().postFrameCallback(frameCallback);
        }
    }

    private boolean syncInnerFlips(View row, int rowIndex, boolean enabled, float now, boolean useScrollStagger) {
        boolean active = false;
        if (row instanceof LyricsLineView llv) {
            if (llv.syncInnerFlip(this, rowIndex, enabled, now, useScrollStagger)) {
                active = true;
            }
        } else if (row instanceof ViewGroup vg) {
            for (int c = 0; c < vg.getChildCount(); c++) {
                View child = vg.getChildAt(c);
                if (child instanceof LyricsLineView llv) {
                    if (llv.syncInnerFlip(this, rowIndex, enabled, now, useScrollStagger)) {
                        active = true;
                    }
                }
            }
        }
        return active;
    }

    private void updateFlipTranslations() {
        float now = nowMs();
        boolean anyActive = false;
        int childCount = linesContainer.getChildCount();

        for (int i = 0; i < childCount; i++) {
            View child = linesContainer.getChildAt(i);
            LyricsItemFlip flip = itemFlips.get(child);
            if (child.getVisibility() == View.GONE) {
                if (flip != null) flip.layers.clear();
                if (child.getTranslationY() != 0f) {
                    child.setTranslationY(0f);
                }
                continue;
            }
            if (flip != null) {
                float trans = flip.translation(now);
                if (child.getTranslationY() != trans) {
                    child.setTranslationY(trans);
                }
                if (flip.hasActiveLayers(now)) {
                    anyActive = true;
                }
            }
            if (updateInnerFlipTranslations(child, now)) {
                anyActive = true;
            }
        }

        if (anyActive && !frameCallbackScheduled) {
            frameCallbackScheduled = true;
            Choreographer.getInstance().postFrameCallback(frameCallback);
        }
    }

    private boolean updateInnerFlipTranslations(View row, float now) {
        boolean active = false;
        if (row instanceof LyricsLineView llv) {
            if (llv.updateInnerFlipTranslation(now)) {
                active = true;
            }
        } else if (row instanceof ViewGroup vg) {
            for (int c = 0; c < vg.getChildCount(); c++) {
                View child = vg.getChildAt(c);
                if (child instanceof LyricsLineView llv && child.getVisibility() == View.VISIBLE) {
                    if (llv.updateInnerFlipTranslation(now)) {
                        active = true;
                    }
                }
            }
        }
        return active;
    }

    void scrollTo(int targetY,
                  @Nullable View targetView,
                  int targetIndex,
                  @Nullable View referenceView,
                  int referenceIndex,
                  long lookAheadMs,
                  boolean forceInstant) {
        scrollTo(targetY, targetView, targetIndex, null, targetIndex, referenceView, referenceIndex,
                lookAheadMs, lookAheadMs, forceInstant);
    }

    /**
     * @param targetEndView The last row of the group of lines sung together that starts at the
     *                      target, which moves along with it.
     * @param referenceView The row the scroll comes from, which the delays count from.
     * @param timeGapMs     The pause before the target line, which sets the spring's damping.
     */
    void scrollTo(int targetY,
                  @Nullable View targetView,
                  int targetIndex,
                  @Nullable View targetEndView,
                  int targetEndIndex,
                  @Nullable View referenceView,
                  int referenceIndex,
                  long lookAheadMs,
                  long timeGapMs,
                  boolean forceInstant) {
        if (scrollView.getHeight() <= 0 || linesContainer.getChildCount() <= 0) {
            return;
        }
        if (callback.isUserScrolling()) {
            return;
        }

        this.lastTimeGapMs = Math.max(0L, timeGapMs);
        final int target = Math.max(0, targetY);
        final int currentScrollY = scrollView.getScrollY();
        final float requestedDelta = target - currentScrollY;

        List<View> validRows = collectValidRows();
        int totalRows = validRows.size();
        int targetRowIdx = resolveRowIndex(validRows, targetView, targetIndex);
        if (targetRowIdx >= 0) {
            targetView = validRows.get(targetRowIdx);
        }
        int resolvedEndRowIdx = (targetEndView != null || targetEndIndex != targetIndex)
                ? resolveRowIndex(validRows, targetEndView, targetEndIndex)
                : targetRowIdx;
        if (resolvedEndRowIdx < targetRowIdx) {
            resolvedEndRowIdx = targetRowIdx;
        }

        if (forceInstant) {
            suppress(0L);
            reset();
            rememberTarget(targetRowIdx, targetView);
            programmaticScrollTo(target);
            if (springScrollEnabled) {
                syncPlacedPositions(false, validRows);
            }
            return;
        }

        if (Math.abs(requestedDelta) <= 1.0f) {
            rememberTarget(targetRowIdx, targetView);
            return;
        }

        if (!springScrollEnabled) {
            // Only cancel competing scroll animators; keep active rebuild FLIP glides alive.
            cancelForcedScroll();
            rememberTarget(targetRowIdx, targetView);
            final int duration = Math.min(PLAIN_SCROLL_MAX_MS,
                    Math.max(PLAIN_SCROLL_MIN_MS, (int) (Math.abs(requestedDelta) * 0.5f)));
            startScrollAnimator(currentScrollY, target, duration, false);
            return;
        }

        if (isForcedScrollRunning()) {
            pendingTargetIndex = targetIndex;
            hasPendingUpdate = true;
            return;
        }

        if (Math.abs(requestedDelta) > scrollView.getHeight() * FAR_JUMP_VIEWPORTS) {
            suppress(FORCED_SCROLL_MS);
            reset();
            rememberTarget(targetRowIdx, targetView);
            startScrollAnimator(currentScrollY, target, FORCED_SCROLL_MS, true);
            return;
        }

        if (totalRows == 0) {
            return;
        }

        for (int i = 0; i < totalRows; i++) {
            View row = validRows.get(i);
            LyricsItemFlip flip = flipFor(row);
            if (Float.isNaN(flip.lastTop)) {
                flip.lastTop = row.getTop() - currentScrollY;
                flip.seenShiftSeq = shiftRing.currentSeq();
            }
        }

        int refRowIdx = (lastTargetRowIdx >= 0)
                ? Math.max(0, Math.min(lastTargetRowIdx, totalRows - 1))
                : resolveRowIndex(validRows, referenceView, referenceIndex);
        if (refRowIdx < 0) {
            refRowIdx = targetRowIdx;
        }

        final boolean scrollingDown = targetRowIdx != refRowIdx
                ? targetRowIdx > refRowIdx
                : requestedDelta >= 0f;
        // Every line of the group sung together moves first, the lines after it follow.
        final int staggerAfterRowIdx = scrollingDown
                ? resolvedEndRowIdx
                : refRowIdx;
        final boolean isRelax = LyricsViewSupport.isRelaxScrollEnabled();
        armStagger(validRows, scrollingDown, refRowIdx, staggerAfterRowIdx,
                LyricsRetiming.calculateScrollDuration(lookAheadMs, isRelax));

        programmaticScrollTo(target);
        rememberTarget(targetRowIdx, targetView);
        // The rows glide from where they were drawn on the next pre-draw.
        pendingScrollSync = true;
        linesContainer.invalidate();
        scrollView.invalidate();
    }

    /**
     * Scrolls with a plain animation instead of moving every row.
     *
     * @param resumePending Places the rows and runs a scroll asked for meanwhile once done.
     */
    private void startScrollAnimator(int from, int to, int durationMs, boolean resumePending) {
        cancelForcedScroll();
        ValueAnimator scrollAnimator = ValueAnimator.ofInt(from, to);
        forcedScrollAnimator = scrollAnimator;
        scrollAnimator.setDuration(durationMs);
        scrollAnimator.setInterpolator(SpringEasing.SPRING_SCROLL_EASING);
        scrollAnimator.addUpdateListener(animation ->
                programmaticScrollTo((Integer) animation.getAnimatedValue()));
        scrollAnimator.addListener(new AnimatorListenerAdapter() {
            private boolean canceled;

            @Override
            public void onAnimationCancel(Animator animation) {
                canceled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (forcedScrollAnimator != animation) {
                    return;
                }
                forcedScrollAnimator = null;
                if (!resumePending || canceled) {
                    return;
                }
                syncPlacedPositions(false, collectValidRows());
                if (hasPendingUpdate) {
                    hasPendingUpdate = false;
                    final int targetIdx = pendingTargetIndex;
                    pendingTargetIndex = -1;
                    if (!callback.isUserScrolling()) {
                        callback.onRecomputeAndScroll(targetIdx);
                    }
                }
            }
        });
        scrollAnimator.start();
    }

    /** {@return the row that is this view or holds it, or -1} */
    private static int indexOfRow(List<View> validRows, View view) {
        for (int i = 0; i < validRows.size(); i++) {
            View row = validRows.get(i);
            if (row == view || (row instanceof ViewGroup group && group.indexOfChild(view) >= 0)) {
                return i;
            }
        }
        return -1;
    }

    private static int resolveRowIndex(List<View> validRows, @Nullable View view, int fallbackIndex) {
        final int totalRows = validRows.size();
        if (totalRows == 0) return -1;
        final int index = view != null ? indexOfRow(validRows, view) : -1;
        return index >= 0 ? index : Math.max(0, Math.min(fallbackIndex, totalRows - 1));
    }
}
