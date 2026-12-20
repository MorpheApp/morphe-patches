/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6567
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Objects;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.misc.MediaTime;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.captions.TranscriptSearchIndex.SearchHit;
import app.morphe.extension.youtube.patches.captions.TranscriptSearchLoader.Transcript;
import app.morphe.extension.youtube.patches.utils.FlyoutUtils;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.EngagementPanel;
import app.morphe.extension.youtube.shared.PlayerControlsVisibility;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.ShortsPlayerState;

/**
 * Searches the transcript of the video in the regular player. {@link TranscriptSearchSheet} has the
 * search field and the matches. The matches stay on the player after the sheet is closed, with
 * {@link TranscriptSearchBarView} and {@link TranscriptSearchSeekbarOverlay}.
 * <p>
 * All fields are only used on the main thread, unless noted.
 */
@SuppressWarnings("unused")
public final class TranscriptSearchPatch {

    private static final String PANEL_BUTTON_TAG = "morphe_transcript_search_button";

    /**
     * Time the bar is shown after a seek to a match, also if the player controls are hidden.
     */
    private static final int BAR_AFTER_SEEK_MILLISECONDS = 2_400;

    /**
     * Time after a seek to a match where the video time can still be the time before the seek.
     */
    private static final int SEEK_SETTLE_MILLISECONDS = 1_800;

    /**
     * Distance of the video time to the selected match where the match stays selected.
     */
    private static final int SELECTED_HIT_TOLERANCE_MILLISECONDS = 3_000;
    private static final int PASSED_HIT_TOLERANCE_MILLISECONDS = 600;

    private static final int BAR_SNIPPET_CONTEXT_CHARS = 18;

    private record LoadTask(@Nullable String sourceLabel) {
    }

    private static boolean initialized;

    private static WeakReference<TranscriptSearchBarView> barRef = new WeakReference<>(null);
    private static WeakReference<ImageView> panelButtonRef = new WeakReference<>(null);
    @Nullable
    private static TranscriptSearchSheet sheet;

    /**
     * Also read by the background thread, which stops if its task is replaced.
     */
    @Nullable
    private static volatile LoadTask loadTask;

    /**
     * Video of the transcript and the search.
     */
    private static String searchVideoId = "";
    @Nullable
    private static Transcript transcript;
    private static String query = "";
    private static List<SearchHit> hits = List.of();
    private static int activeHitIndex = -1;
    private static long lastSeekUptime;

    private TranscriptSearchPatch() {
    }

