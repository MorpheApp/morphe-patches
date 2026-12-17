/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6567
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;

import androidx.annotation.NonNull;

import java.lang.ref.WeakReference;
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
 * Marks the matches with pins on the seekbar of the regular player. Tapping a pin, or slowly
 * dragging the seekbar onto it, seeks to the match. Chapter starts close to a pin take priority.
 * <p>
 * Only used on the main thread.
 */
final class TranscriptSearchSeekbarOverlay {

    private static final int COLOR_PIN = 0xFFFFC107;
    private static final int COLOR_ACTIVE_PIN = 0xFF00E676;
    private static final int COLOR_ACTIVE_PIN_CENTER = 0xFFFFFFFF;
    private static final int COLOR_HOVERED_PIN_GLOW = 0x4D00E676;
    private static final int COLOR_PIN_OUTLINE = 0xBA000000;

    private static final float PIN_RADIUS = Dim.dp(2.3f);
    private static final float DENSE_PIN_RADIUS = Dim.dp(2.85f);
    private static final float ACTIVE_PIN_RADIUS = Dim.dp(3.4f);
    private static final float HOVERED_PIN_RADIUS = Dim.dp(3.9f);
    private static final float PIN_CENTER_RADIUS = Dim.dp(1.3f);
    private static final float HOVERED_PIN_GLOW_WIDTH = Dim.dp(3);
    private static final float PIN_OUTLINE_WIDTH = Dim.dp(1);
    private static final float PIN_HEIGHT = Dim.dp(6.4f);
    private static final float ACTIVE_PIN_HEIGHT = Dim.dp(8.1f);
    private static final int DENSE_PIN_MIN_HITS = 3;

    private static final int MAX_TAP_DURATION_MILLISECONDS = 320;
    private static final float TAP_RADIUS = Dim.dp(12);
    private static final float TAP_CLUSTER_RADIUS = Dim.dp(4);
    private static final float TOUCH_DISTANCE_ABOVE = Dim.dp(24);
    private static final float TOUCH_DISTANCE_BELOW = Dim.dp(20);

    private static final float SNAP_ENTER_RADIUS = Dim.dp(5.2f);
    private static final float SNAP_HOLD_RADIUS = Dim.dp(6.4f);
    private static final float SNAP_RELEASE_RADIUS = Dim.dp(7.2f);
    /**
     * Fastest drag that snaps to a pin, in pixels per millisecond.
     */
    private static final float SNAP_MAX_SPEED = Dim.dp(10) * 0.028f;
    private static final float SPEED_SMOOTHING_MILLISECONDS = 45;
    /**
     * A finger held this long before it is lifted is a slow drag, as no movement was reported.
     */
    private static final int SNAP_HOLD_MILLISECONDS = 85;
    /**
     * Vertical distance of the app gesture for precise seeking.
     */
    private static final float PRECISE_SEEKING_DISTANCE = Dim.dp(28);

    private static final float CHAPTER_RADIUS = Dim.dp(7.5f);
    private static final float CHAPTER_PRIORITY_DISTANCE = Dim.dp(2.5f);

    /**
     * Seekbars of the miniplayer and of videos playing in the feed.
     */
    private static final int ID_FLOATY_BAR_TIME_BAR = ResourceUtils.getIdentifier(
            ResourceType.ID, "floaty_bar_time_bar_view");
    private static final int ID_INLINE_PLAYBACK_TIME_BAR = ResourceUtils.getIdentifier(
            ResourceType.ID, "inline_playback_time_bar");

    private static final Map<View, Pins> seekbars = new WeakHashMap<>();

    private static List<SearchHit> hits = List.of();
    private static SeekbarBins bins = SeekbarBins.EMPTY;
    private static long videoLengthMs;
    private static int activeHitIndex = -1;
    private static int hoveredHitIndex = -1;

    private TranscriptSearchSeekbarOverlay() {
    }

    /**
     * @return Index of the hit the seekbar is dragged onto, or -1 if there is none.
     */
    static int getHoveredHitIndex() {
        return hoveredHitIndex;
    }

