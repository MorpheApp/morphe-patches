/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3384
 * https://github.com/MorpheApp/morphe-patches/pull/3447
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.originaltitles;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.LithoRelayoutPatch;
import app.morphe.extension.shared.requests.NetworkReconnect;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.requests.UrlEncoding;
import app.morphe.extension.youtube.patches.dearrow.DeArrowBrandingRequest;
import app.morphe.extension.youtube.patches.dearrow.DeArrowBrandingRequest.DeArrowTitle;
import app.morphe.extension.youtube.patches.dearrow.DeArrowPatch;
import app.morphe.extension.youtube.patches.dearrow.DeArrowPatch.DeArrowTitlesAvailability;
import app.morphe.extension.youtube.patches.dearrow.DeArrowTitleIcon;
import app.morphe.extension.youtube.patches.dearrow.TitleCleanup;
import app.morphe.extension.youtube.patches.utils.FeedVideoCardsPatch;
import app.morphe.extension.youtube.patches.utils.requests.ChannelIdRoutes;

/**
 * Fetches the titles that replace the titles shown by YouTube.
 * <p>
 * Original titles are fetched from the public oEmbed endpoint, which always returns the title
 * as set by the uploader. Titles that oEmbed does not return, such as the titles of the videos
 * whose embedding is disabled, are fetched from the player endpoint without an account.
 * DeArrow titles are fetched with {@link DeArrowBrandingRequest}, and if DeArrow has no title
 * then the original title is used if original titles are restored.
 * Casual mode of DeArrow also needs the original title, to check if the casual votes are for
 * the current original title.
 * <p>
 * DeArrow titles can be used only for some navigations, such as only for the search results,
 * so the title that replaces the title is chosen when the title is shown.
 * <p>
 * Titles that are not DeArrow titles can be cleaned up with {@link TitleCleanup}: the original title
 * if original titles are restored, or else the title shown by YouTube where DeArrow titles are used.
 */
@SuppressWarnings("unused")
final class OriginalTitleRequest {

    private static final int CONNECTION_TIMEOUT_MILLISECONDS = 5000;

    /**
     * Time before an original title that failed to fetch because of network errors is fetched again.
     * The title is shown as loading meanwhile, so the time is short.
     */
    private static final long FAILED_FETCH_RETRY_MILLISECONDS = 5000;

    /**
     * Time before a DeArrow title that failed to fetch is fetched again. The title fetched before
     * or the original title is shown meanwhile, so the DeArrow server is not requested again at once.
     */
    private static final long DEARROW_FAILED_FETCH_RETRY_MILLISECONDS = 10_000;

    /**
     * Maximum number of times a DeArrow title that failed to fetch is fetched again
     * without waiting for the title to be loaded again, such as by scrolling.
     */
    private static final int MAX_DEARROW_RETRIES = 3;

    /**
     * Maximum number of times an original title that failed to fetch because of network errors or temporary
     * errors of the server is fetched again while the title is shown as loading. After that, the translated
     * title is shown, so a failing network does not keep loading, and the title is fetched again less often.
     */
    private static final int MAX_FAILED_FETCH_RETRIES = 5;

    /**
     * Time before an original title is fetched again after the maximum number of retries.
     * The translated title is shown meanwhile.
     */
    private static final long FAILED_TITLE_RETRY_MILLISECONDS = 30_000;

    /**
     * Titles that can replace the title of a video.
     *
     * @param videoId       The video of the titles.
     * @param deArrowTitle  The DeArrow title, or null if the video has no DeArrow title,
     *                      DeArrow titles are not used, or it failed to fetch.
     * @param originalTitle The original title, or null if original titles are not restored,
     *                      the video has no available title such as a private video,
     *                      the DeArrow title is used for all navigations, or it failed to fetch.
     */
    record Titles(String videoId, @Nullable String deArrowTitle, @Nullable String originalTitle) {
        /**
         * Can be called on any thread.
         *
         * @param shownTitle The title shown by YouTube, or null if not known.
         * @return The title that replaces the title of the video for the current navigation,
         *         or null if the title is not replaced.
         */
        @Nullable
        String replacement(@Nullable String shownTitle) {
            return replacement(shownTitle, DeArrowPatch.useDeArrowTitlesForCurrentNavigation());
        }

