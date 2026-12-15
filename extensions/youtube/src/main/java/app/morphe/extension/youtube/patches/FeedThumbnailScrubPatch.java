/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6213
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.support.v7.widget.RecyclerView;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewParent;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.ScrollView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.StringRef;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.ElementHostsPatch;
import app.morphe.extension.youtube.patches.FeedThumbnailStoryboard.Chapter;
import app.morphe.extension.youtube.patches.FeedThumbnailStoryboard.FrameLocation;
import app.morphe.extension.youtube.patches.FeedThumbnailStoryboard.SpecResult;
import app.morphe.extension.youtube.patches.FeedThumbnailStoryboard.StoryboardLevel;
import app.morphe.extension.youtube.patches.utils.FeedVideoCardsPatch;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;

/**
 * In-place storyboard scrubbing on feed video thumbnails.
 * <p>
 * Coordinated by {@link FeedVideoActionsPatch#onComponentHostTouch} so thumbnail badges,
 * 500 ms long-press menus, vertical feed scrolling, and horizontal carousels never conflict.
 */
@SuppressWarnings("unused")
public final class FeedThumbnailScrubPatch {

    public static final boolean ENABLED = isPatchIncluded() && Settings.FEED_THUMBNAIL_SCRUB.get();

    private static final int MIN_THUMBNAIL_WIDTH_DP = 120;
    private static final int MIN_THUMBNAIL_HEIGHT_DP = 68;
    private static final int DURATION_BOTTOM_MARGIN_DP = 8;
    private static final int TRACK_HORIZONTAL_MARGIN_DP = 14;
    private static final int TRACK_BOTTOM_MARGIN_DP = 12;
    private static final float TRACK_HEIGHT_DP = 3.5f;
    private static final float TRACK_ACTIVE_CHAPTER_HEIGHT_DP = 5.2f;
    private static final float CHAPTER_GAP_INSET_DP = 2.8f;
    private static final float THUMB_RADIUS_DP = 5.5f;
    private static final float THUMB_RING_STROKE_DP = 1.6f;

    private static final int PILL_TOP_MARGIN_DP = 10;
    private static final int PILL_HEIGHT_DP = 28;
    private static final int PILL_HORIZONTAL_PADDING_DP = 11;
    private static final int PILL_SIDE_MARGIN_DP = 10;
    private static final int PILL_TRACK_MIN_GAP_DP = 10;
    private static final int PILL_MIN_CHAPTER_WIDTH_DP = 52;
    private static final int PILL_ICON_SIZE_DP = 10;
    private static final int PILL_ICON_GAP_DP = 6;
    private static final float PILL_TEXT_SP = 12.5f;
    private static final float MAX_PILL_FONT_SCALE = 1.2f;
    private static final int TOP_SCRIM_HEIGHT_DP = 44;
    private static final int BOTTOM_SCRIM_HEIGHT_DP = 38;
    private static final int INSET_CORNER_RADIUS_DP = 12;
    private static final int SIDE_CORNER_RADIUS_DP = 8;
    private static final int CLIPPED_IMAGE_WIDTH_TOLERANCE_DP = 8;

    private static final long MAXIMIZE_SEEK_RETRY_FIRST_DELAY_MS = 350L;
    private static final long MAXIMIZE_SEEK_RETRY_SECOND_DELAY_MS = 850L;
    private static final long MAXIMIZE_SEEK_DRIFT_TOLERANCE_MS = 3_000L;

    private static final int TOP_SCRIM_START_COLOR = 0x99000000;
    private static final int BOTTOM_SCRIM_END_COLOR = 0xB3000000;
    private static final int PILL_BG_COLOR = 0xD90F0F0F;
    private static final int PILL_BORDER_COLOR = 0x38FFFFFF;
    private static final int PRIMARY_TEXT_COLOR = 0xFFFFFFFF;
    private static final int SECONDARY_TEXT_COLOR = 0xB8FFFFFF;
    private static final int CHAPTER_TEXT_COLOR = 0xF2FFFFFF;
    private static final int TRACK_BG_COLOR = 0x59FFFFFF;
    private static final int PROGRESS_RED_COLOR = 0xFFFF0033;
    private static final int CANCELLED_PROGRESS_COLOR = 0x8CFFFFFF;
    private static final int CANCEL_VEIL_COLOR = 0x80000000;

    private static final String YOUTUBE_SEEK_UNDO_STRING_KEY = "seek_undo_edu_text";
    private static final StringRef FALLBACK_RELEASE_TO_CANCEL =
            StringRef.sfc("morphe_feed_thumbnail_scrub_release_to_cancel");

    private static final AtomicInteger activeSessionId = new AtomicInteger();