    /**
     * @param newHits Hits to show, or empty to remove the pins.
     */
    static void update(List<SearchHit> newHits, long newVideoLengthMs, int newActiveHitIndex) {
        if (hits != newHits || videoLengthMs != newVideoLengthMs) {
            hits = newHits;
            videoLengthMs = newVideoLengthMs;
            bins = SeekbarBins.create(newHits, newVideoLengthMs);
            hoveredHitIndex = -1;
        }
        activeHitIndex = newActiveHitIndex;
        for (Map.Entry<View, Pins> entry : seekbars.entrySet()) {
            entry.getValue().update(entry.getKey());
        }
    }

    /**
     * @param barRect Bounds of the bar in the seekbar view. The app changes the same object.
     */
    static void onSeekbarLayout(View seekbar, Rect barRect) {
        Pins pins = seekbars.get(seekbar);
        if (pins == null) {
            if (isOtherSeekbar(seekbar)) return;
            pins = new Pins(seekbar);
            seekbars.put(seekbar, pins);
        }
        pins.barRect = barRect;
        pins.update(seekbar);
    }

    private static boolean isOtherSeekbar(View seekbar) {
        for (ViewParent parent = seekbar.getParent(); parent instanceof View view; parent = view.getParent()) {
            final int id = view.getId();
            if (id == ID_FLOATY_BAR_TIME_BAR || id == ID_INLINE_PLAYBACK_TIME_BAR) return true;

            String className = view.getClass().getName();
            if (className.contains("reel") || className.contains("Reel") || className.contains("Shorts")) return true;
        }
        return false;
    }

    /**
     * Cancels the touch of the app if it seeks to a hit.
     */
    static void onSeekbarTouchEvent(View seekbar, MotionEvent event) {
        if (bins.count() == 0) return;
        Pins pins = seekbars.get(seekbar);
        if (pins == null) return;

        if (!pins.attached || !pins.isVisible(seekbar) || event.getPointerCount() > 1) {
            pins.stopTouch();
            return;
        }
        pins.onTouchEvent(seekbar, event);
    }

    private static boolean isFullscreenSeekbarHidden() {
        return PlayerType.getCurrent() == PlayerType.WATCH_WHILE_FULLSCREEN
                && PlayerControlsVisibility.getCurrent()
                == PlayerControlsVisibility.PLAYER_CONTROLS_VISIBILITY_HIDDEN;
    }

    /**
     * Pins of one seekbar. Drawn over the seekbar and reaching above its bar, so the gaps of the
     * chapters and the SponsorBlock segments stay visible.
     */
    private static final class Pins extends TranslucentDrawable {
        /**
         * Weak, because the pins are the values of a map with weak keys.
         */
        private final WeakReference<View> seekbarRef;
        private final int touchSlop;
        private final int[] location = new int[2];
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint outlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path tipPath = new Path();

        private Rect barRect = new Rect();
        private boolean attached;

        private boolean touching;
        private boolean dragging;
        private float downX;
        private float downY;
        private float lastX;
        private long lastMoveTime;
        /**
         * Pixels per millisecond.
         */
        private float speed;
        private int lastHapticHitIndex;

        Pins(View seekbar) {
            seekbarRef = new WeakReference<>(seekbar);
            touchSlop = ViewConfiguration.get(seekbar.getContext()).getScaledTouchSlop();
            outlinePaint.setColor(COLOR_PIN_OUTLINE);
        }

        void update(View seekbar) {
            final boolean attach = bins.count() > 0
                    && PlayerType.getCurrent().isMaximizedOrFullscreen()
                    && !ShortsPlayerState.isOpen()
                    && !isFullscreenSeekbarHidden();
            if (attach) {
                setBounds(0, 0, seekbar.getWidth(), seekbar.getHeight());
                if (!attached) seekbar.getOverlay().add(this);
                invalidateSelf();
            } else if (attached) {
                stopTouch();
                seekbar.getOverlay().remove(this);
            }
            attached = attach;
        }

        /**
         * The app makes the seekbar not clickable while it is hidden.
         */
        boolean isVisible(View seekbar) {
            return seekbar.isShown() && seekbar.isClickable() && !isFullscreenSeekbarHidden();
        }

        void stopTouch() {
            touching = false;
            setHoveredHit(-1);
        }

        private void setHoveredHit(int hitIndex) {
            if (hoveredHitIndex == hitIndex) return;
            hoveredHitIndex = hitIndex;
            invalidateSelf();
            TranscriptSearchPatch.updateBar();
        }

