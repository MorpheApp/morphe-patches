/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.Nullable;

import org.json.JSONArray;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.translation.TextTranslator;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;
import app.morphe.extension.youtube.patches.ChaptersHookPatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.captions.CaptionTrackRequest.CancelToken;
import app.morphe.extension.youtube.patches.captions.CaptionTrackRequest.Captions;
import app.morphe.extension.youtube.patches.captions.TranscriptSearchIndex.Precision;
import app.morphe.extension.youtube.patches.captions.TranscriptSearchIndex.SearchHit;
import app.morphe.extension.youtube.patches.captions.TranscriptSearchIndex.SeekbarBins;
import app.morphe.extension.youtube.patches.captions.TranscriptSearchIndex.Snippet;
import app.morphe.extension.youtube.patches.utils.FlyoutUtils;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.EngagementPanel;
import app.morphe.extension.youtube.shared.PipDismissHelper;
import app.morphe.extension.youtube.shared.PlayerControlsVisibility;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.ShortsPlayerState;

/**
 * In-video transcript word and phrase search for the regular YouTube watch player.
 */
@SuppressWarnings("unused")
public final class TranscriptSearchPatch {

    private static final String SEARCH_BUTTON_TAG = "morphe_search_transcript_button";

    private static final long QUERY_DEBOUNCE_MS = 120L;
    private static final long POST_SEEK_PEEK_MS = 2_400L;
    private static final long PASSIVE_TRACK_GUARD_MS = 1_800L;
    private static final int SHEET_LIST_HEIGHT_PERCENT = 44;
    private static final int BAR_HOVER_SNIPPET_CONTEXT_CHARS = 18;
    private static final int SHEET_SNIPPET_CONTEXT_CHARS = 52;
    private static final int LRU_CACHE_SIZE = 3;

    private static final int COLOR_MATCH_HIGHLIGHT_BG_DARK = 0x45FFB300;
    private static final int COLOR_MATCH_HIGHLIGHT_BG_LIGHT = 0x4DFFC107;
    private static final int COLOR_MATCH_HIGHLIGHT_FG_DARK = 0xFFFFE082;
    private static final int COLOR_ACTIVE_ROW_ACCENT = 0xFF00C853;
    private static final int COLOR_ACTIVE_ROW_BG_DARK = 0x2400E676;
    private static final int COLOR_ACTIVE_ROW_BG_LIGHT = 0x1F00C853;

