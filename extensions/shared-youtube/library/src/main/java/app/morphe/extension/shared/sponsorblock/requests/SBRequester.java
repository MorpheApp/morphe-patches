/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2524
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.sponsorblock.requests;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.shared.requests.Requester.HTTP_STATUS_CODE_BAD_REQUEST;
import static app.morphe.extension.shared.requests.Requester.HTTP_STATUS_CODE_CONFLICT;
import static app.morphe.extension.shared.requests.Requester.HTTP_STATUS_CODE_FORBIDDEN;
import static app.morphe.extension.shared.requests.Requester.HTTP_STATUS_CODE_NOT_FOUND;
import static app.morphe.extension.shared.requests.Requester.HTTP_STATUS_CODE_SUCCESS;
import static app.morphe.extension.shared.requests.Requester.HTTP_STATUS_CODE_TOO_MANY_REQUESTS;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.requests.Route;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.FloatSetting;
import app.morphe.extension.shared.settings.LongSetting;
import app.morphe.extension.shared.sponsorblock.SegmentPlaybackController;
import app.morphe.extension.shared.sponsorblock.SponsorBlockApi;
import app.morphe.extension.shared.sponsorblock.SponsorBlockApi.SettingsAdapter;
import app.morphe.extension.shared.sponsorblock.SponsorBlockHelpers;
import app.morphe.extension.shared.sponsorblock.objects.SegmentCategory;
import app.morphe.extension.shared.sponsorblock.objects.SponsorChapter;
import app.morphe.extension.shared.sponsorblock.objects.SponsorSegment;
import app.morphe.extension.shared.sponsorblock.objects.SponsorSegment.SegmentVote;
import app.morphe.extension.shared.sponsorblock.objects.UserStats;

public class SBRequester {
    public enum SegmentSubmitAction {
        HIGHLIGHT("poi"),
        SKIP("skip");

        public final String type;

        SegmentSubmitAction(String type) {
            this.type = type;
        }
    }

    private static final String TIME_TEMPLATE = "%.3f";

    /**
     * TCP timeout.
     */
    private static final int TIMEOUT_TCP_DEFAULT_MILLISECONDS = 7000;

    /**
     * HTTP response timeout.
     */
    private static final int TIMEOUT_HTTP_DEFAULT_MILLISECONDS = 10000;

    @Nullable
    private static volatile UserStats lastFetchedStats;

    private SBRequester() {
    }

    private static SettingsAdapter settings() {
        return SponsorBlockApi.config().settings();
    }

    private static void handleConnectionError(String toastMessage, @Nullable Exception ex) {
        handleConnectionError(toastMessage, ex, false);
    }

    private static void handleConnectionError(String toastMessage, @Nullable Exception ex, boolean quiet) {
        if (!quiet && settings().toastOnConnectionError().get()) {
            Utils.showToastShort(toastMessage);
        }
        if (ex != null) {
            Logger.printInfo(() -> toastMessage, ex);
        }
    }

    public static SponsorSegment[] getSegments(String videoId) {
        return getSegments(videoId, null);
    }

    /**
     * @param chapters If not null, chapters of the video are also fetched and added to this list.
     */
    public static SponsorSegment[] getSegments(String videoId, @Nullable List<SponsorChapter> chapters) {
        SponsorSegment[] segments = fetchSegments(videoId, chapters, false);
        return segments == null ? new SponsorSegment[0] : segments;
    }