        void onTouchEvent(View seekbar, MotionEvent event) {
            final int action = event.getActionMasked();
            if (action != MotionEvent.ACTION_DOWN && !touching) return;

            // The local position of the event can be changed by a parent that extends the touch area.
            seekbar.getLocationOnScreen(location);
            final float x = event.getRawX() - location[0];
            final float y = event.getRawY() - location[1];
            final long time = event.getEventTime();

            switch (action) {
                case MotionEvent.ACTION_DOWN -> {
                    stopTouch();
                    touching = y >= barRect.top - TOUCH_DISTANCE_ABOVE && y <= barRect.bottom + TOUCH_DISTANCE_BELOW;
                    dragging = false;
                    downX = x;
                    downY = y;
                    lastX = x;
                    lastMoveTime = time;
                    speed = 0;
                    lastHapticHitIndex = -1;
                }
                case MotionEvent.ACTION_MOVE -> {
                    if (Math.abs(y - downY) > PRECISE_SEEKING_DISTANCE) {
                        stopTouch();
                        return;
                    }
                    dragging |= Math.abs(x - downX) > touchSlop;
                    updateSpeed(x, time);
                    if (!dragging) return;

                    final int hitIndex = speed > SNAP_MAX_SPEED ? -1 : findHit(x,
                            hoveredHitIndex >= 0 ? SNAP_HOLD_RADIUS : SNAP_ENTER_RADIUS);
                    if (hitIndex >= 0 && hitIndex != lastHapticHitIndex) {
                        lastHapticHitIndex = hitIndex;
                        seekbar.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    }
                    setHoveredHit(hitIndex);
                }
                case MotionEvent.ACTION_UP -> {
                    int hitIndex = -1;
                    if (dragging) {
                        hitIndex = hoveredHitIndex;
                        if (hitIndex < 0 && time - lastMoveTime >= SNAP_HOLD_MILLISECONDS) {
                            hitIndex = findHit(x, SNAP_ENTER_RADIUS);
                        }
                        if (hitIndex >= 0) {
                            final float distance = Math.abs(x - hitX(hitIndex));
                            if (distance > SNAP_RELEASE_RADIUS || isCloserToChapter(x, distance)) hitIndex = -1;
                        }
                    } else if (time - event.getDownTime() <= MAX_TAP_DURATION_MILLISECONDS
                            && Math.abs(x - downX) <= touchSlop && Math.abs(y - downY) <= touchSlop
                            && downY >= barRect.top - TAP_RADIUS && downY <= barRect.bottom + TAP_RADIUS) {
                        hitIndex = findTappedHit(x);
                        if (hitIndex >= 0) seekbar.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    }
                    stopTouch();

                    if (hitIndex >= 0) {
                        // The app closes its seek preview without seeking.
                        event.setAction(MotionEvent.ACTION_CANCEL);
                        final int selectedHitIndex = hitIndex;
                        seekbar.post(() -> TranscriptSearchPatch.seekToHit(selectedHitIndex));
                    }
                }
                case MotionEvent.ACTION_CANCEL -> stopTouch();
            }
        }

        private void updateSpeed(float x, long time) {
            final long elapsed = time - lastMoveTime;
            if (elapsed <= 0) return;
            final float newSpeed = Math.abs(x - lastX) / elapsed;
            final float oldWeight = speed == 0 ? 0 : (float) Math.exp(-elapsed / SPEED_SMOOTHING_MILLISECONDS);
            speed = oldWeight * speed + (1 - oldWeight) * newSpeed;
            lastX = x;
            lastMoveTime = time;
        }

        private float hitX(int hitIndex) {
            return barRect.left + SeekbarBins.positionRatio(hits.get(hitIndex), videoLengthMs) * barRect.width();
        }

        /**
         * @return Index of the closest hit, or -1 if there is none in the radius or a chapter starts closer.
         */
        private int findHit(float x, float radius) {
            int closest = -1;
            float closestDistance = radius;
            for (int i = 0, size = hits.size(); i < size; i++) {
                final float distance = Math.abs(x - hitX(i));
                if (distance <= closestDistance) {
                    closestDistance = distance;
                    closest = i;
                }
            }
            return closest >= 0 && isCloserToChapter(x, closestDistance) ? -1 : closest;
        }

