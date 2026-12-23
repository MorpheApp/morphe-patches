/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5532
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.graphics.Rect;
import android.os.SystemClock;
import android.view.View;

import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.ForceAnimationsPatch.AnimationsMode;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.VideoState;

/**
 * The player updates the seekbar progress about once a second, so on short videos
 * the played part and the thumb move in steps of many pixels.
 * Between two updates, the played part is drawn at the time the video has really played since the time
 * the last update set it to, on the scale of the seekbar. It so moves with the playback from the first update,
 * also right after a seek, stops while the playback waits (buffering) and ends with the video.
 * The seekbar is drawn again only when the drawn position moves by a pixel, and only while the player plays,
 * so on long videos the seekbar is drawn as often as before. When the player plays again, the seekbar is drawn again.
 * <p>
 * The Shorts player has the same seekbar but does not report its state, so it plays while its time moves.
 * <p>
 * The thumb moves with the drawn played part while it is where the last progress update put it,
 * at the time of the played part. It stays where it is while it is dragged, where it is let go,
 * and where a seek puts it, until the next progress update.
 * <p>
 * Seeks that do not drag the thumb, such as a double tap or a chapter selected from a list,
 * move the played part to the new time with a short transition.
 * <p>
 * The buffered part grows to where each progress update sets it with a transition as well.
 * <p>
 * All methods are called on the main thread.
 */
@SuppressWarnings("unused")
public final class SmoothSeekbarPatch {

    /**
     * Seekbar of the player.
     */
    public interface ProgressBar {
        /**
         * @return The bounds of the whole seekbar, which the played part is a part of.
         */
        Rect patch_getProgressBarBounds();

        /**
         * @return The time in milliseconds the whole seekbar stands for.
         */
        long patch_getProgressDuration();

        /**
         * @return The time in milliseconds of the played part, which the seekbar progress was last set to.
         */
        long patch_getProgressTime();

        /**
         * @return If the thumb is dragged. Then the thumb is at the time it is dragged to,
         *         else the progress updates put it at the time of the played part.
         */
        boolean patch_isThumbDragged();

        /**
         * @return The x of the thumb.
         */
        int patch_getThumbX();
    }

    /**
     * Sources of the seeks that move the played part with a transition.
     * Seeks that drag the thumb are not, as the thumb is already at the new time.
     */
    private static final Set<String> TRANSITION_SEEK_SOURCES = new HashSet<>(Arrays.asList(
            "SEEK_SOURCE_DOUBLE_TAP_TO_SEEK",
            "SEEK_SOURCE_DOUBLE_TAP_TO_SKIP_CHAPTER",
            "SEEK_SOURCE_MACRO_MARKER_LIST_ITEM"
    ));

    private static final long SEEK_TRANSITION_DURATION_MS = 250;

    private static final long BUFFERED_TRANSITION_DURATION_MS = 400;

    /**
     * The Shorts player waits or is paused if its time did not move for this long.
     * The time of a player that plays can be the same for a few draws.
     */
    private static final long SHORTS_PAUSED_DELAY_MS = 300;

    /**
     * How often the time of a paused Shorts player is read, to draw the seekbar again when it moves.
     */
    private static final long SHORTS_PAUSED_CHECK_INTERVAL_MS = 100;

    /**
     * Progress of each seekbar. The player keeps several seekbars, which are all updated.
     */
    private static final Map<View, SeekbarProgress> seekbars = new WeakHashMap<>();

    private static final class SeekbarProgress {
        /**
         * Draws the seekbar again. Keeps only a weak reference, because the seekbar is the map key.
         */
        final Runnable invalidate;

        /**
         * Draws the seekbar again when the time of the paused Shorts player moves.
         */
        final Runnable checkShortsTime;

        /**
         * Playback time of the last draw.
         */
        long drawnTime;

        /**
         * When the playback time of the draws last changed, in {@link SystemClock#uptimeMillis()}.
         */
        long drawnTimeChanged;

        /**
         * If the time of the Shorts player went back since the last progress update, such as when the Short starts
         * again at its end. Until the next update the played part is then drawn before where the last one set it.
         */
        boolean timeWentBack;

        /**
         * If no draw read the playback time since the last progress update.
         */
        boolean updated;

