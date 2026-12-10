/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5197
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.ghostplay;

import static app.morphe.extension.shared.StringRef.str;

import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;

import com.google.android.libraries.youtube.media.interfaces.HttpHeader;
import com.google.protobuf.InvalidProtocolBufferException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPInputStream;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.shared.patches.MediaHttpHeader;
import app.morphe.extension.shared.patches.MediaHttpRequest;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.AddToPlaylistButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.AddToPlaylistEndpoint;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.CompactChannelBarModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.CompactChannelBarViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ComponentType;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.DislikeButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.Element;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.InnertubeCommand;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.InnertubeCommandHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LikeButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LikeEndpoint;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LikeStatusEntityKey;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LikeTarget;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupViewModelHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.QuickActionButton;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.QuickActionsModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ReelActionBarViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ReelChannelBarViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ReelMetapanelItem;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ReelMetapanelViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ReelPlayerOverlayViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.SignInEndpoint;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.SubscribeButtonContent;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.SubscribeButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ToggleButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarData;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarItem;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarItemContent;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarLikeDislike;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarOverflow;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarViewModel;
import app.morphe.extension.youtube.patches.LoadVideoPatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.utils.FeedVideoCardsPatch;
import app.morphe.extension.youtube.patches.utils.FlyoutUtils;
import app.morphe.extension.youtube.patches.utils.requests.MarkWatchedRequest;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.NavigationBar;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.videoplayer.GhostPlayButton;

/**
 * Ghost mode: watch specific videos, Shorts, search opens, channels, or whole sessions
 * without affecting YouTube watch history or recommendations, while keeping the current
 * account and settings intact.
 */
@SuppressWarnings("unused")
public final class GhostPlayPatch {

    /**
     * Short-tap behavior of the Ghost mode player overlay button.
     */
    public enum PlayerButtonAction {
        TOGGLE,
        SAVE_TO_HISTORY
    }

    private static final int MAX_TRACKED_GHOST_VIDEOS = 128;
    private static final long HISTORY_SAVE_DELAY_MS = 2_500L;
    private static final long HISTORY_PERIODIC_SAVE_MS = 10_000L;
    private static final long PENDING_LAUNCH_WINDOW_MS = 15_000L;
    private static final long MIN_RESUME_POSITION_MS = 5_000L;

    private static final String INNERTUBE_PATH = "/youtubei/v1/";
    private static final String HEADER_AUTHORIZATION = "authorization";
    private static final String HEADER_PAGE_ID = "x-goog-pageid";
    private static final String HEADER_COOKIE = "cookie";
    private static final String HEADER_VISITOR_ID = "x-goog-visitor-id";

    // Protobuf wire constants for reading videoId from InnerTube request bodies.
    private static final int VIDEO_ID_FIELD = 2;
    private static final int PLAYER_REQUEST_FIELD = 2;
    private static final int WIRE_TYPE_VARINT = 0;
    private static final int WIRE_TYPE_64BIT = 1;
    private static final int WIRE_TYPE_LENGTH_DELIMITED = 2;
    private static final int WIRE_TYPE_32BIT = 5;
    private static final int GZIP_MAGIC_FIRST = 0x1F;
    private static final int GZIP_MAGIC_SECOND = 0x8B;

    /**
     * Video IDs explicitly marked for per-video ghost protection (flyout, local history,
     * auto-Shorts, auto-Search, auto-Channel). Session-wide mode does not populate this set
     * so turning Ghost mode OFF immediately restores normal tracking for previously watched videos.
     */
    private static final Set<String> ghostVideoIds = newVideoIdSet();

    /**
     * Ghost video IDs saved to YouTube watch history during this app session.
     */
    private static final Set<String> savedToHistoryVideoIds = newVideoIdSet();

    /**
     * Video IDs being saved to YouTube watch history. Main thread only.
     */
    private static final Set<String> savingToHistoryVideoIds = new HashSet<>();

    /**
     * Video IDs of the watch pages and of the Shorts loaded without the signed in account.
     * The Save button of these pages signs in, instead of saving the video.
     */
    private static final Set<String> anonymousWatchPageVideoIds = newVideoIdSet();

    /**
     * Shorts loaded without the signed in account whose video is chosen by the server, as the first Short
     * of the Shorts tab. The video ID is only in the response, so the overlay of each of these Shorts
     * adds its video ID to {@link #anonymousWatchPageVideoIds}.
     */
    private static final AtomicInteger anonymousShortsWithoutVideoId = new AtomicInteger();

    /**
     * Template of the action bar of the watch page, and of its collapsed version
     * (compactify_video_action_bar.e).
     */
    private static final String VIDEO_ACTION_BAR_TEMPLATE = "video_action_bar.e";

    /**
     * Template of the channel bar of the watch page (contains the Subscribe button).
     */
    private static final String COMPACT_CHANNEL_BAR_TEMPLATE = "compact_channel_bar.e";

    /**
     * Template of the fullscreen quick actions bar (contains Save, Like, Dislike).
     */
    private static final String QUICK_ACTIONS_TEMPLATE = "quick_actions.e";

    /**
     * Template of the buttons and texts over a Short of the Shorts player.
     */
    private static final String REEL_PLAYER_OVERLAY_TEMPLATE = "reel_player_overlay.e";

    /**
     * Standalone Shorts templates used on older YouTube versions instead of {@link #REEL_PLAYER_OVERLAY_TEMPLATE}.
     */
    private static final String REEL_ACTION_BAR_TEMPLATE = "reel_action_bar.e";
    private static final String REEL_METAPANEL_TEMPLATE = "reel_metapanel.e";

    /**
     * Start of the visibility key of the Shorts player overlay, which ends with the video ID of the Short.
     */
    private static final String REEL_VIDEO_ID_KEY_PREFIX = "reel_content_visibility_trigger_condition:";

    private static final int LIKE_STATUS_LIKE = 0;
    private static final int LIKE_STATUS_DISLIKE = 1;
    private static final int LIKE_STATUS_INDIFFERENT = 2;

    private static volatile boolean runtimeInitialized = false;
    private static volatile long timedGhostUntilMs = 0L;

    @Nullable
    private static volatile String pendingGhostVideoId;
    private static volatile long pendingGhostUntilMs = 0L;

    @Nullable
    private static volatile String pendingToastVideoId;

    /**
     * Ghost video whose position is saved to the local history.
     */
    @Nullable
    private static volatile String activeGhostHistoryVideoId;

    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static final Runnable periodicHistorySaver = new Runnable() {
        @Override
        public void run() {
            String videoId = activeGhostHistoryVideoId;
            if (videoId == null || !isEnabled() || !Settings.GHOST_PLAY_LOCAL_HISTORY.get()) {
                return;
            }
            String currentId = getCurrentVideoId();
            if (!videoId.equals(currentId)) {
                return;
            }
            if (PlayerType.getCurrent().isNoneOrHidden()) {
                return;
            }
            captureAndSaveCurrentVideo(videoId);
            mainHandler.postDelayed(this, HISTORY_PERIODIC_SAVE_MS);
        }
    };

    private GhostPlayPatch() {
    }