    private static final Map<String, Captions> captionsCatalogCache =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(LRU_CACHE_SIZE));
    private static final Map<String, TranscriptSearchIndex> transcriptIndexCache =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(LRU_CACHE_SIZE));

    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

    private static boolean observersInitialized;
    @Nullable
    private static Object lastAccountEpoch;

    private static java.lang.ref.WeakReference<ViewGroup> overlayRootRef = new java.lang.ref.WeakReference<>(null);
    private static java.lang.ref.WeakReference<TranscriptSearchBarView> barViewRef = new java.lang.ref.WeakReference<>(null);
    private static java.lang.ref.WeakReference<ImageView> panelSearchButtonRef = new java.lang.ref.WeakReference<>(null);
    @Nullable
    private static ActiveSheetUi activeSheet;

    // Active session state (main thread only).
    private static String sessionVideoId = "";
    @Nullable
    private static String sessionSelectedUrl;
    @Nullable
    private static String sessionLoadedUrl;
    private static List<TranscriptExportSource> sessionSources = List.of();
    @Nullable
    private static TranscriptSearchIndex sessionIndex;
    private static String sessionQuery = "";
    private static List<SearchHit> sessionHits = List.of();
    private static int activeHitIndex = -1;
    private static int seekbarHoveredHitIndex = -1;
    private static long peekUntilUptimeMs;
    private static long lastManualStepUptimeMs;
    private static long lastExplicitSeekUptimeMs;
    private static final Runnable endPeekRunnable = () -> syncFloatingBarVisibility(false);

    private static int taskGeneration;
    @Nullable
    private static ActiveFetch activeTask;

    private TranscriptSearchPatch() {
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    // region Injection points

    /**
     * Injection point for the player controls overlay container ({@code inset_overlay_view_layout}).
     */
    public static void initializeOverlay(ViewGroup overlayRoot) {
        if (!Settings.TRANSCRIPT_SEARCH.get()) return;

        try {
            ensureInitialized();
            attachOverlayRoot(overlayRoot);
        } catch (Exception ex) {
            Logger.printException(() -> "initializeOverlay failure", ex);
        }
    }

    /**
     * Injection point called at the end of the regular seekbar {@code View.onLayout}.
     */
    public static void onSeekbarLayout(View seekbarView, @Nullable Rect barRect) {
        if (!Settings.TRANSCRIPT_SEARCH.get()) return;

        try {
            ensureInitialized();
            TranscriptSearchSeekbarOverlay.onSeekbarLayout(seekbarView, barRect);
        } catch (Exception ex) {
            Logger.printException(() -> "onSeekbarLayout failure", ex);
        }
    }

    /**
     * Injection point called at the start of the regular seekbar {@code View.onTouchEvent}.
     */
    public static void onSeekbarTouchEvent(View seekbarView, @Nullable MotionEvent event) {
        if (!Settings.TRANSCRIPT_SEARCH.get()) return;

        try {
            TranscriptSearchSeekbarOverlay.onSeekbarTouchEvent(seekbarView, event);
        } catch (Exception ex) {
            Logger.printException(() -> "onSeekbarTouchEvent failure", ex);
        }
    }

    /**
     * Called by {@link FlyoutUtils} when building the regular player settings flyout menu.
     */
    public static int addFlyoutButton(
            Object flyoutPanel,
            int nextButtonIndex,
            boolean isTopFlyout,
            boolean isShortFlyout
    ) {
        if (!Settings.TRANSCRIPT_SEARCH.get()
                || !Settings.TRANSCRIPT_SEARCH_FLYOUT.get()
                || !isTopFlyout
                || isShortFlyout
                || !PlayerType.getCurrent().isMaximizedOrFullscreen()
                || VideoInformation.getVideoId().isEmpty()) {
            return nextButtonIndex;
        }

        Drawable icon = ResourceUtils.getDrawable("morphe_transcript_search_button_idle");
        return FlyoutUtils.addFlyoutButton(
                flyoutPanel,
                icon,
                str("morphe_transcript_search_menu_title"),
                v -> {
                    FlyoutUtils.dismissFlyout();
                    openSearch();
                },
                nextButtonIndex
        );
    }

    /**
     * Opens transcript search from player actions such as the Hold gesture radial launcher.
     */
    public static void openFromPlayer() {
        if (!Settings.TRANSCRIPT_SEARCH.get()) return;
        Utils.runOnMainThreadNowOrLater(() -> {
            try {
                openSearch();
            } catch (Exception ex) {
                Logger.printException(() -> "openFromPlayer failure", ex);
            }
        });
    }

    // endregion

    private static void ensureInitialized() {
        Utils.verifyOnMainThread();
        if (observersInitialized) return;
        observersInitialized = true;
        lastAccountEpoch = AuthUtils.getAccountEpoch();

        TranscriptSearchSeekbarOverlay.setInteractionListener(new TranscriptSearchSeekbarOverlay.InteractionListener() {
            @Override
            public void onHoverHitChanged(int hitIndex) {
                onSeekbarHoverChanged(hitIndex);
            }

            @Override
            public void onJumpToHit(int hitIndex) {
                selectHitAndSeek(hitIndex, false, true);
            }
        });

        VideoInformation.onVideoIdChange.addObserver(newVideoId ->
                Utils.runOnMainThreadNowOrLater(() -> onVideoChanged(newVideoId)));
        PlayerType.getOnChange().addObserver(type ->
                Utils.runOnMainThreadNowOrLater(TranscriptSearchPatch::onPlayerStateChanged));
        PlayerControlsVisibility.getOnChange().addObserver(visibility ->
                Utils.runOnMainThreadNowOrLater(TranscriptSearchPatch::onPlayerControlsVisibilityChanged));
    }

    private static void verifyAccountUnchanged() {
        Object epoch = AuthUtils.getAccountEpoch();
        if (lastAccountEpoch != null && lastAccountEpoch != epoch) {
            Logger.printDebug(() -> "Account changed, clearing transcript search cache");
            lastAccountEpoch = epoch;
            captionsCatalogCache.clear();
            transcriptIndexCache.clear();
            closeSearchSession(true);
        } else if (lastAccountEpoch == null) {
            lastAccountEpoch = epoch;
        }
    }

    private static void attachOverlayRoot(ViewGroup overlayRoot) {
        if (overlayRootRef.get() == overlayRoot && barViewRef.get() != null
                && barViewRef.get().getParent() == overlayRoot) {
            syncFloatingBarAndSeekbar();
            return;
        }

        TranscriptSearchBarView oldBar = barViewRef.get();
        if (oldBar != null && oldBar.getParent() instanceof ViewGroup oldParent) {
            oldParent.removeView(oldBar);
        }

        overlayRootRef = new java.lang.ref.WeakReference<>(overlayRoot);
        TranscriptSearchBarView barView = new TranscriptSearchBarView(
                overlayRoot.getContext(),
                () -> stepMatch(-1),
                () -> stepMatch(1),
                TranscriptSearchPatch::openSearch,
                () -> closeSearchSession(false)
        );
        barView.setVisibility(View.GONE);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Dim.dp(TranscriptSearchBarView.BAR_HEIGHT_DP),
                Gravity.TOP | Gravity.END
        );
        overlayRoot.addView(barView, params);
        barView.updatePlacement();
        barViewRef = new java.lang.ref.WeakReference<>(barView);

        syncFloatingBarAndSeekbar();
    }

    private static void onVideoChanged(@Nullable String newVideoId) {
        verifyAccountUnchanged();
        String current = newVideoId == null ? "" : newVideoId;
        if (!current.equals(sessionVideoId)) {
            closeSearchSession(true);
        }
    }

    private static void onPlayerStateChanged() {
        if (ShortsPlayerState.isOpen()) {
            if (activeSheet != null) {
                activeSheet.dismissImmediately();
                activeSheet = null;
            }
        }
        syncFloatingBarAndSeekbar();
    }

    private static boolean arePlayerControlsShown() {
        PlayerControlsVisibility vis = PlayerControlsVisibility.getCurrent();
        return vis == PlayerControlsVisibility.PLAYER_CONTROLS_VISIBILITY_SHOWN
                || vis == PlayerControlsVisibility.PLAYER_CONTROLS_VISIBILITY_WILL_SHOW;
    }

    private static void onPlayerControlsVisibilityChanged() {
        final boolean controlsShown = arePlayerControlsShown();
        if (controlsShown) {
            syncActiveHitToPlaybackIfMoved();
            syncFloatingBarAndSeekbar();
        } else {
            final long now = SystemClock.uptimeMillis();
            if (now - lastManualStepUptimeMs >= POST_SEEK_PEEK_MS && seekbarHoveredHitIndex < 0) {
                peekUntilUptimeMs = 0L;
                mainHandler.removeCallbacks(endPeekRunnable);
            }
            syncFloatingBarVisibility(false);
        }
        TranscriptSearchSeekbarOverlay.syncAll();
    }

    // region Engagement panel header button

    static void updatePanelSearchButton(ViewGroup headerRow, ImageView closeButton) {
        ensureInitialized();
        verifyAccountUnchanged();

        final boolean visible = isRegularWatchPlayerOpen()
                && CopyTranscriptPatch.isTranscriptPanel(EngagementPanel.getLastOpenedPanelId());
        View existing = headerRow.findViewWithTag(SEARCH_BUTTON_TAG);
        ImageView searchButton = existing instanceof ImageView iv ? iv : null;

        if (visible && searchButton == null) {
            Drawable icon = ResourceUtils.getDrawable("morphe_transcript_search_button");
            if (icon != null) {
                searchButton = CopyTranscriptPatch.createHeaderButton(
                        headerRow, closeButton, SEARCH_BUTTON_TAG, icon.mutate(),
                        "morphe_transcript_search_menu_title", v -> openSearch(), null);
            }
        }
        if (searchButton != null) {
            searchButton.setVisibility(visible ? View.VISIBLE : View.GONE);
            if (visible) {
                panelSearchButtonRef = new java.lang.ref.WeakReference<>(searchButton);
                refreshPanelButtonIconState();
            }
        }
    }

    private static void refreshPanelButtonIconState() {
        ImageView button = panelSearchButtonRef.get();
        if (button != null) {
            button.setImageLevel(isActiveForCurrentVideo() ? 1 : 0);
        }
    }

    // endregion

    // region Search lifecycle, cancellation, and caching

    private static boolean isRegularWatchPlayerOpen() {
        return PlayerType.getCurrent().isMaximizedOrFullscreen() && !ShortsPlayerState.isOpen();
    }

    private static boolean isActiveForCurrentVideo() {
        return !sessionVideoId.isEmpty()
                && sessionVideoId.equals(VideoInformation.getVideoId())
                && !sessionQuery.trim().isEmpty()
                && !sessionHits.isEmpty();
    }

    private static boolean isActiveSession() {
        return Settings.TRANSCRIPT_SEARCH.get()
                && isRegularWatchPlayerOpen()
                && isActiveForCurrentVideo()
                && sessionIndex != null;
    }

    private static void openSearch() {
        ensureInitialized();
        verifyAccountUnchanged();

        if (!isRegularWatchPlayerOpen()) {
            return;
        }
        String videoId = VideoInformation.getVideoId();
        if (videoId.isEmpty()) {
            Utils.showSnackbarShort(str("morphe_transcript_search_no_transcript"));
            return;
        }

        Activity activity = Utils.getActivity();
        if (activity == null || activity.isFinishing()) {
            return;
        }

        if (!videoId.equals(sessionVideoId)) {
            resetSessionForVideo(videoId);
        }

        if (activeSheet != null && activeSheet.isShowing()) {
            activeSheet.scrollToActiveHit();
            return;
        }

        ActiveSheetUi sheet = new ActiveSheetUi(activity, sessionQuery);
        activeSheet = sheet;
        sheet.show();

        if (sessionIndex != null && !sessionSources.isEmpty()) {
            syncActiveHitToPlaybackIfMoved();
            sheet.bindLoadedTrack(currentSourceLabel(), sessionIndex.isTruncated(), sessionIndex.truncatedMinutes());
            sheet.updateResults(sessionIndex, sessionQuery, sessionHits, activeHitIndex);
        } else {
            startLoadTranscript(videoId, sessionSelectedUrl);
        }
    }

    private static void resetSessionForVideo(String videoId) {
        sessionVideoId = videoId;
        sessionSelectedUrl = null;
        sessionLoadedUrl = null;
        sessionSources = List.of();
        sessionIndex = null;
        closeSearchSession(false);
    }

    private static void closeSearchSession(boolean dismissOpenSheet) {
        cancelActiveTask();
        mainHandler.removeCallbacks(endPeekRunnable);
        if (dismissOpenSheet && activeSheet != null) {
            ActiveSheetUi sheet = activeSheet;
            activeSheet = null;
            sheet.dismissImmediately();
        }
        sessionQuery = "";
        sessionHits = List.of();
        activeHitIndex = -1;
        seekbarHoveredHitIndex = -1;
        peekUntilUptimeMs = 0L;
        lastManualStepUptimeMs = 0L;
        lastExplicitSeekUptimeMs = 0L;
        syncFloatingBarAndSeekbar();
        refreshPanelButtonIconState();
    }

    private static void cancelActiveTask() {
        taskGeneration++;
        ActiveFetch running = activeTask;
        activeTask = null;
        if (running != null) {
            HttpURLConnection conn = running.cancelToken.cancel();
            if (conn != null) {
                Utils.runOnBackgroundThread(() -> {
                    try {
                        conn.disconnect();
                    } catch (Exception ex) {
                        Logger.printDebug(() -> "Connection disconnect on cancel failed", ex);
                    }
                });
            }
        }
    }

    private static void startLoadTranscript(String videoId, @Nullable String requestedUrl) {
        if (activeTask != null && !activeTask.cancelToken.isCancelled()
                && activeTask.videoId.equals(videoId)
                && Objects.equals(activeTask.requestedUrl, requestedUrl)) {
            if (activeSheet != null) activeSheet.showLoading();
            return;
        }

        cancelActiveTask();
        final int gen = taskGeneration;
        final Object expectedEpoch = AuthUtils.getAccountEpoch();

        if (activeSheet != null) {
            activeSheet.showLoading();
        }

        ActiveFetch fetch = new ActiveFetch(videoId, requestedUrl, new CancelToken());
        activeTask = fetch;

        Utils.runOnBackgroundThread(() -> {
            if (fetch.cancelToken.isCancelled()) return;
            try {
                Captions captions = captionsCatalogCache.get(videoId);
                if (captions == null) {
                    captions = CaptionTrackRequest.fetchCaptions(videoId, fetch.cancelToken);
                    if (fetch.cancelToken.isCancelled()) return;
                    if (expectedEpoch == AuthUtils.getAccountEpoch()) {
                        captionsCatalogCache.put(videoId, captions);
                    }
                }

                List<TranscriptExportSource> sources = buildSources(videoId, captions);
                if (sources.isEmpty()) {
                    Utils.runOnMainThread(() -> onTranscriptEmpty(gen));
                    return;
                }

                TranscriptExportSource chosen = chooseSource(sources, requestedUrl);
                TranscriptSearchIndex index = loadTrackIndex(videoId, expectedEpoch, chosen, fetch.cancelToken);
                if (fetch.cancelToken.isCancelled() || index == null) return;

                Utils.runOnMainThread(() -> onTranscriptLoaded(gen, sources, chosen, index));
            } catch (Exception ex) {
                if (fetch.cancelToken.isCancelled()) {
                    Logger.printDebug(() -> "Transcript fetch cancelled for " + videoId);
                    return;
                }
                // Use printInfo like CopyTranscriptPatch so network errors do not show a debug stacktrace toast.
                Logger.printInfo(() -> "Transcript fetch failure for " + videoId, ex);
                Utils.runOnMainThread(() -> onTranscriptError(gen));
            }
        });
    }

    private static List<TranscriptExportSource> buildSources(String videoId, Captions captions) {
        String preferred = CopyTranscriptPatch.preferredLanguage(videoId);
        String appLanguage = Requester.getAppLocale().toLanguageTag();
        List<TranscriptExportSource> sources = TranscriptExportSource.choices(
                videoId, captions, preferred != null ? preferred : appLanguage);
        if (preferred != null) {
            List<TranscriptExportSource> appSources = TranscriptExportSource.choices(videoId, captions, appLanguage);
            if (!appSources.isEmpty() && appSources.get(0).target() != null) {
                TranscriptExportSource appTranslation = appSources.get(0);
                boolean exists = false;
                for (TranscriptExportSource source : sources) {
                    if (appTranslation.url().equals(source.url())) {
                        exists = true;
                        break;
                    }
                }
                if (!exists) {
                    sources.add(appTranslation);
                }
            }
        }
        return sources;
    }

    private static TranscriptExportSource chooseSource(
            List<TranscriptExportSource> sources,
            @Nullable String requestedUrl
    ) {
        if (requestedUrl != null) {
            for (TranscriptExportSource source : sources) {
                if (requestedUrl.equals(source.url())) return source;
            }
        }
        // On initial open, prefer a direct track so opening search does not trigger a surprise translation request.
        TranscriptExportSource first = sources.get(0);
        if (first.target() == null) return first;
        for (TranscriptExportSource source : sources) {
            if (source.target() == null && source.track().equals(first.track())) return source;
        }
        for (TranscriptExportSource source : sources) {
            if (source.target() == null) return source;
        }
        return first;
    }

    private static String currentSourceLabel() {
        if (sessionSelectedUrl != null) {
            for (TranscriptExportSource source : sessionSources) {
                if (sessionSelectedUrl.equals(source.url())) {
                    return source.label();
                }
            }
        }
        return "";
    }

    @Nullable
    private static TranscriptSearchIndex loadTrackIndex(
            String videoId,
            Object expectedEpoch,
            TranscriptExportSource chosen,
            CancelToken cancelToken
    ) throws Exception {
        String cacheKey = videoId + "|" + chosen.url();
        TranscriptSearchIndex cached = transcriptIndexCache.get(cacheKey);
        if (cached != null) return cached;

        String targetLang = chosen.target();
        if (targetLang == null) {
            JSONArray events = CaptionTrackRequest.fetchTimedTextEvents(chosen.url(), cancelToken);
            if (cancelToken.isCancelled()) return null;
            TranscriptSearchIndex index = TranscriptSearchIndex.parseJson3Events(events);
            if (!index.isEmpty() && expectedEpoch == AuthUtils.getAccountEpoch()) {
                transcriptIndexCache.put(cacheKey, index);
            }
            return index;
        }

        // Auto-translated track: YouTube's /api/timedtext rejects unauthenticated tlang= requests with HTTP 429.
        // Only try YouTube's tlang= endpoint first if caption cookies are configured; otherwise translate via TextTranslator.
        String cookies = CaptionCookiesPatch.getCookiesForRequest(chosen.url());
        if (cookies != null && !cookies.isEmpty()) {
            try {
                JSONArray events = CaptionTrackRequest.fetchTimedTextEvents(chosen.url(), cancelToken);
                if (cancelToken.isCancelled()) return null;
                TranscriptSearchIndex cookieIndex = TranscriptSearchIndex.parseJson3Events(events);
                if (!cookieIndex.isEmpty()) {
                    if (expectedEpoch == AuthUtils.getAccountEpoch()) {
                        transcriptIndexCache.put(cacheKey, cookieIndex);
                    }
                    return cookieIndex;
                }
            } catch (Exception ex) {
                if (cancelToken.isCancelled()) return null;
                Logger.printDebug(() -> "Timedtext tlang fetch with cookies failed, falling back to TextTranslator", ex);
            }
        }

        String sourceUrl = chosen.track().url();
        String sourceCacheKey = videoId + "|" + sourceUrl;
        TranscriptSearchIndex sourceIndex = transcriptIndexCache.get(sourceCacheKey);
        if (sourceIndex == null) {
            JSONArray srcEvents = CaptionTrackRequest.fetchTimedTextEvents(sourceUrl, cancelToken);
            if (cancelToken.isCancelled()) return null;
            sourceIndex = TranscriptSearchIndex.parseJson3Events(srcEvents);
            if (!sourceIndex.isEmpty() && expectedEpoch == AuthUtils.getAccountEpoch()) {
                transcriptIndexCache.put(sourceCacheKey, sourceIndex);
            }
        }
        if (sourceIndex.isEmpty()) {
            return sourceIndex;
        }

        TranscriptSearchIndex translatedIndex = translateSourceIndex(sourceIndex, targetLang, cancelToken);
        if (cancelToken.isCancelled()) return null;
        if (!translatedIndex.isEmpty() && expectedEpoch == AuthUtils.getAccountEpoch()) {
            transcriptIndexCache.put(cacheKey, translatedIndex);
        }
        return translatedIndex;
    }

    private static TranscriptSearchIndex translateSourceIndex(
            TranscriptSearchIndex sourceIndex,
            String targetLanguage,
            CancelToken cancelToken
    ) throws Exception {
        List<TranscriptSearchIndex.Cue> cues = sourceIndex.cues();
        List<String> cueTexts = new ArrayList<>(cues.size());
        for (TranscriptSearchIndex.Cue cue : cues) {
            cueTexts.add(cue.text());
        }

        String googleTarget = toGoogleTranslateTarget(targetLanguage);
        List<String> translatedAll = new ArrayList<>(cues.size());
        for (List<String> batch : TextTranslator.splitByCharacterBudget(
                cueTexts, TextTranslator.MAXIMUM_BATCH_CHARACTERS)) {
            if (cancelToken.isCancelled()) {
                throw new IOException("Caption request cancelled");
            }
            for (TextTranslator.Translation item : TextTranslator.translateTexts(batch, googleTarget)) {
                translatedAll.add(item.text());
            }
        }
        return sourceIndex.withTranslatedTexts(translatedAll);
    }

    private static String toGoogleTranslateTarget(String languageCode) {
        String resolved = TextTranslator.resolveLanguage(languageCode);
        String lower = resolved.toLowerCase(Locale.ROOT);
        if (lower.equals("zh-hans") || lower.startsWith("zh-hans-")) return "zh-CN";
        if (lower.equals("zh-hant") || lower.startsWith("zh-hant-")) return "zh-TW";
        return resolved;
    }

    private static void onTranscriptEmpty(int gen) {
        if (gen != taskGeneration) return;
        activeTask = null;
        sessionSources = List.of();
        sessionSelectedUrl = null;
        sessionLoadedUrl = null;
        sessionIndex = null;
        sessionHits = List.of();
        activeHitIndex = -1;
        syncFloatingBarAndSeekbar();
        if (activeSheet != null) {
            activeSheet.showMessage(str("morphe_transcript_search_no_transcript"));
        }
    }

    private static void onTranscriptError(int gen) {
        if (gen != taskGeneration) return;
        activeTask = null;
        if (sessionIndex != null && !sessionIndex.isEmpty() && sessionLoadedUrl != null) {
            sessionSelectedUrl = sessionLoadedUrl;
            if (activeSheet != null) {
                activeSheet.bindLoadedTrack(
                        currentSourceLabel(), sessionIndex.isTruncated(), sessionIndex.truncatedMinutes());
                activeSheet.updateResults(sessionIndex, sessionQuery, sessionHits, activeHitIndex);
            }
            Utils.showSnackbarShort(str("morphe_transcript_search_error"));
            return;
        }
        if (activeSheet != null) {
            activeSheet.showMessage(str("morphe_transcript_search_error"));
        }
    }

    private static void onTranscriptLoaded(
            int gen,
            List<TranscriptExportSource> sources,
            TranscriptExportSource chosen,
            TranscriptSearchIndex index
    ) {
        if (gen != taskGeneration) return;
        activeTask = null;
        sessionSources = sources;
        sessionSelectedUrl = chosen.url();
        sessionLoadedUrl = chosen.url();
        sessionIndex = index;

        if (index.isEmpty()) {
            sessionHits = List.of();
            activeHitIndex = -1;
            syncFloatingBarAndSeekbar();
            if (activeSheet != null) {
                activeSheet.bindLoadedTrack(chosen.label(), false, 0);
                activeSheet.showMessage(str("morphe_transcript_search_no_transcript"));
            }
            return;
        }

        if (activeSheet != null) {
            activeSheet.bindLoadedTrack(chosen.label(), index.isTruncated(), index.truncatedMinutes());
        }
        applyQuery(sessionQuery, true);
    }

    private static void applyQuery(String rawQuery, boolean preserveActiveHitIfValid) {
        sessionQuery = rawQuery == null ? "" : rawQuery;
        TranscriptSearchIndex index = sessionIndex;
        if (index == null || index.isEmpty()) {
            return;
        }

        String trimmed = sessionQuery.trim();
        if (trimmed.isEmpty()) {
            sessionHits = List.of();
            activeHitIndex = -1;
            syncFloatingBarAndSeekbar();
            refreshPanelButtonIconState();
            if (activeSheet != null) {
                activeSheet.updateResults(index, sessionQuery, sessionHits, activeHitIndex);
            }
            return;
        }

        long previousHitTimeMs = (preserveActiveHitIfValid && activeHitIndex >= 0 && activeHitIndex < sessionHits.size())
                ? sessionHits.get(activeHitIndex).timeMs()
                : -1L;

        List<SearchHit> hits = index.search(trimmed);
        sessionHits = hits;
        if (hits.isEmpty()) {
            activeHitIndex = -1;
        } else if (previousHitTimeMs >= 0L) {
            activeHitIndex = findClosestHitIndex(hits, previousHitTimeMs);
        } else {
            activeHitIndex = TranscriptSearchIndex.initialHitIndex(hits, VideoInformation.getVideoTime());
        }

        syncFloatingBarAndSeekbar();
        refreshPanelButtonIconState();
        if (activeSheet != null) {
            activeSheet.updateResults(index, sessionQuery, hits, activeHitIndex);
        }
    }

    private static int findClosestHitIndex(List<SearchHit> hits, long targetTimeMs) {
        int bestIdx = 0;
        long bestDiff = Long.MAX_VALUE;
        for (int i = 0, size = hits.size(); i < size; i++) {
            final long diff = Math.abs(hits.get(i).timeMs() - targetTimeMs);
            if (diff < bestDiff) {
                bestDiff = diff;
                bestIdx = i;
            }
        }
        return bestIdx;
    }

    private static void dismissActiveSheet() {
        if (activeSheet != null) {
            ActiveSheetUi sheet = activeSheet;
            activeSheet = null;
            sheet.dismiss();
        }
    }

    private static void selectHitAndSeek(int hitIndex, boolean dismissSheet, boolean fromManualStepOrPin) {
        if (hitIndex < 0 || hitIndex >= sessionHits.size() || sessionIndex == null) {
            return;
        }
        activeHitIndex = hitIndex;
        final long now = SystemClock.uptimeMillis();
        lastExplicitSeekUptimeMs = now;
        peekUntilUptimeMs = now + POST_SEEK_PEEK_MS;
        if (fromManualStepOrPin) {
            lastManualStepUptimeMs = now;
        }
        mainHandler.removeCallbacks(endPeekRunnable);
        mainHandler.postDelayed(endPeekRunnable, POST_SEEK_PEEK_MS + 40L);

        VideoInformation.seekTo(sessionHits.get(hitIndex).seekTargetMs());
        syncFloatingBarAndSeekbar();
        refreshPanelButtonIconState();

        if (dismissSheet) {
            dismissActiveSheet();
        } else if (activeSheet != null) {
            activeSheet.onActiveHitChanged(activeHitIndex);
        }
    }

    private static void seekToBrowseLine(SearchHit browseHit) {
        VideoInformation.seekTo(browseHit.seekTargetMs());
        dismissActiveSheet();
    }

    private static void stepMatch(int delta) {
        final int count = sessionHits.size();
        if (count == 0 || sessionIndex == null) return;
        int next = activeHitIndex + delta;
        if (next < 0) next = count - 1;
        else if (next >= count) next = 0;
        selectHitAndSeek(next, false, true);
    }

    private static void onSeekbarHoverChanged(int hoveredIdx) {
        seekbarHoveredHitIndex = hoveredIdx;
        TranscriptSearchBarView bar = barViewRef.get();
        if (bar == null) return;

        if (hoveredIdx >= 0 && hoveredIdx < sessionHits.size() && sessionIndex != null) {
            SearchHit hit = sessionHits.get(hoveredIdx);
            Snippet snippet = sessionIndex.buildSnippet(hit, BAR_HOVER_SNIPPET_CONTEXT_CHARS);
            bar.bindSeekbarHoverPreview(hoveredIdx, sessionHits.size(), formatTimestamp(hit.timeMs()), snippet);
            bar.updatePlacement();
            bar.setShownAnimated(true, false);
        } else {
            bar.clearSeekbarHoverPreview();
            syncFloatingBarVisibility(false);
        }
    }

    private static void syncActiveHitToPlaybackIfMoved() {
        if (sessionHits.isEmpty() || sessionIndex == null) return;
        final long now = SystemClock.uptimeMillis();
        if (now - lastExplicitSeekUptimeMs < PASSIVE_TRACK_GUARD_MS) {
            return;
        }
        final long currentVideoMs = VideoInformation.getVideoTime();
        if (currentVideoMs < 0L) return;

        if (activeHitIndex >= 0 && activeHitIndex < sessionHits.size()) {
            final long activeTimeMs = sessionHits.get(activeHitIndex).timeMs();
            if (Math.abs(currentVideoMs - activeTimeMs) <= 3_000L) {
                return;
            }
        }

        int latestPassed = -1;
        for (int i = 0, size = sessionHits.size(); i < size; i++) {
            if (sessionHits.get(i).timeMs() <= currentVideoMs + 600L) {
                latestPassed = i;
            } else {
                break;
            }
        }
        activeHitIndex = latestPassed >= 0 ? latestPassed : 0;
    }

    private static void syncFloatingBarVisibility(boolean immediate) {
        TranscriptSearchBarView bar = barViewRef.get();
        if (bar == null) return;

        if (!isActiveSession()) {
            bar.setShownAnimated(false, true);
            return;
        }

        final boolean peeking = SystemClock.uptimeMillis() < peekUntilUptimeMs;
        final boolean shouldShowBar = arePlayerControlsShown() || peeking || seekbarHoveredHitIndex >= 0;
        bar.updatePlacement();
        bar.setShownAnimated(shouldShowBar, immediate);
    }

    private static void syncFloatingBarAndSeekbar() {
        TranscriptSearchBarView bar = barViewRef.get();
        if (isActiveSession()) {
            final long lengthMs = VideoInformation.getVideoLength();
            final int clampedIndex = Math.max(0, Math.min(activeHitIndex, sessionHits.size() - 1));
            activeHitIndex = clampedIndex;

            if (bar != null) {
                bar.bindMatch(clampedIndex, sessionHits.size());
                if (seekbarHoveredHitIndex >= 0 && seekbarHoveredHitIndex < sessionHits.size()) {
                    SearchHit hovered = sessionHits.get(seekbarHoveredHitIndex);
                    bar.bindSeekbarHoverPreview(
                            seekbarHoveredHitIndex,
                            sessionHits.size(),
                            formatTimestamp(hovered.timeMs()),
                            sessionIndex.buildSnippet(hovered, BAR_HOVER_SNIPPET_CONTEXT_CHARS)
                    );
                }
            }
            syncFloatingBarVisibility(false);

            SeekbarBins bins = TranscriptSearchIndex.buildSeekbarBins(sessionHits, lengthMs, clampedIndex);
            TranscriptSearchSeekbarOverlay.updateBins(bins, sessionHits, lengthMs, clampedIndex);
        } else {
            if (bar != null) {
                bar.setShownAnimated(false, true);
            }
            TranscriptSearchSeekbarOverlay.updateBins(SeekbarBins.EMPTY, List.of(), 0L, -1);
        }
    }

    private record ActiveFetch(String videoId, @Nullable String requestedUrl, CancelToken cancelToken) {
    }

    // endregion

    // region Expandable match list bottom sheet

    private static final class ActiveSheetUi {
        private final Activity activity;
        private final SheetBottomDialog.SlideDialog dialog;
        private final EditText searchInput;
        private final TextView languageChip;
        private final TextView statusSummaryView;
        private final TextView truncationNoticeView;
        private final ProgressBar loadingSpinner;
        private final TextView emptyMessageView;
        private final ListView resultsListView;
        private final HitListAdapter adapter;
        private final Runnable debounceRunnable = this::onDebouncedQuery;

        private boolean suppressWatcher;
        private boolean userScrolledList;

        private void onDebouncedQuery() {
            applyQuery(searchInput.getText().toString(), false);
        }

        ActiveSheetUi(Activity activity, String initialQuery) {
            this.activity = activity;
            final int fgColor = ThemeUtils.getDialogTextColor();
            final boolean isDark = Utils.isDarkModeEnabled();

            LinearLayout mainLayout = SheetBottomDialog.createMainLayout(activity);
            mainLayout.setPadding(Dim.dp12, Dim.dp4, Dim.dp12, Dim.dp12);

            // Header row: title + language track chip.
            LinearLayout titleRow = new LinearLayout(activity);
            titleRow.setOrientation(LinearLayout.HORIZONTAL);
            titleRow.setGravity(Gravity.CENTER_VERTICAL);
            titleRow.setPadding(Dim.dp4, Dim.dp6, Dim.dp4, Dim.dp8);

            TextView titleView = new TextView(activity);
            titleView.setText(str("morphe_transcript_search_menu_title"));
            titleView.setTextColor(fgColor);
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
            titleView.setTypeface(Typeface.DEFAULT_BOLD);
            titleView.setSingleLine(true);
            titleView.setEllipsize(TextUtils.TruncateAt.END);
            titleRow.addView(titleView, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            languageChip = new TextView(activity);
            languageChip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            languageChip.setSingleLine(true);
            languageChip.setEllipsize(TextUtils.TruncateAt.END);
            languageChip.setMaxWidth(Dim.dp(180));
            languageChip.setGravity(Gravity.CENTER_VERTICAL);
            languageChip.setPadding(Dim.dp10, Dim.dp6, Dim.dp10, Dim.dp6);
            CustomDialog.setButtonColors(languageChip, false);
            languageChip.setVisibility(View.GONE);
            languageChip.setOnClickListener(v -> showLanguageChooser());
            titleRow.addView(languageChip, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            mainLayout.addView(titleRow);

            // Search input box using Morphe's shared dialog search bar.
            searchInput = CustomDialog.createSearchBar(activity, str("morphe_transcript_search_hint"), text -> {
                if (suppressWatcher) return;
                mainHandler.removeCallbacks(debounceRunnable);
                if (text.isEmpty()) {
                    applyQuery("", false);
                } else {
                    mainHandler.postDelayed(debounceRunnable, QUERY_DEBOUNCE_MS);
                }
            });
            searchInput.setInputType(InputType.TYPE_CLASS_TEXT);
            searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
            if (!initialQuery.isEmpty()) {
                suppressWatcher = true;
                searchInput.setText(initialQuery);
                searchInput.setSelection(initialQuery.length());
                suppressWatcher = false;
            }
            mainLayout.addView(searchInput, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            // Match count summary line + optional 512 KiB truncation notice.
            statusSummaryView = new TextView(activity);
            statusSummaryView.setTextColor(withAlpha(fgColor, 0xB8));
            statusSummaryView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            statusSummaryView.setPadding(Dim.dp6, Dim.dp6, Dim.dp6, Dim.dp4);
            statusSummaryView.setVisibility(View.GONE);
            mainLayout.addView(statusSummaryView);

            truncationNoticeView = new TextView(activity);
            truncationNoticeView.setTextColor(isDark ? COLOR_MATCH_HIGHLIGHT_FG_DARK : fgColor);
            truncationNoticeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            truncationNoticeView.setPadding(Dim.dp8, Dim.dp4, Dim.dp8, Dim.dp4);
            truncationNoticeView.setVisibility(View.GONE);
            mainLayout.addView(truncationNoticeView);

            // Fixed-height body container so typing never makes the sheet bounce vertically.
            FrameLayout bodyContainer = new FrameLayout(activity);
            LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Dim.pctHeight(SHEET_LIST_HEIGHT_PERCENT));
            bodyParams.topMargin = Dim.dp4;
            mainLayout.addView(bodyContainer, bodyParams);

            loadingSpinner = new ProgressBar(activity);
            loadingSpinner.setIndeterminate(true);
            loadingSpinner.setIndeterminateTintList(ColorStateList.valueOf(fgColor));
            bodyContainer.addView(loadingSpinner, new FrameLayout.LayoutParams(
                    Dim.dp36, Dim.dp36, Gravity.CENTER));

            emptyMessageView = new TextView(activity);
            emptyMessageView.setTextColor(withAlpha(fgColor, 0xB3));
            emptyMessageView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            emptyMessageView.setGravity(Gravity.CENTER);
            emptyMessageView.setPadding(Dim.dp24, Dim.dp16, Dim.dp24, Dim.dp16);
            emptyMessageView.setVisibility(View.GONE);
            bodyContainer.addView(emptyMessageView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            adapter = new HitListAdapter(activity, fgColor, isDark);
            resultsListView = new ListView(activity);
            resultsListView.setDivider(null);
            resultsListView.setDividerHeight(0);
            resultsListView.setVerticalScrollBarEnabled(true);
            resultsListView.setAdapter(adapter);
            resultsListView.setVisibility(View.GONE);
            resultsListView.setOnItemClickListener((parent, view, position, id) -> {
                hideKeyboard();
                if (!sessionQuery.trim().isEmpty()) {
                    selectHitAndSeek(position, true, false);
                } else if (position >= 0 && position < adapter.getCount()) {
                    seekToBrowseLine(adapter.getItem(position));
                }
            });
            resultsListView.setOnScrollListener(new AbsListView.OnScrollListener() {
                @Override
                public void onScrollStateChanged(AbsListView view, int scrollState) {
                    if (scrollState == AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) {
                        userScrolledList = true;
                        hideKeyboard();
                    }
                }

                @Override
                public void onScroll(AbsListView view, int firstVisibleItem, int visibleItemCount, int totalItemCount) {
                }
            });
            resultsListView.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                if (!userScrolledList && (bottom - top) != (oldBottom - oldTop)
                        && resultsListView.getVisibility() == View.VISIBLE) {
                    scrollToActiveHit();
                }
            });
            bodyContainer.addView(resultsListView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            searchInput.setOnEditorActionListener((v, actionId, event) -> {
                final boolean isEnter = event != null
                        && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_DOWN;
                if (actionId == EditorInfo.IME_ACTION_SEARCH
                        || actionId == EditorInfo.IME_ACTION_DONE
                        || isEnter) {
                    mainHandler.removeCallbacks(debounceRunnable);
                    applyQuery(searchInput.getText().toString(), true);
                    hideKeyboard();
                    if (!sessionHits.isEmpty() && activeHitIndex >= 0) {
                        selectHitAndSeek(activeHitIndex, true, false);
                    }
                    return true;
                }
                return false;
            });

            dialog = SheetBottomDialog.createSlideDialog(activity, mainLayout);
            Window window = dialog.getWindow();
            if (window != null) {
                window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                        | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
            }

            PipDismissHelper.dismissOnPip(dialog, () -> {
                mainHandler.removeCallbacks(debounceRunnable);
                if (activeSheet == this) {
                    activeSheet = null;
                }
                if (sessionHits.isEmpty() && activeTask != null) {
                    cancelActiveTask();
                }
            });
        }

        void show() {
            dialog.show();
            if (sessionQuery.isEmpty()) {
                searchInput.postDelayed(() -> {
                    if (!dialog.isShowing()) return;
                    searchInput.requestFocus();
                    InputMethodManager imm = (InputMethodManager)
                            activity.getSystemService(Context.INPUT_METHOD_SERVICE);
                    if (imm != null) {
                        imm.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT);
                    }
                }, 120L);
            }
        }

        boolean isShowing() {
            return dialog.isShowing();
        }

        void dismiss() {
            dialog.dismiss();
        }

        void dismissImmediately() {
            dialog.dismissImmediately();
        }

        private void hideKeyboard() {
            InputMethodManager imm = (InputMethodManager)
                    activity.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
            }
        }

        void showLoading() {
            loadingSpinner.setVisibility(View.VISIBLE);
            emptyMessageView.setVisibility(View.GONE);
            resultsListView.setVisibility(View.GONE);
            statusSummaryView.setVisibility(View.GONE);
        }

        void showMessage(String message) {
            loadingSpinner.setVisibility(View.GONE);
            resultsListView.setVisibility(View.GONE);
            statusSummaryView.setVisibility(View.GONE);
            emptyMessageView.setText(message);
            emptyMessageView.setVisibility(View.VISIBLE);
        }

        void bindLoadedTrack(String trackName, boolean truncated, int truncatedMinutes) {
            if (!trackName.isEmpty() && !sessionSources.isEmpty()) {
                final boolean multipleTracks = sessionSources.size() > 1;
                languageChip.setText(trackName);
                Drawable chevron = multipleTracks
                        ? new TranscriptSearchBarView.GlyphDrawable(
                        TranscriptSearchBarView.GlyphDrawable.KIND_CHEVRON_DOWN,
                        withAlpha(ThemeUtils.getCancelOrNeutralButtonTextColor(), 0xCC),
                        Dim.dp(12),
                        Dim.dp(1.6f))
                        : null;
                languageChip.setCompoundDrawablePadding(Dim.dp4);
                languageChip.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, chevron, null);
                languageChip.setClickable(multipleTracks);
                languageChip.setVisibility(View.VISIBLE);
            } else {
                languageChip.setVisibility(View.GONE);
            }

            if (truncated) {
                truncationNoticeView.setText(str("morphe_transcript_search_truncated",
                        String.valueOf(truncatedMinutes)));
                truncationNoticeView.setVisibility(View.VISIBLE);
            } else {
                truncationNoticeView.setVisibility(View.GONE);
            }
        }

        void updateResults(
                TranscriptSearchIndex index,
                String query,
                List<SearchHit> hits,
                int selectedHitIdx
        ) {
            loadingSpinner.setVisibility(View.GONE);
            userScrolledList = false;
            String trimmed = query == null ? "" : query.trim();
            if (trimmed.isEmpty()) {
                List<SearchHit> allLines = index.allLines();
                if (allLines.isEmpty()) {
                    resultsListView.setVisibility(View.GONE);
                    statusSummaryView.setVisibility(View.GONE);
                    emptyMessageView.setText(str("morphe_transcript_search_no_transcript"));
                    emptyMessageView.setVisibility(View.VISIBLE);
                    return;
                }
                int currentLineIdx = TranscriptSearchIndex.activeLineIndexAtTime(
                        allLines, VideoInformation.getVideoTime());
                String lineCountText = allLines.size() == 1
                        ? str("morphe_transcript_search_line_one")
                        : str("morphe_transcript_search_line_many", String.valueOf(allLines.size()));
                statusSummaryView.setText(lineCountText);
                statusSummaryView.setVisibility(View.VISIBLE);
                emptyMessageView.setVisibility(View.GONE);
                resultsListView.setVisibility(View.VISIBLE);
                adapter.bind(index, allLines, currentLineIdx);
                scrollToActiveHit();
                return;
            }

            if (hits.isEmpty()) {
                resultsListView.setVisibility(View.GONE);
                statusSummaryView.setVisibility(View.GONE);
                emptyMessageView.setText(str("morphe_transcript_search_no_matches"));
                emptyMessageView.setVisibility(View.VISIBLE);
                return;
            }

            String countText = hits.size() == 1
                    ? str("morphe_transcript_search_match_one")
                    : str("morphe_transcript_search_match_many", String.valueOf(hits.size()));
            statusSummaryView.setText(countText);
            statusSummaryView.setVisibility(View.VISIBLE);

            emptyMessageView.setVisibility(View.GONE);
            resultsListView.setVisibility(View.VISIBLE);
            adapter.bind(index, hits, selectedHitIdx);
            scrollToActiveHit();
        }

        void onActiveHitChanged(int selectedHitIdx) {
            userScrolledList = false;
            adapter.setSelectedHitIndex(selectedHitIdx);
            scrollToActiveHit();
        }

        void scrollToActiveHit() {
            final int idx = adapter.selectedHitIndex;
            if (idx >= 0 && idx < adapter.getCount() && resultsListView.getVisibility() == View.VISIBLE) {
                resultsListView.post(() -> resultsListView.setSelectionFromTop(idx, Dim.dp32));
            }
        }

        private void showLanguageChooser() {
            if (sessionSources.size() <= 1) return;
            String[] labels = new String[sessionSources.size()];
            for (int i = 0; i < labels.length; i++) {
                labels[i] = sessionSources.get(i).label();
            }
            CustomDialogListPreference.createActionListDialog(
                    activity,
                    str("morphe_copy_transcript_language_title"),
                    labels,
                    pickedIndex -> {
                        if (pickedIndex >= 0 && pickedIndex < sessionSources.size()) {
                            TranscriptExportSource picked = sessionSources.get(pickedIndex);
                            if (!picked.url().equals(sessionSelectedUrl)) {
                                sessionSelectedUrl = picked.url();
                                startLoadTranscript(sessionVideoId, picked.url());
                            }
                        }
                    }
            ).show();
        }
    }

    private static final class HitListAdapter extends BaseAdapter {
        private final Context context;
        private final int fgColor;
        private final boolean isDark;

        @Nullable
        private TranscriptSearchIndex index;
        private List<SearchHit> hits = List.of();
        int selectedHitIndex = -1;

        HitListAdapter(Context context, int fgColor, boolean isDark) {
            this.context = context;
            this.fgColor = fgColor;
            this.isDark = isDark;
        }

        void bind(TranscriptSearchIndex index, List<SearchHit> hits, int selectedHitIndex) {
            this.index = index;
            this.hits = hits;
            this.selectedHitIndex = selectedHitIndex;
            notifyDataSetChanged();
        }

        void setSelectedHitIndex(int selectedHitIndex) {
            this.selectedHitIndex = selectedHitIndex;
            notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return hits.size();
        }

        @Override
        public SearchHit getItem(int position) {
            return hits.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, @Nullable View convertView, ViewGroup parent) {
            RowHolder holder = (convertView != null && convertView.getTag() instanceof RowHolder existing)
                    ? existing
                    : createRowView();

            SearchHit hit = hits.get(position);
            final boolean isSelected = position == selectedHitIndex;

            if (isSelected) {
                holder.rowBg.setColor(isDark ? COLOR_ACTIVE_ROW_BG_DARK : COLOR_ACTIVE_ROW_BG_LIGHT);
                holder.rowBg.setStroke(Dim.dp1, withAlpha(COLOR_ACTIVE_ROW_ACCENT, 0x99));
            } else {
                holder.rowBg.setColor(Color.TRANSPARENT);
                holder.rowBg.setStroke(0, Color.TRANSPARENT);
            }

            holder.timeView.setText((isSelected ? "\u25B6 " : "") + formatTimestamp(hit.timeMs()));
            holder.timeView.setTextColor(isSelected ? COLOR_ACTIVE_ROW_ACCENT : fgColor);
            holder.timeBg.setColor(isSelected
                    ? withAlpha(COLOR_ACTIVE_ROW_ACCENT, 0x22)
                    : withAlpha(fgColor, 0x14));

            CharSequence chapter = ChaptersHookPatch.getChapterTitleAtTime(hit.cueStartMs());
            if (hit.isBrowseLine()) {
                if (Utils.isNotEmpty(chapter)) {
                    holder.metaView.setText(chapter);
                    holder.metaView.setVisibility(View.VISIBLE);
                } else {
                    holder.metaView.setText("");
                    holder.metaView.setVisibility(View.GONE);
                }
                if (index != null) {
                    holder.snippetView.setText(index.lineText(hit));
                }
                return holder.root;
            }

            holder.metaView.setVisibility(View.VISIBLE);
            String precisionStr = hit.precision() == Precision.WORD_TIME
                    ? str("morphe_transcript_search_precision_word")
                    : str("morphe_transcript_search_precision_line");
            String detailMeta = hit.occurrenceCount() > 1
                    ? "\u00D7" + hit.occurrenceCount() + "  \u00B7  " + precisionStr
                    : precisionStr;
            holder.metaView.setText(Utils.isNotEmpty(chapter)
                    ? chapter + "  \u00B7  " + detailMeta
                    : detailMeta);

            if (index != null) {
                Snippet snippet = index.buildSnippet(hit, SHEET_SNIPPET_CONTEXT_CHARS);
                SpannableStringBuilder sb = new SpannableStringBuilder(snippet.text());
                final int spanCount = snippet.spanCount();
                int[] starts = snippet.highlightStarts();
                int[] ends = snippet.highlightEnds();
                for (int i = 0; i < spanCount; i++) {
                    final int hStart = Math.max(0, Math.min(starts[i], sb.length()));
                    final int hEnd = Math.max(hStart, Math.min(ends[i], sb.length()));
                    if (hEnd > hStart) {
                        sb.setSpan(new StyleSpan(Typeface.BOLD), hStart, hEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        sb.setSpan(new BackgroundColorSpan(
                                        isDark ? COLOR_MATCH_HIGHLIGHT_BG_DARK : COLOR_MATCH_HIGHLIGHT_BG_LIGHT),
                                hStart, hEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        if (isDark) {
                            sb.setSpan(new ForegroundColorSpan(COLOR_MATCH_HIGHLIGHT_FG_DARK),
                                    hStart, hEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        }
                    }
                }
                holder.snippetView.setText(sb);
            }

            return holder.root;
        }

        private RowHolder createRowView() {
            LinearLayout root = new LinearLayout(context);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setPadding(Dim.dp10, Dim.dp8, Dim.dp10, Dim.dp8);
            GradientDrawable rowBg = new GradientDrawable();
            rowBg.setCornerRadius(Dim.dp10);
            root.setBackground(rowBg);

            LinearLayout topLine = new LinearLayout(context);
            topLine.setOrientation(LinearLayout.HORIZONTAL);
            topLine.setGravity(Gravity.CENTER_VERTICAL);

            TextView timeView = new TextView(context);
            timeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            timeView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            timeView.setPadding(Dim.dp6, Dim.dp2, Dim.dp6, Dim.dp2);
            timeView.setSingleLine(true);
            GradientDrawable timeBg = new GradientDrawable();
            timeBg.setCornerRadius(Dim.dp6);
            timeView.setBackground(timeBg);
            topLine.addView(timeView, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            TextView metaView = new TextView(context);
            metaView.setTextColor(withAlpha(fgColor, 0x9E));
            metaView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            metaView.setSingleLine(true);
            metaView.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams metaParams = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            metaParams.setMarginStart(Dim.dp8);
            topLine.addView(metaView, metaParams);

            root.addView(topLine, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            TextView snippetView = new TextView(context);
            snippetView.setTextColor(fgColor);
            snippetView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            snippetView.setMaxLines(2);
            snippetView.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams snippetParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            snippetParams.topMargin = Dim.dp4;
            root.addView(snippetView, snippetParams);

            RowHolder holder = new RowHolder(root, timeView, metaView, snippetView, rowBg, timeBg);
            root.setTag(holder);
            return holder;
        }
    }

    private record RowHolder(
            LinearLayout root,
            TextView timeView,
            TextView metaView,
            TextView snippetView,
            GradientDrawable rowBg,
            GradientDrawable timeBg
    ) {
    }

    static String formatTimestamp(long millis) {
        final long totalSeconds = Math.max(0L, millis / 1000L);
        final long hours = totalSeconds / 3600L;
        final long minutes = (totalSeconds % 3600L) / 60L;
        final long seconds = totalSeconds % 60L;
        return hours > 0L
                ? String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
                : String.format(Locale.US, "%d:%02d", minutes, seconds);
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    // endregion
}