    /**
     * Same as {@link #getSegments}, but tells a video without segments from a failed fetch.
     *
     * @param quiet If connection errors are only logged, and not shown to the user.
     * @return Null if the segments could not be fetched.
     */
    @Nullable
    public static SponsorSegment[] fetchSegments(String videoId, @Nullable List<SponsorChapter> chapters, boolean quiet) {
        Utils.verifyOffMainThread();
        boolean fetched = false;
        List<SponsorSegment> segments = new ArrayList<>();
        try {
            HttpURLConnection connection = chapters == null
                    ? getConnectionFromRoute(SBRoutes.GET_SEGMENTS, videoId, SegmentCategory.sponsorBlockAPIFetchCategories)
                    : getConnectionFromRoute(SBRoutes.GET_SEGMENTS_AND_CHAPTERS, videoId, SegmentCategory.sponsorBlockAPIFetchCategoriesWithChapters);
            final int responseCode = connection.getResponseCode();

            if (responseCode == HTTP_STATUS_CODE_SUCCESS) {
                JSONArray responseArray = Requester.parseJSONArray(connection);
                fetched = true;
                FloatSetting minDurationSetting = settings().segmentMinDurationSeconds();
                final long minSegmentDuration = minDurationSetting == null
                        ? 0
                        : (long) (minDurationSetting.get() * 1000);
                for (int i = 0, length = responseArray.length(); i < length; i++) {
                    JSONObject obj = (JSONObject) responseArray.get(i);
                    JSONArray segment = obj.getJSONArray("segment");
                    final long start = (long) (segment.getDouble(0) * 1000);
                    final long end = (long) (segment.getDouble(1) * 1000);

                    String uuid = obj.getString("UUID");
                    final boolean locked = obj.getInt("locked") == 1;
                    final int votes = obj.getInt("votes");

                    String categoryKey = obj.getString("category");
                    if (categoryKey.equals(SponsorChapter.API_KEY)) {
                        if (chapters != null) {
                            chapters.add(new SponsorChapter(uuid, start, end,
                                    obj.getString("description"), locked, votes));
                        }
                        continue;
                    }

                    SegmentCategory category = SegmentCategory.byCategoryKey(categoryKey);
                    if (category == null) {
                        Logger.printException(() -> "Received unknown category: " + categoryKey); // should never happen
                    } else if ((end - start) >= minSegmentDuration || category == SegmentCategory.HIGHLIGHT) {
                        segments.add(new SponsorSegment(category, uuid, start, end, locked, votes));
                    }
                }
                Logger.printDebug(() -> {
                    StringBuilder builder = new StringBuilder("Downloaded segments:");
                    for (SponsorSegment segment : segments) {
                        builder.append('\n').append(segment);
                    }
                    if (chapters != null) {
                        for (SponsorChapter chapter : chapters) {
                            builder.append('\n').append(chapter);
                        }
                    }
                    return builder.toString();
                });
                runVipCheckInBackgroundIfNeeded();
            } else if (responseCode == HTTP_STATUS_CODE_NOT_FOUND) {
                // no segments are found.  a normal response
                fetched = true;
                Logger.printDebug(() -> "No segments found for video: " + videoId);
            } else {
                handleConnectionError(str("morphe_sb_sponsorblock_connection_failure_status", responseCode), null, quiet);
                connection.disconnect(); // something went wrong, might as well disconnect
            }
        } catch (SocketTimeoutException ex) {
            handleConnectionError(str("morphe_sb_sponsorblock_connection_failure_timeout"), ex, quiet);
        } catch (IOException ex) {
            handleConnectionError(str("morphe_sb_sponsorblock_connection_failure_generic"), ex, quiet);
        } catch (Exception ex) {
            // Should never happen
            Logger.printException(() -> "getSegments failure", ex);
        }

        // Crude debug tests to verify random features.
        // Could benefit from:
        // 1) Collection of YouTube videos with test segment times (verify client skip timing matches the video, verify seekbar draws correctly).
        // 2) Unit tests (verify everything else).
        //noinspection ConstantValue
        if (false) {
            segments.clear();
            // Test auto-hide skip button:
            // Button should appear only once
            segments.add(new SponsorSegment(SegmentCategory.INTRO, "debug", 5000, 120000, false, 0));
            // Button should appear only once
            segments.add(new SponsorSegment(SegmentCategory.SELF_PROMO, "debug", 10000, 60000, false, 0));
            // Button should appear only once
            segments.add(new SponsorSegment(SegmentCategory.INTERACTION, "debug", 15000, 20000, false, 0));
            // Button should appear _twice_ (at 21s and 27s)
            segments.add(new SponsorSegment(SegmentCategory.SPONSOR, "debug", 21000, 30000, false, 0));
            // Button should appear only once
            segments.add(new SponsorSegment(SegmentCategory.OUTRO, "debug", 24000, 27000, false, 0));


            // Test seekbar visibility:
            // All three segments should be viewable on the seekbar
            segments.add(new SponsorSegment(SegmentCategory.MUSIC_OFFTOPIC, "debug", 200000, 300000, false, 0));
            segments.add(new SponsorSegment(SegmentCategory.SPONSOR, "debug", 200000, 250000, false, 0));
            segments.add(new SponsorSegment(SegmentCategory.SELF_PROMO, "debug", 200000, 330000, false, 0));
        }

        // Test undo skip functionality.
        // To test enable 'Autoskip always' for intro and self promo.
        //noinspection ConstantValue
        if (false) {
            // Should autoskip to 12 seconds.
            // Undoing skip should seek to 2 seconds.
            // Skip button should show at 2 seconds, and again at 8 seconds.
            // Self promo at 8 second time should not autoskip.
            segments.clear();
            segments.add(new SponsorSegment(SegmentCategory.INTRO, "debug", 2000, 12000, false, 0));
            segments.add(new SponsorSegment(SegmentCategory.SELF_PROMO, "debug", 8000, 15000, false, 0));

            // Test multiple autoskip dialogs rapidly showing.
            // Only one toast should be shown at any time.
            segments.add(new SponsorSegment(SegmentCategory.INTRO, "debug", 16000, 17000, false, 0));
            segments.add(new SponsorSegment(SegmentCategory.INTRO, "debug", 18000, 19000, false, 0));
            segments.add(new SponsorSegment(SegmentCategory.INTRO, "debug", 20000, 21000, false, 0));
            segments.add(new SponsorSegment(SegmentCategory.INTRO, "debug", 22000, 23000, false, 0));
        }

        if (!fetched && segments.isEmpty()) return null;
        return segments.toArray(new SponsorSegment[0]);
    }

