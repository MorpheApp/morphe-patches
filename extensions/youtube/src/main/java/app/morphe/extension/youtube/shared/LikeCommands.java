/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.shared;

import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.InnertubeCommand;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.InnertubeCommandHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LikeEndpoint;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LikeTarget;

public final class LikeCommands {
    public static final int LIKE_STATUS_LIKE = 0;
    public static final int LIKE_STATUS_DISLIKE = 1;
    public static final int LIKE_STATUS_INDIFFERENT = 2;

    private LikeCommands() {
    }

    /**
     * @param status {@link #LIKE_STATUS_LIKE}, {@link #LIKE_STATUS_DISLIKE} or {@link #LIKE_STATUS_INDIFFERENT}.
     * @return The command of a button that changes the rating of the video to the status.
     */
    public static InnertubeCommandHolder create(String videoId, int status) {
        return InnertubeCommandHolder.newBuilder()
                .setInnertubeCommand(InnertubeCommand.newBuilder()
                        .setLikeEndpoint(LikeEndpoint.newBuilder()
                                .setStatus(status)
                                .setTarget(LikeTarget.newBuilder().setVideoId(videoId))))
                .build();
    }
}
