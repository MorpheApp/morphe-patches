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
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;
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
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ComponentType;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.Element;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.InnertubeCommand;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.InnertubeCommandHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupViewModelHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ReelActionBarViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ReelPlayerOverlayViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.SignInEndpoint;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ToggleButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarData;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarItem;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarItemContent;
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

    // Protobuf wire constants for reading and sanitizing InnerTube request bodies.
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
     * Template of the buttons and texts over a Short of the Shorts player.
     */
    private static final String REEL_PLAYER_OVERLAY_TEMPLATE = "reel_player_overlay.e";

    /**
     * Start of the visibility key of the Shorts player overlay, which ends with the video ID of the Short.
     */
    private static final String REEL_VIDEO_ID_KEY_PREFIX = "reel_content_visibility_trigger_condition:";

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
            byte[] body = request.patch_getBody();
            byte[] sanitizedBody = body;
            if (modified && body != null && body.length > 0 && url.contains(INNERTUBE_PATH)) {
                boolean isGetWatch = url.contains("get_watch");
                boolean isReelWatch = url.contains("reel/reel_item_watch");
                sanitizedBody = stripAccountContextFromBody(body, isGetWatch || isReelWatch, isGetWatch);
                if (sanitizedBody != body) {
                    filtered.removeIf(h -> h instanceof MediaHttpHeader mh
                            && "content-length".equalsIgnoreCase(mh.patch_getName()));
                }
            }
            return (modified || sanitizedBody != body)
                    ? request.patch_withBodyAndHeaders(sanitizedBody, filtered)
                    : request;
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
     * Injection point (BuildRequestPatch hookBuildRequest with hookBody=true, first=true).
     * Runs right after {@link #overrideRequestHeaders}: when account headers were stripped,
     * removes account-only context fields ({@code context.client} field 107 and
     * {@code context.user.onBehalfOfUser}) so watch pages and Shorts do not fail with
     * HTTP 403 or HTTP 401.
     */
    @Nullable
    public static byte[] overrideRequestBody(
            @Nullable String url,
            @Nullable Map<String, String> headers,
            @Nullable byte[] body
    ) {
        if (!isEnabled() || url == null || body == null || body.length == 0) {
            return body;
        }
        try {
            return processRequestBody(url, headers, body);
        } catch (Exception ex) {
            Logger.printException(() -> "overrideRequestBody failure", ex);
            return body;
        }
    }

    /**
     * Strips account-only protobuf context fields from anonymized InnerTube request bodies.
     */
    static byte[] processRequestBody(
            String url,
            @Nullable Map<String, String> headers,
            byte[] body
    ) {
        if (headers != null && hasAuthorizationHeader(headers)) {
            return body;
        }
        String path = extractPath(url);
        if (path == null || !path.startsWith(INNERTUBE_PATH)) {
            return body;
        }
        boolean isGetWatch = path.contains("get_watch");
        boolean isReelWatch = path.contains("reel/reel_item_watch");
        return stripAccountContextFromBody(body, isGetWatch || isReelWatch, isGetWatch);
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
     * The watch page and the Short of the Shorts player loaded without the account have a Save button
     * that signs in, which opens the account switcher because an account is signed in. The button opens
     * the Save to playlist panel of the app instead, which saves the video with the account.
     */
    public static byte[] restoreSaveButton(byte[] bytes) {
        if (anonymousWatchPageVideoIds.isEmpty() && anonymousShortsWithoutVideoId.get() == 0) {
            return bytes;
        }
        String elementText = FeedVideoCardsPatch.getElementText(bytes);
        if (!elementText.contains(VIDEO_ACTION_BAR_TEMPLATE) && !elementText.contains(REEL_PLAYER_OVERLAY_TEMPLATE)) {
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
                List<VideoActionBarItem> actions = withSaveCommands(data.getActionsList());
                if (actions == null) {
                    return bytes;
                }
                newModel = model.toBuilder()
                        .setVideoActionBarModel(actionBarModel.toBuilder()
                                .setVideoActionBarData(data.toBuilder().clearActions().addAllActions(actions)))
                        .build();
            } else {
                LockupModel lockupModel = model.getLockupModel();
                LockupViewModelHolder viewModel = lockupModel.getViewModel();
                LockupViewModelHolder.Builder newViewModel;
                if (viewModel.hasReelPlayerOverlayViewModel()) {
                    ReelPlayerOverlayViewModel overlay = withShortsSaveCommand(viewModel.getReelPlayerOverlayViewModel());
                    if (overlay == null) {
                        return bytes;
                    }
                    newViewModel = viewModel.toBuilder().setReelPlayerOverlayViewModel(overlay);
                } else {
                    VideoActionBarViewModel actionBar = viewModel.getVideoActionBarViewModel();
                    List<VideoActionBarItem> actions = withSaveCommands(actionBar.getActionsList());
                    if (actions == null) {
                        return bytes;
                    }
                    newViewModel = viewModel.toBuilder()
                            .setVideoActionBarViewModel(actionBar.toBuilder().clearActions().addAllActions(actions));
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
     * @return The actions with the Save buttons that sign in changed, or null if no button changed.
     */
    @Nullable
    private static List<VideoActionBarItem> withSaveCommands(List<VideoActionBarItem> actions) {
        List<VideoActionBarItem> newActions = null;
        for (int i = 0, count = actions.size(); i < count; i++) {
            VideoActionBarItem action = actions.get(i);
            VideoActionBarItemContent content = withSaveCommand(action.getContent());
            if (content != action.getContent()) {
                if (newActions == null) newActions = new ArrayList<>(actions);
                newActions.set(i, action.toBuilder().setContent(content).build());
            }
        }
        return newActions;
    }

    /**
     * @return The same content if it has no Save button that signs in.
     */
    private static VideoActionBarItemContent withSaveCommand(VideoActionBarItemContent content) {
        if (content.hasOverflow()) {
            // The buttons of the minimal layout, and the items of its menu.
            VideoActionBarOverflow overflow = content.getOverflow();
            VideoActionBarOverflow.Builder builder = null;
            for (int i = 0, count = overflow.getShownItemsCount(); i < count; i++) {
                VideoActionBarItemContent item = withSaveCommand(overflow.getShownItems(i));
                if (item != overflow.getShownItems(i)) {
                    if (builder == null) builder = overflow.toBuilder();
                    builder.setShownItems(i, item);
                }
            }
            for (int i = 0, count = overflow.getMenuItemsCount(); i < count; i++) {
                VideoActionBarItemContent item = withSaveCommand(overflow.getMenuItems(i));
                if (item != overflow.getMenuItems(i)) {
                    if (builder == null) builder = overflow.toBuilder();
                    builder.setMenuItems(i, item);
                }
            }
            return builder == null ? content : content.toBuilder().setOverflow(builder).build();
        }

        if (!content.hasSaveButton()) {
            return content;
        }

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

    /**
     * @return The overlay with the Save button that signs in changed, or null if no button changed.
     */
    @Nullable
    private static ReelPlayerOverlayViewModel withShortsSaveCommand(ReelPlayerOverlayViewModel overlay) {
        // The Save button of a Short signs in without the video, which is only in the key of the overlay.
        String key = overlay.getContentVisibilityTriggerConditionIdentifier();
        if (!key.startsWith(REEL_VIDEO_ID_KEY_PREFIX)) {
            return null;
        }
        String videoId = key.substring(REEL_VIDEO_ID_KEY_PREFIX.length());

        ReelActionBarViewModel actionBar = overlay.getActionBar().getReelActionBarViewModel();
        for (int i = 0, count = actionBar.getButtonsCount(); i < count; i++) {
            VideoActionBarItemContent button = actionBar.getButtons(i);
            // The like and dislike buttons have their own model, so the Save button is the toggle button that signs in.
            if (!button.hasToggleButton() || signInEndpoint(
                    button.getToggleButton().getDefaultButtonViewModel().getButtonViewModel().getOnTap()) == null) {
                continue;
            }
            // Only a response loaded without the account has a button that signs in, so a Short that is not
            // known is a Short loaded without the account whose video was chosen by the server.
            if (!anonymousWatchPageVideoIds.contains(videoId)) {
                if (anonymousShortsWithoutVideoId.getAndUpdate(pending -> Math.max(0, pending - 1)) == 0) {
                    return null;
                }
                // The element is parsed again when it is converted.
                anonymousWatchPageVideoIds.add(videoId);
            }

            VideoActionBarItemContent newButton = button.toBuilder()
                    .setToggleButton(toggleButtonWithSaveCommand(button.getToggleButton(), videoId))
                    .build();
            return overlay.toBuilder()
                    .setActionBar(overlay.getActionBar().toBuilder()
                            .setReelActionBarViewModel(actionBar.toBuilder().setButtons(i, newButton)))
                    .build();
        }
        return null;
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

    /**
     * Removes account-only context fields ({@code context.client} field 107 and
     * {@code context.user.onBehalfOfUser}) from a raw or GZIP-compressed InnerTube request body.
     * Returns the original {@code body} reference unchanged if neither field is present.
     */
    static byte[] stripAccountContextFromBody(byte[] body, boolean checkPlayerRequest, boolean checkWatchNextRequest) {
        try {
            boolean isGzip = body.length > 1
                    && (body[0] & 0xFF) == GZIP_MAGIC_FIRST
                    && (body[1] & 0xFF) == GZIP_MAGIC_SECOND;
            byte[] message = isGzip ? decompressGzip(body) : body;
            byte[] stripped = stripAccountContextFromMessage(message, checkPlayerRequest, checkWatchNextRequest);
            if (stripped == message) {
                return body;
            }
            Logger.printDebug(() -> "Stripped account-only context fields from anonymized request body");
            return isGzip ? compressGzip(stripped) : stripped;
        } catch (IOException ex) {
            Logger.printException(() -> "stripAccountContextFromBody failure", ex);
            return body;
        }
    }

    private static byte[] stripAccountContextFromMessage(
            byte[] message,
            boolean checkPlayerRequest,
            boolean checkWatchNextRequest
    ) {
        byte[] updated = transformLengthDelimitedField(message, CONTEXT_FIELD, context -> {
            byte[] clientSanitized = transformLengthDelimitedField(context, CONTEXT_CLIENT_FIELD, client ->
                    removeField(client, CLIENT_AUTH_REQUIRED_FLAG_FIELD));
            return transformLengthDelimitedField(clientSanitized, CONTEXT_USER_FIELD, user ->
                    removeField(user, USER_ON_BEHALF_OF_USER_FIELD));
        });
        if (checkPlayerRequest) {
            updated = transformLengthDelimitedField(updated, PLAYER_REQUEST_FIELD, nested ->
                    stripAccountContextFromMessage(nested, false, false));
        }
        if (checkWatchNextRequest) {
            updated = transformLengthDelimitedField(updated, WATCH_NEXT_REQUEST_FIELD, nested ->
                    stripAccountContextFromMessage(nested, false, false));
        }
        return updated;
    }

    private static byte[] removeField(byte[] data, int targetFieldNumber) {
        int pos = 0;
        int len = data.length;
        ByteArrayOutputStream out = null;
        int copiedUpTo = 0;

        while (pos < len) {
            int fieldStart = pos;
            long tag = 0;
            int shift = 0;
            boolean tagComplete = false;
            while (pos < len) {
                int b = data[pos++] & 0xFF;
                tag |= (long) (b & 0x7F) << shift;
                if ((b & 0x80) == 0) {
                    tagComplete = true;
                    break;
                }
                shift += 7;
                if (shift > 63) return data;
            }
            if (!tagComplete) return data;
            int fieldNumber = (int) (tag >>> 3);
            int wireType = (int) (tag & 0x07);
            if (fieldNumber <= 0) return data;

            int nextPos = skipFieldPayload(data, pos, len, wireType);
            if (nextPos < 0) return data;
            pos = nextPos;

            if (fieldNumber == targetFieldNumber) {
                if (out == null) {
                    out = new ByteArrayOutputStream(len);
                }
                if (fieldStart > copiedUpTo) {
                    out.write(data, copiedUpTo, fieldStart - copiedUpTo);
                }
                copiedUpTo = pos;
            }
        }

        if (out == null) {
            return data;
        }
        if (len > copiedUpTo) {
            out.write(data, copiedUpTo, len - copiedUpTo);
        }
        return out.toByteArray();
    }

    private static byte[] transformLengthDelimitedField(
            byte[] data,
            int targetFieldNumber,
            UnaryOperator<byte[]> transform
    ) {
        int pos = 0;
        int len = data.length;
        ByteArrayOutputStream out = null;
        int copiedUpTo = 0;

        while (pos < len) {
            int fieldStart = pos;
            long tag = 0;
            int shift = 0;
            boolean tagComplete = false;
            while (pos < len) {
                int b = data[pos++] & 0xFF;
                tag |= (long) (b & 0x7F) << shift;
                if ((b & 0x80) == 0) {
                    tagComplete = true;
                    break;
                }
                shift += 7;
                if (shift > 63) return data;
            }
            if (!tagComplete) return data;
            int fieldNumber = (int) (tag >>> 3);
            int wireType = (int) (tag & 0x07);
            if (fieldNumber <= 0) return data;

            if (wireType == WIRE_TYPE_LENGTH_DELIMITED && fieldNumber == targetFieldNumber) {
                int size = 0;
                int sShift = 0;
                boolean sizeComplete = false;
                while (pos < len) {
                    int b = data[pos++] & 0xFF;
                    size |= (b & 0x7F) << sShift;
                    if ((b & 0x80) == 0) {
                        sizeComplete = true;
                        break;
                    }
                    sShift += 7;
                    if (sShift > 35) return data;
                }
                if (!sizeComplete || size < 0 || size > len - pos) return data;
                byte[] payload = new byte[size];
                System.arraycopy(data, pos, payload, 0, size);
                int fieldEnd = pos + size;
                byte[] replaced = transform.apply(payload);
                if (replaced != payload) {
                    if (out == null) {
                        out = new ByteArrayOutputStream(len);
                    }
                    if (fieldStart > copiedUpTo) {
                        out.write(data, copiedUpTo, fieldStart - copiedUpTo);
                    }
                    writeVarint(out, tag);
                    writeVarint(out, replaced.length);
                    out.write(replaced, 0, replaced.length);
                    copiedUpTo = fieldEnd;
                }
                pos = fieldEnd;
            } else {
                int nextPos = skipFieldPayload(data, pos, len, wireType);
                if (nextPos < 0) return data;
                pos = nextPos;
            }
        }

        if (out == null) {
            return data;
        }
        if (len > copiedUpTo) {
            out.write(data, copiedUpTo, len - copiedUpTo);
        }
        return out.toByteArray();
    }

    private static int skipFieldPayload(byte[] data, int pos, int len, int wireType) {
        switch (wireType) {
            case WIRE_TYPE_VARINT: {
                int shift = 0;
                while (pos < len) {
                    int b = data[pos++] & 0xFF;
                    if ((b & 0x80) == 0) return pos;
                    shift += 7;
                    if (shift > 63) return -1;
                }
                return -1;
            }
            case WIRE_TYPE_64BIT:
                return pos <= len - 8 ? pos + 8 : -1;
            case WIRE_TYPE_LENGTH_DELIMITED: {
                int size = 0;
                int shift = 0;
                boolean complete = false;
                while (pos < len) {
                    int b = data[pos++] & 0xFF;
                    size |= (b & 0x7F) << shift;
                    if ((b & 0x80) == 0) {
                        complete = true;
                        break;
                    }
                    shift += 7;
                    if (shift > 35) return -1;
                }
                if (!complete || size < 0 || size > len - pos) return -1;
                return pos + size;
            }
            case WIRE_TYPE_32BIT:
                return pos <= len - 4 ? pos + 4 : -1;
            default:
                return -1;
        }
    }

    private static void writeVarint(ByteArrayOutputStream out, long value) {
        long v = value;
        while ((v & ~0x7FL) != 0L) {
            out.write((int) ((v & 0x7FL) | 0x80L));
            v >>>= 7;
        }
        out.write((int) v);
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