    /**
     * Submits a segment and shows the outcome to the user.
     *
     * @return If the segment is now stored on the server: it was accepted, or an identical
     *         segment was already submitted.
     */
    public static boolean submitSegments(String videoId, SegmentCategory category, SegmentSubmitAction action,
                                         long startTime, long endTime, long videoLength) {
        Utils.verifyOffMainThread();

        try {
            Logger.printDebug(() -> "Submitting videoId: " + videoId + " category: " + category
                    + " action: " + action.type + " start: " + startTime + " end: " + endTime
                    + " length: " + videoLength);

            String privateUserID = SponsorBlockHelpers.getOrGenerateSBPrivateUserID();
            String start = String.format(Locale.US, TIME_TEMPLATE, startTime / 1000f);
            String end = String.format(Locale.US, TIME_TEMPLATE, endTime / 1000f);
            String duration = String.format(Locale.US, TIME_TEMPLATE, videoLength / 1000f);

            HttpURLConnection connection = getConnectionFromRoute(SBRoutes.SUBMIT_SEGMENTS,
                    privateUserID, videoId, category.keyValue, start, end, duration, action.type,
                    "Morphe/" + Utils.getAppVersionName());
            final int responseCode = connection.getResponseCode();

            if (responseCode == HTTP_STATUS_CODE_SUCCESS) {
                Utils.showToastLong(str("morphe_sb_submit_succeeded"));
                return true;
            }

            String userErrorMessage = switch (responseCode) {
                case HTTP_STATUS_CODE_CONFLICT -> str("morphe_sb_submit_failed_duplicate");
                case HTTP_STATUS_CODE_FORBIDDEN -> str("morphe_sb_submit_failed_forbidden",
                        Requester.parseErrorStringAndDisconnect(connection));
                case HTTP_STATUS_CODE_TOO_MANY_REQUESTS -> str("morphe_sb_submit_failed_rate_limit");
                case HTTP_STATUS_CODE_BAD_REQUEST -> str("morphe_sb_submit_failed_invalid",
                        Requester.parseErrorStringAndDisconnect(connection));
                default -> str("morphe_sb_submit_failed_unknown_error",
                        responseCode, connection.getResponseMessage());
            };

            // Message might be about the users account or an error too large to show in a toast.
            // Use a dialog instead.
            SponsorBlockApi.config().ui().showErrorDialog(userErrorMessage);
            return responseCode == HTTP_STATUS_CODE_CONFLICT;
        } catch (SocketTimeoutException ex) {
            Logger.printDebug(() -> "Timeout", ex);
            Utils.showToastLong(str("morphe_sb_submit_failed_timeout"));
        } catch (IOException ex) {
            Logger.printDebug(() -> "IOException", ex);
            Utils.showToastLong(str("morphe_sb_submit_failed_unknown_error", 0, ex.getMessage()));
        } catch (Exception ex) {
            Logger.printException(() -> "failed to submit segments", ex); // Should never happen.
        } finally {
            lastFetchedStats = null; // Fetch updated stats if needed.
        }
        return false;
    }