        /**
         * DeArrow titles are never cleaned up. Other titles are cleaned up if enabled: the original title
         * if original titles are restored, or else the shown title if DeArrow titles are used.
         *
         * @param shownTitle The title shown by YouTube, or null if not known.
         * @param useDeArrow If the DeArrow title is used if the video has one.
         * @return The title that replaces the title of the video, or null if the title is not replaced.
         */
        @Nullable
        String replacement(@Nullable String shownTitle, boolean useDeArrow) {
            if (useDeArrow && deArrowTitle != null) {
                return deArrowTitle;
            }
            if (!RestoreOriginalTitlesPatch.CLEAN_UP_TITLES) {
                return originalTitle;
            }
            if (originalTitle != null) {
                return cleanUpTitle(videoId, originalTitle);
            }
            // The title can be the same as the shown title, which is then not replaced.
            return useDeArrow && shownTitle != null ? cleanUpTitle(videoId, shownTitle.trim()) : null;
        }
    }

    /**
     * Title -> cleaned up title.
     */
    private static final Map<String, String> cleanedTitles =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(1000));

    /**
     * Video id -> titles.
     */
    private static final Map<String, CompletableFuture<Titles>> cache =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(1000));

    /**
     * Original title and name of the channel of a video, as returned by the oEmbed endpoint,
     * or by the player endpoint if oEmbed does not return the title.
     */
    record OriginalVideo(String title, String channelName) {
    }

    /**
     * Video id -> original title and channel name, of the original titles that were fetched.
     * The title that replaces the title of the video can be a DeArrow title instead.
     */
    private static final Map<String, OriginalVideo> originalVideos =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(1000));

    /**
     * Video id -> time when the title that failed to fetch can be fetched again.
     */
    private static final Map<String, Long> retryTimes =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(1000));

    /**
     * Video id -> number of times the original title failed to fetch in a row
     * because of network errors or temporary errors of the server.
     */
    private static final Map<String, Integer> failedFetchCounts =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(1000));

    /**
     * Video id -> number of times the DeArrow title failed to fetch in a row.
     */
    private static final Map<String, Integer> deArrowFailedCounts =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(1000));

    static CompletableFuture<Titles> fetch(String videoId) {
        synchronized (cache) {
            CompletableFuture<Titles> future = cache.get(videoId);
            Long retryTime = retryTimes.get(videoId);
            if (future == null || (retryTime != null && System.currentTimeMillis() >= retryTime)) {
                retryTimes.remove(videoId);
                Titles fetchedTitles = future != null && future.isDone() && !future.isCompletedExceptionally()
                        ? future.getNow(null)
                        : null;
                // Only the DeArrow title failed to fetch if the original title did not fail,
                // and was fetched or is not restored. The DeArrow title is fetched again, and the titles
                // fetched before are kept meanwhile, so the title is not shown as loading again
                // and the original title is not fetched again.
                if (fetchedTitles != null && !failedFetchCounts.containsKey(videoId)
                        && (!RestoreOriginalTitlesPatch.RESTORE_ORIGINAL || fetchedTitles.originalTitle() != null)) {
                    CompletableFuture<Titles> fetchedFuture = future;
                    Utils.runOnBackgroundThread(() -> {
                        try {
                            DeArrowTitle deArrow = DeArrowBrandingRequest.fetchTitle(videoId);
                            String originalTitle = fetchedTitles.originalTitle();
                            if (originalTitle == null && deArrow.needsOriginalTitle()) {
                                originalTitle = fetchOriginalTitle(videoId);
                            }
                            Titles titles = new Titles(videoId, deArrow.titleFor(videoId, originalTitle),
                                    fetchedTitles.originalTitle());
                            FeedVideoCardsPatch.addVideoText(videoId, titles.deArrowTitle());
                            // Not replaced if the titles were fetched again meanwhile.
                            cache.replace(videoId, fetchedFuture, CompletableFuture.completedFuture(titles));
                            deArrowFailedCounts.remove(videoId);
                            LithoRelayoutPatch.relayoutOutdatedTexts();
                        } catch (DeArrowBrandingRequest.DeArrowException ex) {
                            // The titles fetched before are used meanwhile.
                            deArrowTitleFailed(videoId);
                        }
                    });
                    return future;
                }
                future = CompletableFuture.supplyAsync(() -> {
                    String deArrowTitle = null;
                    String originalTitle = null;
                    boolean originalFetched = false;
                    boolean deArrowFailed = false;
                    if (RestoreOriginalTitlesPatch.USE_DEARROW) {
                        // Fetched at the same time if it's always needed, so the title is loading for less time.
                        CompletableFuture<String> originalRequest = RestoreOriginalTitlesPatch.RESTORE_ORIGINAL
                                && !DeArrowTitlesAvailability.usingDeArrowTitlesEverywhere()
                                ? CompletableFuture.supplyAsync(() -> fetchOriginalTitle(videoId), Utils::runOnBackgroundThread)
                                : null;
                        DeArrowTitle deArrow = null;
                        try {
                            deArrow = DeArrowBrandingRequest.fetchTitle(videoId);
                            deArrowFailedCounts.remove(videoId);
                        } catch (DeArrowBrandingRequest.DeArrowException ex) {
                            deArrowFailed = true;
                        }
                        if (originalRequest != null || (deArrow != null && deArrow.needsOriginalTitle())) {
                            originalTitle = originalRequest != null ? originalRequest.join() : fetchOriginalTitle(videoId);
                            originalFetched = true;
                        }
                        if (deArrow != null) {
                            deArrowTitle = deArrow.titleFor(videoId, originalTitle);
                        }
                    }
                    // The original title is not needed if the DeArrow title is used for all navigations.
                    final boolean fetchOriginal = RestoreOriginalTitlesPatch.RESTORE_ORIGINAL
                            && (deArrowTitle == null || !DeArrowTitlesAvailability.usingDeArrowTitlesEverywhere());
                    if (fetchOriginal && !originalFetched) {
                        originalTitle = fetchOriginalTitle(videoId);
                    }
                    // Both titles are fetched again if the original title also failed, after its own retry time.
                    if (deArrowFailed && !failedFetchCounts.containsKey(videoId)) {
                        deArrowTitleFailed(videoId);
                    }
                    if (!RestoreOriginalTitlesPatch.USE_DEARROW) {
                        // So it's known if the DeArrow icon is shown for the thumbnail when the title is shown.
                        // The DeArrow thumbnail is fetched with the DeArrow title otherwise.
                        DeArrowTitleIcon.fetchThumbnailIfNeeded(videoId);
                    }
                    return new Titles(videoId, deArrowTitle, fetchOriginal ? originalTitle : null);
                }, Utils::runOnBackgroundThread);
                // The cards of the video show the title that replaces its title,
                // which the elements of the video do not include.
                future.thenAccept(titles -> {
                    FeedVideoCardsPatch.addVideoText(videoId, titles.deArrowTitle());
                    FeedVideoCardsPatch.addVideoText(videoId, titles.originalTitle());
                });
                cache.put(videoId, future);
            }
            return future;
        }
    }

    /**
     * Fetches the titles of the video again, including its DeArrow branding, such as after a vote on its titles.
     */
    static CompletableFuture<Titles> fetchAgain(String videoId) {
        synchronized (cache) {
            DeArrowBrandingRequest.removeFromCache(videoId);
            cache.remove(videoId);
            retryTimes.remove(videoId);
            failedFetchCounts.remove(videoId);
            deArrowFailedCounts.remove(videoId);
            return fetch(videoId);
        }
    }

    /**
     * Does not start fetching the titles.
     *
     * @return The titles of the video, or null if not fetched.
     */
    @Nullable
    static Titles getIfFetched(String videoId) {
        CompletableFuture<Titles> future = cache.get(videoId);
        return future != null && future.isDone() && !future.isCompletedExceptionally()
                ? future.getNow(null)
                : null;
    }

    /**
     * Starts fetching the title if needed, and does not wait for it.
     *
     * @param shownTitle The title shown by YouTube, or null if not known.
     * @return The title that replaces the title of the video for the current navigation,
     *         or null if not yet available or the title is not replaced.
     */
    @Nullable
    static String getIfAvailable(String videoId, @Nullable String shownTitle) {
        Titles titles = fetch(videoId).getNow(null);
        return titles == null ? null : titles.replacement(shownTitle);
    }

    /**
     * The cards of the video show the cleaned up title, which the elements of the video do not include.
     *
     * @return The cleaned up title, or the same title if nothing is cleaned up.
     */
    private static String cleanUpTitle(String videoId, String title) {
        String cleanedTitle = cleanedTitles.get(title);
        if (cleanedTitle == null) {
            cleanedTitle = TitleCleanup.cleanUpTitle(title);
            cleanedTitles.put(title, cleanedTitle);
            if (!cleanedTitle.equals(title)) {
                FeedVideoCardsPatch.addVideoText(videoId, cleanedTitle);
            }
        }
        return cleanedTitle;
    }

    /**
     * Does not start fetching the title.
     *
     * @return The original title and the name of the channel of the video,
     *         or null if the original title was not fetched.
     */
    @Nullable
    static OriginalVideo getOriginalIfFetched(String videoId) {
        return originalVideos.get(videoId);
    }

    /**
     * Fetches the original title if it was not fetched before, such as when original titles are not restored.
     *
     * @return The original title, or null if the video has no available title, or it failed to fetch.
     */
    static CompletableFuture<String> fetchOriginalTitleIfNeeded(String videoId) {
        OriginalVideo original = originalVideos.get(videoId);
        if (original != null) {
            return CompletableFuture.completedFuture(original.title());
        }
        return CompletableFuture.supplyAsync(() -> fetchOriginalTitle(videoId), Utils::runOnBackgroundThread);
    }

    /**
     * @return If the title is not yet fetched, or the original title failed to fetch and is fetched again
     *         until the maximum number of retries, so the title is shown as loading meanwhile.
     */
    static boolean isPending(String videoId) {
        CompletableFuture<Titles> future = cache.get(videoId);
        if (future == null || !future.isDone()) {
            return true;
        }
        Integer failures = failedFetchCounts.get(videoId);
        Long retryTime = retryTimes.get(videoId);
        return failures != null && failures <= MAX_FAILED_FETCH_RETRIES
                && retryTime != null && System.currentTimeMillis() < retryTime;
    }

    /**
     * @return If the last request of the original title failed, so it can be fetched again later.
     */
    static boolean isFailed(String videoId) {
        return failedFetchCounts.containsKey(videoId);
    }

    /**
     * @return If the last request of the DeArrow title failed, so the original title is shown until it's fetched again.
     */
    static boolean isDeArrowFailed(String videoId) {
        return deArrowFailedCounts.containsKey(videoId);
    }

    /**
     * The DeArrow title is fetched again after the retry time, and the other title is used meanwhile.
     */
    private static void deArrowTitleFailed(String videoId) {
        retryTimes.put(videoId, System.currentTimeMillis() + DEARROW_FAILED_FETCH_RETRY_MILLISECONDS);
        NetworkReconnect.runWhenOnline(RestoreOriginalTitlesPatch.RETRY_FAILED_TITLES);
        if (deArrowFailedCounts.merge(videoId, 1, Integer::sum) <= MAX_DEARROW_RETRIES) {
            Utils.runOnMainThreadDelayed(() -> fetch(videoId), DEARROW_FAILED_FETCH_RETRY_MILLISECONDS);
        }
    }

    /**
     * Makes the titles that failed to fetch fetchable again now, such as when the device is online again.
     */
    static void retryFailedTitlesNow() {
        final long now = System.currentTimeMillis();
        retryTimes.replaceAll((videoId, retryTime) -> Math.min(retryTime, now));
    }

    /**
     * @return Time until the title that failed to fetch can be fetched again, or 0 if it can be fetched.
     */
    static long retryRemainingMilliseconds(String videoId) {
        Long retryTime = retryTimes.get(videoId);
        return retryTime == null ? 0 : Math.max(0, retryTime - System.currentTimeMillis());
    }

    /**
     * The original title is fetched again after the requests to the server are no longer paused.
     * The texts are laid out again then, which fetches the title again only for the texts
     * that are still loaded, such as the elements that are not scrolled away.
     * While the requests are paused for longer than a retry, such as after too many requests,
     * or after the maximum number of retries, the title is not shown as loading for the whole time:
     * the translated title is shown, until the title is fetched again.
     */
    private static void originalTitleFailed(String videoId) {
        final long pause = RequestBackoff.pauseRemainingMilliseconds();
        final int failures = pause > FAILED_FETCH_RETRY_MILLISECONDS
                ? MAX_FAILED_FETCH_RETRIES + 1
                : failedFetchCounts.getOrDefault(videoId, 0) + 1;
        final long delay = Math.max(pause, failures > MAX_FAILED_FETCH_RETRIES
                ? FAILED_TITLE_RETRY_MILLISECONDS
                : FAILED_FETCH_RETRY_MILLISECONDS);
        failedFetchCounts.put(videoId, failures);
        retryTimes.put(videoId, System.currentTimeMillis() + delay);
        NetworkReconnect.runWhenOnline(RestoreOriginalTitlesPatch.RETRY_FAILED_TITLES);
        Utils.runOnMainThreadDelayed(LithoRelayoutPatch::relayoutOutdatedTexts, delay);
    }

    @Nullable
    private static String fetchOriginalTitle(String videoId) {
        try {
            String url = "https://www.youtube.com/oembed?format=json&url="
                    + UrlEncoding.encode("https://www.youtube.com/watch?v=" + videoId);

            HttpURLConnection connection = Requester.openConnection(url);
            connection.setConnectTimeout(CONNECTION_TIMEOUT_MILLISECONDS);
            connection.setReadTimeout(CONNECTION_TIMEOUT_MILLISECONDS);

            final int responseCode = connection.getResponseCode();
            if (responseCode == Requester.HTTP_STATUS_CODE_SUCCESS) {
                JSONObject json = Requester.parseJSONObject(connection);
                String title = json.optString("title");
                if (title.isEmpty()) {
                    failedFetchCounts.remove(videoId);
                    return null;
                }
                return originalTitleFetched(videoId, title, json.optString("author_name"));
            }
            Logger.printDebug(() -> "oEmbed request failed for: " + videoId + " code: " + responseCode);

            // oEmbed does not return the title of some videos,
            // such as the videos whose embedding is disabled by the uploader (code 401).
            String title = fetchPlayerTitle(videoId);
            if (title == null) {
                if (RequestBackoff.isTemporaryError(responseCode)) {
                    // The player endpoint can return no title while the server limits the requests.
                    RequestBackoff.onTemporaryError(connection, responseCode);
                    originalTitleFailed(videoId);
                } else {
                    // The video has no available title, so it's not fetched again.
                    failedFetchCounts.remove(videoId);
                }
            }
            return title;
        } catch (IOException | JSONException ex) {
            // The response is not JSON if it's of another server, such as the login page of a public network.
            Logger.printInfo(() -> "Could not fetch original title of: " + videoId, ex);
            originalTitleFailed(videoId);
        } catch (Exception ex) {
            Logger.printException(() -> "fetchOriginalTitle failure", ex);
            // Not fetched again.
            failedFetchCounts.remove(videoId);
        }
        return null;
    }

    /**
     * Fetches the original title from the player endpoint without an account,
     * which returns the title as set by the uploader, and not the translated title.
     *
     * @return The title, or null if the video has no available title.
     * @throws IOException If the title can be fetched again later, as the server limits the requests or is unavailable.
     */
    @Nullable
    private static String fetchPlayerTitle(String videoId) throws IOException, JSONException {
        if (RequestBackoff.isPaused()) {
            throw new IOException("Title requests are paused");
        }
        byte[] requestBody = ChannelIdRoutes.createBody(videoId);
        HttpURLConnection connection = ChannelIdRoutes.getConnection(ChannelIdRoutes.GET_TITLE);
        Requester.writeBody(connection, requestBody);

        final int responseCode = connection.getResponseCode();
        if (responseCode != Requester.HTTP_STATUS_CODE_SUCCESS) {
            if (RequestBackoff.isTemporaryApiError(responseCode)) {
                RequestBackoff.onTemporaryError(connection, responseCode);
                throw new IOException("Player title response code: " + responseCode);
            }
            Logger.printDebug(() -> "Player title request failed for: " + videoId + " code: " + responseCode);
            return null;
        }
        JSONObject videoDetails = Requester.parseJSONObject(connection).optJSONObject("videoDetails");
        String title = videoDetails == null ? "" : videoDetails.optString("title");
        if (title.isEmpty()) {
            Logger.printDebug(() -> "Player response has no title for: " + videoId);
            return null;
        }
        Logger.printDebug(() -> "Original title fetched from the player endpoint for: " + videoId);
        return originalTitleFetched(videoId, title, videoDetails.optString("author"));
    }

    private static String originalTitleFetched(String videoId, String title, String channelName) {
        failedFetchCounts.remove(videoId);
        RestoreOriginalTitlesPatch.logDamagedText("Original title of: " + videoId, null, title);
        originalVideos.put(videoId, new OriginalVideo(title, channelName.trim()));
        TitleLayouts.originalTitleFetched(videoId, title);
        return title;
    }
}
