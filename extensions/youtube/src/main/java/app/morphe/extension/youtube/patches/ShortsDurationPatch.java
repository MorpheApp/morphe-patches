/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7249
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.GuardedBy;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.misc.MediaTime;
import app.morphe.extension.shared.patches.ElementHostsPatch;
import app.morphe.extension.shared.requests.NetworkReconnect;
import app.morphe.extension.youtube.patches.utils.FeedVideoCardsPatch;
import app.morphe.extension.youtube.patches.utils.requests.VideoDetailsRequest;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Shows the duration of Shorts on their thumbnails, at the end of the row above the title,
 * where the thumbnails of videos show it.
 * <p>
 * Only some elements of Shorts include the duration. The duration of the other Shorts is fetched
 * once their card is shown for a moment, so nothing is fetched for the cards that are scrolled past.
 */
@SuppressWarnings("unused")
public final class ShortsDurationPatch {

    public static final boolean ENABLED = isPatchIncluded() && Settings.FEED_SHORTS_DURATION.get();

    /** The width of the badge, which is the same for every Short, as Shorts are at most 3 minutes long. */
    private static final String BADGE_WIDTH_TEXT = "0:00";

    private static final int BACKGROUND_COLOR = 0xA6000000;
    private static final int TEXT_COLOR = 0xFFFFFFFF;

    /** Time a card is shown before the duration of its Short is fetched. */
    private static final long FETCH_DELAY_MS = 300;
    /** Time before a failed fetch is tried again by a layout of the card. */
    private static final long FAILED_FETCH_RETRY_DELAY_MS = 3 * 60 * 1000;

    private static final int MAX_DURATIONS = 1000;

    /** Video id -> duration, such as "0:45". Oldest videos are removed first. */
    @GuardedBy("itself")
    private static final Map<String, String> durations = Utils.createSizeRestrictedMap(MAX_DURATIONS, true);

    /** Shorts that are being fetched. Used only on the main thread. */
    private static final Set<String> fetching = new HashSet<>();

    /** Video id -> uptime of its last failed fetch. Used only on the main thread. */
    private static final Map<String, Long> failedFetches = Utils.createSizeRestrictedMap(MAX_DURATIONS);

    /**
     * {@link FeedViewCountPatch.ThumbnailFrame#column()} -> hosts of the cards and their badges.
     * Used only on the main thread.
     */
    private static final Map<Integer, Map<View, DurationBadge>> columnBadges = new HashMap<>();

    private static final Handler handler = new Handler(Looper.getMainLooper());

    /** Fetches the durations that could not be fetched while the device was offline. */
    private static final Runnable RETRY_FAILED_FETCHES = () -> {
        try {
            failedFetches.clear();
            for (DurationBadge badge : getAllBadges()) {
                badge.requestFetch();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "retryFailedFetches failure", ex);
        }
    };

    private ShortsDurationPatch() {
    }

    @SuppressWarnings("SameReturnValue")
    private static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    private static List<DurationBadge> getAllBadges() {
        List<DurationBadge> badges = new ArrayList<>();
        for (Map<View, DurationBadge> hostBadges : columnBadges.values()) {
            badges.addAll(hostBadges.values());
        }
        return badges;
    }

    @Nullable
    private static String getDuration(String videoId) {
        synchronized (durations) {
            return durations.get(videoId);
        }
    }

    private static void putDuration(String videoId, String duration) {
        synchronized (durations) {
            durations.put(videoId, duration);
        }
    }

    /**
     * Called by {@link FeedVideoCardsPatch} when the element of a Short is parsed, only if {@link #ENABLED}.
     * Can be called on any thread.
     *
     * @param duration The duration the element includes, or null if it does not include it.
     */
    public static void onShortsElementLoaded(String videoId, @Nullable String duration) {
        if (duration != null) {
            putDuration(videoId, duration);
        }
    }