    public static void sendSegmentSkippedViewedRequest(SponsorSegment segment) {
        Utils.verifyOffMainThread();
        try {
            HttpURLConnection connection = getConnectionFromRoute(SBRoutes.VIEWED_SEGMENT, segment.UUID);
            final int responseCode = connection.getResponseCode();

            if (responseCode == HTTP_STATUS_CODE_SUCCESS) {
                Logger.printDebug(() -> "Successfully sent view count for segment: " + segment);
            } else {
                Logger.printDebug(() -> "Failed to sent view count for segment: " + segment.UUID
                        + " responseCode: " + responseCode); // debug level, no toast is shown
            }
        } catch (IOException ex) {
            Logger.printInfo(() -> "Failed to send view count", ex); // do not show a toast
        } catch (Exception ex) {
            Logger.printException(() -> "Failed to send view count request", ex); // should never happen
        }
    }

    /**
     * @param uuid UUID of a segment or a chapter.
     */
    public static void voteOnBackgroundThread(String uuid, SegmentVote voteOption) {
        String successMessage = str(switch (voteOption) {
            case UPVOTE   -> "morphe_sb_vote_submitted";
            case DOWNVOTE -> "morphe_sb_vote_downvote_submitted";
            case UNDO     -> "morphe_sb_vote_undo_submitted";
        });
        sendVoteOnBackgroundThread(uuid, SBRoutes.VOTE_ON_SEGMENT_QUALITY,
                String.valueOf(voteOption.apiVoteType), successMessage,
                () -> SegmentPlaybackController.onVoted(uuid, voteOption));
    }

    public static void voteToChangeCategoryOnBackgroundThread(SponsorSegment segment, SegmentCategory categoryToVoteFor) {
        sendVoteOnBackgroundThread(segment.UUID, SBRoutes.VOTE_ON_SEGMENT_CATEGORY,
                categoryToVoteFor.keyValue, str("morphe_sb_vote_submitted"), null);
    }

    /**
     * @param successMessage Shown if the vote succeeds.
     * @param onSuccess      Called on the main thread if the vote succeeds.
     */
    private static void sendVoteOnBackgroundThread(String segmentUuid, Route route, String voteParam,
                                                   String successMessage, @Nullable Runnable onSuccess) {
        Utils.runOnBackgroundThread(() -> {
            try {
                String uuid = SponsorBlockHelpers.getOrGenerateSBPrivateUserID();
                HttpURLConnection connection = getConnectionFromRoute(route, uuid, segmentUuid, voteParam);
                final int responseCode = connection.getResponseCode();

                String userMessage;
                switch (responseCode) {
                    case HTTP_STATUS_CODE_SUCCESS:
                        Logger.printDebug(() -> "Vote success for: " + segmentUuid);
                        Utils.showSnackbarShort(successMessage);
                        if (onSuccess != null) {
                            Utils.runOnMainThread(onSuccess);
                        }
                        return;
                    case HTTP_STATUS_CODE_FORBIDDEN:
                        userMessage = str("morphe_sb_vote_failed_forbidden",
                                Requester.parseErrorStringAndDisconnect(connection));
                        break;
                    default:
                        userMessage = str("morphe_sb_vote_failed_unknown_error",
                                responseCode, connection.getResponseMessage());
                        break;
                }

                SponsorBlockApi.config().ui().showErrorDialog(userMessage);
            } catch (SocketTimeoutException ex) {
                Utils.showToastShort(str("morphe_sb_vote_failed_timeout"));
            } catch (IOException ex) {
                Utils.showToastShort(str("morphe_sb_vote_failed_unknown_error", 0, ex.getMessage()));
            } catch (Exception ex) {
                Logger.printException(() -> "failed to vote for segment", ex); // should never happen
            }
        });
    }

