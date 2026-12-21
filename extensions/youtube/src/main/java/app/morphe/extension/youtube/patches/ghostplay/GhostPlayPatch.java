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
import com.google.protobuf.MessageLite;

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
import java.util.zip.GZIPOutputStream;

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
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ReelActionBarItem;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ReelActionBarViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ReelChannelBarViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ReelMetapanelItem;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ReelMetapanelViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ReelPlayerOverlayViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.SignInEndpoint;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.SubscribeButtonContent;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.SubscribeButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.SubscribeButtonViewModelHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ToggleButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarData;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarDataHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarItem;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarItemContent;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarLikeDislike;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarOverflow;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarViewModel;
import app.morphe.extension.youtube.innertube.NextRequestOuterClass.ContinuationToken;
import app.morphe.extension.youtube.innertube.NextRequestOuterClass.NextRequest;
import app.morphe.extension.youtube.patches.CommandRouterPatch;
import app.morphe.extension.youtube.patches.DiscordRpcPatch;
import app.morphe.extension.youtube.patches.LoadVideoPatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.utils.FeedVideoCardsPatch;
import app.morphe.extension.youtube.patches.utils.FlyoutUtils;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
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
    private static final String HEADER_CONTENT_LENGTH = "content-length";

    // Continuation token type of the comments section.
    private static final int COMMENTS_CONTINUATION_TYPE = 6;

    // Protobuf fields and wire constants of InnerTube request bodies.
    private static final int CONTEXT_FIELD = 1;
    private static final int CONTEXT_CLIENT_FIELD = 1;
    private static final int CLIENT_AUTH_REQUIRED_FLAG_FIELD = 107;
    private static final int CONTEXT_USER_FIELD = 3;
    private static final int USER_ON_BEHALF_OF_USER_FIELD = 3;
    private static final int VIDEO_ID_FIELD = 2;
    private static final int PLAYER_REQUEST_FIELD = 2;
    private static final int WATCH_NEXT_REQUEST_FIELD = 3;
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
     * The Save button of these pages signs in, instead of saving the video,
     * and their autoplay state is the signed out default.
     */
    private static final Set<String> anonymousWatchPageVideoIds = newVideoIdSet();

    /**
     * Watch pages loaded without the signed in account whose video is chosen by the server,
     * such as playing a playlist without a specific video ID.
     */
    private static final AtomicInteger anonymousWatchPagesWithoutVideoId = new AtomicInteger();

    /**
     * Shorts loaded without the signed in account whose video is chosen by the server, as the first Short
     * of the Shorts tab. The video ID is only in the response, so the overlay of each of these Shorts
     * adds its video ID to {@link #anonymousWatchPageVideoIds}.
     */
    private static final AtomicInteger anonymousShortsWithoutVideoId = new AtomicInteger();

    /**
     * If a search was sent without the signed in account. The menus of its results have
     * a Save to playlist item that signs in.
     */
    private static volatile boolean hasAnonymousSearch;

    /**
     * Panel of the Save to playlist sheet.
     */
    private static final String ADD_TO_PLAYLIST_PANEL_ID = "PAadd_to_playlist";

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
    private static final String SHORTS_ACTION_BAR_TEMPLATE = "shorts_action_bar.e";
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
        DiscordRpcPatch.onGhostModeChanged();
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
            DiscordRpcPatch.onGhostModeChanged();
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
        DiscordRpcPatch.onGhostModeChanged();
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
                if (!anonymousWatchPageVideoIds.isEmpty() && isNativeWatchPageUrl(url)) {
                    trackNativeWatchPageRequest(url, request.patch_getBody(), false);
                }
                return request;
            }
            ArrayList<HttpHeader> headers = request.patch_getHeaders();
            if (headers == null || headers.isEmpty()) {
                return request;
            }
            ArrayList<HttpHeader> filtered = new ArrayList<>(headers.size());
            boolean modified = false;
            boolean hadAuthorization = false;
            for (HttpHeader h : headers) {
                if (h instanceof MediaHttpHeader mh) {
                    String name = mh.patch_getName();
                    if (name != null && isAuthOrVisitorHeader(name)) {
                        if (HEADER_AUTHORIZATION.equalsIgnoreCase(name)) {
                            hadAuthorization = true;
                        }
                        modified = true;
                        continue;
                    }
                }
                filtered.add(h);
            }
            if (!modified) {
                return request;
            }
            byte[] body = request.patch_getBody();
            if (hadAuthorization && isNativeWatchPageUrl(url)) {
                trackNativeWatchPageRequest(url, body, true);
            }
            if (body != null) {
                byte[] anonymizedBody = removeAccountFromBody(url, body);
                if (anonymizedBody != body) {
                    // The length of the new body is different.
                    filtered.removeIf(h -> h instanceof MediaHttpHeader mh
                            && HEADER_CONTENT_LENGTH.equalsIgnoreCase(mh.patch_getName()));
                    body = anonymizedBody;
                }
            }
            return request.patch_withBodyAndHeaders(body, filtered);
        } catch (Exception ex) {
            Logger.printException(() -> "GhostPlayPatch.onMediaRequest failure", ex);
            return request;
        }
    }

    private static boolean isNativeWatchPageUrl(String url) {
        return url.contains("/youtubei/v1/get_watch")
                || url.contains("/youtubei/v1/reel/reel_item_watch");
    }

    /**
     * @param url The URL of a get_watch or reel_item_watch request.
     */
    private static void trackNativeWatchPageRequest(String url, @Nullable byte[] body, boolean anonymous) {
        String videoId = body != null && body.length > 0
                ? readVideoIdFromBody(body, true)
                : null;
        trackWatchPageRequest(videoId, url.contains("/youtubei/v1/reel/reel_item_watch"), anonymous);
    }

    /**
     * Tracks if a watch page or Short is loaded without the signed in account.
     *
     * @param anonymous If the request is sent without the account.
     */
    private static void trackWatchPageRequest(@Nullable String videoId, boolean isReelWatch, boolean anonymous) {
        if (Utils.isNotEmpty(videoId)) {
            if (anonymous) {
                anonymousWatchPageVideoIds.add(videoId);
            } else {
                anonymousWatchPageVideoIds.remove(videoId);
            }
        } else if (anonymous) {
            (isReelWatch ? anonymousShortsWithoutVideoId : anonymousWatchPagesWithoutVideoId).incrementAndGet();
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
                return processSearchHeaders(headers, isSessionGhostActive());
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
     * Injection point (BuildRequestPatch hookBuildRequest with hookBody=true, first=true).
     * <p>
     * Runs after {@link #overrideRequestHeaders}. A request sent without the account must not have
     * the account in its body either, otherwise watch pages and Shorts fail to load.
     */
    @Nullable
    public static byte[] overrideRequestBody(
            @Nullable String url,
            @Nullable Map<String, String> headers,
            @Nullable byte[] body
    ) {
        if (!(headers instanceof AnonymizedHeaders) || url == null || body == null) {
            return body;
        }
        try {
            return removeAccountFromBody(url, body);
        } catch (Exception ex) {
            Logger.printException(() -> "overrideRequestBody failure", ex);
            return body;
        }
    }

    static Map<String, String> processSearchHeaders(Map<String, String> headers, boolean sessionActive) {
        if (!sessionActive) {
            return headers;
        }
        if (hasAuthorizationHeader(headers)) {
            hasAnonymousSearch = true;
        }
        Logger.printDebug(() -> "Search without the account in Ghost mode");
        return stripAuthHeaders(headers);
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
                && !pendingGhostActive && ghostVideoIds.isEmpty() && anonymousWatchPageVideoIds.isEmpty()) {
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

        String nextContinuation = isNext ? readNextContinuation(body) : "";
        // Comments loaded without the account cannot be written, replied to, or liked.
        if (isCommentsContinuation(nextContinuation)) {
            Logger.printDebug(() -> "Comments with the account in Ghost mode");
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
            if (!isPlayer) {
                // The watch page is loaded with the account again.
                trackWatchPageRequest(videoId, isReelWatch, false);
            }
            return headers;
        }

        // Continuations (related videos pagination, reload) do not load a new watch page action bar.
        if (!isPlayer && nextContinuation.isEmpty() && hasAuthorizationHeader(headers)) {
            trackWatchPageRequest(videoId, isReelWatch, true);
        }
        return stripAuthHeaders(headers);
    }

    /**
     * Injection point.
     * <p>
     * Anonymized /next and /get_watch responses carry the signed-out default autoplay state
     * (enabled = true), which would overwrite the user's autoplay setting.
     */
    public static boolean shouldIgnoreServerAutoplayState(@Nullable String videoId) {
        if (anonymousWatchPageVideoIds.isEmpty()) {
            return false;
        }
        try {
            if (Utils.isNotEmpty(videoId)) {
                final boolean ignore = anonymousWatchPageVideoIds.contains(videoId);
                if (ignore) {
                    Logger.printDebug(() -> "Ignoring server autoplay state for anonymized video: " + videoId);
                }
                return ignore;
            }
            return isEnabled() && Settings.GHOST_PLAY_ANONYMIZE_REQUESTS.get() && isCurrentVideoGhost();
        } catch (Exception ex) {
            Logger.printException(() -> "shouldIgnoreServerAutoplayState failure", ex);
            return false;
        }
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
     * The watch page and the Short of the Shorts player loaded without the account have buttons that
     * sign in, which opens the account switcher because an account is signed in. The Save, Like,
     * Dislike and Subscribe buttons get the command that does their action with the account instead.
     */
    public static byte[] restoreSaveButton(byte[] bytes) {
        if (!hasAnonymousResponses() || !isEnabled() || AuthUtils.isNotLoggedIn()) {
            return bytes;
        }
        return restoreActionButtons(bytes, FeedVideoCardsPatch.getElementText(bytes));
    }

    static byte[] restoreActionButtons(byte[] bytes, String elementText) {
        try {
            if (!hasAnonymousResponses() || !hasActionButtonTemplate(elementText)) {
                return bytes;
            }

            Element element = Element.parseFrom(bytes);
            if (element.getType().hasContainer() && element.getChildrenCount() == 1) {
                // The buttons of the layout with two rows, in the container of RestoreOldVideoActionBarPatch.
                return element.toBuilder()
                        .setChildren(0, Element.parseFrom(restoreActionButtons(element.getChildren(0).toByteArray(), elementText)))
                        .build()
                        .toByteArray();
            }

            ComponentType componentType = element.getType().getComponentType();
            ElementModel newModel = withActionCommands(componentType.getModel());
            if (newModel == null) {
                return bytes;
            }

            return element.toBuilder()
                    .setType(element.getType().toBuilder()
                            .setComponentType(componentType.toBuilder().setModel(newModel)))
                    .build().toByteArray();
        } catch (Exception ex) {
            Logger.printException(() -> "restoreSaveButton failure", ex);
            return bytes;
        }
    }

    /**
     * Injection point.
     * <p>
     * The menus loaded without the account (related videos, playlist panel, search results) have
     * a Save to playlist item that signs in, which opens the account switcher because an account
     * is signed in. The command after signing in, which opens the Save to playlist sheet, is run instead.
     *
     * @return If the command was replaced and must not run.
     */
    public static boolean onCommand(CommandRouterPatch.CommandRouter router,
                                    @Nullable MessageLite command,
                                    Map<String, Object> context) {
        if (command == null || !hasAnonymousActivity() || !isEnabled() || AuthUtils.isNotLoggedIn()) {
            return false;
        }
        try {
            byte[] saveCommand = unwrapSignInSaveCommand(command.toByteArray());
            if (saveCommand == null) {
                return false;
            }
            Logger.printDebug(() -> "Opening Save to playlist sheet with the account in Ghost mode");
            router.patch_executeCommand(saveCommand, context);
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "onCommand failure", ex);
            return false;
        }
    }

    /**
     * @return The command that opens the Save to playlist sheet after signing in,
     *         or null if the command does not sign in to save a video.
     */
    @Nullable
    static byte[] unwrapSignInSaveCommand(byte[] commandBytes) throws InvalidProtocolBufferException {
        // Most commands are not parsed.
        if (!new String(commandBytes, StandardCharsets.ISO_8859_1).contains(ADD_TO_PLAYLIST_PANEL_ID)) {
            return null;
        }
        InnertubeCommand command = InnertubeCommand.parseFrom(commandBytes);
        if (!command.hasSignInEndpoint()) {
            return null;
        }
        InnertubeCommand next = command.getSignInEndpoint().getNextEndpoint();
        if (!ADD_TO_PLAYLIST_PANEL_ID.equals(
                next.getShowSheetCommand().getPanelLoadingStrategy().getRequestTemplate().getPanelId())) {
            return null;
        }
        return next.toByteArray();
    }

    /**
     * @return If a watch page, Short or search was loaded without the account.
     */
    static boolean hasAnonymousActivity() {
        return hasAnonymousResponses() || hasAnonymousSearch;
    }

    private static boolean hasAnonymousResponses() {
        return !anonymousWatchPageVideoIds.isEmpty()
                || anonymousWatchPagesWithoutVideoId.get() > 0
                || anonymousShortsWithoutVideoId.get() > 0;
    }

    private static boolean hasActionButtonTemplate(String elementText) {
        // Also matches compactify_video_action_bar.e.
        return elementText.contains(VIDEO_ACTION_BAR_TEMPLATE)
                || elementText.contains(COMPACT_CHANNEL_BAR_TEMPLATE)
                || elementText.contains(QUICK_ACTIONS_TEMPLATE)
                || elementText.contains(REEL_PLAYER_OVERLAY_TEMPLATE)
                || elementText.contains(SHORTS_ACTION_BAR_TEMPLATE)
                || elementText.contains(REEL_ACTION_BAR_TEMPLATE)
                || elementText.contains(REEL_METAPANEL_TEMPLATE);
    }

    /**
     * @return The model with the buttons that sign in changed, or null if no button changed.
     */
    @Nullable
    private static ElementModel withActionCommands(ElementModel model) throws InvalidProtocolBufferException {
        if (model.hasVideoActionBarModel()) {
            // Action bar that is not collapsed, such as on tablets and non-compactify watch pages.
            VideoActionBarModel actionBarModel = model.getVideoActionBarModel();
            VideoActionBarDataHolder holder = actionBarModel.getVideoActionBarDataHolder();
            // Newer responses have the items in the holder.
            boolean inHolder = holder.hasVideoActionBarData();
            VideoActionBarData data = inHolder
                    ? holder.getVideoActionBarData()
                    : actionBarModel.getVideoActionBarData();
            List<VideoActionBarItem> actions = withActionCommands(data.getActionsList());
            if (actions == null) {
                return null;
            }
            VideoActionBarData newData = data.toBuilder().clearActions().addAllActions(actions).build();
            return model.toBuilder()
                    .setVideoActionBarModel(inHolder
                            ? actionBarModel.toBuilder().setVideoActionBarDataHolder(
                                    holder.toBuilder().setVideoActionBarData(newData))
                            : actionBarModel.toBuilder().setVideoActionBarData(newData))
                    .build();
        }

        if (model.hasCompactChannelBarModel()) {
            CompactChannelBarModel channelBar = model.getCompactChannelBarModel();
            CompactChannelBarViewModel viewModel = channelBar.getViewModel().getCompactChannelBarViewModel();
            SubscribeButtonViewModelHolder subscribeButton = withSubscribeCommand(viewModel.getSubscribeButton());
            return subscribeButton == null ? null : model.toBuilder()
                    .setCompactChannelBarModel(channelBar.toBuilder()
                            .setViewModel(channelBar.getViewModel().toBuilder()
                                    .setCompactChannelBarViewModel(viewModel.toBuilder()
                                            .setSubscribeButton(subscribeButton))))
                    .build();
        }

        if (model.hasQuickActionsModel()) {
            // Buttons over the video in fullscreen.
            QuickActionsModel quickActions = model.getQuickActionsModel();
            QuickActionsModel.Builder builder = null;
            for (int i = 0, count = quickActions.getQuickActionButtonsCount(); i < count; i++) {
                QuickActionButton quickAction = quickActions.getQuickActionButtons(i);
                VideoActionBarItemContent button = withActionCommand(quickAction.getButton());
                if (button != quickAction.getButton()) {
                    if (builder == null) builder = quickActions.toBuilder();
                    builder.setQuickActionButtons(i, quickAction.toBuilder().setButton(button));
                }
            }
            return builder == null ? null : model.toBuilder().setQuickActionsModel(builder).build();
        }

        LockupModel lockupModel = model.getLockupModel();
        LockupViewModelHolder viewModel = withActionCommands(lockupModel.getViewModel());
        return viewModel == null ? null : model.toBuilder()
                .setLockupModel(lockupModel.toBuilder().setViewModel(viewModel))
                .build();
    }

    /**
     * @return The view model with the buttons that sign in changed, or null if no button changed.
     */
    @Nullable
    private static LockupViewModelHolder withActionCommands(LockupViewModelHolder viewModel)
            throws InvalidProtocolBufferException {
        if (viewModel.hasReelPlayerOverlayViewModel()) {
            ReelPlayerOverlayViewModel overlay = withShortsOverlayCommands(viewModel.getReelPlayerOverlayViewModel());
            return overlay == null ? null : viewModel.toBuilder().setReelPlayerOverlayViewModel(overlay).build();
        }
        // Older app versions have the buttons and the channel of a Short in separate elements.
        if (viewModel.hasReelActionBarViewModel()) {
            ReelActionBarViewModel source = viewModel.getReelActionBarViewModel();
            String videoId = shortsVideoId(source);
            ReelActionBarViewModel actionBar = videoId == null ? null : withShortsActionBarCommands(source, videoId);
            return actionBar == null ? null : viewModel.toBuilder().setReelActionBarViewModel(actionBar).build();
        }
        if (viewModel.hasReelMetapanelViewModel()) {
            ReelMetapanelViewModel metapanel = withShortsMetapanelCommands(viewModel.getReelMetapanelViewModel());
            return metapanel == null ? null : viewModel.toBuilder().setReelMetapanelViewModel(metapanel).build();
        }

        VideoActionBarViewModel actionBar = viewModel.getVideoActionBarViewModel();
        List<VideoActionBarItem> actions = withActionCommands(actionBar.getActionsList());
        VideoActionBarItemContent subscribeButton = withActionCommand(actionBar.getSubscribeButton());
        boolean subscribeChanged = subscribeButton != actionBar.getSubscribeButton();
        if (actions == null && !subscribeChanged) {
            return null;
        }
        VideoActionBarViewModel.Builder builder = actionBar.toBuilder();
        if (actions != null) builder.clearActions().addAllActions(actions);
        if (subscribeChanged) builder.setSubscribeButton(subscribeButton);
        return viewModel.toBuilder().setVideoActionBarViewModel(builder).build();
    }

    /**
     * @return The actions with the buttons that sign in changed, or null if no button changed.
     */
    @Nullable
    private static List<VideoActionBarItem> withActionCommands(List<VideoActionBarItem> actions)
            throws InvalidProtocolBufferException {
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
     * @return The content of a watch page button, which is the same if it has no button that signs in.
     */
    private static VideoActionBarItemContent withActionCommand(VideoActionBarItemContent content)
            throws InvalidProtocolBufferException {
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

        if (content.hasLikeDislikeButtons()) {
            VideoActionBarLikeDislike pair = content.getLikeDislikeButtons();
            VideoActionBarItemContent like = withActionCommand(pair.getLikeButton());
            VideoActionBarItemContent dislike = withActionCommand(pair.getDislikeButton());
            if (like == pair.getLikeButton() && dislike == pair.getDislikeButton()) {
                return content;
            }
            return content.toBuilder()
                    .setLikeDislikeButtons(pair.toBuilder().setLikeButton(like).setDislikeButton(dislike))
                    .build();
        }

        if (content.hasSubscribeButton()) {
            CompactChannelBarViewModel channelBar = CompactChannelBarViewModel.parseFrom(content.getSubscribeButton());
            SubscribeButtonViewModelHolder subscribeButton = withSubscribeCommand(channelBar.getSubscribeButton());
            return subscribeButton == null ? content : content.toBuilder()
                    .setSubscribeButton(channelBar.toBuilder()
                            .setSubscribeButton(subscribeButton)
                            .build().toByteString())
                    .build();
        }

        // Other toggle buttons of the watch page are not the Save button, unlike on a Short.
        ToggleButtonViewModel toggleButton = content.hasToggleButton() ? null : toggleButtonOf(content);
        if (toggleButton == null) {
            return content;
        }
        SignInEndpoint signIn = signInEndpoint(toggleButton.getDefaultButtonViewModel().getButtonViewModel().getOnTap());
        if (signIn == null) {
            return content;
        }
        String videoId = signIn.getNextEndpoint().getWatchEndpoint().getVideoId();
        if (videoId.isEmpty() || !claimAnonymousVideo(videoId, anonymousWatchPagesWithoutVideoId)) {
            return content;
        }
        return withAccountCommand(content, toggleButton, videoId);
    }

    /**
     * @return The toggle button of a Save, Like or Dislike button, or null if the content is another button.
     */
    @Nullable
    private static ToggleButtonViewModel toggleButtonOf(VideoActionBarItemContent content) {
        if (content.hasSaveButton()) {
            return content.getSaveButton().getToggleButtonViewModel().getToggleButtonViewModel();
        }
        if (content.hasLikeButton()) {
            return content.getLikeButton().getToggleButtonViewModel().getToggleButtonViewModel();
        }
        if (content.hasDislikeButton()) {
            return content.getDislikeButton().getToggleButtonViewModel().getToggleButtonViewModel();
        }
        // Save button of a Short.
        return content.hasToggleButton() ? content.getToggleButton() : null;
    }

    /**
     * @param toggleButton The button of {@link #toggleButtonOf(VideoActionBarItemContent)}.
     * @return The content with the button that does its action on the video instead of signing in.
     */
    private static VideoActionBarItemContent withAccountCommand(VideoActionBarItemContent content,
                                                                ToggleButtonViewModel toggleButton,
                                                                String videoId) {
        if (content.hasLikeButton()) {
            LikeButtonViewModel likeButton = content.getLikeButton();
            return content.toBuilder()
                    .setLikeButton(likeButton.toBuilder()
                            .setToggleButtonViewModel(likeButton.getToggleButtonViewModel().toBuilder()
                                    .setToggleButtonViewModel(
                                            toggleButtonWithLikeCommand(toggleButton, videoId, LIKE_STATUS_LIKE))))
                    .build();
        }
        if (content.hasDislikeButton()) {
            DislikeButtonViewModel dislikeButton = content.getDislikeButton();
            return content.toBuilder()
                    .setDislikeButton(dislikeButton.toBuilder()
                            .setToggleButtonViewModel(dislikeButton.getToggleButtonViewModel().toBuilder()
                                    .setToggleButtonViewModel(
                                            toggleButtonWithLikeCommand(toggleButton, videoId, LIKE_STATUS_DISLIKE))))
                    .build();
        }
        if (content.hasSaveButton()) {
            AddToPlaylistButtonViewModel saveButton = content.getSaveButton();
            return content.toBuilder()
                    .setSaveButton(saveButton.toBuilder()
                            .setToggleButtonViewModel(saveButton.getToggleButtonViewModel().toBuilder()
                                    .setToggleButtonViewModel(toggleButtonWithSaveCommand(toggleButton, videoId))))
                    .build();
        }
        return content.toBuilder()
                .setToggleButton(toggleButtonWithSaveCommand(toggleButton, videoId))
                .build();
    }

    /**
     * The signed out Subscribe button signs in and then runs the subscribe command, which is run directly.
     *
     * @return The button that subscribes, or null if the button does not sign in to subscribe.
     */
    @Nullable
    private static SubscribeButtonViewModelHolder withSubscribeCommand(SubscribeButtonViewModelHolder holder) {
        SubscribeButtonViewModel button = holder.getSubscribeButtonViewModel();
        SubscribeButtonContent content = button.getSubscribeButtonContent();
        SignInEndpoint signIn = signInEndpoint(content.getOnTapCommand());
        if (signIn == null || !signIn.getNextEndpoint().hasSubscribeEndpoint()) {
            return null;
        }
        Logger.printDebug(() -> "Restoring Subscribe button");
        return holder.toBuilder()
                .setSubscribeButtonViewModel(button.toBuilder()
                        .setSubscribeButtonContent(content.toBuilder()
                                .setOnTapCommand(InnertubeCommandHolder.newBuilder()
                                        .setInnertubeCommand(signIn.getNextEndpoint())))
                        .clearIsSignedOut())
                .build();
    }

    /**
     * @return The overlay with the buttons that sign in changed, or null if no button changed.
     */
    @Nullable
    private static ReelPlayerOverlayViewModel withShortsOverlayCommands(ReelPlayerOverlayViewModel overlay)
            throws InvalidProtocolBufferException {
        ReelActionBarViewModel sourceActionBar = overlay.getActionBar().getReelActionBarViewModel();
        String key = overlay.getContentVisibilityTriggerConditionIdentifier();
        String videoId = key.startsWith(REEL_VIDEO_ID_KEY_PREFIX)
                ? key.substring(REEL_VIDEO_ID_KEY_PREFIX.length())
                : shortsVideoId(sourceActionBar);
        if (videoId == null) {
            return null;
        }

        ReelActionBarViewModel actionBar = withShortsActionBarCommands(sourceActionBar, videoId);
        ReelMetapanelViewModel metapanel = withShortsMetapanelCommands(
                overlay.getMetapanel().getReelMetapanelViewModel());
        if (metapanel != null && !claimAnonymousVideo(videoId, anonymousShortsWithoutVideoId)) {
            metapanel = null;
        }
        if (actionBar == null && metapanel == null) {
            return null;
        }

        ReelPlayerOverlayViewModel.Builder builder = overlay.toBuilder();
        if (actionBar != null) {
            builder.setActionBar(overlay.getActionBar().toBuilder().setReelActionBarViewModel(actionBar));
        }
        if (metapanel != null) {
            builder.setMetapanel(overlay.getMetapanel().toBuilder().setReelMetapanelViewModel(metapanel));
        }
        return builder.build();
    }

    /**
     * Older layouts and spoofed app versions omit the overlay visibility key, leaving the video ID
     * only in the entity key of the like button.
     *
     * @return The video ID decoded from the like button entity key of a Short's action bar, or null.
     */
    @Nullable
    private static String shortsVideoId(ReelActionBarViewModel actionBar)
            throws InvalidProtocolBufferException {
        for (VideoActionBarItemContent item : actionBar.getButtonsList()) {
            VideoActionBarItemContent button = item.hasReelActionBarItem()
                    ? item.getReelActionBarItem().getButton()
                    : item;
            LikeButtonViewModel likeButton = button.hasLikeDislikeButtons()
                    ? button.getLikeDislikeButtons().getLikeButton().getLikeButton()
                    : button.getLikeButton();
            String entityKey = likeButton.getLikeStatusEntityKey();
            if (entityKey.isEmpty()) {
                continue;
            }
            String videoId = LikeStatusEntityKey.parseFrom(
                    Base64.getUrlDecoder().decode(entityKey.replace("%3D", "="))).getVideoId();
            if (!videoId.isEmpty()) {
                return videoId;
            }
        }
        return null;
    }

    /**
     * @return The action bar with the buttons that sign in changed, or null if no button changed.
     */
    @Nullable
    private static ReelActionBarViewModel withShortsActionBarCommands(ReelActionBarViewModel actionBar,
                                                                      String videoId) {
        ReelActionBarViewModel.Builder builder = null;
        for (int i = 0, count = actionBar.getButtonsCount(); i < count; i++) {
            VideoActionBarItemContent button = actionBar.getButtons(i);
            VideoActionBarItemContent newButton = withShortsButtonCommand(button, videoId);
            if (newButton == null) {
                return null;
            }
            if (newButton == button) {
                continue;
            }
            if (builder == null) builder = actionBar.toBuilder();
            builder.setButtons(i, newButton);
        }
        return builder == null ? null : builder.build();
    }

    /**
     * @return The button of a Short that does its action on the video instead of signing in, the same button
     *         if it does not sign in, or null if the Short was not loaded without the account.
     */
    @Nullable
    private static VideoActionBarItemContent withShortsButtonCommand(VideoActionBarItemContent button,
                                                                     String videoId) {
        if (button.hasReelActionBarItem()) {
            // A button in an item of its own, such as in the action bar of a Short of older app versions.
            ReelActionBarItem item = button.getReelActionBarItem();
            VideoActionBarItemContent itemButton = withShortsButtonCommand(item.getButton(), videoId);
            if (itemButton == null) {
                return null;
            }
            if (itemButton == item.getButton()) {
                return button;
            }
            return button.toBuilder().setReelActionBarItem(item.toBuilder().setButton(itemButton)).build();
        }
        if (button.hasLikeDislikeButtons()) {
            // The Like and Dislike buttons in one item, such as of a Short with a heart as its Like button.
            VideoActionBarLikeDislike pair = button.getLikeDislikeButtons();
            VideoActionBarItemContent like = withShortsButtonCommand(pair.getLikeButton(), videoId);
            VideoActionBarItemContent dislike = withShortsButtonCommand(pair.getDislikeButton(), videoId);
            if (like == null || dislike == null) {
                return null;
            }
            if (like == pair.getLikeButton() && dislike == pair.getDislikeButton()) {
                return button;
            }
            return button.toBuilder()
                    .setLikeDislikeButtons(pair.toBuilder().setLikeButton(like).setDislikeButton(dislike))
                    .build();
        }
        ToggleButtonViewModel toggleButton = toggleButtonOf(button);
        if (toggleButton == null || signInEndpoint(
                toggleButton.getDefaultButtonViewModel().getButtonViewModel().getOnTap()) == null) {
            return button;
        }
        if (!claimAnonymousVideo(videoId, anonymousShortsWithoutVideoId)) {
            return null;
        }
        return withAccountCommand(button, toggleButton, videoId);
    }

    /**
     * @return The channel of the Short with the Subscribe button changed, or null if it does not sign in.
     */
    @Nullable
    private static ReelMetapanelViewModel withShortsMetapanelCommands(ReelMetapanelViewModel metapanel) {
        ReelMetapanelViewModel.Builder builder = null;
        for (int i = 0, count = metapanel.getMetadataItemsCount(); i < count; i++) {
            ReelMetapanelItem item = metapanel.getMetadataItems(i);
            ReelChannelBarViewModel channelBar = item.getReelChannelBarViewModel();
            SubscribeButtonViewModelHolder subscribeButton = withSubscribeCommand(channelBar.getSubscribeButton());
            if (subscribeButton == null) {
                continue;
            }
            if (builder == null) builder = metapanel.toBuilder();
            builder.setMetadataItems(i, item.toBuilder()
                    .setReelChannelBarViewModel(channelBar.toBuilder().setSubscribeButton(subscribeButton)));
        }
        return builder == null ? null : builder.build();
    }

    /**
     * Only a response loaded without the account has a button that signs in, so a video that is not
     * known is one loaded without the account whose video ID was chosen by the server.
     *
     * @return If the video was loaded without the account.
     */
    private static boolean claimAnonymousVideo(String videoId, AtomicInteger pendingWithoutVideoId) {
        if (anonymousWatchPageVideoIds.contains(videoId)) {
            return true;
        }
        if (pendingWithoutVideoId.getAndUpdate(pending -> Math.max(0, pending - 1)) == 0) {
            return false;
        }
        // The element is parsed again when it is converted, and other bars of the page use the same video ID.
        anonymousWatchPageVideoIds.add(videoId);
        return true;
    }

    /**
     * @param status {@link #LIKE_STATUS_LIKE} or {@link #LIKE_STATUS_DISLIKE}.
     * @return The Like or Dislike button that rates the video, and removes the rating when toggled again.
     */
    private static ToggleButtonViewModel toggleButtonWithLikeCommand(ToggleButtonViewModel toggleButton,
                                                                     String videoId,
                                                                     int status) {
        Logger.printDebug(() -> "Restoring rating button " + status + ": " + videoId);
        // The signed out button does not toggle.
        return toggleButtonWithCommands(toggleButton, likeCommand(videoId, status),
                likeCommand(videoId, LIKE_STATUS_INDIFFERENT))
                .toBuilder()
                .clearIsTogglingDisabled()
                .build();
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
        return toggleButtonWithCommands(toggleButton, saveCommand, saveCommand);
    }

    private static ToggleButtonViewModel toggleButtonWithCommands(ToggleButtonViewModel toggleButton,
                                                                  InnertubeCommandHolder defaultCommand,
                                                                  InnertubeCommandHolder toggledCommand) {
        ButtonViewModel defaultButton = toggleButton.getDefaultButtonViewModel().getButtonViewModel();
        ToggleButtonViewModel.Builder newToggleButton = toggleButton.toBuilder()
                .setDefaultButtonViewModel(toggleButton.getDefaultButtonViewModel().toBuilder()
                        .setButtonViewModel(defaultButton.toBuilder().setOnTap(defaultCommand)));
        if (toggleButton.hasToggledButtonViewModel()) {
            ButtonViewModel toggledButton = toggleButton.getToggledButtonViewModel().getButtonViewModel();
            newToggleButton.setToggledButtonViewModel(toggleButton.getToggledButtonViewModel().toBuilder()
                    .setButtonViewModel(toggledButton.toBuilder().setOnTap(toggledCommand)));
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
     * Headers with the account removed by this patch, so {@link #overrideRequestBody}
     * does not change requests that were never signed in or that another patch changed.
     */
    private static final class AnonymizedHeaders extends HashMap<String, String> {
    }

    /**
     * Returns a shallow copy of headers with account-identifying headers removed.
     */
    static Map<String, String> stripAuthHeaders(Map<String, String> original) {
        Map<String, String> sanitized = new AnonymizedHeaders();
        for (Map.Entry<String, String> entry : original.entrySet()) {
            String key = entry.getKey();
            if (key == null || isAuthOrVisitorHeader(key)) {
                continue;
            }
            sanitized.put(key, entry.getValue());
        }
        return sanitized;
    }

    private static String readNextContinuation(@Nullable byte[] body) {
        if (body == null || body.length == 0) {
            return "";
        }
        try {
            return NextRequest.parseFrom(decompressIfGzip(body)).getContinuation();
        } catch (IOException ex) {
            Logger.printException(() -> "readNextContinuation failure", ex);
            return "";
        }
    }

    private static boolean isCommentsContinuation(String continuation) {
        if (continuation.isEmpty()) {
            return false;
        }
        try {
            // The padding of the token is URL encoded, and the decoder does not need it.
            byte[] token = Base64.getUrlDecoder().decode(continuation.replace("%3D", ""));
            return ContinuationToken.parseFrom(token).getType() == COMMENTS_CONTINUATION_TYPE;
        } catch (IOException | IllegalArgumentException ex) {
            Logger.printException(() -> "isCommentsContinuation failure", ex);
            return false;
        }
    }

    /**
     * @return If a /next request body loads comments: the panel, more pages, sorting, or replies.
     */
    static boolean isCommentsRequest(@Nullable byte[] body) {
        return isCommentsContinuation(readNextContinuation(body));
    }

    private static byte[] decompressIfGzip(byte[] body) throws IOException {
        return isGzip(body) ? decompressGzip(body) : body;
    }

    /**
     * Reads videoId (field 2) from a raw or GZIP-compressed InnerTube protobuf request body.
     */
    @Nullable
    static String readVideoIdFromBody(byte[] body, boolean holdsPlayerRequest) {
        try {
            byte[] message = decompressIfGzip(body);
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

    /**
     * Removes the account fields of the context of an InnerTube request body, which can be GZIP compressed.
     * A request without the account headers that still has them fails with HTTP 401 or 403.
     *
     * @return The new body, or the same array if the body has none of the fields.
     */
    private static byte[] removeAccountFromBody(String url, byte[] body) {
        String path = extractPath(url);
        if (path == null || !path.startsWith(INNERTUBE_PATH)) {
            return body;
        }
        try {
            boolean isGzip = isGzip(body);
            List<ProtoNode> request = ProtoNode.parse(isGzip ? decompressGzip(body) : body);
            if (request == null) {
                return body;
            }

            removeAccountFromContext(request);
            // These requests also hold a player request, and get_watch a watch next request,
            // each with its own context.
            boolean isGetWatch = path.contains("get_watch");
            if (isGetWatch || path.contains("reel/reel_item_watch")) {
                removeAccountFromContext(ProtoNode.message(request, PLAYER_REQUEST_FIELD));
            }
            if (isGetWatch) {
                removeAccountFromContext(ProtoNode.message(request, WATCH_NEXT_REQUEST_FIELD));
            }

            if (!ProtoNode.isModified(request)) {
                return body;
            }
            Logger.printDebug(() -> "Removed the account from the request body: " + path);
            byte[] message = ProtoNode.write(request);
            return isGzip ? compressGzip(message) : message;
        } catch (IOException ex) {
            Logger.printException(() -> "removeAccountFromBody failure", ex);
            return body;
        }
    }

    private static void removeAccountFromContext(List<ProtoNode> request) {
        removeField(ProtoNode.message(request, CONTEXT_FIELD, CONTEXT_CLIENT_FIELD),
                CLIENT_AUTH_REQUIRED_FLAG_FIELD);
        // The id of the Brand Account in use.
        removeField(ProtoNode.message(request, CONTEXT_FIELD, CONTEXT_USER_FIELD),
                USER_ON_BEHALF_OF_USER_FIELD);
    }

    private static void removeField(List<ProtoNode> message, int fieldNumber) {
        ProtoNode field = ProtoNode.field(message, fieldNumber);
        if (field != null) {
            field.remove();
        }
    }

    private static boolean isGzip(byte[] data) {
        return data.length > 1
                && (data[0] & 0xFF) == GZIP_MAGIC_FIRST
                && (data[1] & 0xFF) == GZIP_MAGIC_SECOND;
    }

    private static byte[] compressGzip(byte[] data) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(data.length);
        try (GZIPOutputStream gzip = new GZIPOutputStream(out)) {
            gzip.write(data);
        }
        return out.toByteArray();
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
        anonymousWatchPagesWithoutVideoId.set(0);
        anonymousShortsWithoutVideoId.set(0);
        hasAnonymousSearch = false;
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