    private static final ExecutorService decodeExecutor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "morphe-scrub-decode");
        thread.setDaemon(true);
        return thread;
    });
    private static final AtomicReference<DecodeRequest> pendingDecodeRequest = new AtomicReference<>();
    private static final AtomicBoolean decodeWorkerRunning = new AtomicBoolean();

    // Used only on decodeExecutor (2-slot MRU avoids re-creating decoders across sheet boundaries).
    @Nullable
    private static String cachedDecoderUrlA;
    @Nullable
    private static BitmapRegionDecoder cachedDecoderA;
    @Nullable
    private static String cachedDecoderUrlB;
    @Nullable
    private static BitmapRegionDecoder cachedDecoderB;
    private static boolean replaceDecoderA = true;

    // Active / prepared gesture state (main thread only).
    private static WeakReference<ViewGroup> rootHostRef = new WeakReference<>(null);
    private static WeakReference<ViewGroup> cardHostRef = new WeakReference<>(null);
    @Nullable
    private static String activeVideoId;
    private static final Rect activeThumbnailRect = new Rect();
    private static float activeDownY;
    private static int activeCornerRadiusPx;
    private static int activeDurationSeconds;
    private static int activeSelectedSeconds;
    private static float activeFraction;
    private static boolean activeInCancelZone;
    private static boolean activeScrubbing;
    @Nullable
    private static StoryboardLevel activeLevel;
    private static List<Chapter> activeChapters = List.of();
    private static int activeChapterIndex = -1;
    private static int lastRequestedFrameIndex = -1;
    @Nullable
    private static String lastRequestedSheetUrl;
    @Nullable
    private static ScrubOverlayDrawable activeOverlay;
    @Nullable
    private static Bitmap displayedBitmap;

    private static final View.OnAttachStateChangeListener rootDetachListener =
            new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(@NonNull View view) {
                }

                @Override
                public void onViewDetachedFromWindow(@NonNull View view) {
                    if (view == rootHostRef.get()) {
                        FeedVideoActionsPatch.onScrubHostInvalidated();
                    }
                }
            };

    private record DecodeRequest(int sessionId, FrameLocation location, byte[] sheetBytes) {
    }

    private record ResolvedThumbnail(Rect rectInRoot, int durationSeconds, int cornerRadiusPx) {
    }

    private FeedThumbnailScrubPatch() {
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Checks whether {@code rootHost} at {@code (downX, downY)} is an eligible video thumbnail
     * and records its bounds for potential scrubbing after the hold delay.
     * Must be called on the main thread.
     */
    static boolean prepareTouchDown(ViewGroup rootHost, float downX, float downY, float downRawX) {
        cleanup();
        if (!ENABLED || !rootHost.isAttachedToWindow() || FeedVideoCardsPatch.isInDialog(rootHost)) {
            return false;
        }
        final int edgePx = dp(rootHost, FeedThumbnailStoryboard.SCREEN_EDGE_EXCLUSION_DP);
        final int screenWidth = rootHost.getResources().getDisplayMetrics().widthPixels;
        if (downRawX < edgePx || downRawX > screenWidth - edgePx) {
            return false;
        }
        if (isInHorizontalShelf(rootHost)) {
            return false;
        }

        ViewGroup innerCard = FeedVideoCardsPatch.findInnerCardAt(rootHost, downX, downY);
        ViewGroup cardHost = innerCard != null ? innerCard : rootHost;
        String inlineVideoId = findInlinePlayingVideoId(cardHost);
        if (FeedVideoCardsPatch.hasHorizontalList(cardHost)
                || (inlineVideoId == null && FeedVideoCardsPatch.isPlaylistCard(cardHost))
                || FeedVideoCardsPatch.isLiveCard(cardHost)
                || FeedVideoCardsPatch.isShortsCard(cardHost)) {
            return false;
        }

        String videoId = inlineVideoId != null ? inlineVideoId : resolveCardVideoId(cardHost);
        if (videoId == null
                || FeedVideoCardsPatch.isLiveVideo(videoId)
                || FeedVideoCardsPatch.isShortVideo(videoId)) {
            return false;
        }

        ResolvedThumbnail resolved = resolveThumbnail(rootHost, cardHost, videoId);
        if (resolved == null) {
            return false;
        }
        Rect thumb = resolved.rectInRoot();
        if (thumb.width() < dp(rootHost, MIN_THUMBNAIL_WIDTH_DP)
                || thumb.height() < dp(rootHost, MIN_THUMBNAIL_HEIGHT_DP)
                || !thumb.contains(Math.round(downX), Math.round(downY))) {
            return false;
        }

        rootHostRef = new WeakReference<>(rootHost);
        cardHostRef = new WeakReference<>(cardHost);
        activeVideoId = videoId;
        activeThumbnailRect.set(thumb);
        activeDownY = downY;
        activeCornerRadiusPx = resolved.cornerRadiusPx();
        activeDurationSeconds = resolved.durationSeconds();
        rootHost.addOnAttachStateChangeListener(rootDetachListener);
        return true;
    }

    static boolean canArmPreparedHost(ViewGroup rootHost) {
        ViewGroup cardHost = cardHostRef.get();
        return rootHostRef.get() == rootHost
                && cardHost != null
                && rootHost.isAttachedToWindow()
                && activeVideoId != null
                && (!FeedVideoCardsPatch.isPlaylistCard(cardHost) || findInlinePlayingVideoId(cardHost) != null)
                && !FeedVideoCardsPatch.isLiveCard(cardHost);
    }

    /**
     * Shows the preview once the thumbnail is held, before the finger is dragged sideways.
     */
    static void startScrubbing(float touchX, float touchY) {
        ViewGroup rootHost = rootHostRef.get();
        String videoId = activeVideoId;
        if (rootHost == null || videoId == null) {
            return;
        }
        final int sessionId = activeSessionId.incrementAndGet();
        activeScrubbing = true;
        activeInCancelZone = false;
        activeLevel = null;
        activeChapters = List.of();
        activeChapterIndex = -1;
        lastRequestedFrameIndex = -1;
        lastRequestedSheetUrl = null;
        displayedBitmap = null;

        ScrubOverlayDrawable overlay = new ScrubOverlayDrawable(rootHost, activeThumbnailRect,
                activeCornerRadiusPx, Settings.FEED_THUMBNAIL_SCRUB_OPEN_ON_RELEASE.get());
        activeOverlay = overlay;
        rootHost.getOverlay().add(overlay);
        rootHost.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);

        applyTouchPosition(rootHost, sessionId, touchX, touchY);

        final long nowMs = System.currentTimeMillis();
        SpecResult cached = FeedThumbnailStoryboard.getCachedSpec(videoId, nowMs);
        if (cached != null) {
            onSpecReady(sessionId, cached);
        } else {
            overlay.setLoading(true);
            requestSpecAsync(sessionId, videoId);
        }
    }

    static void updateScrubbing(float touchX, float touchY) {
        ViewGroup rootHost = rootHostRef.get();
        if (!activeScrubbing || rootHost == null || activeOverlay == null) {
            return;
        }
        applyTouchPosition(rootHost, activeSessionId.get(), touchX, touchY);
    }

    static void finishScrubbing(float touchX, float touchY) {
        ViewGroup rootHost = rootHostRef.get();
        if (activeScrubbing && rootHost != null) {
            applyTouchPosition(rootHost, activeSessionId.get(), touchX, touchY);
        }
        final boolean open = Settings.FEED_THUMBNAIL_SCRUB_OPEN_ON_RELEASE.get()
                && activeScrubbing && !activeInCancelZone;
        String videoId = activeVideoId;
        final int selectedSec = activeSelectedSeconds;
        final int durationSec = activeDurationSeconds;

        cleanup();

        if (open && videoId != null) {
            openAtTimestamp(videoId, selectedSec, durationSec);
        }
    }

    /**
     * Ends the scrub if Litho reused its host for another video.
     *
     * @param videoId The video of the host, or null if not known.
     */
    static void onCardRebound(ViewGroup rootHost, @Nullable String videoId) {
        if (rootHostRef.get() != rootHost || activeVideoId == null) {
            return;
        }
        if (FeedVideoCardsPatch.isPlaylistCard(rootHost)) {
            // A card that plays in the feed hides its duration, so it looks like a mix or a playlist too.
            if (!activeVideoId.equals(FeedVideoCardsPatch.findVideoIdByDescription(rootHost, true))) {
                FeedVideoActionsPatch.onScrubHostInvalidated();
            }
            return;
        }
        String shownVideoId = videoId != null
                ? videoId
                : FeedVideoCardsPatch.findVideoIdByDescription(rootHost, false);
        if (shownVideoId != null && !activeVideoId.equals(shownVideoId)) {
            FeedVideoActionsPatch.onScrubHostInvalidated();
        }
    }

    static void cleanup() {
        activeSessionId.incrementAndGet();
        pendingDecodeRequest.set(null);
        ViewGroup rootHost = rootHostRef.get();
        if (rootHost != null) {
            if (activeOverlay != null) {
                rootHost.getOverlay().remove(activeOverlay);
            }
            rootHost.removeOnAttachStateChangeListener(rootDetachListener);
        }
        activeOverlay = null;
        displayedBitmap = null;
        activeLevel = null;
        activeChapters = List.of();
        activeChapterIndex = -1;
        activeVideoId = null;
        activeScrubbing = false;
        activeInCancelZone = false;
        activeDurationSeconds = 0;
        activeSelectedSeconds = 0;
        activeFraction = 0f;
        activeDownY = 0f;
        lastRequestedFrameIndex = -1;
        lastRequestedSheetUrl = null;
        rootHostRef = new WeakReference<>(null);
        cardHostRef = new WeakReference<>(null);
    }

    private static void applyTouchPosition(ViewGroup rootHost, int sessionId, float touchX, float touchY) {
        ScrubOverlayDrawable overlay = activeOverlay;
        if (overlay == null) {
            return;
        }
        final int cancelAbovePx = dp(rootHost, FeedThumbnailStoryboard.CANCEL_ABOVE_THUMBNAIL_DP);
        final int cancelBelowPx = dp(rootHost, FeedThumbnailStoryboard.CANCEL_BELOW_THUMBNAIL_DP);
        final int minUpwardTravelPx = dp(rootHost, FeedThumbnailStoryboard.CANCEL_MIN_UPWARD_TRAVEL_DP);
        final int minDownwardTravelPx = dp(rootHost, FeedThumbnailStoryboard.CANCEL_MIN_DOWNWARD_TRAVEL_DP);
        final int hysteresisPx = dp(rootHost, FeedThumbnailStoryboard.CANCEL_HYSTERESIS_DP);
        // If releasing does not open the video, then there is nothing to cancel.
        final boolean cancelNow = Settings.FEED_THUMBNAIL_SCRUB_OPEN_ON_RELEASE.get()
                && FeedThumbnailStoryboard.isInVerticalCancelZone(
                        touchY,
                        activeDownY,
                        activeThumbnailRect.top,
                        activeThumbnailRect.bottom,
                        cancelAbovePx,
                        cancelBelowPx,
                        minUpwardTravelPx,
                        minDownwardTravelPx,
                        activeInCancelZone,
                        hysteresisPx
                );
        if (cancelNow != activeInCancelZone) {
            activeInCancelZone = cancelNow;
            rootHost.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }

        if (!cancelNow) {
            final int trackMarginPx = dp(rootHost, TRACK_HORIZONTAL_MARGIN_DP);
            final float trackLeft = activeThumbnailRect.left + trackMarginPx;
            final float trackRight = activeThumbnailRect.right - trackMarginPx;
            activeFraction = FeedThumbnailStoryboard.computeScrubFraction(touchX, trackLeft, trackRight);
            if (activeDurationSeconds > 0) {
                activeSelectedSeconds = Math.round(activeFraction * activeDurationSeconds);
            }
            final int newChapterIndex = FeedThumbnailStoryboard.findChapterIndex(activeChapters, activeSelectedSeconds);
            if (newChapterIndex != activeChapterIndex) {
                if (activeChapterIndex >= 0 && newChapterIndex >= 0) {
                    rootHost.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                }
                activeChapterIndex = newChapterIndex;
            }
        }

        overlay.updateProgress(
                activeFraction,
                activeSelectedSeconds,
                activeDurationSeconds,
                activeChapterIndex,
                activeInCancelZone
        );

        if (!cancelNow) {
            requestSelectedFrame(sessionId);
        }
    }

    /**
     * Shows the storyboard frame of the selected time, once the storyboard is known.
     */
    private static void requestSelectedFrame(int sessionId) {
        StoryboardLevel level = activeLevel;
        if (level == null) {
            return;
        }
        final long totalDurationMs = activeDurationSeconds * 1000L;
        final long targetTimeMs = totalDurationMs > 0
                ? Math.round(activeFraction * totalDurationMs)
                : Math.round(activeFraction * Math.max(1, level.frameCount() - 1) * Math.max(1, level.intervalMs()));
        requestFrameAtTime(sessionId, level, targetTimeMs, totalDurationMs);
    }

    private static void requestSpecAsync(int sessionId, String videoId) {
        final long nowMs = System.currentTimeMillis();
        if (!FeedThumbnailStoryboard.beginSpecFetch(videoId, nowMs)) {
            // A fetch of an earlier scrub of the same video gives its result to this scrub when it ends.
            // Otherwise, the spec failed recently and is not fetched again yet.
            if (activeOverlay != null && !FeedThumbnailStoryboard.isSpecFetchInFlight(videoId)) {
                activeOverlay.setLoading(false);
            }
            return;
        }
        Utils.runOnBackgroundThread(() -> {
            SpecResult fetched = null;
            try {
                fetched = FeedThumbnailStoryboard.fetchSpecNetwork(videoId, System.currentTimeMillis());
            } catch (SocketTimeoutException ex) {
                Logger.printInfo(() -> "Storyboard spec timeout for " + videoId, ex);
            } catch (IOException ex) {
                Logger.printInfo(() -> "Storyboard spec network error for " + videoId, ex);
            } catch (Exception ex) {
                Logger.printException(() -> "fetchSpecNetwork failure for " + videoId, ex);
            } finally {
                FeedThumbnailStoryboard.finishSpecFetch(videoId, fetched, System.currentTimeMillis());
            }
            SpecResult result = fetched;
            Utils.runOnMainThread(() -> {
                if (sessionId != activeSessionId.get()) {
                    if (activeScrubbing && videoId.equals(activeVideoId) && result != null) {
                        onSpecReady(activeSessionId.get(), result);
                    }
                    return;
                }
                if (result != null) {
                    onSpecReady(sessionId, result);
                } else if (activeOverlay != null) {
                    activeOverlay.setLoading(false);
                }
            });
        });
    }

    private static void onSpecReady(int sessionId, SpecResult specResult) {
        if (sessionId != activeSessionId.get() || !activeScrubbing) {
            return;
        }
        if (specResult.durationSeconds() > 0) {
            activeDurationSeconds = specResult.durationSeconds();
            activeSelectedSeconds = Math.round(activeFraction * activeDurationSeconds);
        }
        activeLevel = specResult.level();
        activeChapters = specResult.chapters();
        activeChapterIndex = FeedThumbnailStoryboard.findChapterIndex(activeChapters, activeSelectedSeconds);
        ScrubOverlayDrawable overlay = activeOverlay;
        if (overlay != null) {
            overlay.setChapters(activeChapters);
            overlay.updateProgress(
                    activeFraction,
                    activeSelectedSeconds,
                    activeDurationSeconds,
                    activeChapterIndex,
                    activeInCancelZone
            );
            if (!specResult.hasStoryboard()) {
                overlay.setLoading(false);
                return;
            }
        }
        requestSelectedFrame(sessionId);
    }

    private static void requestFrameAtTime(int sessionId, StoryboardLevel level, long timeMs, long totalDurationMs) {
        FrameLocation location = level.frameAt(timeMs, totalDurationMs);
        if (location.frameIndex() == lastRequestedFrameIndex
                && location.sheetUrl().equals(lastRequestedSheetUrl)) {
            return;
        }
        byte[] cachedSheet = FeedThumbnailStoryboard.getCachedSheet(location.sheetUrl());
        if (cachedSheet != null) {
            lastRequestedFrameIndex = location.frameIndex();
            lastRequestedSheetUrl = location.sheetUrl();
            enqueueDecode(new DecodeRequest(sessionId, location, cachedSheet));
            prefetchAdjacentSheetIfNeeded(level, location.frameIndex());
            return;
        }

        if (activeOverlay != null && displayedBitmap == null) {
            activeOverlay.setLoading(true);
        }
        prefetchAdjacentSheetIfNeeded(level, location.frameIndex());
        String sheetUrl = location.sheetUrl();
        String videoId = activeVideoId;
        final long nowMs = System.currentTimeMillis();
        if (!FeedThumbnailStoryboard.beginSheetFetch(sheetUrl, nowMs)) {
            if (activeOverlay != null && displayedBitmap == null
                    && !FeedThumbnailStoryboard.isSheetFetchInFlight(sheetUrl)
                    && FeedThumbnailStoryboard.getCachedSheet(sheetUrl) == null) {
                activeOverlay.setLoading(false);
            }
            return;
        }
        Utils.runOnBackgroundThread(() -> {
            byte[] downloaded = null;
            try {
                downloaded = FeedThumbnailStoryboard.fetchSheetNetwork(sheetUrl);
            } catch (SocketTimeoutException ex) {
                Logger.printInfo(() -> "Storyboard sheet timeout", ex);
            } catch (IOException ex) {
                Logger.printInfo(() -> "Storyboard sheet network error", ex);
            } catch (Exception ex) {
                Logger.printException(() -> "fetchSheetNetwork failure", ex);
            } finally {
                FeedThumbnailStoryboard.finishSheetFetch(sheetUrl, downloaded, System.currentTimeMillis());
            }
            final boolean ok = downloaded != null;
            Utils.runOnMainThread(() -> {
                if (!activeScrubbing || (sessionId != activeSessionId.get() && (videoId == null || !videoId.equals(activeVideoId)))) {
                    return;
                }
                if (ok) {
                    requestSelectedFrame(activeSessionId.get());
                } else if (activeOverlay != null) {
                    activeOverlay.setLoading(false);
                }
            });
        });
    }

    private static void prefetchAdjacentSheetIfNeeded(StoryboardLevel level, int frameIndex) {
        final int neighborIndex = level.adjacentPrefetchSheetIndex(frameIndex);
        if (neighborIndex < 0) {
            return;
        }
        String neighborUrl = level.buildSheetUrl(neighborIndex);
        if (FeedThumbnailStoryboard.getCachedSheet(neighborUrl) != null) {
            return;
        }
        final long nowMs = System.currentTimeMillis();
        if (!FeedThumbnailStoryboard.beginSheetFetch(neighborUrl, nowMs)) {
            return;
        }
        Utils.runOnBackgroundThread(() -> {
            byte[] downloaded = null;
            try {
                downloaded = FeedThumbnailStoryboard.fetchSheetNetwork(neighborUrl);
            } catch (IOException ex) {
                Logger.printDebug(() -> "Storyboard neighbor sheet prefetch skipped: " + ex.getMessage());
            } catch (Exception ex) {
                Logger.printException(() -> "prefetchAdjacentSheetIfNeeded failure", ex);
            } finally {
                FeedThumbnailStoryboard.finishSheetFetch(neighborUrl, downloaded, System.currentTimeMillis());
            }
        });
    }

    private static void enqueueDecode(DecodeRequest request) {
        pendingDecodeRequest.set(request);
        if (decodeWorkerRunning.compareAndSet(false, true)) {
            decodeExecutor.execute(FeedThumbnailScrubPatch::drainDecodeQueue);
        }
    }

    private static void drainDecodeQueue() {
        try {
            while (true) {
                DecodeRequest request = pendingDecodeRequest.getAndSet(null);
                if (request == null) {
                    break;
                }
                if (request.sessionId() != activeSessionId.get()) {
                    continue;
                }
                Bitmap decoded = decodeFrameOffUiThread(request.location(), request.sheetBytes());
                if (decoded == null || request.sessionId() != activeSessionId.get()) {
                    continue;
                }
                final int sessionId = request.sessionId();
                Utils.runOnMainThread(() -> {
                    if (sessionId == activeSessionId.get() && activeOverlay != null) {
                        displayedBitmap = decoded;
                        activeOverlay.setFrameBitmap(decoded);
                        activeOverlay.setLoading(false);
                    }
                });
            }
        } finally {
            decodeWorkerRunning.set(false);
            if (pendingDecodeRequest.get() != null && decodeWorkerRunning.compareAndSet(false, true)) {
                decodeExecutor.execute(FeedThumbnailScrubPatch::drainDecodeQueue);
            }
        }
    }

    @SuppressWarnings("deprecation")
    private static BitmapRegionDecoder getOrCreateDecoder(String sheetUrl, byte[] sheetBytes) throws IOException {
        if (cachedDecoderA != null && !cachedDecoderA.isRecycled() && sheetUrl.equals(cachedDecoderUrlA)) {
            replaceDecoderA = false;
            return cachedDecoderA;
        }
        if (cachedDecoderB != null && !cachedDecoderB.isRecycled() && sheetUrl.equals(cachedDecoderUrlB)) {
            replaceDecoderA = true;
            return cachedDecoderB;
        }
        BitmapRegionDecoder decoder = BitmapRegionDecoder.newInstance(sheetBytes, 0, sheetBytes.length, false);
        if (replaceDecoderA) {
            if (cachedDecoderA != null && !cachedDecoderA.isRecycled()) {
                cachedDecoderA.recycle();
            }
            cachedDecoderA = decoder;
            cachedDecoderUrlA = sheetUrl;
            replaceDecoderA = false;
        } else {
            if (cachedDecoderB != null && !cachedDecoderB.isRecycled()) {
                cachedDecoderB.recycle();
            }
            cachedDecoderB = decoder;
            cachedDecoderUrlB = sheetUrl;
            replaceDecoderA = true;
        }
        return decoder;
    }

    @Nullable
    private static Bitmap decodeFrameOffUiThread(FrameLocation loc, byte[] sheetBytes) {
        try {
            BitmapRegionDecoder decoder = getOrCreateDecoder(loc.sheetUrl(), sheetBytes);

            // Match YouTube's 1-pixel-smaller spec rect contract expected by fixStoryboardFrameRect.
            final int left = loc.column() * loc.specFrameWidth();
            final int top = loc.row() * loc.specFrameHeight();
            Rect cropRect = new Rect(
                    left,
                    top,
                    left + loc.specFrameWidth() - 1,
                    top + loc.specFrameHeight() - 1
            );
            SeekbarThumbnailPreviewPatch.fixStoryboardFrameRect(cropRect, decoder);
            cropRect.left = Math.max(0, cropRect.left);
            cropRect.top = Math.max(0, cropRect.top);
            cropRect.right = Math.min(decoder.getWidth(), cropRect.right);
            cropRect.bottom = Math.min(decoder.getHeight(), cropRect.bottom);
            if (cropRect.width() <= 0 || cropRect.height() <= 0) {
                return null;
            }

            // A new bitmap for each frame, since the shown frame can still be drawn
            // by the main thread while the next one is decoded. Frames are small.
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return decoder.decodeRegion(cropRect, options);
        } catch (Exception ex) {
            Logger.printException(() -> "decodeFrameOffUiThread failure", ex);
            return null;
        }
    }

    private static void openAtTimestamp(String videoId, int selectedSec, int durationSec) {
        try {
            final int openSec = FeedThumbnailStoryboard.computeOpenStartSeconds(selectedSec, durationSec);
            PlayerType playerType = PlayerType.getCurrent();
            if (!playerType.isNoneOrHidden() && videoId.equals(VideoInformation.getVideoId())) {
                final long targetMs = openSec * 1000L;
                if (playerType.isMaximizedOrFullscreen()) {
                    VideoInformation.seekTo(targetMs);
                    return;
                }
                LoadVideoPatch.openUrl(buildWatchUrl(videoId, openSec), false);
                VideoInformation.seekTo(targetMs);
                ensureSeekAfterMaximize(videoId, targetMs, MAXIMIZE_SEEK_RETRY_FIRST_DELAY_MS);
                ensureSeekAfterMaximize(videoId, targetMs, MAXIMIZE_SEEK_RETRY_SECOND_DELAY_MS);
                return;
            }
            LoadVideoPatch.openUrl(buildWatchUrl(videoId, openSec), false);
        } catch (Exception ex) {
            Logger.printException(() -> "openAtTimestamp failure", ex);
        }
    }

    private static void ensureSeekAfterMaximize(String videoId, long targetMs, long delayMs) {
        Utils.runOnMainThreadDelayed(() -> {
            if (PlayerType.getCurrent().isMaximizedOrFullscreen()
                    && videoId.equals(VideoInformation.getVideoId())
                    && Math.abs(VideoInformation.getVideoTime() - targetMs) > MAXIMIZE_SEEK_DRIFT_TOLERANCE_MS) {
                VideoInformation.seekTo(targetMs);
            }
        }, delayMs);
    }

    private static String buildWatchUrl(String videoId, int startSeconds) {
        return startSeconds > 0
                ? "https://www.youtube.com/watch?v=" + videoId + "&t=" + startSeconds + "s"
                : "https://www.youtube.com/watch?v=" + videoId;
    }

    @Nullable
    private static String findInlinePlayingVideoId(ViewGroup cardHost) {
        if (PlayerType.getCurrent() != PlayerType.INLINE_MINIMAL) {
            return null;
        }
        if (FeedVideoCardsPatch.isCardPlayingInline(cardHost)) {
            String known = FeedVideoCardsPatch.getKnownCardVideoId(cardHost);
            if (VideoInformation.isVideoId(known)) {
                return known;
            }
        }
        String byDescription = FeedVideoCardsPatch.findVideoIdByDescription(cardHost, true);
        if (VideoInformation.isVideoId(byDescription)
                && (byDescription.equals(VideoInformation.getVideoId())
                        || byDescription.equals(VideoInformation.getPlayerResponseVideoId()))) {
            return byDescription;
        }
        return null;
    }

    @Nullable
    private static String resolveCardVideoId(ViewGroup cardHost) {
        String known = FeedVideoCardsPatch.getKnownCardVideoId(cardHost);
        if (VideoInformation.isVideoId(known)) {
            return known;
        }
        String found = FeedVideoCardsPatch.findVideoId(cardHost);
        if (VideoInformation.isVideoId(found)) {
            return found;
        }
        String byDescription = FeedVideoCardsPatch.findVideoIdByDescription(cardHost, true);
        return VideoInformation.isVideoId(byDescription) ? byDescription : null;
    }

    @Nullable
    private static ResolvedThumbnail resolveThumbnail(ViewGroup rootHost, ViewGroup cardHost, String videoId) {
        FeedViewCountPatch.ThumbnailFrame frame = FeedViewCountPatch.findThumbnailFrame(cardHost);
        Rect thumbInCard = frame.thumbnail() != null ? new Rect(frame.thumbnail()) : null;
        boolean sideCard = false;
        if (thumbInCard == null) {
            thumbInCard = FeedVideoCardsPatch.findSideThumbnailBounds(cardHost);
            sideCard = thumbInCard != null;
        } else if (thumbInCard.width() <= cardHost.getWidth() * 3 / 4) {
            sideCard = true;
        }

        if (thumbInCard == null) {
            if (!FeedVideoCardsPatch.isVideoShaped(cardHost, 0f)) {
                return null;
            }
            final int width = cardHost.getWidth();
            final int height = Math.round(width * FeedVideoCardsPatch.THUMBNAIL_RATIO);
            int top = 0;
            Rect durationRect = frame.duration();
            if (durationRect != null) {
                final int candidateTop = durationRect.bottom + dp(cardHost, DURATION_BOTTOM_MARGIN_DP) - height;
                if (candidateTop > dp(cardHost, DURATION_BOTTOM_MARGIN_DP)) {
                    top = candidateTop;
                }
            }
            thumbInCard = new Rect(0, top, width, top + height);
        }

        int durationSeconds = 0;
        if (FeedVideoCardsPatch.isCardPlayingInline(cardHost)
                || (PlayerType.getCurrent() == PlayerType.INLINE_MINIMAL
                        && videoId.equals(VideoInformation.getVideoId()))) {
            final long inlineLengthMs = VideoInformation.getVideoLength();
            if (inlineLengthMs > 0) {
                durationSeconds = Math.round(inlineLengthMs / 1000f);
            }
        }
        if (durationSeconds <= 0) {
            durationSeconds = findDurationSecondsInThumbnail(cardHost, cardHost, thumbInCard, new Rect());
        }

        int cornerRadiusPx = 0;
        if (sideCard) {
            cornerRadiusPx = dp(cardHost, SIDE_CORNER_RADIUS_DP);
        } else if (thumbInCard.left > 0 || thumbInCard.right < cardHost.getWidth() || hasClippedThumbnailImage(cardHost, thumbInCard)) {
            cornerRadiusPx = dp(cardHost, INSET_CORNER_RADIUS_DP);
        }

        Rect rectInRoot = new Rect(thumbInCard);
        if (cardHost != rootHost) {
            rootHost.offsetDescendantRectToMyCoords(cardHost, rectInRoot);
        }
        return new ResolvedThumbnail(rectInRoot, durationSeconds, cornerRadiusPx);
    }

    /**
     * @return If the thumbnail image has rounded corners: an image view clipped to its outline,
     *         a RenderNext view or list item with a rounded outline, or a clipped RenderNext layer.
     */
    private static boolean hasClippedThumbnailImage(ViewGroup cardHost, Rect thumbInCard) {
        final int tolerance = dp(cardHost, CLIPPED_IMAGE_WIDTH_TOLERANCE_DP);
        if (hasClippedThumbnailImage(cardHost, cardHost, thumbInCard, tolerance, new Rect())) {
            return true;
        }
        // The item of the list around the card can clip the corners of a thumbnail at the top of the card.
        if (thumbInCard.left <= tolerance
                && cardHost.getWidth() - thumbInCard.right <= tolerance
                && thumbInCard.top <= tolerance) {
            for (ViewParent parent = cardHost.getParent();
                 parent instanceof View parentView
                         && !(parentView instanceof RecyclerView)
                         && !(parentView instanceof ScrollView)
                         && !FeedVideoCardsPatch.isHorizontalList(parentView);
                 parent = parentView.getParent()) {
                if (parentView.getClipToOutline() && hasRoundedOutline(parentView)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasClippedThumbnailImage(ViewGroup cardHost, View view, Rect thumbInCard,
                                                    int tolerance, Rect rect) {
        rect.set(0, 0, view.getWidth(), view.getHeight());
        if (view != cardHost) {
            cardHost.offsetDescendantRectToMyCoords(view, rect);
        }
        final int viewLeft = rect.left;
        final int viewTop = rect.top;
        final boolean coversThumbnail = ElementHostsPatch.coversBounds(rect, thumbInCard, tolerance);
        if (view instanceof ImageView && view.getClipToOutline() && coversThumbnail) {
            return true;
        }
        if (ElementHostsPatch.isElementHost(view)) {
            if (hasRoundedOutline(view)) {
                if (coversThumbnail) {
                    return true;
                }
                for (ElementHostsPatch.DrawnImage image : ElementHostsPatch.getDrawnImages(view)) {
                    if (Math.abs(image.bounds().width() - thumbInCard.width()) <= tolerance) {
                        return true;
                    }
                }
            }
            rect.set(thumbInCard);
            rect.offset(-viewLeft, -viewTop);
            if (ElementHostsPatch.hasClippedLayer(view, rect, tolerance)) {
                return true;
            }
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View child = group.getChildAt(i);
                if (child.getVisibility() == View.VISIBLE
                        && !FeedVideoCardsPatch.isHorizontalList(child)
                        && hasClippedThumbnailImage(cardHost, child, thumbInCard, tolerance, rect)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * RenderNext rounds the corners of a view with its outline. Depending on an A/B flag the view
     * either clips to its outline or clips its drawing to the same rounded rectangle,
     * so the outline is checked and not {@link View#getClipToOutline()}.
     */
    private static boolean hasRoundedOutline(View view) {
        ViewOutlineProvider provider = view.getOutlineProvider();
        if (provider == null) {
            return false;
        }
        Outline outline = new Outline();
        provider.getOutline(view, outline);
        return outline.getRadius() > 0;
    }

    private static int findDurationSecondsInThumbnail(ViewGroup cardHost, View view, Rect thumbInCard, Rect scratch) {
        for (ElementHostsPatch.DrawnText text : FeedVideoActionsPatch.getDrawnTexts(view)) {
            scratch.set(text.bounds());
            if (view != cardHost) {
                cardHost.offsetDescendantRectToMyCoords(view, scratch);
            }
            if (Rect.intersects(thumbInCard, scratch)) {
                final int seconds = FeedThumbnailStoryboard.parseDurationSeconds(text.text());
                if (seconds > 0) {
                    return seconds;
                }
            }
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View child = group.getChildAt(i);
                if (child.getVisibility() == View.VISIBLE && !FeedVideoCardsPatch.isHorizontalList(child)) {
                    final int seconds = findDurationSecondsInThumbnail(cardHost, child, thumbInCard, scratch);
                    if (seconds > 0) {
                        return seconds;
                    }
                }
            }
        }
        return 0;
    }

    /**
     * Walks ancestors up to the card's immediate scrolling feed container.
     * Returns true if the card sits inside a horizontal shelf/carousel, while allowing
     * vertical feeds even when hosted inside a tab ViewPager (e.g., Channel Videos tab).
     */
    private static boolean isInHorizontalShelf(View host) {
        for (ViewParent parent = host.getParent(); parent instanceof View parentView; parent = parentView.getParent()) {
            if (ElementHostsPatch.isElementHost(parentView)) {
                continue;
            }
            if (parentView instanceof HorizontalScrollView) {
                return true;
            }
            if (parentView instanceof RecyclerView) {
                return parentView.canScrollHorizontally(1) || parentView.canScrollHorizontally(-1);
            }
            if (parentView instanceof ScrollView) {
                return false;
            }
            String className = parentView.getClass().getName();
            if (className.contains("ViewPager")
                    || parentView.canScrollHorizontally(1)
                    || parentView.canScrollHorizontally(-1)) {
                return true;
            }
            if (parentView.canScrollVertically(1) || parentView.canScrollVertically(-1)) {
                return false;
            }
        }
        return false;
    }

    private static String getReleaseToCancelText() {
        String stock = ResourceUtils.getString(YOUTUBE_SEEK_UNDO_STRING_KEY);
        if (stock != null && !stock.isEmpty() && !YOUTUBE_SEEK_UNDO_STRING_KEY.equals(stock)) {
            return stock;
        }
        return FALLBACK_RELEASE_TO_CANCEL.toString();
    }

    private static int dp(View view, float dp) {
        return Math.round(dp * view.getResources().getDisplayMetrics().density);
    }

    /**
     * Lightweight Canvas overlay drawn over the card's thumbnail during active scrubbing.
     */
    private static final class ScrubOverlayDrawable extends Drawable {
        private final Paint bitmapPaint = new Paint(
                Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final Paint topScrimPaint = new Paint();
        private final Paint bottomScrimPaint = new Paint();
        private final Paint veilPaint = new Paint();
        private final Paint pillBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pillBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint primaryTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint secondaryTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint chapterTextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint spinnerPaint;
        private final Paint trackBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint progressPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private final Path clipPath = new Path();
        private final Path playIconPath = new Path();
        private final Rect srcRect = new Rect();
        private final Rect visibleRect = new Rect();
        private final RectF dstRect = new RectF();
        private final RectF pillRect = new RectF();
        private final RectF spinnerOval = new RectF();

        private final WeakReference<View> hostRef;
        private final Rect thumbBounds;
        private final int cornerRadiusPx;
        private final boolean showPlayIcon;
        private final float density;
        private final float trackStrokePx;
        private final float activeChapterTrackStrokePx;
        private final int topScrimHeightPx;
        private final int bottomScrimHeightPx;
        private final String cancelLabel;

        @Nullable
        private Bitmap frameBitmap;
        private List<Chapter> chapters = List.of();
        private int activeChapterIndex = -1;
        private float fraction;
        private int selectedSeconds;
        private int durationSeconds;
        private boolean inCancelZone;
        private boolean loading;

        ScrubOverlayDrawable(View host, Rect thumbnailBounds, int cornerRadiusPx, boolean showPlayIcon) {
            this.hostRef = new WeakReference<>(host);
            this.thumbBounds = new Rect(thumbnailBounds);
            this.cornerRadiusPx = cornerRadiusPx;
            this.showPlayIcon = showPlayIcon;
            this.density = host.getResources().getDisplayMetrics().density;
            this.trackStrokePx = TRACK_HEIGHT_DP * density;
            this.activeChapterTrackStrokePx = TRACK_ACTIVE_CHAPTER_HEIGHT_DP * density;
            final float fontScale = Math.min(MAX_PILL_FONT_SCALE, host.getResources().getConfiguration().fontScale);
            this.topScrimHeightPx = Math.round(TOP_SCRIM_HEIGHT_DP * density);
            this.bottomScrimHeightPx = Math.round(BOTTOM_SCRIM_HEIGHT_DP * density);
            this.cancelLabel = getReleaseToCancelText();

            setBounds(this.thumbBounds);

            if (cornerRadiusPx > 0) {
                clipPath.addRoundRect(new RectF(this.thumbBounds), cornerRadiusPx, cornerRadiusPx, Path.Direction.CW);
            }

            topScrimPaint.setShader(new LinearGradient(
                    0, this.thumbBounds.top, 0, this.thumbBounds.top + topScrimHeightPx,
                    TOP_SCRIM_START_COLOR, 0x00000000, Shader.TileMode.CLAMP));
            bottomScrimPaint.setShader(new LinearGradient(
                    0, this.thumbBounds.bottom - bottomScrimHeightPx, 0, this.thumbBounds.bottom,
                    0x00000000, BOTTOM_SCRIM_END_COLOR, Shader.TileMode.CLAMP));

            veilPaint.setColor(CANCEL_VEIL_COLOR);

            pillBgPaint.setColor(PILL_BG_COLOR);
            pillBorderPaint.setColor(PILL_BORDER_COLOR);
            pillBorderPaint.setStyle(Paint.Style.STROKE);
            pillBorderPaint.setStrokeWidth(Math.max(1f, density));

            final float textSizePx = PILL_TEXT_SP * density * fontScale;
            primaryTextPaint.setColor(PRIMARY_TEXT_COLOR);
            primaryTextPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            primaryTextPaint.setTextSize(textSizePx);

            secondaryTextPaint.setColor(SECONDARY_TEXT_COLOR);
            secondaryTextPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            secondaryTextPaint.setTextSize(textSizePx);

            chapterTextPaint.setColor(CHAPTER_TEXT_COLOR);
            chapterTextPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            chapterTextPaint.setTextSize(textSizePx);

            iconPaint.setColor(PRIMARY_TEXT_COLOR);
            iconPaint.setStyle(Paint.Style.FILL);

            spinnerPaint = FeedVideoCardsPatch.createSpinnerPaint(density, PRIMARY_TEXT_COLOR);

            trackBgPaint.setColor(TRACK_BG_COLOR);
            trackBgPaint.setStyle(Paint.Style.STROKE);
            trackBgPaint.setStrokeCap(Paint.Cap.ROUND);
            trackBgPaint.setStrokeWidth(trackStrokePx);

            progressPaint.setColor(PROGRESS_RED_COLOR);
            progressPaint.setStyle(Paint.Style.STROKE);
            progressPaint.setStrokeCap(Paint.Cap.ROUND);
            progressPaint.setStrokeWidth(trackStrokePx);

            thumbRingPaint.setColor(PRIMARY_TEXT_COLOR);
            thumbRingPaint.setStyle(Paint.Style.FILL);
        }

        void setFrameBitmap(@Nullable Bitmap bitmap) {
            this.frameBitmap = bitmap;
            invalidateSelf();
        }

        void setChapters(List<Chapter> chapters) {
            this.chapters = chapters;
            invalidateSelf();
        }

        void setLoading(boolean loading) {
            if (this.loading != loading) {
                this.loading = loading;
                invalidateSelf();
            }
        }

        void updateProgress(
                float fraction,
                int selectedSeconds,
                int durationSeconds,
                int activeChapterIndex,
                boolean inCancelZone
        ) {
            this.fraction = fraction;
            this.selectedSeconds = selectedSeconds;
            this.durationSeconds = durationSeconds;
            this.activeChapterIndex = activeChapterIndex;
            this.inCancelZone = inCancelZone;
            invalidateSelf();
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            final int saveCount = canvas.save();
            if (cornerRadiusPx > 0) {
                canvas.clipPath(clipPath);
            } else {
                canvas.clipRect(thumbBounds);
            }

            Bitmap bmp = frameBitmap;
            if (bmp != null && !bmp.isRecycled()) {
                drawCenterCrop(canvas, bmp);
            }

            canvas.drawRect(
                    thumbBounds.left,
                    thumbBounds.top,
                    thumbBounds.right,
                    Math.min(thumbBounds.bottom, thumbBounds.top + topScrimHeightPx),
                    topScrimPaint);
            canvas.drawRect(
                    thumbBounds.left,
                    Math.max(thumbBounds.top, thumbBounds.bottom - bottomScrimHeightPx),
                    thumbBounds.right,
                    thumbBounds.bottom,
                    bottomScrimPaint);

            if (inCancelZone) {
                canvas.drawRect(thumbBounds, veilPaint);
            }

            drawTopPill(canvas);
            drawProgressBar(canvas);

            canvas.restoreToCount(saveCount);

            if (loading && !inCancelZone) {
                invalidateSelf();
            }
        }

        private void drawCenterCrop(Canvas canvas, Bitmap bmp) {
            final int bw = bmp.getWidth();
            final int bh = bmp.getHeight();
            final int tw = thumbBounds.width();
            final int th = thumbBounds.height();
            if (bw <= 0 || bh <= 0 || tw <= 0 || th <= 0) {
                return;
            }
            if (bw * th > tw * bh) {
                final int cropW = Math.round((float) bh * tw / th);
                final int offsetX = (bw - cropW) / 2;
                srcRect.set(offsetX, 0, offsetX + cropW, bh);
            } else {
                final int cropH = Math.round((float) bw * th / tw);
                final int offsetY = (bh - cropH) / 2;
                srcRect.set(0, offsetY, bw, offsetY + cropH);
            }
            dstRect.set(thumbBounds);
            canvas.drawBitmap(bmp, srcRect, dstRect, bitmapPaint);
        }

        private int computeEffectiveTop() {
            int effectiveTop = thumbBounds.top;
            View host = hostRef.get();
            if (host != null && host.getLocalVisibleRect(visibleRect) && visibleRect.top > effectiveTop) {
                final int maxAllowedTop = Math.round(
                        thumbBounds.bottom - (TRACK_BOTTOM_MARGIN_DP + PILL_HEIGHT_DP + PILL_TOP_MARGIN_DP + PILL_TRACK_MIN_GAP_DP) * density);
                effectiveTop = Math.min(visibleRect.top, Math.max(thumbBounds.top, maxAllowedTop));
            }
            return effectiveTop;
        }

        private void drawTopPill(Canvas canvas) {
            final float pillHeight = PILL_HEIGHT_DP * density;
            final float pillRadius = pillHeight / 2f;
            final float padX = PILL_HORIZONTAL_PADDING_DP * density;
            final float pillTop = computeEffectiveTop() + PILL_TOP_MARGIN_DP * density;

            Paint.FontMetrics fm = primaryTextPaint.getFontMetrics();
            final float textOffsetY = -(fm.ascent + fm.descent) / 2f;

            if (inCancelZone) {
                final float textWidth = primaryTextPaint.measureText(cancelLabel);
                final float pillWidth = Math.min(thumbBounds.width() - 2f * PILL_SIDE_MARGIN_DP * density, textWidth + 2 * padX);
                final float pillLeft = thumbBounds.exactCenterX() - pillWidth / 2f;
                pillRect.set(pillLeft, pillTop, pillLeft + pillWidth, pillTop + pillHeight);
                canvas.drawRoundRect(pillRect, pillRadius, pillRadius, pillBgPaint);
                canvas.drawRoundRect(pillRect, pillRadius, pillRadius, pillBorderPaint);
                canvas.drawText(cancelLabel, pillRect.centerX() - textWidth / 2f,
                        pillRect.centerY() + textOffsetY, primaryTextPaint);
                return;
            }

            String currentText = durationSeconds > 0
                    ? FeedThumbnailStoryboard.formatTimestamp(selectedSeconds)
                    : "--:--";
            String totalSuffix = durationSeconds > 0
                    ? " / " + FeedThumbnailStoryboard.formatTimestamp(durationSeconds)
                    : "";

            final boolean showIcon = loading || showPlayIcon;
            final float iconSize = showIcon ? PILL_ICON_SIZE_DP * density : 0f;
            final float iconGap = showIcon ? PILL_ICON_GAP_DP * density : 0f;
            final float currentWidth = primaryTextPaint.measureText(currentText);
            final float suffixWidth = totalSuffix.isEmpty() ? 0f : secondaryTextPaint.measureText(totalSuffix);
            final float baseContentWidth = iconSize + iconGap + currentWidth + suffixWidth;

            String chapterDot = "";
            String chapterDisplay = "";
            float chapterDotWidth = 0f;
            float chapterDisplayWidth = 0f;
            if (activeChapterIndex >= 0 && activeChapterIndex < chapters.size()) {
                String rawChapter = chapters.get(activeChapterIndex).title();
                if (!rawChapter.isEmpty()) {
                    String dot = " · ";
                    final float dotW = secondaryTextPaint.measureText(dot);
                    final float maxPillWidth = thumbBounds.width() - 2f * PILL_SIDE_MARGIN_DP * density;
                    final float availableForChapter = maxPillWidth - (2f * padX + baseContentWidth + dotW);
                    if (availableForChapter >= PILL_MIN_CHAPTER_WIDTH_DP * density) {
                        CharSequence ellipsized = TextUtils.ellipsize(
                                rawChapter, chapterTextPaint, availableForChapter, TextUtils.TruncateAt.END);
                        if (ellipsized.length() > 0) {
                            chapterDot = dot;
                            chapterDotWidth = dotW;
                            chapterDisplay = ellipsized.toString();
                            chapterDisplayWidth = chapterTextPaint.measureText(chapterDisplay);
                        }
                    }
                }
            }

            final float contentWidth = baseContentWidth + chapterDotWidth + chapterDisplayWidth;
            final float pillWidth = contentWidth + 2 * padX;
            final float pillLeft = thumbBounds.exactCenterX() - pillWidth / 2f;

            pillRect.set(pillLeft, pillTop, pillLeft + pillWidth, pillTop + pillHeight);
            canvas.drawRoundRect(pillRect, pillRadius, pillRadius, pillBgPaint);
            canvas.drawRoundRect(pillRect, pillRadius, pillRadius, pillBorderPaint);

            final float iconLeft = pillLeft + padX;
            final float centerY = pillRect.centerY();
            if (loading) {
                spinnerOval.set(iconLeft, centerY - iconSize / 2f, iconLeft + iconSize, centerY + iconSize / 2f);
                FeedVideoCardsPatch.drawSpinner(canvas, spinnerOval, spinnerPaint);
            } else if (showPlayIcon) {
                playIconPath.reset();
                final float halfH = iconSize * 0.5f;
                playIconPath.moveTo(iconLeft + iconSize * 0.1f, centerY - halfH);
                playIconPath.lineTo(iconLeft + iconSize * 0.95f, centerY);
                playIconPath.lineTo(iconLeft + iconSize * 0.1f, centerY + halfH);
                playIconPath.close();
                canvas.drawPath(playIconPath, iconPaint);
            }

            final float textStartX = iconLeft + iconSize + iconGap;
            final float baselineY = centerY + textOffsetY;
            canvas.drawText(currentText, textStartX, baselineY, primaryTextPaint);
            float cursorX = textStartX + currentWidth;
            if (!totalSuffix.isEmpty()) {
                canvas.drawText(totalSuffix, cursorX, baselineY, secondaryTextPaint);
                cursorX += suffixWidth;
            }
            if (!chapterDisplay.isEmpty()) {
                canvas.drawText(chapterDot, cursorX, baselineY, secondaryTextPaint);
                canvas.drawText(chapterDisplay, cursorX + chapterDotWidth, baselineY, chapterTextPaint);
            }
        }

        private void drawProgressBar(Canvas canvas) {
            final float marginX = TRACK_HORIZONTAL_MARGIN_DP * density;
            final float trackLeft = thumbBounds.left + marginX;
            final float trackRight = thumbBounds.right - marginX;
            if (trackRight <= trackLeft) {
                return;
            }
            final float trackY = thumbBounds.bottom - TRACK_BOTTOM_MARGIN_DP * density;
            final float span = trackRight - trackLeft;
            final float thumbX = trackLeft + fraction * span;
            progressPaint.setColor(inCancelZone ? CANCELLED_PROGRESS_COLOR : PROGRESS_RED_COLOR);

            if (chapters.size() >= 2 && durationSeconds > 0) {
                drawChapterSegmentedTrack(canvas, trackLeft, trackY, span, thumbX);
            } else {
                trackBgPaint.setStrokeWidth(trackStrokePx);
                progressPaint.setStrokeWidth(trackStrokePx);
                canvas.drawLine(trackLeft, trackY, trackRight, trackY, trackBgPaint);
                canvas.drawLine(trackLeft, trackY, thumbX, trackY, progressPaint);
            }

            final float outerRadius = THUMB_RADIUS_DP * density;
            final float innerRadius = Math.max(1f, outerRadius - THUMB_RING_STROKE_DP * density);
            canvas.drawCircle(thumbX, trackY, outerRadius, thumbRingPaint);
            iconPaint.setColor(inCancelZone ? CANCELLED_PROGRESS_COLOR : PROGRESS_RED_COLOR);
            canvas.drawCircle(thumbX, trackY, innerRadius, iconPaint);
            iconPaint.setColor(PRIMARY_TEXT_COLOR);
        }

        private void drawChapterSegmentedTrack(
                Canvas canvas,
                float trackLeft,
                float trackY,
                float span,
                float thumbX
        ) {
            final int count = chapters.size();
            final float gapInsetPx = CHAPTER_GAP_INSET_DP * density;
            for (int i = 0; i < count; i++) {
                final int startSec = chapters.get(i).startSeconds();
                final int endSec = i + 1 < count ? chapters.get(i + 1).startSeconds() : durationSeconds;
                if (endSec <= startSec) {
                    continue;
                }
                final float startFrac = Math.max(0f, Math.min(1f, (float) startSec / durationSeconds));
                final float endFrac = Math.max(startFrac, Math.min(1f, (float) endSec / durationSeconds));

                float segLeft = trackLeft + startFrac * span + (i > 0 ? gapInsetPx : 0f);
                float segRight = trackLeft + endFrac * span - (i + 1 < count ? gapInsetPx : 0f);
                if (segRight <= segLeft) {
                    final float mid = (segLeft + segRight) * 0.5f;
                    segLeft = mid - 0.5f;
                    segRight = mid + 0.5f;
                }

                final float stroke = !inCancelZone && i == activeChapterIndex
                        ? activeChapterTrackStrokePx
                        : trackStrokePx;
                trackBgPaint.setStrokeWidth(stroke);
                progressPaint.setStrokeWidth(stroke);

                canvas.drawLine(segLeft, trackY, segRight, trackY, trackBgPaint);
                if (thumbX > segLeft) {
                    canvas.drawLine(segLeft, trackY, Math.min(segRight, thumbX), trackY, progressPaint);
                }
            }
            trackBgPaint.setStrokeWidth(trackStrokePx);
            progressPaint.setStrokeWidth(trackStrokePx);
        }

        @Override
        public void setAlpha(int alpha) {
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