        /**
         * Copy of the played part that is drawn, made again on every progress update.
         */
        Rect playedRect;

        /**
         * Right edge of the played part set by the last progress update.
         */
        int playedRight;

        /**
         * Time of the played part set by the last progress update.
         */
        long playedTime;

        /**
         * X of the thumb set by the last progress update.
         */
        int playedThumbX;

        /**
         * If the last progress update put the thumb at the time of the played part.
         * An update while the thumb is dragged puts it at the time it is dragged to, also the update
         * when the thumb is let go, which comes before the seek to that time.
         */
        boolean thumbAtPlayedTime;

        /**
         * Right edge of the played part in the current draw.
         */
        int drawnRight;

        /**
         * X of the thumb in the last draw.
         */
        int drawnThumbX;

        /**
         * Right edge of the played part when the last seek with a transition started.
         */
        int transitionStartRight;

        /**
         * Start of the last seek with a transition, in {@link SystemClock#uptimeMillis()}.
         */
        long transitionStartTime = -SEEK_TRANSITION_DURATION_MS;

        /**
         * Copy of the buffered part that is drawn, made again on every progress update.
         */
        Rect bufferedRect;

        /**
         * Right edge of the buffered part set by the last progress update.
         */
        int bufferedRight;

        /**
         * Width of the whole seekbar at the last progress update.
         */
        int bufferedBarWidth;

        /**
         * Right edge of the buffered part in the current draw.
         */
        int drawnBufferedRight;

        /**
         * Right edge of the buffered part when its last transition started.
         */
        int bufferedTransitionStartRight;

        /**
         * Start of the last transition of the buffered part, in {@link SystemClock#uptimeMillis()}.
         */
        long bufferedTransitionStartTime = -BUFFERED_TRANSITION_DURATION_MS;

        SeekbarProgress(View seekbar) {
            WeakReference<View> seekbarRef = new WeakReference<>(seekbar);
            invalidate = () -> {
                View view = seekbarRef.get();
                if (view != null) {
                    view.invalidate();
                }
            };
            checkShortsTime = () -> {
                View view = seekbarRef.get();
                // A seekbar that is shown again is drawn again, which starts the check again.
                if (view == null || !view.isShown() || view.getWindowVisibility() != View.VISIBLE
                        || !VideoInformation.isShortsPlayerInFront()) {
                    return;
                }
                if (VideoInformation.getVideoTime() != drawnTime) {
                    view.invalidate();
                } else {
                    scheduleShortsTimeCheck(view);
                }
            };
        }

        void scheduleShortsTimeCheck(View seekbar) {
            seekbar.removeCallbacks(checkShortsTime);
            seekbar.postDelayed(checkShortsTime, SHORTS_PAUSED_CHECK_INTERVAL_MS);
        }
    }

    static {
        // While the player does not play, the seekbars are not drawn again.
        VideoState.getOnChange().addObserver((VideoState state) -> {
            if (state == VideoState.PLAYING) {
                Utils.runOnMainThreadNowOrLater(SmoothSeekbarPatch::drawSeekbarsAgain);
            }
        });
    }

    private SmoothSeekbarPatch() {}

    /**
     * The seekbar moves continuously as an animation of the app, unless the animations are forced off.
     */
    private static boolean isEnabled() {
        return Settings.FORCE_ANIMATIONS.get() != AnimationsMode.ALWAYS_OFF;
    }

    private static void drawSeekbarsAgain() {
        for (View seekbar : seekbars.keySet()) {
            seekbar.invalidate();
        }
    }

    private static SeekbarProgress getProgress(View seekbar) {
        SeekbarProgress progress = seekbars.get(seekbar);
        if (progress == null) {
            progress = new SeekbarProgress(seekbar);
            seekbars.put(seekbar, progress);
        }
        return progress;
    }