    public static boolean isEnabled() {
        return CaptionsActive.captions() && Settings.TRANSCRIPT_SEARCH.get();
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     *
     * @param overlay Layout over the video of the regular player.
     */
    public static void initializeOverlay(ViewGroup overlay) {
        if (!isEnabled()) return;

        try {
            if (!initialized) {
                initialized = true;
                VideoInformation.onVideoIdChange.addObserver(videoId -> Utils.runOnMainThreadNowOrLater(() -> {
                    if (!videoId.equals(searchVideoId)) closeSearch();
                }));
                PlayerType.getOnChange().addObserver(type -> Utils.runOnMainThreadNowOrLater(() -> {
                    if (ShortsPlayerState.isOpen()) dismissSheet();
                    updatePlayer();
                }));
                PlayerControlsVisibility.getOnChange().addObserver(visibility -> Utils.runOnMainThreadNowOrLater(() -> {
                    if (arePlayerControlsShown()) selectHitOfVideoTime();
                    updatePlayer();
                }));
            }

            TranscriptSearchBarView bar = new TranscriptSearchBarView(overlay.getContext(),
                    () -> seekToNextHit(-1),
                    () -> seekToNextHit(1),
                    TranscriptSearchPatch::openSearch,
                    TranscriptSearchPatch::closeSearch);
            overlay.addView(bar, TranscriptSearchBarView.createLayoutParams());
            barRef = new WeakReference<>(bar);
            updatePlayer();
        } catch (Exception ex) {
            Logger.printException(() -> "initializeOverlay failure", ex);
        }
    }

    /**
     * Injection point.
     *
     * @param barRect Bounds of the bar in the seekbar view.
     */
    public static void onSeekbarLayout(View seekbar, Rect barRect) {
        if (!isEnabled()) return;

        try {
            TranscriptSearchSeekbarOverlay.onSeekbarLayout(seekbar, barRect);
        } catch (Exception ex) {
            Logger.printException(() -> "onSeekbarLayout failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onSeekbarTouchEvent(View seekbar, MotionEvent event) {
        if (!isEnabled()) return;

        try {
            TranscriptSearchSeekbarOverlay.onSeekbarTouchEvent(seekbar, event);
        } catch (Exception ex) {
            Logger.printException(() -> "onSeekbarTouchEvent failure", ex);
        }
    }

    /**
     * Called by {@link FlyoutUtils}.
     */
    public static int addFlyoutButton(Object flyoutPanel, int nextButtonIndex,
                                      boolean isTopFlyout, boolean isShortFlyout) {
        if (!isEnabled() || !Settings.TRANSCRIPT_SEARCH_FLYOUT.get()
                || !isTopFlyout || isShortFlyout || !isRegularPlayerOpen()) {
            return nextButtonIndex;
        }

        return FlyoutUtils.addFlyoutButton(
                flyoutPanel,
                ResourceUtils.getDrawable(TranscriptSearchBarView.ICON_SEARCH),
                str("morphe_transcript_search_menu_title"),
                view -> {
                    FlyoutUtils.dismissFlyout();
                    openSearch();
                },
                nextButtonIndex
        );
    }

    /**
     * Called by {@link CopyTranscriptPatch} after the header of an engagement panel is set up.
     */
    static void updatePanelButton(ViewGroup headerRow, ImageView closeButton) {
        final boolean visible = isRegularPlayerOpen()
                && CopyTranscriptPatch.isTranscriptPanel(EngagementPanel.getLastOpenedPanelId());
        ImageView button = headerRow.findViewWithTag(PANEL_BUTTON_TAG);
        if (button == null) {
            if (!visible) return;
            Drawable icon = ResourceUtils.getDrawableOrThrow("morphe_transcript_search_button").mutate();
            button = CopyTranscriptPatch.createHeaderButton(headerRow, closeButton, PANEL_BUTTON_TAG,
                    icon, "morphe_transcript_search_menu_title", view -> openSearch(), null);
        }
        button.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (visible) {
            panelButtonRef = new WeakReference<>(button);
            updatePanelButtonIcon();
        }
    }

    /**
     * The icon is filled while there are matches.
     */
    private static void updatePanelButtonIcon() {
        ImageView button = panelButtonRef.get();
        if (button != null) button.setImageLevel(hasHitsOfPlayer() ? 1 : 0);
    }

    private static boolean isRegularPlayerOpen() {
        return PlayerType.getCurrent().isMaximizedOrFullscreen() && !ShortsPlayerState.isOpen();
    }

    private static boolean arePlayerControlsShown() {
        PlayerControlsVisibility visibility = PlayerControlsVisibility.getCurrent();
        return visibility == PlayerControlsVisibility.PLAYER_CONTROLS_VISIBILITY_SHOWN
                || visibility == PlayerControlsVisibility.PLAYER_CONTROLS_VISIBILITY_WILL_SHOW;
    }

    private static boolean hasHitsOfPlayer() {
        return !hits.isEmpty() && isRegularPlayerOpen() && searchVideoId.equals(VideoInformation.getVideoId());
    }

    /**
     * Opens the search of the video in the regular player.
     */
    public static void openSearch() {
        if (!CaptionsActive.captions()) return;
        try {
            String videoId = VideoInformation.getVideoId();
            Activity activity = Utils.getActivity();
            if (sheet != null || !isRegularPlayerOpen() || videoId.isEmpty()
                    || activity == null || activity.isFinishing()) {
                return;
            }

            if (!videoId.equals(searchVideoId)) {
                closeSearch();
                searchVideoId = videoId;
                transcript = null;
            }

            TranscriptSearchSheet newSheet = new TranscriptSearchSheet(activity, query);
            newSheet.show();
            sheet = newSheet;
            if (transcript == null) {
                loadTranscript(null);
            } else {
                selectHitOfVideoTime();
                updateSheet();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "openSearch failure", ex);
        }
    }

    /**
     * Removes the matches from the player. The transcript is kept, to search the same video again.
     */
    private static void closeSearch() {
        loadTask = null;
        dismissSheet();
        query = "";
        hits = List.of();
        activeHitIndex = -1;
        updatePlayer();
    }

    private static void dismissSheet() {
        TranscriptSearchSheet currentSheet = sheet;
        if (currentSheet != null) {
            sheet = null;
            currentSheet.dismissImmediately();
        }
    }

    static void onSheetDismissed(TranscriptSearchSheet dismissedSheet) {
        if (sheet != dismissedSheet) return;
        sheet = null;
        // Without a match nothing else shows the transcript.
        if (hits.isEmpty()) loadTask = null;
    }

    /**
     * @param sourceLabel Label of the language to load, or null for the default.
     */
    static void loadTranscript(@Nullable String sourceLabel) {
        if (sheet != null) sheet.showLoading();
        LoadTask currentTask = loadTask;
        if (currentTask != null && Objects.equals(currentTask.sourceLabel, sourceLabel)) return;

        String videoId = searchVideoId;
        LoadTask task = new LoadTask(sourceLabel);
        loadTask = task;
        Utils.runOnBackgroundThread(() -> {
            try {
                Transcript loaded = TranscriptSearchLoader.load(videoId, sourceLabel, () -> loadTask == task);
                Utils.runOnMainThread(() -> {
                    if (loadTask == task) onTranscriptLoaded(loaded);
                });
            } catch (Exception ex) {
                // Not printException, as this is usually a connection error.
                Logger.printInfo(() -> "Could not load the transcript of " + videoId, ex);
                Utils.runOnMainThread(() -> {
                    if (loadTask == task) onTranscriptError();
                });
            }
        });
    }

    private static void onTranscriptLoaded(@Nullable Transcript loaded) {
        loadTask = null;
        transcript = loaded;
        search(query, true);
    }

    private static void onTranscriptError() {
        loadTask = null;
        if (transcript == null) {
            if (sheet != null) sheet.showMessage(str("morphe_transcript_search_error"));
        } else {
            // Keep the language that was used before.
            updateSheet();
            Utils.showSnackbarShort(str("morphe_transcript_search_error"));
        }
    }

    /**
     * @param keepActiveHit If the match closest to the selected match is selected,
     *                      otherwise the next match of the video.
     */
    static void search(String newQuery, boolean keepActiveHit) {
        final long activeHitTime = keepActiveHit && activeHitIndex >= 0 ? hits.get(activeHitIndex).timeMs() : -1;
        query = newQuery;
        hits = transcript == null ? List.of() : transcript.index().search(newQuery);
        activeHitIndex = activeHitTime < 0
                ? TranscriptSearchIndex.initialHitIndex(hits, VideoInformation.getVideoTime())
                : TranscriptSearchIndex.closestHitIndex(hits, activeHitTime);
        updatePlayer();
        // Keep showing that the transcript is loading.
        if (loadTask == null) updateSheet();
    }

    private static void updateSheet() {
        if (sheet == null) return;
        if (transcript == null) {
            sheet.showMessage(str("morphe_transcript_search_no_transcript"));
        } else {
            sheet.showTranscript(transcript, query, hits, activeHitIndex);
        }
    }

    /**
     * Seeks to the selected match, such as when search is pressed on the keyboard.
     *
     * @return If there is a match.
     */
    static boolean seekToActiveHit() {
        if (activeHitIndex < 0) return false;
        seekToHit(activeHitIndex);
        return true;
    }

    private static void seekToNextHit(int direction) {
        if (!hits.isEmpty()) seekToHit(Math.floorMod(activeHitIndex + direction, hits.size()));
    }

    static void seekToHit(int hitIndex) {
        if (hitIndex >= hits.size()) return; // The search changed since the tap.

        activeHitIndex = hitIndex;
        lastSeekUptime = SystemClock.uptimeMillis();
        VideoInformation.seekTo(hits.get(hitIndex).seekTargetMs());
        updatePlayer();
        Utils.runOnMainThreadDelayed(TranscriptSearchPatch::updateBar, BAR_AFTER_SEEK_MILLISECONDS);
    }

    /**
     * Selects the last match the video has passed, unless the video is still close to the selected match.
     */
    private static void selectHitOfVideoTime() {
        if (hits.isEmpty() || SystemClock.uptimeMillis() - lastSeekUptime < SEEK_SETTLE_MILLISECONDS) return;

        final long videoTime = VideoInformation.getVideoTime();
        if (videoTime < 0 || Math.abs(videoTime - hits.get(activeHitIndex).timeMs())
                <= SELECTED_HIT_TOLERANCE_MILLISECONDS) {
            return;
        }
        activeHitIndex = TranscriptSearchIndex.indexAtTime(hits, videoTime + PASSED_HIT_TOLERANCE_MILLISECONDS);
    }

    /**
     * Updates everything that shows the matches outside the sheet.
     */
    private static void updatePlayer() {
        final boolean hasHits = hasHitsOfPlayer();
        TranscriptSearchSeekbarOverlay.update(hasHits ? hits : List.of(),
                hasHits ? VideoInformation.getVideoLength() : 0, activeHitIndex);
        updateBar();
        updatePanelButtonIcon();
    }

    static void updateBar() {
        TranscriptSearchBarView bar = barRef.get();
        if (bar == null) return;
        Transcript currentTranscript = transcript;
        if (currentTranscript == null || !hasHitsOfPlayer()) {
            bar.hide();
            return;
        }

        final int hoveredHitIndex = TranscriptSearchSeekbarOverlay.getHoveredHitIndex();
        if (hoveredHitIndex >= 0) {
            SearchHit hit = hits.get(hoveredHitIndex);
            bar.setPreview(hoveredHitIndex, hits.size(), MediaTime.format(hit.timeMs()),
                    currentTranscript.index().buildSnippet(hit, BAR_SNIPPET_CONTEXT_CHARS));
        } else {
            bar.setMatch(activeHitIndex, hits.size());
        }
        bar.updatePlacement();
        bar.setShown(hoveredHitIndex >= 0 || arePlayerControlsShown()
                || SystemClock.uptimeMillis() - lastSeekUptime < BAR_AFTER_SEEK_MILLISECONDS);
    }
}