    private static Paint createTextPaint(View view, int badgeHeight) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(TEXT_COLOR);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        paint.setTextSize(FeedViewCountPatch.getBadgeTextSize(view, badgeHeight));
        return paint;
    }

    /**
     * @return The width of the badge on a card, which the other badges of the row leave free, or 0 if it's not shown.
     */
    public static int getBadgeWidth(View host, int height) {
        if (!ENABLED) {
            return 0;
        }
        final float density = host.getResources().getDisplayMetrics().density;
        return Math.round(createTextPaint(host, height).measureText(BADGE_WIDTH_TEXT)
                + 2 * FeedViewCountPatch.PADDING_DP * density);
    }

    /**
     * Called by {@link FeedVideoCardsPatch} on the main thread after a card is laid out.
     *
     * @param host    The card of a Short, or the root host that draws a row of Shorts.
     * @param videoId The Short of the card, or null if the card does not show a Short.
     * @param frame   Where the badge is on the card, or null if the card does not show a Short.
     */
    public static void onCardLaidOut(ViewGroup host, @Nullable String videoId,
                                     @Nullable FeedViewCountPatch.ThumbnailFrame frame) {
        if (!ENABLED) {
            return;
        }
        try {
            Map<View, DurationBadge> badges = columnBadges.computeIfAbsent(
                    frame == null ? 0 : frame.column(), key -> new WeakHashMap<>());
            DurationBadge badge = badges.get(host);
            if (videoId == null || frame == null || frame.duration() == null
                    || FeedVideoCardsPatch.isLiveVideo(videoId)
                    // The card shows the duration itself.
                    || FeedVideoCardsPatch.hasDuration(host)) {
                if (badge != null) {
                    badge.detach(host);
                    badges.remove(host);
                }
                return;
            }
            if (badge == null) {
                badge = new DurationBadge(host);
                badges.put(host, badge);
            }
            badge.bind(host, videoId, frame.duration());
        } catch (Exception ex) {
            Logger.printException(() -> "onCardLaidOut failure", ex);
        }
    }

    private static void fetch(String videoId) {
        try {
            if (!fetching.add(videoId)) {
                return;
            }
            // The callback is called once for a single video.
            VideoDetailsRequest.fetch(List.of(videoId), () -> false,
                    isComplete -> Utils.runOnMainThread(() -> onFetchCompleted(videoId)));
        } catch (Exception ex) {
            Logger.printException(() -> "fetch failure", ex);
        }
    }

    private static void onFetchCompleted(String videoId) {
        try {
            fetching.remove(videoId);
            VideoDetailsRequest.VideoDetails details = VideoDetailsRequest.get(videoId);
            if (details == null || details.lengthSeconds <= 0) {
                failedFetches.put(videoId, SystemClock.uptimeMillis());
                NetworkReconnect.runWhenOnline(RETRY_FAILED_FETCHES);
                return;
            }
            putDuration(videoId, MediaTime.format(details.lengthSeconds * 1000));
            for (DurationBadge badge : getAllBadges()) {
                badge.onDurationFetched(videoId);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onFetchCompleted failure", ex);
        }
    }

    /**
     * Dark rounded badge with the duration, drawn on the overlay of the card.
     */
    private static final class DurationBadge extends FeedVideoCardsPatch.FadeInBadge
            implements View.OnAttachStateChangeListener {
        private final Paint backgroundPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path backgroundPath = new Path();
        private final float[] radii = new float[8];
        private final RectF rect = new RectF();
        private final GlassThumbnailBadgesPatch.Glass glass = new GlassThumbnailBadgesPatch.Glass();
        private final WeakReference<View> hostRef;
        private Paint textPaint = new Paint();
        private String videoId = "";
        /** Null until the duration is known. Nothing is drawn until then. */
        @Nullable
        private String duration;
        @Nullable
        private Runnable pendingFetch;
        /**
         * False after the card was detached, such as when a list reuses it for another video.
         * Nothing is drawn until the card is checked again.
         */
        private boolean confirmed;
        private int alpha = 255;

        DurationBadge(View host) {
            hostRef = new WeakReference<>(host);
            host.addOnAttachStateChangeListener(this);
            backgroundPaint.setColor(BACKGROUND_COLOR);
            host.getOverlay().add(this);
        }

        void bind(View host, String newVideoId, Rect bounds) {
            boolean changed = !confirmed || !bounds.equals(getBounds());
            confirmed = true;
            if (!newVideoId.equals(videoId)) {
                videoId = newVideoId;
                duration = null;
                cancelPendingFetch();
                endFadeIn();
                changed = true;
            }
            if (duration == null) {
                duration = getDuration(newVideoId);
                changed |= duration != null;
            }
            textPaint = createTextPaint(host, bounds.height());
            setBounds(bounds);
            if (changed) {
                invalidateSelf();
            }
            requestFetch();
        }

        /**
         * Fetches the duration if it's not known, once the card is shown for a moment.
         */
        void requestFetch() {
            if (duration != null || !confirmed || pendingFetch != null) {
                return;
            }
            Long failedTime = failedFetches.get(videoId);
            if (failedTime != null && SystemClock.uptimeMillis() - failedTime < FAILED_FETCH_RETRY_DELAY_MS) {
                return;
            }
            pendingFetch = () -> {
                pendingFetch = null;
                fetch(videoId);
            };
            handler.postDelayed(pendingFetch, FETCH_DELAY_MS);
        }

        /**
         * Called when the card is detached or shows another Short.
         */
        private void cancelPendingFetch() {
            if (pendingFetch != null) {
                handler.removeCallbacks(pendingFetch);
                pendingFetch = null;
            }
        }

        void onDurationFetched(String fetchedVideoId) {
            if (confirmed && duration == null && fetchedVideoId.equals(videoId)) {
                duration = getDuration(fetchedVideoId);
                startFadeIn();
            }
        }

        void detach(View host) {
            host.removeOnAttachStateChangeListener(this);
            cancelPendingFetch();
            endFadeIn();
            host.getOverlay().remove(this);
        }

        @Override
        public void onViewAttachedToWindow(@NonNull View view) {
            try {
                // A card that shows the same Short may not be laid out again.
                if (view instanceof ViewGroup host && ElementHostsPatch.isElementHost(host)) {
                    FeedVideoCardsPatch.requestUpdate(host);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onViewAttachedToWindow failure", ex);
            }
        }

        @Override
        public void onViewDetachedFromWindow(@NonNull View view) {
            confirmed = false;
            cancelPendingFetch();
            endFadeIn();
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            if (duration == null || !confirmed || GlassThumbnailBadgesPatch.isDrawingCopy()) {
                return;
            }
            Rect bounds = getBounds();
            backgroundPaint.setAlpha(Color.alpha(BACKGROUND_COLOR) * alpha / 255);
            textPaint.setAlpha(alpha);

            Arrays.fill(radii, GlassThumbnailBadgesPatch.getCornerRadius(bounds.height()));
            rect.set(bounds);
            View host = hostRef.get();
            if (host == null || !glass.draw(canvas, host, rect, radii, 0, 0, alpha)) {
                GlassThumbnailBadgesPatch.roundWithoutGlass(radii, rect.height());
                backgroundPath.reset();
                backgroundPath.addRoundRect(rect, radii, Path.Direction.CW);
                canvas.drawPath(backgroundPath, backgroundPaint);
            }

            Paint.FontMetrics metrics = textPaint.getFontMetrics();
            final float baseline = bounds.exactCenterY() - (metrics.ascent + metrics.descent) / 2;
            canvas.drawText(duration, bounds.exactCenterX(), baseline, textPaint);
        }

        @Override
        public void setAlpha(int alpha) {
            this.alpha = alpha;
            invalidateSelf();
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
        }

        @Deprecated
        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