    /**
     * @return NULL, if stats fetch failed
     */
    @Nullable
    public static UserStats retrieveUserStats() {
        Utils.verifyOffMainThread();
        try {
            UserStats stats = lastFetchedStats;
            if (stats != null && !stats.isExpired()) {
                return stats;
            }

            String privateUserID = SponsorBlockHelpers.getOrGenerateSBPrivateUserID();
            UserStats fetchedStats = new UserStats(privateUserID,
                    getJSONObject(SBRoutes.GET_USER_STATS, privateUserID));
            Logger.printDebug(() -> "user stats: " + fetchedStats);
            lastFetchedStats = fetchedStats;
            return fetchedStats;
        } catch (IOException ex) {
            Logger.printInfo(() -> "failed to retrieve user stats", ex); // info level, do not show a toast
        } catch (Exception ex) {
            Logger.printException(() -> "failure retrieving user stats", ex); // should never happen
        }
        return null;
    }

    /**
     * @return NULL if the call was successful.  If unsuccessful, an error message is returned.
     */
    @Nullable
    public static String setUsername(String username) {
        Utils.verifyOffMainThread();
        try {
            HttpURLConnection connection = getConnectionFromRoute(SBRoutes.CHANGE_USERNAME, SponsorBlockHelpers.getOrGenerateSBPrivateUserID(), username);
            final int responseCode = connection.getResponseCode();
            String responseMessage = connection.getResponseMessage();
            if (responseCode == HTTP_STATUS_CODE_SUCCESS) {
                return null;
            }
            return str("morphe_username_change_unknown_error", responseCode, responseMessage);
        } catch (Exception ex) { // should never happen
            Logger.printInfo(() -> "failed to set username", ex); // do not toast
            return str("morphe_username_change_unknown_error", 0, ex.getMessage());
        }
    }

    public static void runVipCheckInBackgroundIfNeeded() {
        BooleanSetting vipSetting = settings().userIsVip();
        LongSetting lastCheckSetting = settings().lastVipCheck();
        if (vipSetting == null || lastCheckSetting == null) {
            return; // VIP tracking is disabled in this host app.
        }
        if (!SponsorBlockHelpers.userHasSBPrivateID()) {
            return; // User cannot be a VIP. User has never voted, created any segments, or has imported an SB user ID.
        }
        long now = System.currentTimeMillis();
        if (now < (lastCheckSetting.get() + TimeUnit.DAYS.toMillis(3))) {
            return;
        }
        Utils.runOnBackgroundThread(() -> {
            try {
                JSONObject json = getJSONObject(SBRoutes.IS_USER_VIP, SponsorBlockHelpers.getOrGenerateSBPrivateUserID());
                boolean vip = json.getBoolean("vip");
                vipSetting.save(vip);
                lastCheckSetting.save(now);
            } catch (IOException ex) {
                Logger.printInfo(() -> "Failed to check VIP (network error)", ex); // info, so no error toast is shown
            } catch (Exception ex) {
                Logger.printException(() -> "Failed to check VIP", ex); // should never happen
            }
        });
    }

    // helpers

    private static HttpURLConnection getConnectionFromRoute(Route route, String... params) throws IOException {
        HttpURLConnection connection = Requester.getConnectionFromRoute(settings().apiUrl().get(), route, params);
        connection.setConnectTimeout(TIMEOUT_TCP_DEFAULT_MILLISECONDS);
        connection.setReadTimeout(TIMEOUT_HTTP_DEFAULT_MILLISECONDS);
        return connection;
    }

    private static JSONObject getJSONObject(Route route, String... params) throws IOException, JSONException {
        return Requester.parseJSONObject(getConnectionFromRoute(route, params));
    }
}
