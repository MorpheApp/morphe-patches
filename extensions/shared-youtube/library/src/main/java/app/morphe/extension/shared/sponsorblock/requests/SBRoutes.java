/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.sponsorblock.requests;

import app.morphe.extension.shared.requests.Route;

public class SBRoutes {
    public static final Route IS_USER_VIP = new Route(Route.Method.GET, "/api/isUserVIP?userID={user_id}");
    public static final Route GET_SEGMENTS = new Route(Route.Method.GET, "/api/skipSegments?videoID={video_id}&categories={categories}");
    /**
     * Same as {@link #GET_SEGMENTS} but also returns chapters, if the categories include chapters.
     * The highlight action type is not requested, so highlights are still returned as skip segments.
     */
    public static final Route GET_SEGMENTS_AND_CHAPTERS = new Route(Route.Method.GET, "/api/skipSegments?videoID={video_id}&categories={categories}&actionTypes=[%22skip%22,%22chapter%22]");
    public static final Route VIEWED_SEGMENT = new Route(Route.Method.POST, "/api/viewedVideoSponsorTime?UUID={segment_id}");
    public static final Route GET_USER_STATS = new Route(Route.Method.GET, "/api/userInfo?userID={user_id}&values=[\"userID\",\"userName\",\"reputation\",\"segmentCount\",\"ignoredSegmentCount\",\"viewCount\",\"minutesSaved\"]");
    public static final Route CHANGE_USERNAME = new Route(Route.Method.POST, "/api/setUsername?userID={user_id}&username={username}");
    public static final Route SUBMIT_SEGMENTS = new Route(Route.Method.POST, "/api/skipSegments?userID={user_id}&videoID={video_id}&category={category}&startTime={start_time}&endTime={end_time}&videoDuration={duration}&actionType={action_type}&userAgent={user_agent}");
    public static final Route VOTE_ON_SEGMENT_QUALITY = new Route(Route.Method.POST, "/api/voteOnSponsorTime?userID={user_id}&UUID={segment_id}&type={type}");
    public static final Route VOTE_ON_SEGMENT_CATEGORY = new Route(Route.Method.POST, "/api/voteOnSponsorTime?userID={user_id}&UUID={segment_id}&category={category}");

    private SBRoutes() {
    }
}