    /**
     * @return A thread safe set that keeps the last {@link #MAX_TRACKED_GHOST_VIDEOS} video IDs.
     */
    private static Set<String> newVideoIdSet() {
        return Collections.newSetFromMap(
                Collections.synchronizedMap(new LinkedHashMap<>(32, 0.75f, true) {
                    @Override
                    protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                        return size() > MAX_TRACKED_GHOST_VIDEOS;
                    }
                })
        );
    }

    private static void ensureRuntimeInitialized() {
        if (runtimeInitialized) {
            return;
        }
        synchronized (GhostPlayPatch.class) {
            if (runtimeInitialized) {
                return;
            }
            runtimeInitialized = true;
            try {
                if (!Settings.GHOST_PLAY_PERSIST_MODE.get() && Settings.GHOST_PLAY_MODE_ACTIVE.get()) {
                    Settings.GHOST_PLAY_MODE_ACTIVE.save(false);
                }
                VideoInformation.onChannelIdChange.addObserver((String channelId) ->
                        markCurrentVideoIfMatchesChannel());
            } catch (Exception ex) {
                Logger.printException(() -> "GhostPlayPatch.ensureRuntimeInitialized failure", ex);
            }
        }
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    public static boolean isEnabled() {
        if (!isPatchIncluded()) {
            return false;
        }
        ensureRuntimeInitialized();
        return Settings.GHOST_PLAY_ENABLED.get();
    }

    public static boolean isSessionGhostActive() {
        if (!isEnabled()) {
            return false;
        }
        if (Settings.GHOST_PLAY_MODE_ACTIVE.get()) {
            return true;
        }
        long until = timedGhostUntilMs;
        if (until > 0L) {
            if (System.currentTimeMillis() < until) {
                return true;
            }
            timedGhostUntilMs = 0L;
            refreshAllUi();
        }
        return false;
    }

    public static long getTimedGhostRemainingMinutes() {
        long until = timedGhostUntilMs;
        if (until <= 0L) {
            return 0L;
        }
        long diff = until - System.currentTimeMillis();
        if (diff <= 0L) {
            timedGhostUntilMs = 0L;
            refreshAllUi();
            return 0L;
        }
        return (diff + 59_999L) / 60_000L;
    }

    public static void setSessionGhostMode(boolean enabled) {
        ensureRuntimeInitialized();
        Settings.GHOST_PLAY_MODE_ACTIVE.save(enabled);
        if (!enabled) {
            timedGhostUntilMs = 0L;
            pendingGhostVideoId = null;
            pendingGhostUntilMs = 0L;
            unmarkCurrentVideo();
        } else {
            String currentId = getCurrentVideoId();
            if (Utils.isNotEmpty(currentId)) {
                scheduleLocalHistoryRecording(currentId);
            }
        }
        refreshAllUi();
    }

    public static void toggleSessionGhostMode() {
        boolean next = !isSessionGhostActive();
        setSessionGhostMode(next);
        Utils.showSnackbarShort(str(next
                ? "morphe_ghost_play_session_on_toast"
                : "morphe_ghost_play_session_off_toast"));
    }

    public static boolean isPlayerButtonSaveActionActive() {
        return isEnabled()
                && Settings.GHOST_PLAY_PLAYER_BUTTON_ACTION.get() == PlayerButtonAction.SAVE_TO_HISTORY
                && !AuthUtils.isNotLoggedIn()
                && isCurrentVideoGhost();
    }

    public static boolean isCurrentVideoSavedToHistory() {
        return isVideoSavedToHistory(getCurrentVideoId());
    }

    /**
     * Handles a short tap on the video player overlay button according to the configured action.
     */
    public static void onPlayerButtonShortClick() {
        if (!isPlayerButtonSaveActionActive()) {
            toggleFromPlayerButton();
            return;
        }
        if (isCurrentVideoSavedToHistory()) {
            Utils.showSnackbarShort(str("morphe_ghost_play_already_saved_to_history_toast"));
            return;
        }
        saveCurrentVideoToHistory(null);
    }

    /**
     * Toggles Ghost protection when tapped from the video player overlay button.
     */
    public static void toggleFromPlayerButton() {
        if (isSessionGhostActive()) {
            setSessionGhostMode(false);
            Utils.showSnackbarShort(str("morphe_ghost_play_session_off_toast"));
        } else if (isCurrentVideoGhost()) {
            pendingGhostVideoId = null;
            pendingGhostUntilMs = 0L;
            unmarkCurrentVideo();
            refreshAllUi();
            Utils.showSnackbarShort(str("morphe_ghost_play_video_off_toast"));
        } else {
            setSessionGhostMode(true);
            Utils.showSnackbarShort(str("morphe_ghost_play_session_on_toast"));
        }
    }

    public static void cancelTimerKeepGhostOn() {
        ensureRuntimeInitialized();
        timedGhostUntilMs = 0L;
        Settings.GHOST_PLAY_MODE_ACTIVE.save(true);
        refreshAllUi();
        Utils.showSnackbarShort(str("morphe_ghost_play_timer_cancelled_keep_on_toast"));
    }

    public static void enableTimedGhostMode(int minutes) {
        ensureRuntimeInitialized();
        if (minutes <= 0) {
            timedGhostUntilMs = 0L;
            Settings.GHOST_PLAY_MODE_ACTIVE.save(false);
        } else {
            Settings.GHOST_PLAY_MODE_ACTIVE.save(false);
            timedGhostUntilMs = System.currentTimeMillis() + (minutes * 60_000L);
            String currentId = getCurrentVideoId();
            if (Utils.isNotEmpty(currentId)) {
                scheduleLocalHistoryRecording(currentId);
            }
        }
        refreshAllUi();
    }

    public static void markGhostVideo(@Nullable String videoId) {
        if (Utils.isNotEmpty(videoId)) {
            ghostVideoIds.add(videoId);
        }
    }

    public static void unmarkGhostVideo(@Nullable String videoId) {
        if (Utils.isNotEmpty(videoId)) {
            ghostVideoIds.remove(videoId);
        }
    }

    private static void unmarkCurrentVideo() {
        unmarkGhostVideo(VideoInformation.getStartingOrPlayingVideoId());
        unmarkGhostVideo(VideoInformation.getVideoId());
        clearActiveHistoryTracking();
    }

    public static boolean isPendingGhostActive() {
        String pending = pendingGhostVideoId;
        if (pending == null) {
            return false;
        }
        if (System.currentTimeMillis() <= pendingGhostUntilMs) {
            return true;
        }
        pendingGhostVideoId = null;
        return false;
    }

    public static boolean isGhostVideo(@Nullable String videoId) {
        if (!isEnabled()) {
            return false;
        }
        if (isSessionGhostActive()) {
            return true;
        }
        return Utils.isNotEmpty(videoId) && ghostVideoIds.contains(videoId);
    }

    public static boolean isCurrentVideoGhost() {
        if (!isEnabled()) {
            return false;
        }
        if (isSessionGhostActive()) {
            return true;
        }
        String startingId = VideoInformation.getStartingOrPlayingVideoId();
        if (Utils.isNotEmpty(startingId) && ghostVideoIds.contains(startingId)) {
            return true;
        }
        String playingId = VideoInformation.getVideoId();
        if (Utils.isNotEmpty(playingId) && ghostVideoIds.contains(playingId)) {
            return true;
        }
        return isPendingGhostActive();
    }

    /**
     * Marks the currently playing video protected if it belongs to a saved auto-ghost channel.
     */
    public static void markCurrentVideoIfMatchesChannel() {
        if (!isEnabled()) {
            return;
        }
        try {
            String videoId = getCurrentVideoId();
            if (!Utils.isNotEmpty(videoId)) {
                return;
            }
            String channelId = VideoInformation.getChannelId();
            String channelName = VideoInformation.getChannelName();
            if (GhostChannelStore.contains(channelId, channelName)) {
                markGhostVideo(videoId);
                scheduleLocalHistoryRecording(videoId);
                GhostPlayButton.refreshButtonState();
                Logger.printDebug(() -> "Auto-ghosted video by channel rule: " + channelName + " (" + channelId + ")");
            }
        } catch (Exception ex) {
            Logger.printException(() -> "markCurrentVideoIfMatchesChannel failure", ex);
        }
    }

    /**
     * Marks a video that is about to open as a ghost video, so that its first requests are already protected.
     */
    static void prepareGhostLaunch(String videoId) {
        ensureRuntimeInitialized();
        markGhostVideo(videoId);
        pendingGhostVideoId = videoId;
        pendingGhostUntilMs = System.currentTimeMillis() + PENDING_LAUNCH_WINDOW_MS;
        pendingToastVideoId = videoId;
    }

    /**
     * Launches a video directly in Ghost mode from a flyout menu or local history.
     */
    public static void playVideoInGhostMode(String videoId, long resumeMillis) {
        if (!Utils.isNotEmpty(videoId)) {
            return;
        }
        prepareGhostLaunch(videoId);

        StringBuilder url = new StringBuilder("https://www.youtube.com/watch?v=").append(videoId);
        if (resumeMillis >= MIN_RESUME_POSITION_MS) {
            url.append("&t=").append(resumeMillis / 1000L).append('s');
        }

        boolean closeCurrent = !PlayerType.getCurrent().isNoneOrHidden();
        LoadVideoPatch.openUrl(url.toString(), closeCurrent);
        scheduleButtonRefresh();
    }

    /**
     * Called from FlyoutUtils when building video menus in feeds, search, history, and related lists.
     */
    public static int addFlyoutButton(Object flyoutPanel, int index, String videoId) {
        if (!isEnabled() || !Settings.GHOST_PLAY_FLYOUT_BUTTON.get() || !Utils.isNotEmpty(videoId)) {
            return index;
        }

        int drawableId = ResourceUtils.getIdentifier(ResourceType.DRAWABLE, "morphe_ghost_play_flyout");
        Drawable icon = drawableId != 0 ? Utils.getContext().getDrawable(drawableId) : null;
        if (icon == null) {
            return index;
        }

        return FlyoutUtils.addFlyoutButton(
                flyoutPanel,
                icon,
                str("morphe_ghost_play_flyout_action"),
                v -> {
                    FlyoutUtils.dismissFlyout();
                    playVideoInGhostMode(videoId, 0L);
                },
                index
        );
    }

    /**
     * Injection point (PlayerResponseMethodHookPatch Hook.VideoId).
     */
    public static void onVideoResponse(@Nullable String videoId, boolean isShortAndOpeningOrPlaying) {
        if (!isEnabled() || !Utils.isNotEmpty(videoId)) {
            return;
        }
        try {
            if (isSessionGhostActive()) {
                return;
            }
            if (videoId.equals(pendingGhostVideoId)) {
                markGhostVideo(videoId);
                return;
            }
            if (isShortAndOpeningOrPlaying && Settings.GHOST_PLAY_AUTO_SHORTS.get()) {
                markGhostVideo(videoId);
                Logger.printDebug(() -> "Auto-ghosted Short: " + videoId);
                return;
            }
            if (!isShortAndOpeningOrPlaying
                    && Settings.GHOST_PLAY_AUTO_SEARCH.get()
                    && NavigationBar.isSearchBarActive()) {
                markGhostVideo(videoId);
                Logger.printDebug(() -> "Auto-ghosted video opened from search: " + videoId);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onVideoResponse failure", ex);
        }
    }

    /**
     * Injection point (startVideoInformerPatch).
     */
    public static void onVideoStarted() {
        if (!isEnabled()) {
            return;
        }
        try {
            clearActiveHistoryTracking();

            final String resolvedVideoId = getCurrentVideoId();
            if (!Utils.isNotEmpty(resolvedVideoId)) {
                scheduleButtonRefresh();
                return;
            }

            if (resolvedVideoId.equals(pendingGhostVideoId)) {
                markGhostVideo(resolvedVideoId);
                pendingGhostVideoId = null;
                pendingGhostUntilMs = 0L;
            }

            if (GhostChannelStore.contains(VideoInformation.getChannelId(), VideoInformation.getChannelName())) {
                markGhostVideo(resolvedVideoId);
                Logger.printDebug(() -> "Auto-ghosted video by channel: "
                        + VideoInformation.getChannelName() + " (" + resolvedVideoId + ")");
            }

            if (isGhostVideo(resolvedVideoId)) {
                if (resolvedVideoId.equals(pendingToastVideoId)) {
                    pendingToastVideoId = null;
                    Utils.showSnackbarShort(str("morphe_ghost_play_video_active_toast"));
                }
                scheduleLocalHistoryRecording(resolvedVideoId);
            }

            scheduleButtonRefresh();
        } catch (Exception ex) {
            Logger.printException(() -> "onVideoStarted failure", ex);
        }
    }

    /**
     * Injection point in VideoStats2Client, VideoStats3Client, and PtrackingClient.
     */
    public static boolean shouldBlockStats(@Nullable String videoId) {
        if (!isEnabled()) {
            return false;
        }
        boolean block = isSessionGhostActive()
                || (Utils.isNotEmpty(videoId) && ghostVideoIds.contains(videoId))
                || (!Utils.isNotEmpty(videoId) && isCurrentVideoGhost());
        if (block) {
            Logger.printDebug(() -> "Blocked playback/watchtime stats for ghost video: " + videoId);
        }
        return block;
    }

    /**
     * Injection point (MediaRequestPatch hookMediaRequest with replacesRequest = true).
     */
    public static MediaHttpRequest onMediaRequest(@Nullable MediaHttpRequest request, @Nullable Object callbacks) {
        if (request == null || !isEnabled() || !Settings.GHOST_PLAY_ANONYMIZE_REQUESTS.get()) {
            return request;
        }
        try {
            String url = request.patch_getUrl();
            if (url == null || url.isEmpty() || !isNativeGhostTargetUrl(url)) {
                return request;
            }
            boolean protect = isSessionGhostActive() || isCurrentVideoGhost();
            if (!protect) {
                String id = extractQueryParam(url, "docid");
                if (id == null) id = extractQueryParam(url, "v");
                if (id == null) id = extractQueryParam(url, "id");
                if (id != null && ghostVideoIds.contains(id)) {
                    protect = true;
                }
            }
            if (!protect) {
                return request;
            }
            ArrayList<HttpHeader> headers = request.patch_getHeaders();
            if (headers == null || headers.isEmpty()) {
                return request;
            }
            ArrayList<HttpHeader> filtered = new ArrayList<>(headers.size());
            boolean modified = false;
            for (HttpHeader h : headers) {
                if (h instanceof MediaHttpHeader mh) {
                    String name = mh.patch_getName();
                    if (name != null && isAuthOrVisitorHeader(name)) {
                        modified = true;
                        continue;
                    }
                }
                filtered.add(h);
            }
            return modified ? request.patch_withBodyAndHeaders(request.patch_getBody(), filtered) : request;
        } catch (Exception ex) {
            Logger.printException(() -> "GhostPlayPatch.onMediaRequest failure", ex);
            return request;
        }
    }

    static boolean isNativeGhostTargetUrl(String url) {
        return url.contains("/youtubei/v1/player")
                || url.contains("/youtubei/v1/reel/reel_item_watch")
                || url.contains("/youtubei/v1/get_watch")
                || url.contains("/initplayback")
                || url.contains("/api/stats/")
                || url.contains("/ptracking");
    }

    /**
     * Injection point (BuildRequestPatch hookBuildRequest with hookHeader=true, includeBody=true, highPriority=true).
     */
    public static Map<String, String> overrideRequestHeaders(
            @Nullable String url,
            @Nullable Map<String, String> headers,
            @Nullable byte[] body
    ) {
        if (!isEnabled() || url == null || headers == null || headers.isEmpty()) {
            return headers;
        }
        try {
            // The account hook runs after this hook, and is given the headers without the account.
            // Saving to watch history needs the account headers.
            AuthUtils.setRequestHeaders(url, headers);
            // A search sent with the account is saved to its search history.
            // Not a playback request, so it does not depend on the setting to anonymize them.
            if (isSearchRequest(url)) {
                if (!isSessionGhostActive()) {
                    return headers;
                }
                Logger.printDebug(() -> "Search without the account in Ghost mode");
                return stripAuthHeaders(headers);
            }
            if (!Settings.GHOST_PLAY_ANONYMIZE_REQUESTS.get()) {
                return headers;
            }
            return processRequestHeaders(
                    url,
                    headers,
                    body,
                    isSessionGhostActive(),
                    Settings.GHOST_PLAY_AUTO_SHORTS.get(),
                    Settings.GHOST_PLAY_AUTO_SEARCH.get() && NavigationBar.isSearchBarActive(),
                    isCurrentVideoGhost(),
                    isPendingGhostActive()
            );
        } catch (Exception ex) {
            Logger.printException(() -> "overrideRequestHeaders failure", ex);
            return headers;
        }
    }

    /**
     * Core header anonymization logic, separated for deterministic unit testing.
     */
    static Map<String, String> processRequestHeaders(
            String url,
            Map<String, String> headers,
            @Nullable byte[] body,
            boolean sessionActive,
            boolean autoShorts,
            boolean autoSearchNow,
            boolean currentVideoGhost,
            boolean pendingGhostActive
    ) {
        if (!sessionActive && !autoShorts && !autoSearchNow && !currentVideoGhost
                && !pendingGhostActive && ghostVideoIds.isEmpty()) {
            return headers;
        }

        String path = extractPath(url);
        if (path == null) {
            return headers;
        }

        if (path.contains("/api/stats/watchtime")
                || path.contains("/api/stats/playback")
                || path.contains("/api/stats/delayplay")
                || path.contains("/api/stats/atr")
                || path.contains("/ptracking")
                || path.contains("/initplayback")) {
            String docId = extractQueryParam(url, "docid");
            if (docId == null) {
                docId = extractQueryParam(url, "v");
            }
            if (sessionActive || currentVideoGhost || pendingGhostActive
                    || (docId != null && ghostVideoIds.contains(docId))) {
                return stripAuthHeaders(headers);
            }
            return headers;
        }

        if (!path.startsWith(INNERTUBE_PATH)) {
            return headers;
        }

        if (path.contains("/log_event")) {
            return (sessionActive || currentVideoGhost || pendingGhostActive)
                    ? stripAuthHeaders(headers)
                    : headers;
        }

        if (path.contains("/navigation/resolve_url")) {
            return (sessionActive || pendingGhostActive)
                    ? stripAuthHeaders(headers)
                    : headers;
        }

        boolean isReelWatch = path.contains("reel/reel_item_watch");
        boolean isGetWatch = path.contains("get_watch");
        boolean isPlayer = path.endsWith("/player");
        boolean isNext = path.endsWith("/next");

        if (!isReelWatch && !isGetWatch && !isPlayer && !isNext) {
            return headers;
        }

        String videoId = extractQueryParam(url, "id");
        if ((videoId == null || videoId.isEmpty()) && body != null && body.length > 0) {
            videoId = readVideoIdFromBody(body, isReelWatch || isGetWatch);
        }

        if (!sessionActive) {
            if (isReelWatch && autoShorts && videoId != null && !videoId.isEmpty()) {
                ghostVideoIds.add(videoId);
            } else if (!isReelWatch && autoSearchNow && (isPlayer || isGetWatch) && videoId != null && !videoId.isEmpty()) {
                ghostVideoIds.add(videoId);
            }
        }

        boolean idMatched = videoId != null && !videoId.isEmpty() && ghostVideoIds.contains(videoId);
        boolean shouldAnonymize = sessionActive
                || idMatched
                || (isReelWatch && autoShorts)
                || (pendingGhostActive && (videoId == null || videoId.isEmpty()));
        if (!shouldAnonymize) {
            return headers;
        }

        if ((isNext || isGetWatch || isReelWatch) && videoId != null && !videoId.isEmpty() && hasAuthorizationHeader(headers)) {
            anonymousWatchPageVideoIds.add(videoId);
        } else if (isReelWatch && (videoId == null || videoId.isEmpty()) && hasAuthorizationHeader(headers)) {
            anonymousShortsWithoutVideoId.incrementAndGet();
        }
        return stripAuthHeaders(headers);
    }

    private static boolean hasAuthorizationHeader(Map<String, String> headers) {
        for (String key : headers.keySet()) {
            if (HEADER_AUTHORIZATION.equalsIgnoreCase(key)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Injection point.
     * <p>
     * Watch pages and Shorts loaded without the account have action buttons (Save, Subscribe,
     * Shorts Like/Dislike, and fullscreen quick-action Save) whose commands sign in instead of
     * performing the action. Replaces those sign-in commands with their signed-in equivalents so
     * users can save, subscribe, and like/dislike without leaving Ghost mode.
     */
    public static byte[] restoreSaveButton(byte[] bytes) {
        if (anonymousWatchPageVideoIds.isEmpty() && anonymousShortsWithoutVideoId.get() == 0) {
            return bytes;
        }
        return restoreActionButtons(bytes, FeedVideoCardsPatch.getElementText(bytes));
    }

    static byte[] restoreActionButtons(byte[] bytes, String elementText) {
        if (anonymousWatchPageVideoIds.isEmpty() && anonymousShortsWithoutVideoId.get() == 0) {
            return bytes;
        }
        if (!elementText.contains(VIDEO_ACTION_BAR_TEMPLATE)
                && !elementText.contains(COMPACT_CHANNEL_BAR_TEMPLATE)
                && !elementText.contains(QUICK_ACTIONS_TEMPLATE)
                && !elementText.contains(REEL_PLAYER_OVERLAY_TEMPLATE)
                && !elementText.contains(REEL_ACTION_BAR_TEMPLATE)
                && !elementText.contains(REEL_METAPANEL_TEMPLATE)) {
            return bytes;
        }

        try {
            Element element = Element.parseFrom(bytes);
            ComponentType componentType = element.getType().getComponentType();
            ElementModel model = componentType.getModel();
            ElementModel newModel;
            if (model.hasVideoActionBarModel()) {
                // Action bar that is not collapsed, such as on tablets.
                VideoActionBarModel actionBarModel = model.getVideoActionBarModel();
                VideoActionBarData data = actionBarModel.getVideoActionBarData();
                List<VideoActionBarItem> actions = withActionCommands(data.getActionsList());
                if (actions == null) {
                    return bytes;
                }
                newModel = model.toBuilder()
                        .setVideoActionBarModel(actionBarModel.toBuilder()
                                .setVideoActionBarData(data.toBuilder().clearActions().addAllActions(actions)))
                        .build();
            } else if (model.hasCompactChannelBarModel()) {
                CompactChannelBarModel channelBar = model.getCompactChannelBarModel();
                CompactChannelBarViewModel viewModel = channelBar.getViewModel().getCompactChannelBarViewModel();
                SubscribeButtonViewModel subButton = withSubscribeCommand(
                        viewModel.getSubscribeButton().getSubscribeButtonViewModel());
                if (subButton == null) {
                    return bytes;
                }
                newModel = model.toBuilder()
                        .setCompactChannelBarModel(channelBar.toBuilder()
                                .setViewModel(channelBar.getViewModel().toBuilder()
                                        .setCompactChannelBarViewModel(viewModel.toBuilder()
                                                .setSubscribeButton(viewModel.getSubscribeButton().toBuilder()
                                                        .setSubscribeButtonViewModel(subButton)))))
                        .build();
            } else if (model.hasQuickActionsModel()) {
                QuickActionsModel quickActions = model.getQuickActionsModel();
                QuickActionsModel.Builder updated = null;
                for (int i = 0, count = quickActions.getQuickActionButtonsCount(); i < count; i++) {
                    QuickActionButton qab = quickActions.getQuickActionButtons(i);
                    VideoActionBarItemContent content = withActionCommand(qab.getButton());
                    if (content != qab.getButton()) {
                        if (updated == null) updated = quickActions.toBuilder();
                        updated.setQuickActionButtons(i, qab.toBuilder().setButton(content));
                    }
                }
                if (updated == null) {
                    return bytes;
                }
                newModel = model.toBuilder().setQuickActionsModel(updated).build();
            } else {
                LockupModel lockupModel = model.getLockupModel();
                LockupViewModelHolder viewModel = lockupModel.getViewModel();
                LockupViewModelHolder.Builder newViewModel;
                if (viewModel.hasReelPlayerOverlayViewModel()) {
                    ReelPlayerOverlayViewModel overlay = withShortsOverlayCommands(viewModel.getReelPlayerOverlayViewModel());
                    if (overlay == null) {
                        return bytes;
                    }
                    newViewModel = viewModel.toBuilder().setReelPlayerOverlayViewModel(overlay);
                } else if (viewModel.hasReelActionBarViewModel()) {
                    ReelActionBarViewModel actionBar = withStandaloneShortsActionBarCommands(viewModel.getReelActionBarViewModel());
                    if (actionBar == null) {
                        return bytes;
                    }
                    newViewModel = viewModel.toBuilder().setReelActionBarViewModel(actionBar);
                } else if (viewModel.hasReelMetapanelViewModel()) {
                    ReelMetapanelViewModel metapanel = withShortsMetapanelCommands(viewModel.getReelMetapanelViewModel());
                    if (metapanel == null) {
                        return bytes;
                    }
                    newViewModel = viewModel.toBuilder().setReelMetapanelViewModel(metapanel);
                } else {
                    VideoActionBarViewModel actionBar = viewModel.getVideoActionBarViewModel();
                    List<VideoActionBarItem> actions = withActionCommands(actionBar.getActionsList());
                    VideoActionBarItemContent subItem = actionBar.hasSubscribeButton()
                            ? withActionCommand(actionBar.getSubscribeButton())
                            : null;
                    boolean subChanged = subItem != null && subItem != actionBar.getSubscribeButton();
                    if (actions == null && !subChanged) {
                        return bytes;
                    }
                    VideoActionBarViewModel.Builder actionBarBuilder = actionBar.toBuilder();
                    if (actions != null) {
                        actionBarBuilder.clearActions().addAllActions(actions);
                    }
                    if (subChanged) {
                        actionBarBuilder.setSubscribeButton(subItem);
                    }
                    newViewModel = viewModel.toBuilder().setVideoActionBarViewModel(actionBarBuilder);
                }
                newModel = model.toBuilder()
                        .setLockupModel(lockupModel.toBuilder().setViewModel(newViewModel))
                        .build();
            }

            return element.toBuilder()
                    .setType(element.getType().toBuilder()
                            .setComponentType(componentType.toBuilder().setModel(newModel)))
                    .build().toByteArray();
        } catch (InvalidProtocolBufferException ex) {
            Logger.printException(() -> "restoreSaveButton failure", ex);
            return bytes;
        }
    }

    /**
     * @return The actions with sign-in commands replaced, or null if no button changed.
     */
    @Nullable
    private static List<VideoActionBarItem> withActionCommands(List<VideoActionBarItem> actions) {
        List<VideoActionBarItem> newActions = null;
        for (int i = 0, count = actions.size(); i < count; i++) {
            VideoActionBarItem action = actions.get(i);
            VideoActionBarItemContent content = withActionCommand(action.getContent());
            if (content != action.getContent()) {
                if (newActions == null) newActions = new ArrayList<>(actions);
                newActions.set(i, action.toBuilder().setContent(content).build());
            }
        }
        return newActions;
    }

    /**
     * @return The same content if it has no sign-in action button to restore.
     */
    private static VideoActionBarItemContent withActionCommand(VideoActionBarItemContent content) {
        if (content.hasOverflow()) {
            // The buttons of the minimal layout, and the items of its menu.
            VideoActionBarOverflow overflow = content.getOverflow();
            VideoActionBarOverflow.Builder builder = null;
            for (int i = 0, count = overflow.getShownItemsCount(); i < count; i++) {
                VideoActionBarItemContent item = withActionCommand(overflow.getShownItems(i));
                if (item != overflow.getShownItems(i)) {
                    if (builder == null) builder = overflow.toBuilder();
                    builder.setShownItems(i, item);
                }
            }
            for (int i = 0, count = overflow.getMenuItemsCount(); i < count; i++) {
                VideoActionBarItemContent item = withActionCommand(overflow.getMenuItems(i));
                if (item != overflow.getMenuItems(i)) {
                    if (builder == null) builder = overflow.toBuilder();
                    builder.setMenuItems(i, item);
                }
            }
            return builder == null ? content : content.toBuilder().setOverflow(builder).build();
        }

        if (content.hasSaveButton()) {
            AddToPlaylistButtonViewModel saveButton = content.getSaveButton();
            ToggleButtonViewModel toggleButton = saveButton.getToggleButtonViewModel().getToggleButtonViewModel();
            SignInEndpoint signIn = signInEndpoint(toggleButton.getDefaultButtonViewModel().getButtonViewModel().getOnTap());
            if (signIn == null) {
                return content;
            }
            String videoId = signIn.getNextEndpoint().getWatchEndpoint().getVideoId();
            if (videoId.isEmpty() || !anonymousWatchPageVideoIds.contains(videoId)) {
                return content;
            }
            return content.toBuilder()
                    .setSaveButton(saveButton.toBuilder()
                            .setToggleButtonViewModel(saveButton.getToggleButtonViewModel().toBuilder()
                                    .setToggleButtonViewModel(toggleButtonWithSaveCommand(toggleButton, videoId))))
                    .build();
        }

        if (content.hasSubscribeButton()) {
            try {
                CompactChannelBarViewModel channelBar = CompactChannelBarViewModel.parseFrom(content.getSubscribeButton());
                SubscribeButtonViewModel subButton = withSubscribeCommand(
                        channelBar.getSubscribeButton().getSubscribeButtonViewModel());
                if (subButton == null) {
                    return content;
                }
                CompactChannelBarViewModel updated = channelBar.toBuilder()
                        .setSubscribeButton(channelBar.getSubscribeButton().toBuilder()
                                .setSubscribeButtonViewModel(subButton))
                        .build();
                return content.toBuilder().setSubscribeButton(updated.toByteString()).build();
            } catch (InvalidProtocolBufferException ex) {
                return content;
            }
        }

        if (content.hasLikeDislikeButtons()) {
            VideoActionBarLikeDislike pair = content.getLikeDislikeButtons();
            VideoActionBarItemContent like = withActionCommand(pair.getLikeButton());
            VideoActionBarItemContent dislike = withActionCommand(pair.getDislikeButton());
            if (like == pair.getLikeButton() && dislike == pair.getDislikeButton()) {
                return content;
            }
            return content.toBuilder()
                    .setLikeDislikeButtons(pair.toBuilder()
                            .setLikeButton(like)
                            .setDislikeButton(dislike))
                    .build();
        }

        if (content.hasLikeButton()) {
            LikeButtonViewModel likeButton = content.getLikeButton();
            ToggleButtonViewModel toggleButton = likeButton.getToggleButtonViewModel().getToggleButtonViewModel();
            SignInEndpoint signIn = signInEndpoint(toggleButton.getDefaultButtonViewModel().getButtonViewModel().getOnTap());
            if (signIn == null) {
                return content;
            }
            String videoId = signIn.getNextEndpoint().getWatchEndpoint().getVideoId();
            if (videoId.isEmpty() || !anonymousWatchPageVideoIds.contains(videoId)) {
                return content;
            }
            return content.toBuilder()
                    .setLikeButton(likeButton.toBuilder()
                            .setToggleButtonViewModel(likeButton.getToggleButtonViewModel().toBuilder()
                                    .setToggleButtonViewModel(toggleButtonWithLikeCommand(toggleButton, videoId, LIKE_STATUS_LIKE))))
                    .build();
        }

        if (content.hasDislikeButton()) {
            DislikeButtonViewModel dislikeButton = content.getDislikeButton();
            ToggleButtonViewModel toggleButton = dislikeButton.getToggleButtonViewModel().getToggleButtonViewModel();
            SignInEndpoint signIn = signInEndpoint(toggleButton.getDefaultButtonViewModel().getButtonViewModel().getOnTap());
            if (signIn == null) {
                return content;
            }
            String videoId = signIn.getNextEndpoint().getWatchEndpoint().getVideoId();
            if (videoId.isEmpty() || !anonymousWatchPageVideoIds.contains(videoId)) {
                return content;
            }
            return content.toBuilder()
                    .setDislikeButton(dislikeButton.toBuilder()
                            .setToggleButtonViewModel(dislikeButton.getToggleButtonViewModel().toBuilder()
                                    .setToggleButtonViewModel(toggleButtonWithLikeCommand(toggleButton, videoId, LIKE_STATUS_DISLIKE))))
                    .build();
        }

        return content;
    }

    /**
     * Unwraps a signed-out Subscribe button's {@code signInEndpoint.nextEndpoint} when it holds a
     * {@code subscribeEndpoint}, and clears {@code isSignedOut} so the button toggles normally.
     *
     * @return The updated SubscribeButtonViewModel, or null if unchanged.
     */
    @Nullable
    private static SubscribeButtonViewModel withSubscribeCommand(SubscribeButtonViewModel subButton) {
        if (!subButton.hasSubscribeButtonContent()) {
            return null;
        }
        SubscribeButtonContent subContent = subButton.getSubscribeButtonContent();
        SignInEndpoint signIn = signInEndpoint(subContent.getOnTapCommand());
        if (signIn == null || !signIn.hasNextEndpoint() || !signIn.getNextEndpoint().hasSubscribeEndpoint()) {
            return null;
        }
        Logger.printDebug(() -> "Restoring Subscribe button command in Ghost mode");
        InnertubeCommandHolder subscribeCommand = InnertubeCommandHolder.newBuilder()
                .setInnertubeCommand(signIn.getNextEndpoint())
                .build();
        return subButton.toBuilder()
                .setSubscribeButtonContent(subContent.toBuilder().setOnTapCommand(subscribeCommand))
                .clearIsSignedOut()
                .build();
    }

    /**
     * Restores Save, Like, Dislike, and Subscribe buttons on an anonymously loaded Shorts overlay.
     *
     * @return The updated overlay, or null if no button changed.
     */
    @Nullable
    private static ReelPlayerOverlayViewModel withShortsOverlayCommands(ReelPlayerOverlayViewModel overlay) {
        // The buttons of a Short sign in without the video, which is only in the key of the overlay.
        String key = overlay.getContentVisibilityTriggerConditionIdentifier();
        if (!key.startsWith(REEL_VIDEO_ID_KEY_PREFIX)) {
            return null;
        }
        String videoId = key.substring(REEL_VIDEO_ID_KEY_PREFIX.length());

        ReelActionBarViewModel updatedActionBar = withShortsActionBarCommands(
                overlay.getActionBar().getReelActionBarViewModel(), videoId);
        ReelMetapanelViewModel updatedMetapanel = null;
        if (overlay.hasMetapanel()) {
            ReelMetapanelViewModel candidate = withShortsMetapanelCommands(
                    overlay.getMetapanel().getReelMetapanelViewModel());
            if (candidate != null && (anonymousWatchPageVideoIds.contains(videoId)
                    || claimAnonymousShortWithoutVideoId(videoId))) {
                updatedMetapanel = candidate;
            }
        }

        if (updatedActionBar == null && updatedMetapanel == null) {
            return null;
        }
        ReelPlayerOverlayViewModel.Builder overlayBuilder = overlay.toBuilder();
        if (updatedActionBar != null) {
            overlayBuilder.setActionBar(overlay.getActionBar().toBuilder()
                    .setReelActionBarViewModel(updatedActionBar));
        }
        if (updatedMetapanel != null) {
            overlayBuilder.setMetapanel(overlay.getMetapanel().toBuilder()
                    .setReelMetapanelViewModel(updatedMetapanel));
        }
        return overlayBuilder.build();
    }

    /**
     * Restores Save, Like, and Dislike buttons on a standalone Shorts action bar element
     * ({@code reel_action_bar.e}), extracting the video ID from the Like button's entity key.
     */
    @Nullable
    private static ReelActionBarViewModel withStandaloneShortsActionBarCommands(ReelActionBarViewModel actionBar) {
        String videoId = null;
        for (int i = 0, count = actionBar.getButtonsCount(); i < count; i++) {
            VideoActionBarItemContent button = actionBar.getButtons(i);
            if (button.hasLikeButton()) {
                videoId = extractVideoIdFromLikeStatusEntityKey(button.getLikeButton().getLikeStatusEntityKey());
                if (videoId != null) {
                    break;
                }
            }
        }
        if (videoId == null) {
            return null;
        }
        return withShortsActionBarCommands(actionBar, videoId);
    }

    @Nullable
    private static ReelActionBarViewModel withShortsActionBarCommands(
            ReelActionBarViewModel actionBar,
            String videoId
    ) {
        boolean knownAnonymousShort = anonymousWatchPageVideoIds.contains(videoId);
        ReelActionBarViewModel.Builder actionBarBuilder = null;
        for (int i = 0, count = actionBar.getButtonsCount(); i < count; i++) {
            VideoActionBarItemContent button = actionBar.getButtons(i);
            VideoActionBarItemContent updatedButton = null;
            if (button.hasToggleButton() && signInEndpoint(
                    button.getToggleButton().getDefaultButtonViewModel().getButtonViewModel().getOnTap()) != null) {
                if (!knownAnonymousShort) {
                    if (!claimAnonymousShortWithoutVideoId(videoId)) return null;
                    knownAnonymousShort = true;
                }
                updatedButton = button.toBuilder()
                        .setToggleButton(toggleButtonWithSaveCommand(button.getToggleButton(), videoId))
                        .build();
            } else if (button.hasLikeButton() && signInEndpoint(
                    button.getLikeButton().getToggleButtonViewModel().getToggleButtonViewModel()
                            .getDefaultButtonViewModel().getButtonViewModel().getOnTap()) != null) {
                if (!knownAnonymousShort) {
                    if (!claimAnonymousShortWithoutVideoId(videoId)) return null;
                    knownAnonymousShort = true;
                }
                LikeButtonViewModel likeButton = button.getLikeButton();
                ToggleButtonViewModel toggle = likeButton.getToggleButtonViewModel().getToggleButtonViewModel();
                updatedButton = button.toBuilder()
                        .setLikeButton(likeButton.toBuilder()
                                .setToggleButtonViewModel(likeButton.getToggleButtonViewModel().toBuilder()
                                        .setToggleButtonViewModel(toggleButtonWithLikeCommand(toggle, videoId, LIKE_STATUS_LIKE))))
                        .build();
            } else if (button.hasDislikeButton() && signInEndpoint(
                    button.getDislikeButton().getToggleButtonViewModel().getToggleButtonViewModel()
                            .getDefaultButtonViewModel().getButtonViewModel().getOnTap()) != null) {
                if (!knownAnonymousShort) {
                    if (!claimAnonymousShortWithoutVideoId(videoId)) return null;
                    knownAnonymousShort = true;
                }
                DislikeButtonViewModel dislikeButton = button.getDislikeButton();
                ToggleButtonViewModel toggle = dislikeButton.getToggleButtonViewModel().getToggleButtonViewModel();
                updatedButton = button.toBuilder()
                        .setDislikeButton(dislikeButton.toBuilder()
                                .setToggleButtonViewModel(dislikeButton.getToggleButtonViewModel().toBuilder()
                                        .setToggleButtonViewModel(toggleButtonWithLikeCommand(toggle, videoId, LIKE_STATUS_DISLIKE))))
                        .build();
            }
            if (updatedButton != null) {
                if (actionBarBuilder == null) actionBarBuilder = actionBar.toBuilder();
                actionBarBuilder.setButtons(i, updatedButton);
            }
        }
        return actionBarBuilder == null ? null : actionBarBuilder.build();
    }

    @Nullable
    private static ReelMetapanelViewModel withShortsMetapanelCommands(ReelMetapanelViewModel metapanel) {
        ReelMetapanelViewModel.Builder metapanelBuilder = null;
        for (int i = 0, count = metapanel.getMetadataItemsCount(); i < count; i++) {
            ReelMetapanelItem item = metapanel.getMetadataItems(i);
            if (!item.hasReelChannelBarViewModel()) {
                continue;
            }
            ReelChannelBarViewModel channelBar = item.getReelChannelBarViewModel();
            if (!channelBar.hasSubscribeButton()) {
                continue;
            }
            SubscribeButtonViewModel subButton = withSubscribeCommand(
                    channelBar.getSubscribeButton().getSubscribeButtonViewModel());
            if (subButton == null) {
                continue;
            }
            if (metapanelBuilder == null) metapanelBuilder = metapanel.toBuilder();
            metapanelBuilder.setMetadataItems(i, item.toBuilder()
                    .setReelChannelBarViewModel(channelBar.toBuilder()
                            .setSubscribeButton(channelBar.getSubscribeButton().toBuilder()
                                    .setSubscribeButtonViewModel(subButton))));
        }
        return metapanelBuilder == null ? null : metapanelBuilder.build();
    }

    @Nullable
    private static String extractVideoIdFromLikeStatusEntityKey(@Nullable String entityKey) {
        if (entityKey == null || entityKey.isEmpty()) {
            return null;
        }
        try {
            String normalized = entityKey
                    .replace("%3D", "")
                    .replace("%3d", "")
                    .replace("%2B", "-")
                    .replace("%2b", "-")
                    .replace("%2F", "_")
                    .replace("%2f", "_")
                    .replace('+', '-')
                    .replace('/', '_')
                    .replace("=", "")
                    .trim();
            byte[] decoded = Base64.getUrlDecoder().decode(normalized);
            String videoId = LikeStatusEntityKey.parseFrom(decoded).getVideoId();
            return videoId.isEmpty() ? null : videoId;
        } catch (IllegalArgumentException | InvalidProtocolBufferException ex) {
            return null;
        }
    }

    private static boolean claimAnonymousShortWithoutVideoId(String videoId) {
        if (anonymousShortsWithoutVideoId.getAndUpdate(pending -> Math.max(0, pending - 1)) == 0) {
            return false;
        }
        // The element is parsed again when it is converted.
        anonymousWatchPageVideoIds.add(videoId);
        return true;
    }

    /**
     * @return The Like or Dislike button with a real LikeEndpoint and toggling re-enabled.
     */
    private static ToggleButtonViewModel toggleButtonWithLikeCommand(
            ToggleButtonViewModel toggleButton,
            String videoId,
            int activeStatus
    ) {
        Logger.printDebug(() -> "Restoring Like/Dislike button (" + activeStatus + ") in Ghost mode: " + videoId);
        InnertubeCommandHolder activeCommand = likeCommand(videoId, activeStatus);
        InnertubeCommandHolder indifferentCommand = likeCommand(videoId, LIKE_STATUS_INDIFFERENT);
        ButtonViewModel defaultButton = toggleButton.getDefaultButtonViewModel().getButtonViewModel();
        ToggleButtonViewModel.Builder newToggleButton = toggleButton.toBuilder()
                .setDefaultButtonViewModel(toggleButton.getDefaultButtonViewModel().toBuilder()
                        .setButtonViewModel(defaultButton.toBuilder().setOnTap(activeCommand)))
                .clearIsTogglingDisabled();
        if (toggleButton.hasToggledButtonViewModel()) {
            ButtonViewModel toggledButton = toggleButton.getToggledButtonViewModel().getButtonViewModel();
            newToggleButton.setToggledButtonViewModel(toggleButton.getToggledButtonViewModel().toBuilder()
                    .setButtonViewModel(toggledButton.toBuilder().setOnTap(indifferentCommand)));
        }
        return newToggleButton.build();
    }

    private static InnertubeCommandHolder likeCommand(String videoId, int status) {
        return InnertubeCommandHolder.newBuilder()
                .setInnertubeCommand(InnertubeCommand.newBuilder()
                        .setLikeEndpoint(LikeEndpoint.newBuilder()
                                .setStatus(status)
                                .setTarget(LikeTarget.newBuilder().setVideoId(videoId))))
                .build();
    }

    /**
     * @return The Save button with the command that opens the Save to playlist panel of the video.
     */
    private static ToggleButtonViewModel toggleButtonWithSaveCommand(ToggleButtonViewModel toggleButton, String videoId) {
        Logger.printDebug(() -> "Save button opens the Save to playlist panel: " + videoId);
        // The panel saves with the account, as on the page loaded with the account.
        InnertubeCommandHolder saveCommand = InnertubeCommandHolder.newBuilder()
                .setInnertubeCommand(InnertubeCommand.newBuilder()
                        .setAddToPlaylistEndpoint(AddToPlaylistEndpoint.newBuilder().setVideoId(videoId)))
                .build();
        ButtonViewModel defaultButton = toggleButton.getDefaultButtonViewModel().getButtonViewModel();
        ToggleButtonViewModel.Builder newToggleButton = toggleButton.toBuilder()
                .setDefaultButtonViewModel(toggleButton.getDefaultButtonViewModel().toBuilder()
                        .setButtonViewModel(defaultButton.toBuilder().setOnTap(saveCommand)));
        if (toggleButton.hasToggledButtonViewModel()) {
            // Shown once the video is saved.
            ButtonViewModel toggledButton = toggleButton.getToggledButtonViewModel().getButtonViewModel();
            newToggleButton.setToggledButtonViewModel(toggleButton.getToggledButtonViewModel().toBuilder()
                    .setButtonViewModel(toggledButton.toBuilder().setOnTap(saveCommand)));
        }
        return newToggleButton.build();
    }

    /**
     * @return The sign in of the command, or null if the command does not sign in.
     */
    @Nullable
    private static SignInEndpoint signInEndpoint(InnertubeCommandHolder command) {
        List<InnertubeCommandHolder> commands = command.hasSerialCommand()
                ? command.getSerialCommand().getCommandsList()
                : Collections.singletonList(command);
        for (InnertubeCommandHolder holder : commands) {
            InnertubeCommand innertubeCommand = holder.getInnertubeCommand();
            if (innertubeCommand.hasSignInEndpoint()) {
                return innertubeCommand.getSignInEndpoint();
            }
        }
        return null;
    }

    static boolean isSearchRequest(String url) {
        String path = extractPath(url);
        return path != null && path.equals(INNERTUBE_PATH + "search");
    }

    private static boolean isAuthOrVisitorHeader(String key) {
        String low = key.toLowerCase(Locale.ROOT);
        return low.equals(HEADER_AUTHORIZATION)
                || low.equals(HEADER_PAGE_ID)
                || low.equals(HEADER_COOKIE)
                || low.equals(HEADER_VISITOR_ID);
    }

    /**
     * Returns a shallow copy of headers with account-identifying headers removed.
     */
    static Map<String, String> stripAuthHeaders(Map<String, String> original) {
        Map<String, String> sanitized = new HashMap<>(original.size());
        for (Map.Entry<String, String> entry : original.entrySet()) {
            String key = entry.getKey();
            if (key == null || isAuthOrVisitorHeader(key)) {
                continue;
            }
            sanitized.put(key, entry.getValue());
        }
        return sanitized;
    }

    /**
     * Reads videoId (field 2) from a raw or GZIP-compressed InnerTube protobuf request body.
     */
    @Nullable
    static String readVideoIdFromBody(byte[] body, boolean holdsPlayerRequest) {
        try {
            byte[] message = body.length > 1
                    && (body[0] & 0xFF) == GZIP_MAGIC_FIRST
                    && (body[1] & 0xFF) == GZIP_MAGIC_SECOND
                    ? decompressGzip(body) : body;
            if (holdsPlayerRequest) {
                message = readLengthDelimitedField(message, PLAYER_REQUEST_FIELD);
                if (message == null) {
                    return null;
                }
            }
            byte[] idBytes = readLengthDelimitedField(message, VIDEO_ID_FIELD);
            if (idBytes == null || idBytes.length == 0) {
                return null;
            }
            return new String(idBytes, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            Logger.printException(() -> "readVideoIdFromBody failure", ex);
            return null;
        }
    }

    @Nullable
    private static byte[] readLengthDelimitedField(byte[] data, int targetFieldNumber) {
        int pos = 0;
        int len = data.length;
        while (pos < len) {
            long tag = 0;
            int shift = 0;
            while (pos < len) {
                int b = data[pos++] & 0xFF;
                tag |= (long) (b & 0x7F) << shift;
                if ((b & 0x80) == 0) break;
                shift += 7;
                if (shift > 63) return null;
            }
            int fieldNumber = (int) (tag >>> 3);
            int wireType = (int) (tag & 0x07);
            if (fieldNumber <= 0) return null;

            switch (wireType) {
                case WIRE_TYPE_VARINT:
                    while (pos < len && (data[pos++] & 0x80) != 0) {
                        // skip varint
                    }
                    break;
                case WIRE_TYPE_64BIT:
                    pos += 8;
                    break;
                case WIRE_TYPE_LENGTH_DELIMITED: {
                    int size = 0;
                    int sShift = 0;
                    while (pos < len) {
                        int b = data[pos++] & 0xFF;
                        size |= (b & 0x7F) << sShift;
                        if ((b & 0x80) == 0) break;
                        sShift += 7;
                        if (sShift > 35) return null;
                    }
                    if (size < 0 || pos + size > len) return null;
                    if (fieldNumber == targetFieldNumber) {
                        byte[] out = new byte[size];
                        System.arraycopy(data, pos, out, 0, size);
                        return out;
                    }
                    pos += size;
                    break;
                }
                case WIRE_TYPE_32BIT:
                    pos += 4;
                    break;
                default:
                    return null;
            }
        }
        return null;
    }

    private static byte[] decompressGzip(byte[] data) throws IOException {
        try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(data))) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(data.length * 4);
            byte[] buf = new byte[4096];
            int n;
            while ((n = gzip.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    @Nullable
    static String extractPath(String url) {
        int schemeIdx = url.indexOf("://");
        int start = schemeIdx >= 0 ? url.indexOf('/', schemeIdx + 3) : 0;
        if (start < 0) {
            return null;
        }
        int q = url.indexOf('?', start);
        return q >= 0 ? url.substring(start, q) : url.substring(start);
    }

    @Nullable
    static String extractQueryParam(String url, String key) {
        int q = url.indexOf('?');
        if (q < 0 || q + 1 >= url.length()) {
            return null;
        }
        String query = url.substring(q + 1);
        int hash = query.indexOf('#');
        if (hash >= 0) {
            query = query.substring(0, hash);
        }
        // The values used are video ids, which are not URL encoded.
        String prefix = key + "=";
        for (String part : query.split("&")) {
            if (part.startsWith(prefix)) {
                return part.substring(prefix.length());
            }
        }
        return null;
    }

    static boolean canSaveToYouTubeHistory() {
        return isEnabled() && !AuthUtils.isNotLoggedIn();
    }

    static boolean canSaveCurrentVideoToHistory() {
        return canSaveToYouTubeHistory()
                && isCurrentVideoGhost()
                && !PlayerType.getCurrent().isNoneOrHidden()
                && Utils.isNotEmpty(getCurrentVideoId());
    }

    /**
     * Also looks up the local Ghost history, so this is not for every row of a list.
     */
    static boolean isVideoSavedToHistory(@Nullable String videoId) {
        return isSavedToHistoryInSession(videoId) || GhostHistoryStore.isSavedToYouTube(videoId);
    }

    static boolean isSavedToHistoryInSession(@Nullable String videoId) {
        return videoId != null && savedToHistoryVideoIds.contains(videoId);
    }

    static boolean isSavingToHistory(@Nullable String videoId) {
        return videoId != null && savingToHistoryVideoIds.contains(videoId);
    }

    /**
     * Saves the current video to YouTube watch history at the current playback position.
     */
    static void saveCurrentVideoToHistory(@Nullable Runnable onDone) {
        String videoId = getCurrentVideoId();
        if (Utils.isNotEmpty(videoId)) {
            saveToHistory(videoId, Math.max(0L, VideoInformation.getVideoTime()), onDone);
        }
    }

    /**
     * Adds a video to the watch history of the signed in account, and shows the result.
     * Must be called from the main thread.
     *
     * @param onDone Called on the main thread when the request ends, unless the request is not sent
     *               because no account is signed in or the video is already being saved.
     */
    static void saveToHistory(String videoId, long positionMs, @Nullable Runnable onDone) {
        Utils.verifyOnMainThread();
        if (AuthUtils.isNotLoggedIn() || !savingToHistoryVideoIds.add(videoId)) {
            return;
        }
        MarkWatchedRequest.markWatched(videoId, positionMs, marked -> {
            savingToHistoryVideoIds.remove(videoId);
            if (marked) {
                savedToHistoryVideoIds.add(videoId);
                GhostHistoryStore.markSavedToYouTube(videoId);
            }
            GhostPlayButton.refreshButtonState();
            Utils.showSnackbarShort(str(marked
                    ? "morphe_ghost_play_saved_to_history_toast"
                    : "morphe_ghost_play_save_to_history_failed_toast"));
            if (onDone != null) {
                onDone.run();
            }
        });
    }

    @Nullable
    static String getCurrentVideoId() {
        String id = VideoInformation.getStartingOrPlayingVideoId();
        return Utils.isNotEmpty(id) ? id : VideoInformation.getVideoId();
    }

    private static void refreshAllUi() {
        GhostPlayButton.refreshButtonState();
        GhostPlayToolbarButton.refreshAll();
    }

    private static void scheduleButtonRefresh() {
        GhostPlayButton.refreshButtonState();
        mainHandler.postDelayed(GhostPlayButton::refreshButtonState, 300L);
        mainHandler.postDelayed(GhostPlayButton::refreshButtonState, 1000L);
    }

    private static void scheduleLocalHistoryRecording(String videoId) {
        if (!Settings.GHOST_PLAY_LOCAL_HISTORY.get()) {
            return;
        }
        activeGhostHistoryVideoId = videoId;
        mainHandler.removeCallbacks(periodicHistorySaver);
        mainHandler.postDelayed(periodicHistorySaver, HISTORY_SAVE_DELAY_MS);
    }

    private static void captureAndSaveCurrentVideo(String expectedVideoId) {
        try {
            if (!Settings.GHOST_PLAY_LOCAL_HISTORY.get()) {
                return;
            }
            if (!expectedVideoId.equals(getCurrentVideoId())) {
                return;
            }
            GhostHistoryStore.record(
                    expectedVideoId,
                    VideoInformation.getVideoTitle(),
                    VideoInformation.getChannelName(),
                    VideoInformation.getVideoTime(),
                    VideoInformation.getVideoLength()
            );
        } catch (Exception ex) {
            Logger.printException(() -> "captureAndSaveCurrentVideo failure", ex);
        }
    }

    private static void clearActiveHistoryTracking() {
        mainHandler.removeCallbacks(periodicHistorySaver);
        activeGhostHistoryVideoId = null;
    }

    // Test hooks (package-private).
    static void resetForTests() {
        ghostVideoIds.clear();
        savedToHistoryVideoIds.clear();
        savingToHistoryVideoIds.clear();
        anonymousWatchPageVideoIds.clear();
        anonymousShortsWithoutVideoId.set(0);
        timedGhostUntilMs = 0L;
        pendingGhostVideoId = null;
        pendingGhostUntilMs = 0L;
        pendingToastVideoId = null;
        activeGhostHistoryVideoId = null;
    }

    static void addGhostVideoForTests(String videoId) {
        ghostVideoIds.add(videoId);
    }

    static boolean containsGhostVideoForTests(String videoId) {
        return ghostVideoIds.contains(videoId);
    }
}