    /**
     * Injection point. Called when a progress update sets the buffered part for drawing,
     * before the played part is copied.
     *
     * @return The buffered part to draw.
     */
    public static Rect getBufferedRect(View seekbar, Rect buffered) {
        try {
            if (!isEnabled()) {
                return buffered;
            }

            SeekbarProgress progress = getProgress(seekbar);
            Rect copy = new Rect(buffered);
            final int barWidth = ((ProgressBar) seekbar).patch_getProgressBarBounds().width();
            // Only a buffered part that grows on the same seekbar has a transition. It shrinks at once,
            // such as after a seek back or when another video starts, as does a live stream seekbar.
            if (progress.bufferedRect != null && buffered.right > progress.drawnBufferedRight
                    && buffered.left == progress.bufferedRect.left && barWidth == progress.bufferedBarWidth
                    && !VideoInformation.isLiveStream()) {
                if (buffered.right != progress.bufferedRight) {
                    progress.bufferedTransitionStartRight = progress.drawnBufferedRight;
                    progress.bufferedTransitionStartTime = SystemClock.uptimeMillis();
                }
                copy.right = progress.drawnBufferedRight;
                seekbar.invalidate();
            } else {
                progress.bufferedTransitionStartTime = -BUFFERED_TRANSITION_DURATION_MS;
                progress.drawnBufferedRight = buffered.right;
            }

            progress.bufferedRect = copy;
            progress.bufferedRight = buffered.right;
            progress.bufferedBarWidth = barWidth;
            return copy;
        } catch (Exception ex) {
            Logger.printException(() -> "getBufferedRect failure", ex);
            return buffered;
        }
    }

    /**
     * Injection point. Called after a progress update copied the played part for drawing.
     */
    public static void setPlayedRect(View seekbar, Rect played) {
        try {
            if (!isEnabled()) {
                return;
            }

            SeekbarProgress progress = getProgress(seekbar);
            ProgressBar bar = (ProgressBar) seekbar;
            progress.playedRect = played;
            progress.playedRight = played.right;
            progress.drawnRight = played.right;
            progress.playedTime = bar.patch_getProgressTime();
            progress.playedThumbX = bar.patch_getThumbX();
            progress.thumbAtPlayedTime = !bar.patch_isThumbDragged();
            progress.updated = true;
            progress.timeWentBack = false;
        } catch (Exception ex) {
            Logger.printException(() -> "setPlayedRect failure", ex);
        }
    }

