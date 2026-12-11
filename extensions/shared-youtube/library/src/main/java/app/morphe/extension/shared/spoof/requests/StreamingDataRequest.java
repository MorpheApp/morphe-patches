/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2088
 * https://github.com/MorpheApp/morphe-patches/pull/4334
 * https://github.com/MorpheApp/morphe-patches/pull/4373
 * https://github.com/MorpheApp/morphe-patches/pull/4764
 * https://github.com/MorpheApp/morphe-patches/pull/5108
 * https://github.com/MorpheApp/morphe-patches/pull/5170
 * https://github.com/MorpheApp/morphe-patches/pull/5644
 * https://github.com/MorpheApp/morphe-patches/pull/6189
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.spoof.requests;

import static app.morphe.extension.shared.StringRef.str;

import android.net.Uri;
import android.util.Base64;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.protobuf.InvalidProtocolBufferException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.AndroidMedialibConfig;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.ExoPlayerConfig;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.Format;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.MediaCommonConfig;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.PlayabilityStatus;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.PlayerConfig;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.PlayerGestureConfig;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.PlayerResponse;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.Status;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.StreamingData;
import app.morphe.extension.shared.innertube.ReelItemWatchResponseOuterClass.ReelItemWatchResponse;
import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.shared.oauth2.microg.YouTubeVRAccountTokenProvider;
import app.morphe.extension.shared.oauth2.requests.OAuth2Requester;
import app.morphe.extension.shared.patches.GmsCoreSupportPatch;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.spoof.ClientType;
import app.morphe.extension.shared.spoof.PreferredClientCheck;
import app.morphe.extension.shared.spoof.SpoofVideoStreamsPatch;
import app.morphe.extension.shared.spoof.WebsiteSession;
import app.morphe.extension.shared.spoof.WebsiteSignIn;
import app.morphe.extension.shared.spoof.WebsiteStream;
import app.morphe.extension.shared.spoof.js.JavaScriptEngineSupport;
import app.morphe.extension.shared.spoof.js.JavaScriptManager;
import app.morphe.extension.shared.spoof.potoken.PoTokenManager;

/**
 * Video streaming data. Fetching starts when the app requests a video, so both requests run at the same time.
 * <p>
 * The app can also load a video with a request that is not seen, such as the Onesie request,
 * or play a video again from a response it got earlier. Then the streams are fetched when the app builds
 * the streams of the video, unless the streams fetched earlier are recent enough.
 */
@SuppressWarnings("unused")
public class StreamingDataRequest {

    /**
     * @param client   Client the streams are of.
     * @param signedIn If the streams were fetched signed in to the account of the user.
     */
    public record StreamData(byte[] streamingData, @Nullable byte[] playerConfig, boolean hasAndroidMedia,
                             ClientType client, boolean signedIn) {
    }

    private static volatile ClientType[] clientOrderToUse = ClientType.values();

    public static void setClientOrderToUse(List<ClientType> availableClients, ClientType preferredClient) {
        List<ClientType> orderToUse = buildClientOrder(availableClients, preferredClient);

        clientOrderToUse = orderToUse.toArray(new ClientType[0]);
        Logger.printDebug(() -> "Available spoof clients: " + orderToUse);
    }

    private static List<ClientType> buildClientOrder(List<ClientType> availableClients,
                                                     ClientType preferredClient) {
        Objects.requireNonNull(preferredClient);

        List<ClientType> orderToUse = new ArrayList<>(availableClients.size());
        if (!skipClient(preferredClient)) {
            orderToUse.add(preferredClient);
            // YouTube serves each TV device separately, so another one can still play when the first is cut off.
            if (preferredClient == ClientType.TV_SABR) {
                orderToUse.add(ClientType.TV_SABR_WII_U);
            }
        }

        for (ClientType client : availableClients) {
            if (skipClient(client)) {
                continue;
            }

            if (client != preferredClient) {
                orderToUse.add(client);
            }
        }

        return orderToUse;
    }

    /**
     * Prepares what a fetch of each client waits for, so the first videos do not wait for it:
     * the JavaScript engine, the access token of a client the user signed in to, and the visitor id.
     * The clients after the first one are prepared as well, because a video that the first client
     * cannot play waits for the next client.
     */
    public static void prepareClients() {
        ClientType[] clientOrder = clientOrderToUse;
        // The engine starts on its own thread, and the requests below do not delay it.
        for (ClientType client : clientOrder) {
            if (client.requireJS && !skipClient(client)) {
                JavaScriptManager.warmUpInBackground();
                break;
            }
        }

        // Without a network, the fetch of a video gets the token and the visitor ids.
        if (!Utils.isNetworkConnected()) {
            return;
        }

        if (clientOrder.length > 0 && clientOrder[0].isWebClient()) {
            // The website takes several seconds to make the PoToken of its first video.
            WebsiteSession.warmUp(clientOrder[0]);
        }

        String appAuthorization = lastAppHeaders.get(AUTHORIZATION_HEADER);
        for (ClientType client : clientOrder) {
            if (skipClient(client)) {
                continue;
            }
            // The visitor id is fetched with the Authorization header that the player request is sent with.
            String authorization = null;
            if (client.canLogin) {
                if (Utils.isNotEmpty(appAuthorization)) {
                    authorization = appAuthorization;
                } else if (client.requireLogin) {
                    continue;
                }
            } else if (client.supportsOAuth2 && client.requireLogin) {
                // When using remote authentication, access tokens are updated in the background by MicroG-RE
                // so pre-warming is not required.
                // Prepare only if remote authentication is not used.
                if (!GmsCoreSupportPatch.isRemoteAuthEnabled()) {
                    // Without an access token, the client is skipped.
                    // A connection error is not shown here, because the network may not be ready yet
                    // when the app starts, and the fetch of a video gets the token again.
                    authorization = OAuth2Requester.getAndUpdateAccessTokenIfNeeded(false);
                    if (!Utils.isNotEmpty(authorization)) {
                        continue;
                    }
                }
            }
            VisitorIdRequester.getVisitorId(client, authorization);
        }
    }

    private static final String AUTHORIZATION_HEADER = "Authorization"; // Available only to logged-in users.
    /**
     * Asks the website host to encode a response that a browser could run as a script, such as a proto response.
     * The response then has {@link #SAFETY_ENCODING_HEADER}.
     */
    private static final String ENCODE_RESPONSE_HEADER = "X-Goog-Encode-Response-If-Executable";
    private static final String SAFETY_ENCODING_HEADER = "X-Goog-Safety-Encoding";
    private static final String BASE64_ENCODING = "base64";
    private static final String API_FORMAT_VERSION_HEADER = "X-GOOG-API-FORMAT-VERSION";
    private static final String VISITOR_ID_HEADER = "X-Goog-Visitor-Id";