        /**
         * @return Index of the tapped hit, or -1. Tapping a pin again selects the next hit under the same pin.
         */
        private int findTappedHit(float x) {
            final int closest = findHit(x, TAP_RADIUS);
            if (closest < 0 || activeHitIndex < 0) return closest;

            final float pinX = hitX(closest);
            if (Math.abs(hitX(activeHitIndex) - pinX) > TAP_CLUSTER_RADIUS) return closest;

            final int next = activeHitIndex + 1;
            if (next < hits.size() && Math.abs(hitX(next) - pinX) <= TAP_CLUSTER_RADIUS) return next;

            int first = activeHitIndex;
            while (first > 0 && Math.abs(hitX(first - 1) - pinX) <= TAP_CLUSTER_RADIUS) first--;
            return first;
        }

        private boolean isCloserToChapter(float x, float hitDistance) {
            TimelineMarker[] chapters = ChaptersHookPatch.getChapterMarkers();
            if (chapters == null) return false;
            for (TimelineMarker chapter : chapters) {
                final long startMs = chapter.patch_getStartMillis();
                if (startMs <= 0) continue; // The start of the video has no chapter gap.
                final float distance = Math.abs(x - barRect.left
                        - (float) startMs / videoLengthMs * barRect.width());
                if (distance <= CHAPTER_RADIUS && distance + CHAPTER_PRIORITY_DISTANCE < hitDistance) return true;
            }
            return false;
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            View seekbar = seekbarRef.get();
            if (seekbar == null || !isVisible(seekbar) || barRect.width() <= 0) return;

            final float tipY = Math.min(getBounds().bottom - PIN_OUTLINE_WIDTH,
                    barRect.exactCenterY() + PIN_OUTLINE_WIDTH);
            final float minHeadY = HOVERED_PIN_RADIUS + 2 * PIN_OUTLINE_WIDTH;
            final float headY = Math.max(minHeadY, tipY - PIN_HEIGHT);
            final float activeHeadY = Math.max(minHeadY, tipY - ACTIVE_PIN_HEIGHT);
            final int activeBin = bins.binOfHit(activeHitIndex);
            final int hoveredBin = bins.binOfHit(hoveredHitIndex);

            for (int i = 0, count = bins.count(); i < count; i++) {
                if (i == activeBin || i == hoveredBin) continue;
                drawPin(canvas, binX(i), headY, tipY, COLOR_PIN,
                        bins.hitCounts()[i] >= DENSE_PIN_MIN_HITS ? DENSE_PIN_RADIUS : PIN_RADIUS);
            }
            if (activeBin >= 0 && activeBin != hoveredBin) {
                drawActivePin(canvas, binX(activeBin), activeHeadY, tipY, ACTIVE_PIN_RADIUS);
            }
            if (hoveredBin >= 0) {
                final float x = binX(hoveredBin);
                paint.setColor(COLOR_HOVERED_PIN_GLOW);
                canvas.drawCircle(x, activeHeadY, HOVERED_PIN_RADIUS + HOVERED_PIN_GLOW_WIDTH, paint);
                drawActivePin(canvas, x, activeHeadY, tipY, HOVERED_PIN_RADIUS);
            }
        }

        private float binX(int bin) {
            return barRect.left + bins.centerRatios()[bin] * barRect.width();
        }

        private void drawActivePin(Canvas canvas, float x, float headY, float tipY, float radius) {
            drawPin(canvas, x, headY, tipY, COLOR_ACTIVE_PIN, radius);
            paint.setColor(COLOR_ACTIVE_PIN_CENTER);
            canvas.drawCircle(x, headY, PIN_CENTER_RADIUS, paint);
        }

        private void drawPin(Canvas canvas, float x, float headY, float tipY, int color, float radius) {
            drawPinShape(canvas, x, headY, tipY + PIN_OUTLINE_WIDTH, radius + PIN_OUTLINE_WIDTH, outlinePaint);
            paint.setColor(color);
            drawPinShape(canvas, x, headY, tipY, radius, paint);
        }

        private void drawPinShape(Canvas canvas, float x, float headY, float tipY, float radius, Paint paint) {
            canvas.drawCircle(x, headY, radius, paint);

            final float shoulderX = radius * 0.72f;
            final float shoulderY = headY + radius * 0.55f;
            if (tipY <= shoulderY) return;
            tipPath.rewind();
            tipPath.moveTo(x - shoulderX, shoulderY);
            tipPath.lineTo(x, tipY);
            tipPath.lineTo(x + shoulderX, shoulderY);
            tipPath.close();
            canvas.drawPath(tipPath, paint);
        }
    }
}