    /**
     * Injection point. Called when the player seeks, with the source of the seek.
     */
    public static void onSeek(Enum<?> source) {
        try {
            if (!isEnabled() || !TRANSITION_SEEK_SOURCES.contains(source.name())) {
                return;
            }

            final long now = SystemClock.uptimeMillis();
            for (Map.Entry<View, SeekbarProgress> entry : seekbars.entrySet()) {
                SeekbarProgress progress = entry.getValue();
                progress.transitionStartRight = progress.drawnRight;
                progress.transitionStartTime = now;
                entry.getKey().invalidate();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onSeek failure", ex);
        }
    }

    /**
     * Injection point. Called when the seekbar starts drawing.
     */
    public static void onSeekbarDraw(View seekbar) {
        try {
            if (!isEnabled()) {
                return;
            }

            SeekbarProgress progress = seekbars.get(seekbar);
            // A live stream seekbar shows a window of the stream that moves with the live edge,
            // so the played part does not move with the playback time.
            if (progress == null || VideoInformation.isLiveStream()) {
                return;
            }

            // Decelerates towards where the last progress update set the buffered part.
            if (progress.bufferedRect != null) {
                final float bufferedRemaining = Math.max(0f, 1 - (float) (SystemClock.uptimeMillis()
                        - progress.bufferedTransitionStartTime) / BUFFERED_TRANSITION_DURATION_MS);
                progress.drawnBufferedRight = progress.bufferedRight - Math.round(
                        (progress.bufferedRight - progress.bufferedTransitionStartRight)
                                * bufferedRemaining * bufferedRemaining);
                progress.bufferedRect.right = progress.drawnBufferedRight;
                if (bufferedRemaining > 0) {
                    seekbar.postInvalidateOnAnimation();
                }
            }

            ProgressBar bar = (ProgressBar) seekbar;
            Rect bounds = bar.patch_getProgressBarBounds();
            final long duration = bar.patch_getProgressDuration();
            final int width = bounds.width();
            final long time = VideoInformation.getVideoTime();
            if (duration <= 0 || width <= 0 || time < 0) {
                return;
            }

            final boolean isShortsPlayer = VideoInformation.isShortsPlayerInFront();
            final long now = SystemClock.uptimeMillis();
            if (time != progress.drawnTime) {
                if (isShortsPlayer && time < progress.drawnTime && !progress.updated) {
                    progress.timeWentBack = true;
                }
                progress.drawnTime = time;
                progress.drawnTimeChanged = now;
            }
            progress.updated = false;

            final long playedSinceUpdate = progress.timeWentBack
                    ? time - progress.playedTime
                    : Math.max(0, time - progress.playedTime);
            final int timeRight = (int) Math.max(bounds.left, Math.min(bounds.right,
                    progress.playedRight + playedSinceUpdate * width / duration));

            final long transitionElapsed = now - progress.transitionStartTime;
            if (transitionElapsed < SEEK_TRANSITION_DURATION_MS) {
                // Decelerates towards the time, which keeps moving with the playback.
                final float remaining = 1 - (float) transitionElapsed / SEEK_TRANSITION_DURATION_MS;
                final int drawnRight = timeRight
                        - Math.round((timeRight - progress.transitionStartRight) * remaining * remaining);
                progress.drawnRight = drawnRight;
                progress.playedRect.right = drawnRight;
                seekbar.postInvalidateOnAnimation();
                return;
            }

            final int drawnRight = timeRight;
            progress.drawnRight = drawnRight;
            progress.playedRect.right = drawnRight;

            final boolean draws;
            if (isShortsPlayer) {
                // Also at the end, where a Short starts again.
                draws = now - progress.drawnTimeChanged < SHORTS_PAUSED_DELAY_MS;
                if (!draws) {
                    progress.scheduleShortsTimeCheck(seekbar);
                }
            } else {
                // Paused or ended: drawn again when the player plays again.
                draws = VideoState.getCurrent() == VideoState.PLAYING && drawnRight < bounds.right;
            }

            if (draws) {
                // Draw again when the playback reaches the next pixel. While the playback waits, such as right
                // after a seek, the time does not move, and the seekbar is drawn again after the same delay.
                final long nextPixelTime = progress.playedTime
                        + ((drawnRight - progress.playedRight + 1) * duration + width - 1) / width;
                final long delay = (long) Math.ceil((nextPixelTime - time) / VideoInformation.getPlaybackSpeed());
                seekbar.removeCallbacks(progress.invalidate);
                seekbar.postDelayed(progress.invalidate, Math.max(0, delay));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onSeekbarDraw failure", ex);
        }
    }

    /**
     * Injection point.
     *
     * @return The x of the thumb to draw. The thumb moves with the drawn played part while it is where the last
     *         progress update put it at the time of the played part, so not while it is dragged,
     *         after it is let go or after a seek moved it before the next progress update.
     */
    public static int getThumbX(View seekbar, int thumbX) {
        try {
            if (isEnabled()) {
                SeekbarProgress progress = seekbars.get(seekbar);
                if (progress != null) {
                    progress.drawnThumbX = progress.thumbAtPlayedTime && thumbX == progress.playedThumbX
                            && !((ProgressBar) seekbar).patch_isThumbDragged()
                            ? thumbX + progress.drawnRight - progress.playedRight
                            : thumbX;
                    return progress.drawnThumbX;
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getThumbX failure", ex);
        }
        return thumbX;
    }

    /**
     * Injection point. Called when the seekbar publishes the position of the thumb, which the pill with the seeked
     * seconds follows: on every progress update, before it is drawn, and on every draw.
     *
     * @return The x of the thumb to publish. During the transition of a seek it is the x of the last draw,
     *         so the pill does not jump to the new time ahead of the thumb.
     */
    public static int getPublishedThumbX(View seekbar, int thumbX) {
        try {
            if (isEnabled()) {
                SeekbarProgress progress = seekbars.get(seekbar);
                if (progress != null && !((ProgressBar) seekbar).patch_isThumbDragged()
                        && SystemClock.uptimeMillis() - progress.transitionStartTime < SEEK_TRANSITION_DURATION_MS) {
                    return progress.drawnThumbX;
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getPublishedThumbX failure", ex);
        }
        return thumbX;
    }
}