    /**
     * TCP connection and HTTP read timeout.
     */
    private static final int HTTP_TIMEOUT_MILLISECONDS = 10 * 1000;

    /**
     * Any arbitrarily large value, but must be at least twice {@link #HTTP_TIMEOUT_MILLISECONDS}
     */
    private static final int MAX_MILLISECONDS_TO_WAIT_FOR_FETCH = 20 * 1000;

    /**
     * How long fetched streams are given to the player of a video that is loaded again without a request
     * that is seen. Streams expire some hours after they are fetched.
     */
    private static final long MAX_MILLISECONDS_TO_REUSE_STREAMS = 60 * 60 * 1000;

    /**
     * How long a fetch that found no streams is used for a video that is loaded again without a request
     * that is seen. The app can build the streams of the same response more than once.
     */
    private static final long MAX_MILLISECONDS_TO_REUSE_FAILED_FETCH = 30 * 1000;

    /**
     * Cache limit must be greater than the maximum number of videos open at once,
     * which theoretically is more than 4 (3 Shorts + one regular minimized video).
     * But instead use a much larger value, to handle if a video viewed a while ago
     * is somehow still referenced. Each stream is a small array of Strings
     * so memory usage is not a concern.
     */
    private static final Map<String, StreamingDataRequest> cache = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(50));

    /**
     * Streams last given to the player.
     * Several videos are fetched at once, such as the inline previews of the search results
     * or the next track of the queue, so the last fetch to finish can be of another video.
     */
    @Nullable
    private static volatile StreamData lastPlayerStream;

    /**
     * Streams given to the player, by video id.
     * The streams of another video can be given before the player is set up for a video,
     * so the player chooses SABR from the client of that video and not from the last one.
     */
    private static final Map<String, StreamData> playerStreams = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(50));

    /**
     * If the last TV SABR response built on the thread is of a live stream, which is fetched again with TV DASH.
     * A fetch runs on a single thread, and other fetches running at the same time must not see this.
     */
    private static final ThreadLocal<Boolean> fallbackWithTVDashOnThread = ThreadLocal.withInitial(() -> false);

    /**
     * If the last visionOS response built on the thread is of a visitor id in the attestation A/B test,
     * so the client is fetched again with another visitor id.
     * A fetch runs on a single thread, and other fetches running at the same time must not see this.
     */
    private static final ThreadLocal<Boolean> newVisitorIdOnThread = ThreadLocal.withInitial(() -> false);

    /**
     * If the last player request sent on the thread is signed in to the account of the user.
     * A fetch runs on a single thread, and other fetches running at the same time must not see this.
     */
    private static final ThreadLocal<Boolean> signedInOnThread = ThreadLocal.withInitial(() -> false);

    /**
     * Visitor id of the last player request sent on the thread, or null if it was sent without one.
     * The PoToken of its streams must be made for the same visitor id.
     * A fetch runs on a single thread, and other fetches running at the same time must not see this.
     */
    private static final ThreadLocal<String> visitorIdOnThread = new ThreadLocal<>();

    /**
     * If the last response built on the thread asks its signed out player request to sign in.
     * A fetch runs on a single thread, and other fetches running at the same time must not see this.
     */
    private static final ThreadLocal<Boolean> signedOutLoginRequiredOnThread = ThreadLocal.withInitial(() -> false);

    /**
     * Fetches of a visionOS client, each with another visitor id, before the next client is used.
     */
    private static final int VISITOR_ID_ATTEMPTS = 3;

    /**
     * Headers of the latest InnerTube request of the app, which name the account it uses.
     */
    private static volatile Map<String, String> lastAppHeaders = Collections.emptyMap();

    /**
     * Number of times a media response asked the player to load the player response again.
     */
    private static final AtomicInteger playerResponseReloadCount = new AtomicInteger();

    /**
     * Video the player was last set up for, or null if the player was not set up for a video yet.
     * The streams of the next tracks of the queue are given while a track plays, and their client
     * can be another client if the preferred client cannot play them.
     */
    @Nullable
    private static volatile String playerVideoId;

    /**
     * Debug toasts of the fetches of videos the player was not set up for yet, by video id.
     */
    private static final Map<String, String> pendingDebugToasts = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(50));

    /**
     * @return The client of the streams of the video the player was last set up for, or the client
     *         of the streams last given to the player if the player was not set up for a video yet.
     */
    public static String getPlayerClientName() {
        String videoId = playerVideoId;
        StreamData stream = videoId == null ? lastPlayerStream : playerStreams.get(videoId);
        if (stream == null) {
            return "Unknown";
        }
        return stream.signedIn
                ? stream.client.friendlyName + " Signed in"
                : stream.client.friendlyName;
    }

    public static boolean getLastSpoofedClientUseSABR() {
        StreamData stream = lastPlayerStream;
        return stream != null && stream.client.requireSABR;
    }

    /**
     * @param stream Streams given to the player for the video,
     *               or null if the player uses the streams of the app.
     */
    public static void setPlayerStream(String videoId, @Nullable StreamData stream) {
        lastPlayerStream = stream;
        if (stream == null) {
            playerStreams.remove(videoId);
        } else {
            playerStreams.put(videoId, stream);
        }
    }

    /**
     * Called when the player is set up for a video.
     *
     * @param videoId The video, or null if the player gave none,
     *                and the client of the streams last given to the player is then used.
     */
    public static void setPlayerVideoId(@Nullable String videoId) {
        playerVideoId = videoId;
        if (videoId == null) {
            return;
        }

        String debugToast = pendingDebugToasts.remove(videoId);
        if (debugToast != null) {
            Utils.showToastShort(debugToast);
        }
    }

    /**
     * @return If the streams given to the player for the video are SABR streams.
     */
    public static boolean playerClientUsesSABR(@Nullable String videoId) {
        StreamData stream = videoId == null ? null : playerStreams.get(videoId);
        return stream != null && stream.client.requireSABR;
    }

    /**
     * The SABR server of the clients of the YouTube HTML5 player (TV, Web and Mobile Web) sends only the video
     * formats whose width and height fit the largest width and height of a video decoder of the device,
     * without turning the formats. So a vertical format, such as the 1080x1920 format of a Short,
     * does not fit a video decoder of up to 1920x1088, while it plays with the streams of the other clients.
     *
     * @param videoId The video, or null.
     * @return If the streams given to the player for the video are SABR streams of such a client.
     */
    public static boolean playerClientFitsFormatsToDecoders(@Nullable String videoId) {
        StreamData stream = videoId == null ? null : playerStreams.get(videoId);
        if (stream == null || !stream.client.requireSABR) {
            return false;
        }
        ClientType client = stream.client;
        return client.isWebClient() || client == ClientType.TV_SABR || client == ClientType.TV_SABR_WII_U;
    }

    private final String videoId;
    @Nullable
    private final String authorization;
    private final ClientType[] clientOrder;
    private final long fetchStartTime = System.currentTimeMillis();
    private final int playerResponseReloadCountAtFetch = playerResponseReloadCount.get();

    private final Future<StreamData> future;

    /**
     * Substitutes the video the streams are fetched for, while the streams are still served to the
     * app under the video id it asked for. Used to play a different recording of the same track
     * without the app noticing that its queue holds another video.
     */
    public interface VideoIdResolver {
        /**
         * Called off the main thread, and may block while it resolves.
         *
         * @return The video to fetch streams from, or the same video id to leave it alone.
         */
        String resolveVideoIdToFetch(String videoId);
    }

    @Nullable
    private static volatile VideoIdResolver videoIdResolver;

    public static void setVideoIdResolver(@Nullable VideoIdResolver resolver) {
        videoIdResolver = resolver;
    }

    private static String resolveVideoIdToFetch(String videoId) {
        VideoIdResolver resolver = videoIdResolver;
        if (resolver == null) {
            return videoId;
        }
        try {
            String resolved = resolver.resolveVideoIdToFetch(videoId);
            if (resolved != null && !resolved.equals(videoId)) {
                Logger.printDebug(() -> "Fetching streams of " + resolved + " for: " + videoId);
                return resolved;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "resolveVideoIdToFetch failure", ex);
        }
        return videoId;
    }

    public interface FetchGate {
        /**
         * Runs off the main thread before a video's streams are fetched for playback,
         * can block to delay the start.
         */
        void beforeFetch(String videoId);
    }

    @Nullable
    private static volatile FetchGate fetchGate;

    public static void setFetchGate(@Nullable FetchGate gate) {
        fetchGate = gate;
    }

    private static void passFetchGate(String videoId) {
        FetchGate gate = fetchGate;
        if (gate == null) return;
        try {
            gate.beforeFetch(videoId);
        } catch (Exception ex) {
            Logger.printException(() -> "passFetchGate failure", ex);
        }
    }

    private StreamingDataRequest(String videoId, Map<String, String> playerHeaders,
                                 boolean includeVideoDetails, ClientType[] clientOrder, boolean isDownload) {
        this.videoId = videoId;
        this.authorization = playerHeaders.get(AUTHORIZATION_HEADER);
        this.clientOrder = clientOrder;
        if (!isDownload) playbackFetchesInProgress.incrementAndGet();
        this.future = Utils.submitOnBackgroundThread(() -> {
            try {
                if (!isDownload) passFetchGate(videoId);
                return fetch(resolveVideoIdToFetch(videoId), playerHeaders, includeVideoDetails,
                        clientOrder, isDownload);
            } finally {
                if (!isDownload) playbackFetchesInProgress.decrementAndGet();
            }
        });
    }

    private static final AtomicInteger playbackFetchesInProgress = new AtomicInteger();

    /**
     * If streams for playback are being fetched. The app loads a video only once its streams are
     * fetched.
     */
    public static boolean isPlaybackFetchInProgress() {
        return playbackFetchesInProgress.get() > 0;
    }

    /**
     * Keeps the headers of an InnerTube request of the app, for the fetches that are started without
     * a request, and so downloads can resolve tracks that were never opened.
     * Called for every InnerTube request, because a video can be loaded before any request for a video is seen.
     */
    public static void setAppHeaders(@Nullable Map<String, String> requestHeaders) {
        if (requestHeaders != null && !requestHeaders.isEmpty()) {
            lastAppHeaders = requestHeaders;
        }
    }

    public static void fetchRequest(String videoId, Map<String, String> fetchHeaders) {
        ClientType[] clientOrder = clientOrderToUse;
        synchronized (cache) {
            // The app can ask for the same video again while the first fetch is still running.
            // A fetch that is done is never reused, because its streams can be expired or missing.
            StreamingDataRequest existing = cache.get(videoId);
            if (existing != null && existing.isFetchInProgress(fetchHeaders, clientOrder)) {
                Logger.printDebug(() -> "Using the fetch in progress for: " + videoId);
                return;
            }
            cache.put(videoId, new StreamingDataRequest(videoId, fetchHeaders, false, clientOrder, false));
        }
    }

    private boolean isFetchInProgress(Map<String, String> playerHeaders, ClientType[] clientOrder) {
        return !future.isDone()
                && this.clientOrder == clientOrder
                && Objects.equals(authorization, playerHeaders.get(AUTHORIZATION_HEADER));
    }

    /**
     * Starts fetching the streams of a video that the app loads with a request that is not seen,
     * unless a fetch for the video can still be used.
     * The app makes this request when the video is opened, such as when the player is closed and opened again.
     * If the streams of the video are of a client used because the web client could not play the video,
     * the web client is tried again, even if the fetch is recent.
     */
    public static void fetchRequestIfNeeded(String videoId) {
        synchronized (cache) {
            StreamingDataRequest existing = cache.get(videoId);
            if (existing == null || !existing.canReuse() || existing.isFinishedWebClientFallback()) {
                fetchWithLastHeaders(videoId);
            }
        }
    }

    /**
     * @return The fetch of the streams to give to the player of the video. If no fetch can be used,
     *         a fetch is started now.
     */
    public static StreamingDataRequest getOrFetchRequest(String videoId) {
        synchronized (cache) {
            StreamingDataRequest existing = cache.get(videoId);
            if (existing != null && existing.canReuse()) {
                return existing;
            }
            return fetchWithLastHeaders(videoId);
        }
    }

    private static StreamingDataRequest fetchWithLastHeaders(String videoId) {
        Logger.printDebug(() -> "Fetching streams without a player request for: " + videoId);
        StreamingDataRequest request = new StreamingDataRequest(videoId, lastAppHeaders, false,
                clientOrderToUse, false);
        cache.put(videoId, request);
        return request;
    }

    /**
     * Called when the streams of a web client of a video cannot be played.
     * The fetch of the video is not reused, so when the video is loaded again, such as when the player is
     * started again, the web client is used again with a new session of the website.
     */
    public static void onWebClientFailed(String videoId, String reason) {
        Logger.printDebug(() -> "Web client cannot play: " + videoId + " reason: " + reason);
        synchronized (cache) {
            StreamingDataRequest request = cache.get(videoId);
            if (request != null && request.future.isDone()) {
                StreamData stream = request.getStream();
                if (stream != null && stream.client().isWebClient()) {
                    cache.remove(videoId);
                }
            }
        }
    }

    /**
     * Called when a media response asks the player to load the player response of its video again.
     * The fetches started before are not reused, since they can hold the streams the player is asked to replace.
     * This does not know the video, but a reload is rare.
     */
    public static void onPlayerResponseReloadRequested() {
        playerResponseReloadCount.incrementAndGet();
    }

    /**
     * @return If the streams of this fetch can be given to a player that is set up with the headers
     *         of the latest request that loads a video.
     */
    private boolean canReuse() {
        // The account can be changed since this fetch.
        if (!Objects.equals(authorization, lastAppHeaders.get(AUTHORIZATION_HEADER))) {
            return false;
        }
        if (playerResponseReloadCountAtFetch != playerResponseReloadCount.get()) {
            return false;
        }
        if (!future.isDone()) {
            return true;
        }
        final long age = System.currentTimeMillis() - fetchStartTime;
        if (age < MAX_MILLISECONDS_TO_REUSE_FAILED_FETCH) {
            return true;
        }
        StreamData stream = getStream();
        // The streams of a client used because the web client could not play the video are not reused,
        // so when the video is played again, such as when the player is started again, the web client
        // is used again with a new session of the website.
        return age < MAX_MILLISECONDS_TO_REUSE_STREAMS && stream != null && !isWebClientFallback(stream.client());
    }

    /**
     * @return If the fetch is done, and its streams are of a client used because the web client
     *         could not play the video.
     */
    private boolean isFinishedWebClientFallback() {
        if (!future.isDone()) {
            return false;
        }
        StreamData stream = getStream();
        return stream != null && isWebClientFallback(stream.client());
    }

    private boolean isWebClientFallback(ClientType client) {
        if (client.isWebClient()) {
            return false;
        }
        for (ClientType orderClient : clientOrder) {
            if (orderClient == client) {
                return false;
            }
            if (orderClient.isWebClient() && !skipClient(orderClient)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Uses headers captured during playback so a song can be downloaded without first playing it.
     * Deliberately not cached, so downloads cannot evict the streams of videos being watched.
     * <p>
     * The clients are given by the caller instead of taken from the playback order, which stays at
     * the enum default while spoofing is off and then begins with a SABR client that has no urls.
     *
     * @param preferredClient Tried first, unless it is a SABR client.
     */
    public static StreamingDataRequest fetchRequestForDownload(String videoId,
                                                               List<ClientType> downloadClients,
                                                               ClientType preferredClient) {
        List<ClientType> clients = buildClientOrder(downloadClients, preferredClient);
        // SABR clients answer without the format urls a download needs,
        // so the next client would never be tried.
        clients.removeIf(client -> client.requireSABR);
        ClientType[] clientOrder = clients.toArray(new ClientType[0]);
        // The video details name the saved file, so the download asks for them as well.
        // The auth hook keeps the headers even if spoofing is off, but it is not used by all apps.
        Map<String, String> headers = AuthUtils.getAuthorization().isEmpty()
                ? lastAppHeaders
                : AuthUtils.getRequestHeader();
        return new StreamingDataRequest(videoId, headers, true, clientOrder, true);
    }

    @Nullable
    public static StreamingDataRequest getRequestForVideoId(String videoId) {
        return cache.get(videoId);
    }

    private static void handleConnectionError(String toastMessage, @Nullable Exception ex, boolean showToast) {
        if (showToast) Utils.showToastShort(toastMessage);
        Logger.printInfo(() -> toastMessage, ex);
    }

    /**
     * The toast is shown when the player is set up for the video, and not when the streams are fetched,
     * because the streams of the next tracks of the queue are fetched while another track plays.
     */
    private static void handleDebugToast(String toastMessage,
                                         ClientType clientType,
                                         String videoId) {
        String message = String.format(toastMessage, clientType);
        Logger.printDebug(() -> message + ", videoId: " + videoId);
        if (!Logger.isDebugEnabled() || !BaseSettings.DEBUG_TOAST_ON_ERROR.get()) {
            return;
        }

        if (videoId.equals(playerVideoId)) {
            Utils.showToastShort(message);
        } else {
            pendingDebugToasts.merge(videoId, message, (first, next) -> first + "\n" + next);
        }
    }

    @Nullable
    private static HttpURLConnection send(ClientType clientType,
                                          String videoId,
                                          String authorization,
                                          boolean showErrorToasts,
                                          boolean includeVideoDetails) {
        Utils.verifyOffMainThread();

        Objects.requireNonNull(clientType);
        Objects.requireNonNull(videoId);

        final long startTime = System.currentTimeMillis();
        final boolean authHeadersIncludes = Utils.isNotEmpty(authorization);

        try {
            // Web clients accept only the cookies of a web sign in, and not the access token of the app.
            // Without a web sign in, the client is used signed out, as the website is.
            WebsiteSignIn webSignIn = clientType.isWebClient() ? WebsiteSignIn.of(clientType) : null;
            Map<String, String> webSignInHeaders = webSignIn != null
                    ? webSignIn.getRequestHeaders()
                    : null;

            HttpURLConnection connection = PlayerRoutes.getPlayerResponseConnectionFromRoute(
                    clientType, includeVideoDetails, webSignInHeaders != null);
            connection.setConnectTimeout(HTTP_TIMEOUT_MILLISECONDS);
            connection.setReadTimeout(HTTP_TIMEOUT_MILLISECONDS);

            signedInOnThread.set(false);
            visitorIdOnThread.remove();
            // Authorization header of the request, or null if the request is signed out.
            String requestAuthorization = null;

            // The web sign in is used, and the request is made to the website host, as the website makes it:
            // MWEB, WEB.
            if (clientType.isWebClient()) {
                if (webSignInHeaders == null) {
                    Logger.printDebug(() -> "Not signed in to the website, using signed out: " + clientType
                            + ", videoId: " + videoId);
                } else {
                    for (Map.Entry<String, String> header : webSignInHeaders.entrySet()) {
                        connection.setRequestProperty(header.getKey(), header.getValue());
                    }
                    // The website host refuses a proto response, which a browser could run as a script,
                    // unless it is encoded. See buildPlayerResponseBuffer.
                    connection.setRequestProperty(ENCODE_RESPONSE_HEADER, BASE64_ENCODING);
                    signedInOnThread.set(true);
                    Logger.printDebug(() -> "Set web sign in: " + clientType + ", videoId: " + videoId);
                }
            }
            // Auth header is required, but the user is not logged in. These clients are skipped:
            // ANDROID_CREATOR, ANDROID_MUSIC_REEL, ANDROID_MUSIC_NO_SDK.
            else if (clientType.canLogin && clientType.requireLogin && !authHeadersIncludes) {
                Logger.printDebug(() -> "Skipping client since user is not logged in: " + clientType
                        + ", videoId: " + videoId);
                return null;
            }
            // If the Bearer token is compatible and the user is logged in, the header is set:
            // ANDROID_CREATOR, ANDROID_MUSIC_REEL, ANDROID_MUSIC_NO_SDK, TV_SABR, TV_SIMPLY.
            else if (clientType.canLogin && authHeadersIncludes) {
                requestAuthorization = authorization;
                connection.setRequestProperty(AUTHORIZATION_HEADER, authorization);
                signedInOnThread.set(true);
                Logger.printDebug(() -> "Set auth header: " + clientType + ", videoId: " + videoId);
            }
            // If oauth2 login is supported and the user is logged in via oauth2 flow, the header is set:
            // ANDROID_VR (ANDROID_XR).
            else if (clientType.supportsOAuth2 && clientType.requireLogin) {
                String oauth2Authorization = GmsCoreSupportPatch.isRemoteAuthEnabled()
                        ? YouTubeVRAccountTokenProvider.getAccessToken()
                        : OAuth2Requester.getAndUpdateAccessTokenIfNeeded(true);
                if (Utils.isNotEmpty(oauth2Authorization)) {
                    requestAuthorization = oauth2Authorization;
                    signedInOnThread.set(true);
                    connection.setRequestProperty(AUTHORIZATION_HEADER, oauth2Authorization);
                    Logger.printDebug(() -> "Set oauth2 auth header: " + clientType + ", videoId: " + videoId);
                }
                // Oauth2 login is required, but the user is not logged in.
                // ANDROID_VR (ANDROID_XR).
                else {
                    Logger.printDebug(() -> "Skipping client since user is not signed in to " + clientType
                            + ", videoId: " + videoId);
                    return null;
                }
            }
            // These clients can play videos without the auth header:
            // TV_SABR, TV_SIMPLY, VISIONOS_1_02 (VISIONOS_1_03), VISIONOS_1_06 (VISIONOS_1_06_AV1).
            else {
                Logger.printDebug(() -> "Do not set auth header: " + clientType + ", videoId: " + videoId);
            }

            Logger.printDebug(() -> "Fetching video stream for: " + videoId + " using client: " + clientType);

            // Using the same visitorId across multiple clients increases the bot score.
            // To prevent this, each client uses a different visitorId.
            // See: https://github.com/MorpheApp/morphe-patches/issues/2283.
            String visitorId = VisitorIdRequester.getVisitorId(clientType, requestAuthorization);
            // A signed in web client uses the visitor of its website session.
            if (webSignInHeaders != null) {
                String sessionVisitorData = webSignIn.getVisitorData();
                if (sessionVisitorData != null) {
                    visitorId = sessionVisitorData;
                }
            }
            // The desktop website sends the formats of the visitor of the page that made the streaming session,
            // so the formats of this request are the same as the formats of the stream.
            if (clientType == ClientType.WEB) {
                String pageVisitorData = WebsiteSession.getVisitorData(videoId);
                if (pageVisitorData != null) {
                    visitorId = pageVisitorData;
                }
            }
            visitorIdOnThread.set(visitorId);
            if (Utils.isNotEmpty(visitorId)) {
                connection.setRequestProperty(VISITOR_ID_HEADER, visitorId);
            } else {
                // A few requests without visitorId are okay, but if repeated excessively, increase the bot score.
                Logger.printDebug(() -> "Do not set visitorId: " + clientType + ", videoId: " + videoId);
            }

            // Only 'X-GOOG-API-FORMAT-VERSION = 2' can have a proto response.
            connection.setRequestProperty(API_FORMAT_VERSION_HEADER, "2");

            String innerTubeBody = PlayerRoutes.createInnertubeBody(clientType, videoId, visitorId);
            byte[] requestBody = innerTubeBody.getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(requestBody.length);
            connection.getOutputStream().write(requestBody);

            final int responseCode = connection.getResponseCode();
            if (webSignIn != null) {
                // The website session renews some of its cookies with each response.
                webSignIn.saveResponseCookies(connection);
            }
            if (responseCode == HttpURLConnection.HTTP_OK) return connection;

            if (webSignIn != null && (responseCode == HttpURLConnection.HTTP_UNAUTHORIZED
                    || responseCode == HttpURLConnection.HTTP_FORBIDDEN)) {
                // The sign in is checked again with the next fetch.
                webSignIn.onSignInRefused();
            }

            // This situation likely means the patches are outdated.
            // Use a toast message that suggests updating.
            handleConnectionError("Playback error (App is outdated?) " + clientType + ": "
                            + responseCode + " response: " + connection.getResponseMessage(),
                    null, showErrorToasts);
        } catch (SocketTimeoutException ex) {
            if (Utils.isNetworkConnected()) {
                handleConnectionError("Connection timeout", ex, showErrorToasts);
            } else {
                Logger.printInfo(() -> "Connection timeout while network disconnected", ex);
            }
        } catch (IOException ex) {
            if (Utils.isNetworkConnected()) {
                handleConnectionError("Network error", ex, showErrorToasts);
            } else {
                Logger.printInfo(() -> "Network error while network disconnected", ex);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "send failed", ex);
        } finally {
            Logger.printDebug(() -> "video: " + videoId + " took: "
                    + (System.currentTimeMillis() - startTime) + "ms");
        }

        return null;
    }

    @Nullable
    private static StreamData buildPlayerResponseBuffer(ClientType clientType,
                                                        HttpURLConnection connection,
                                                        String videoId) {
        if (connection == null) {
            return null;
        }
        // gzip encoding doesn't response with content length (-1),
        // but empty response body does.
        if (connection.getContentLength() == 0) {
            handleDebugToast("Debug: Ignoring empty spoof stream client (%s)", clientType, videoId);
            return null;
        }

        final boolean signedIn = Boolean.TRUE.equals(signedInOnThread.get());
        try (InputStream connectionStream = connection.getInputStream()) {
            InputStream inputStream = connectionStream;
            if (BASE64_ENCODING.equals(connection.getHeaderField(SAFETY_ENCODING_HEADER))) {
                // The response is decoded whole. Base64InputStream ends the stream when a read of the connection
                // gives less than 4 characters, as they decode to no byte yet, so the response could be cut.
                ByteArrayOutputStream encoded = new ByteArrayOutputStream();
                byte[] buffer = new byte[16384];
                int read;
                while ((read = connectionStream.read(buffer)) != -1) {
                    encoded.write(buffer, 0, read);
                }
                inputStream = new ByteArrayInputStream(Base64.decode(encoded.toByteArray(), Base64.DEFAULT));
            }
            PlayerResponse playerResponse;

            if (clientType.usePlayerEndpoint) {
                playerResponse = PlayerResponse.parseFrom(inputStream);
                VisitorIdRequester.updateVisitorIdIfNeed(clientType, signedIn,
                        playerResponse.getResponseContext().getVisitorData());
            } else {
                ReelItemWatchResponse reelItemWatchResponse = ReelItemWatchResponse.parseFrom(inputStream);
                VisitorIdRequester.updateVisitorIdIfNeed(clientType, signedIn,
                        reelItemWatchResponse.getResponseContext().getVisitorData());
                playerResponse = reelItemWatchResponse.getPlayerResponse();
            }
            PlayabilityStatus playabilityStatus = playerResponse.getPlayabilityStatus();

            String status = playabilityStatus.getStatus().name();
            if (!"OK".equals(status)) {
                if (!signedIn && playabilityStatus.getStatus() == Status.LOGIN_REQUIRED) {
                    signedOutLoginRequiredOnThread.set(true);
                }
                handleDebugToast("Debug: Ignoring unplayable video (%s)", clientType, videoId);
                String reason = playabilityStatus.getReason();
                if (Utils.isNotEmpty(reason)) {
                    Logger.printDebug(() -> String.format(
                            "Debug: Ignoring unplayable video (%s), reason: %s", clientType, reason));
                }

                return null;
            }

            PlayerResponse.Builder responseBuilder = playerResponse.toBuilder();
            if (!playerResponse.hasStreamingData()) {
                handleDebugToast("Debug: Ignoring empty streaming data (%s)", clientType, videoId);
                return null;
            }

            // Android Studio only supports the HLS protocol for live streams.
            // HLS protocol can theoretically be played with ExoPlayer,
            // but the related code has not yet been implemented.
            // If DASH protocol is not available, the client will be skipped.
            StreamingData streamingData = playerResponse.getStreamingData();
            if (streamingData.getAdaptiveFormatsCount() == 0) {
                handleDebugToast("Debug: Ignoring empty adaptiveFormat (%s)", clientType, videoId);
                return null;
            }

            // The manifestless live streams of the TV SABR clients play at the live edge, but a seek in the DVR window
            // (back from the live edge, or back to it) often fails: the app player cannot parse the media at the
            // new position (fmt.unparseable, a null pointer in its fMP4 extractor) and the playback stops with an error.
            // The player config is not the cause, the seek also fails with the whole player config of the app.
            // These clients are fetched again with TV DASH for live streams and premieres.
            //
            // TODO: Find what the app player is missing to parse the SABR media of a seek in a live stream.
            if ((clientType == ClientType.TV_SABR || clientType == ClientType.TV_SABR_WII_U)
                    && Utils.containsAny(streamingData.getServerAbrStreamingUrl(), "yt_live_broadcast", "yt_premiere_broadcast")) {
                Logger.printDebug(() -> "Live stream detected, fallback to TV dash");
                fallbackWithTVDashOnThread.set(true);
                return null;
            }

            // Every response of visionOS has an attestation challenge, which the app answers on the device
            // and the spoofed client cannot. The server puts some visitor ids in an A/B test whose streams
            // need the answer, and playback can then stop after about a minute. The urls of their streams
            // have 'pcm2=yes', which is signed and cannot be changed, so another visitor id is used instead.
            if (clientType.clientName.equals(ClientType.VISIONOS_1_02.clientName)) {
                for (Format format : streamingData.getAdaptiveFormatsList()) {
                    if ("yes".equals(Uri.parse(format.getUrl()).getQueryParameter("pcm2"))) {
                        Logger.printDebug(() -> "Visitor id is in the attestation A/B test: " + clientType
                                + ", videoId: " + videoId);
                        VisitorIdRequester.discardVisitorId(clientType, signedIn);
                        newVisitorIdOnThread.set(true);
                        return null;
                    }
                }
            }

            if (clientType.requireJS) {
                String poToken = clientType.requirePoToken
                        ? PoTokenManager.getStreamingPoToken(videoId, visitorIdOnThread.get())
                        : "";

                StreamingData.Builder deobfuscatedStreamingDataBuilder =
                        JavaScriptManager.getDeobfuscatedStreamingData(streamingData, poToken, clientType.requireSABR);
                if (deobfuscatedStreamingDataBuilder == null) {
                    handleDebugToast("Debug: Ignoring obfuscated streamingData (%s)", clientType, videoId);
                    return null;
                }
                responseBuilder.setStreamingData(deobfuscatedStreamingDataBuilder);
            }

            if (clientType.isWebClient()) {
                // The media requests use the streaming session that the website made for the video,
                // so the PoToken of the session is made by the website itself.
                WebsiteSession.Session siteSession = WebsiteSession.fetch(videoId, clientType);
                if (siteSession == null) {
                    Logger.printDebug(() -> "Skipping client since the website gave no streaming session: "
                            + clientType + ", videoId: " + videoId);
                    return null;
                }
                responseBuilder.setStreamingData(responseBuilder.getStreamingData().toBuilder()
                        .setServerAbrStreamingUrl(siteSession.serverAbrStreamingUrl));
                WebsiteStream.onStreams(videoId, clientType, siteSession);
            }

            byte[] streamingDataBuffer = responseBuilder.build().toByteArray();
            byte[] playerConfigBuffer = null;
            boolean hasAndroidMedia = false;

            if (clientType.requireSABR && playerResponse.hasPlayerConfig()) {
                PlayerConfig.Builder playerConfigBuilder = playerResponse.getPlayerConfig().toBuilder();

                // Newer client versions, such as the Android VR version of ANDROID_VR_EXPERIMENTAL,
                // turn on how the player handles ads the server inserts into the SABR stream.
                // Some videos can then load again in a loop and never start, so the config is removed,
                // as the client versions without it do not send it.
                // See: https://github.com/MorpheApp/morphe-patches/issues/4791.
                playerConfigBuilder.clearDaiConfig();

                // If 'androidMedialibConfig' exists in the response, all playerConfigs are compatible.
                // Override all playerConfigs.
                hasAndroidMedia = playerConfigBuilder.hasAndroidMedialibConfig();

                if (hasAndroidMedia) {
                    // In some clients, 'playerGestureConfig' is missing from the response.
                    // Add 'playerGestureConfig' using proto builder.
                    PlayerGestureConfig.Builder playerGestureConfigBuilder = playerConfigBuilder.getPlayerGestureConfig().toBuilder();
                    playerGestureConfigBuilder.setDownAndOutPortraitAllowed(true);
                    playerGestureConfigBuilder.setDownAndOutLandscapeAllowed(true);
                    playerConfigBuilder.setPlayerGestureConfig(playerGestureConfigBuilder);
                    // How the video is played inline is added when the config is given to the player,
                    // so the same fetch can be used by an inline player and by the full player.
                }

                playerConfigBuffer = playerConfigBuilder.build().toByteArray();
            }

            return new StreamData(streamingDataBuffer, playerConfigBuffer, hasAndroidMedia, clientType, signedIn);
        } catch (IOException | IllegalArgumentException ex) {
            // IllegalArgumentException: a response that is not valid base64.
            Logger.printException(() -> "Failed to write player response for video stream", ex);
            return null;
        }
    }

    /**
     * The player config of the client replaces the whole player config of the app.
     * It does not tell how the video is played inline, such as a muted preview in the feed,
     * and it buffers as the player of the client app does, which can start a video later
     * (such as after 2.5 seconds of media, instead of 1.6 seconds with the app player config).
     * <p>
     * The quality menu belongs to the app, so the app player config also tells if the quality selected
     * in the quality menu is used only for the video it was selected for. Without it, the quality selected
     * is also used for the next videos.
     * <p>
     * The app player plays the streams of every client, so this is done for the clients that are not
     * Android clients too, such as the TV and web clients, for the parts of the config they have.
     *
     * @return The player config with how the app player config plays the video inline, buffers it,
     *         and uses the quality selected in the quality menu.
     */
    public static byte[] addAppPlayerConfig(byte[] playerConfig, byte[] appPlayerConfig) {
        try {
            PlayerConfig appConfig = PlayerConfig.parseFrom(appPlayerConfig);
            PlayerConfig.Builder builder = PlayerConfig.parseFrom(playerConfig).toBuilder();

            if (appConfig.hasStickyQualitySelectionConfig()) {
                builder.setStickyQualitySelectionConfig(appConfig.getStickyQualitySelectionConfig());
            } else {
                builder.clearStickyQualitySelectionConfig();
            }

            if (appConfig.getAudioConfig().getMuteOnStart()) {
                builder.setAudioConfig(builder.getAudioConfig().toBuilder().setMuteOnStart(true));
            }
            if (appConfig.hasInlinePlaybackConfig()) {
                builder.setInlinePlaybackConfig(appConfig.getInlinePlaybackConfig());
            }

            // Only the buffering fields are copied, the other fields of the client config are kept.
            if (builder.hasExoPlayerConfig()) {
                ExoPlayerConfig appExoConfig = appConfig.getExoPlayerConfig();
                ExoPlayerConfig.Builder exoConfig = builder.getExoPlayerConfig().toBuilder();
                if (appExoConfig.hasLowWatermarkMs()) {
                    exoConfig.setLowWatermarkMs(appExoConfig.getLowWatermarkMs());
                }
                if (appExoConfig.hasHighWatermarkMs()) {
                    exoConfig.setHighWatermarkMs(appExoConfig.getHighWatermarkMs());
                }
                if (appExoConfig.hasMinDurationForPlaybackStartMs()) {
                    exoConfig.setMinDurationForPlaybackStartMs(appExoConfig.getMinDurationForPlaybackStartMs());
                }
                if (appExoConfig.hasMinDurationForPlaybackRestartMs()) {
                    exoConfig.setMinDurationForPlaybackRestartMs(appExoConfig.getMinDurationForPlaybackRestartMs());
                }
                if (appExoConfig.hasUsePredictedBuffer()) {
                    exoConfig.setUsePredictedBuffer(appExoConfig.getUsePredictedBuffer());
                }
                if (appExoConfig.hasMaxReadAheadMediaTimeMs()) {
                    exoConfig.setMaxReadAheadMediaTimeMs(appExoConfig.getMaxReadAheadMediaTimeMs());
                }
                if (appExoConfig.hasUseMediaTimeCappedLoadControl()) {
                    exoConfig.setUseMediaTimeCappedLoadControl(appExoConfig.getUseMediaTimeCappedLoadControl());
                }
                builder.setExoPlayerConfig(exoConfig);
            } else if (appConfig.hasExoPlayerConfig()) {
                // The configs of the TV and web clients have no ExoPlayer config, so the app player buffers
                // without one, and the playback of some videos restarts again and again, such as a Short
                // in the regular player with a forced video quality. The config of the app is used whole.
                builder.setExoPlayerConfig(appConfig.getExoPlayerConfig());
            }

            if (builder.hasAndroidMedialibConfig()) {
                AndroidMedialibConfig appMedialibConfig = appConfig.getAndroidMedialibConfig();
                AndroidMedialibConfig.Builder medialibConfig = builder.getAndroidMedialibConfig().toBuilder();
                if (appMedialibConfig.hasEnablePrerollPrebuffer()) {
                    medialibConfig.setEnablePrerollPrebuffer(appMedialibConfig.getEnablePrerollPrebuffer());
                }
                if (appMedialibConfig.hasPrebufferOptimizeForViewportSize()) {
                    medialibConfig.setPrebufferOptimizeForViewportSize(appMedialibConfig.getPrebufferOptimizeForViewportSize());
                }
                builder.setAndroidMedialibConfig(medialibConfig);
            }

            // The media uStreamer request config of the client is kept, it belongs to the streams of the client.
            if (builder.hasMediaCommonConfig()) {
                MediaCommonConfig appMediaConfig = appConfig.getMediaCommonConfig();
                MediaCommonConfig.Builder mediaConfig = builder.getMediaCommonConfig().toBuilder();
                if (appMediaConfig.hasDynamicReadaheadConfig()) {
                    mediaConfig.setDynamicReadaheadConfig(appMediaConfig.getDynamicReadaheadConfig());
                }
                if (appMediaConfig.hasServerPlaybackStartConfig()) {
                    mediaConfig.setServerPlaybackStartConfig(appMediaConfig.getServerPlaybackStartConfig());
                }
                if (appMediaConfig.getMediaCacheConfig().hasCacheLoadPolicy()) {
                    mediaConfig.setMediaCacheConfig(mediaConfig.getMediaCacheConfig().toBuilder()
                            .setCacheLoadPolicy(appMediaConfig.getMediaCacheConfig().getCacheLoadPolicy()));
                }
                builder.setMediaCommonConfig(mediaConfig);
            }

            // When the next video is prefetched, which waits for the current video to be buffered.
            if (appConfig.hasTaskCoordinatorConfig()) {
                builder.setTaskCoordinatorConfig(appConfig.getTaskCoordinatorConfig());
            }

            return builder.build().toByteArray();
        } catch (InvalidProtocolBufferException ex) {
            Logger.printException(() -> "addAppPlayerConfig failure", ex);
            return playerConfig;
        }
    }

    private static boolean skipClient(ClientType client) {
        if (SpoofVideoStreamsPatch.clientRequiresWebView(client)
                && !JavaScriptEngineSupport.supportsJavaScriptEngine()) {
            Logger.printDebug(() -> "JavaScript engine not available. Skipping client: " + client.name());
            return true;
        }
        return false;
    }

    private static StreamData fetch(String videoId, Map<String, String> playerHeaders,
                                    boolean includeVideoDetails, ClientType[] clientOrder, boolean isDownload) {
        if (!Utils.isNetworkConnected()) {
            Logger.printDebug(() -> "Network not connected, skipping stream fetch for: " + videoId);
            return null;
        }

        final boolean debugEnabled = Logger.isDebugEnabled();
        final long fetchStartTime = System.currentTimeMillis();
        String authorization = playerHeaders.get(AUTHORIZATION_HEADER);
        // First client whose signed out request was asked to sign in, or null if there is none.
        ClientType signedOutLoginRequiredClient = null;
        // Visitor id of the request of that client.
        String signedOutLoginRequiredVisitorId = null;

        // Retry with different client if empty response body is received.
        int i = 0;
        for (ClientType clientType : clientOrder) {
            if (skipClient(clientType)) {
                continue;
            }

            // Show an error if the last client type fails, or if debug is enabled then show for all attempts.
            // A download reports its own failure, so it never adds a toast of its own here.
            final boolean showErrorToast = ((++i == clientOrder.length) || debugEnabled) && !isDownload;

            if (clientType.requireJS) {
                JavaScriptManager.warmUpInBackground();
            }
            if (clientType.isWebClient()) {
                // The website makes the streaming session while the player request is made.
                WebsiteSession.start(videoId, clientType);
            }

            HttpURLConnection connection =
                    send(clientType, videoId, authorization, showErrorToast, includeVideoDetails);
            fallbackWithTVDashOnThread.set(false);
            newVisitorIdOnThread.set(false);
            signedOutLoginRequiredOnThread.set(false);
            StreamData streamingData = buildPlayerResponseBuffer(clientType, connection, videoId);

            for (int attempt = 1; attempt < VISITOR_ID_ATTEMPTS && Boolean.TRUE.equals(newVisitorIdOnThread.get()); attempt++) {
                newVisitorIdOnThread.set(false);
                streamingData = buildPlayerResponseBuffer(clientType,
                        send(clientType, videoId, authorization, showErrorToast, includeVideoDetails), videoId);
            }
            newVisitorIdOnThread.set(false);

            if ((clientType == ClientType.TV_SABR || clientType == ClientType.TV_SABR_WII_U)
                    && Boolean.TRUE.equals(fallbackWithTVDashOnThread.get())) {
                fallbackWithTVDashOnThread.set(false);
                clientType = ClientType.TV_DASH;
                HttpURLConnection fallBackConnection =
                        send(clientType, videoId, authorization, showErrorToast, includeVideoDetails);
                streamingData = buildPlayerResponseBuffer(clientType, fallBackConnection, videoId);
            }

            final ClientType resultClientType = clientType;
            final boolean hasStreams = streamingData != null;
            Logger.printVerbose(() -> videoId + ": " + (hasStreams
                    ? "streams from " + resultClientType + " after " + (System.currentTimeMillis() - fetchStartTime) + "ms"
                    : resultClientType + " gave no playable streams") + (isDownload ? " (download)" : ""));

            if (streamingData == null) {
                if (signedOutLoginRequiredClient == null && Boolean.TRUE.equals(signedOutLoginRequiredOnThread.get())) {
                    signedOutLoginRequiredClient = clientType;
                    signedOutLoginRequiredVisitorId = visitorIdOnThread.get();
                }
            } else if (signedOutLoginRequiredClient != null && !streamingData.signedIn()) {
                // The server asks a signed out request to sign in for a video that needs it, such as an age
                // restricted video, and to confirm it is not a bot. The video does not need it,
                // because this client plays it signed out, so the visitor id of the first client
                // was asked to confirm it is not a bot.
                VisitorIdRequester.discardBotCheckedVisitorId(signedOutLoginRequiredClient,
                        signedOutLoginRequiredVisitorId);
            }

            if (streamingData != null) {
                // Stats for nerds and the SABR choice describe what is playing,
                // so the client is set when the streams are given to the player, and not here.
                if (!isDownload) {
                    // The first attempt is with the default client.
                    PreferredClientCheck.onStreamsFetched(videoId, i == 1, clientType);
                }

                if (clientType.requireJS) {
                    Logger.printDebug(() -> "End of fetch for JavaScript required client" +
                            ", video: " + videoId +
                            ", hash: " + JavaScriptManager.getJavaScriptHash() +
                            ", variant: " + JavaScriptManager.getJavaScriptVariant() +
                            ", useQuackJs: " + JavaScriptManager.isUseQuackJs() +
                            ", took: " + (System.currentTimeMillis() - fetchStartTime) + "ms");
                }

                return streamingData;
            }
        }

        // Every client failed, and the server asked a signed out request to sign in.
        // If it asked the visitor id of the client to confirm it is not a bot, the client plays the video
        // with a new visitor id. A video that needs a sign in, such as an age restricted video, still fails.
        if (signedOutLoginRequiredClient != null
                && VisitorIdRequester.discardBotCheckedVisitorId(signedOutLoginRequiredClient,
                signedOutLoginRequiredVisitorId)) {
            final ClientType clientType = signedOutLoginRequiredClient;
            Logger.printDebug(() -> "Fetching again with a new visitor id: " + clientType + ", videoId: " + videoId);
            fallbackWithTVDashOnThread.set(false);
            newVisitorIdOnThread.set(false);
            StreamData streamingData = buildPlayerResponseBuffer(clientType,
                    send(clientType, videoId, authorization, debugEnabled && !isDownload, includeVideoDetails),
                    videoId);
            fallbackWithTVDashOnThread.set(false);
            newVisitorIdOnThread.set(false);
            if (streamingData != null) {
                if (!isDownload) {
                    PreferredClientCheck.onStreamsFetched(videoId, false, clientType);
                }
                return streamingData;
            }
        }

        if (isDownload) {
            Logger.printDebug(() -> "No client could resolve the download: " + videoId);
            return null;
        }

        if (!Utils.isNetworkConnected()) {
            return null;
        }

        handleConnectionError(str("morphe_spoof_video_streams_no_clients_toast"), null, true);

        // The preferred client is not in the client order if it is skipped.
        ClientType preferredClient = SpoofVideoStreamsPatch.getPreferredClient();
        if (!preferredClient.supportsOAuth2 && !SharedYouTubeSettings.OAUTH2_REFRESH_TOKEN.get().isBlank()) {
            handleConnectionError(str("morphe_spoof_video_streams_no_clients_suggest_vr_toast"), null, true);
        }

        return null;
    }

    @Nullable
    public StreamData getStream() {
        try {
            // This hook is always called off the main thread,
            // but this can later be called for the same video ID from the main thread.
            // This is not a concern, since the fetch will always be finished
            // and never block the main thread.
            // But if debugging, then still verify this is the situation.
            Logger.printExceptionIfDebug(() -> !future.isDone() && Utils.isCurrentlyOnMainThread()
                    ? "Debug: Blocking main thread"
                    : null);
            return future.get(MAX_MILLISECONDS_TO_WAIT_FOR_FETCH, TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            Logger.printInfo(() -> "getStream timed out", ex);
            future.cancel(true);
        } catch (CancellationException ex) {
            Logger.printInfo(() -> "getStream was previously cancelled");
        } catch (InterruptedException ex) {
            Logger.printException(() -> "getStream interrupted", ex);
            future.cancel(true);
            Thread.currentThread().interrupt(); // Restore interrupt status flag.
        } catch (ExecutionException ex) {
            Logger.printException(() -> "getStream failure", ex);
        }

        return null;
    }

    @NonNull
    @Override
    public String toString() {
        return "StreamingDataRequest{" + "videoId='" + videoId + '\'' + '}';
    }
}
