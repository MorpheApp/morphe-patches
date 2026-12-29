/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7249
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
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
    /**
     * Failed fetches in a row before nothing is fetched for {@link #FAILED_FETCH_RETRY_DELAY_MS},
     * such as while the server limits the requests. A single Short can fail, such as an age restricted one.
     */
    private static final int MAX_FAILED_FETCHES_IN_A_ROW = 5;

    private static final int MAX_DURATIONS = 1000;

    /**
     * Video id -> duration, such as "0:45", of the Shorts whose element includes it. Oldest videos are removed first.
     * The fetched durations are kept by {@link VideoDetailsRequest}.
     */
    @GuardedBy("itself")
    private static final Map<String, String> durations = Utils.createSizeRestrictedMap(MAX_DURATIONS, true);

    /** Shorts that are being fetched. Used only on the main thread. */
    private static final Set<String> fetching = new HashSet<>();

    /** Video id -> uptime of its last failed fetch. Used only on the main thread. */
    private static final Map<String, Long> failedFetches = Utils.createSizeRestrictedMap(MAX_DURATIONS);
    /** Used only on the main thread. */
    private static int failedFetchesInARow;
    /** Uptime until nothing is fetched, see {@link #MAX_FAILED_FETCHES_IN_A_ROW}. Used only on the main thread. */
    private static long fetchesPausedUntil;

    /**
     * {@link FeedViewCountPatch.ThumbnailFrame#column()} -> hosts of the cards and their badges.
     * Used only on the main thread.
     */
    private static final Map<Integer, Map<View, DurationBadge>> columnBadges = new HashMap<>();

    private static final Handler handler = new Handler(Looper.getMainLooper());

    /** Fetches the durations that could not be fetched while the device was offline. */
    private static final Runnable RETRY_FAILED_FETCHES = () -> {
        failedFetches.clear();
        failedFetchesInARow = 0;
        fetchesPausedUntil = 0;
        for (DurationBadge badge : getAllBadges()) {
            badge.requestFetch();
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

    /**
     * @return The duration of the Short, or null if it is not known yet.
     */
    @Nullable
    private static String getDuration(String videoId) {
        synchronized (durations) {
            String duration = durations.get(videoId);
            if (duration != null) {
                return duration;
            }
        }
        VideoDetailsRequest.VideoDetails details = VideoDetailsRequest.get(videoId);
        // An upcoming Short has no length.
        return details == null || details.lengthSeconds <= 0
                ? null
                : MediaTime.format(details.lengthSeconds * 1000);
    }

    /**
     * Called by {@link FeedVideoCardsPatch} when the element of a Short is parsed, only if {@link #ENABLED}.
     * Can be called on any thread.
     *
     * @param duration The duration the element includes, or null if it does not include it.
     */
    public static void onShortsElementLoaded(String videoId, @Nullable String duration) {
        if (duration != null) {
            synchronized (durations) {
                durations.put(videoId, duration);
            }
        }
    }

    private static Paint createTextPaint() {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(TEXT_COLOR);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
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
        Paint paint = createTextPaint();
        paint.setTextSize(FeedViewCountPatch.getBadgeTextSize(host, height));
        return Math.round(paint.measureText(BADGE_WIDTH_TEXT) + 2 * FeedViewCountPatch.PADDING_DP * density);
    }

    /**
     * Called by {@link FeedVideoCardsPatch} on the main thread after a card is laid out.
     *
     * @param host    The card of a Short, or the root host that draws a row of Shorts.
     * @param videoId The Short of the card, or null if the card does not show a Short.
     * @param frame   Where the badge is on the card, or null if the card does not show a Short.
     *                If it is estimated, the badge is not placed yet, but the duration of another Short
     *                that the card showed before is removed.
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
            if (frame != null && frame.estimated() && (badge == null || badge.videoId.equals(videoId))) {
                // The badge is placed once the title of the Short is drawn.
                return;
            }
            if (videoId == null || frame == null || frame.duration() == null
                    // Shows the duration of another Short.
                    || frame.estimated()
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
        fetching.remove(videoId);
        String duration = getDuration(videoId);
        if (duration == null) {
            final long now = SystemClock.uptimeMillis();
            failedFetches.put(videoId, now);
            if (++failedFetchesInARow >= MAX_FAILED_FETCHES_IN_A_ROW) {
                Logger.printDebug(() -> "Too many failed fetches, pausing");
                failedFetchesInARow = 0;
                fetchesPausedUntil = now + FAILED_FETCH_RETRY_DELAY_MS;
            }
            NetworkReconnect.runWhenOnline(RETRY_FAILED_FETCHES);
            return;
        }
        failedFetchesInARow = 0;
        for (DurationBadge badge : getAllBadges()) {
            badge.onDurationFetched(videoId, duration);
        }
    }

    /**
     * Dark rounded badge with the duration, drawn on the overlay of the card.
     */
    private static final class DurationBadge extends FeedVideoCardsPatch.FadeInBadge
            implements View.OnAttachStateChangeListener {
        private final Paint backgroundPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = createTextPaint();
        private final float[] radii = new float[8];
        private final RectF rect = new RectF();
        private final GlassThumbnailBadgesPatch.Glass glass = new GlassThumbnailBadgesPatch.Glass();
        private final WeakReference<View> hostRef;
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
            textPaint.setTextSize(FeedViewCountPatch.getBadgeTextSize(host, bounds.height()));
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
            if (duration != null || !confirmed || pendingFetch != null || fetching.contains(videoId)) {
                return;
            }
            final long now = SystemClock.uptimeMillis();
            Long failedTime = failedFetches.get(videoId);
            if (now < fetchesPausedUntil
                    || (failedTime != null && now - failedTime < FAILED_FETCH_RETRY_DELAY_MS)) {
                return;
            }
            pendingFetch = () -> {
                pendingFetch = null;
                View host = hostRef.get();
                // Not while the app is in the background. The next layout of the card requests it again.
                if (host != null && host.isShown()) {
                    fetch(videoId);
                }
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

        void onDurationFetched(String fetchedVideoId, String fetchedDuration) {
            if (confirmed && duration == null && fetchedVideoId.equals(videoId)) {
                duration = fetchedDuration;
                startFadeIn();
            }
        }

        void detach(View host) {
            host.removeOnAttachStateChangeListener(this);
            cancelPendingFetch();
            endFadeIn();
            host.getOverlay().remove(this);
            glass.onBadgeRemoved();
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
            if (GlassThumbnailBadgesPatch.isDrawingCopy()) {
                return;
            }
            if (duration == null || !confirmed) {
                glass.onBadgeRemoved();
                return;
            }
            Rect bounds = getBounds();
            backgroundPaint.setAlpha(Color.alpha(BACKGROUND_COLOR) * alpha / 255);
            textPaint.setAlpha(alpha);

            Arrays.fill(radii, GlassThumbnailBadgesPatch.getCornerRadius(bounds.height()));
            rect.set(bounds);
            View host = hostRef.get();
            if (host == null || !glass.draw(canvas, host, rect, radii, 0, 0, alpha)) {
                final float radius = rect.height() / 2;
                canvas.drawRoundRect(rect, radius, radius, backgroundPaint);
            }

            final float baseline = bounds.exactCenterY() - (textPaint.ascent() + textPaint.descent()) / 2;
            canvas.drawText(duration, bounds.exactCenterX(), baseline, textPaint);
        }
    }
}
