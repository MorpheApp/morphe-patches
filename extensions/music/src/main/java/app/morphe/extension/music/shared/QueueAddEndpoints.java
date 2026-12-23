/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared;


import app.morphe.extension.shared.innertube.utils.ProtoWriter;

/**
 * Serialized QueueAddEndpoint protos, the endpoint the long press 'Add to queue' menu item sends.
 */
public final class QueueAddEndpoints {

    /**
     * Field numbers of the QueueAddEndpoint and QueueTarget protos.
     */
    private static final int QUEUE_ADD_ENDPOINT_QUEUE_TARGET_FIELD = 1;
    private static final int QUEUE_ADD_ENDPOINT_INSERT_POSITION_FIELD = 2;
    private static final int QUEUE_TARGET_VIDEO_ID_FIELD = 1;
    private static final int QUEUE_TARGET_PLAYLIST_ID_FIELD = 2;
    /**
     * QueueInsertPosition.INSERT_AT_END, sent by the 'Add to queue' menu item.
     */
    private static final int QUEUE_INSERT_POSITION_AT_END = 2;

    private QueueAddEndpoints() {
    }

    /**
     * @return QueueAddEndpoint that appends the video to the end of the queue.
     */
    public static byte[] videoAtEnd(String videoId) {
        return endpoint(QUEUE_TARGET_VIDEO_ID_FIELD, videoId, QUEUE_INSERT_POSITION_AT_END);
    }

    /**
     * @return QueueAddEndpoint that appends the videos of the playlist to the end of the queue.
     */
    public static byte[] playlistAtEnd(String playlistId) {
        return endpoint(QUEUE_TARGET_PLAYLIST_ID_FIELD, playlistId, QUEUE_INSERT_POSITION_AT_END);
    }

    private static byte[] endpoint(int queueTargetField, String id, int insertPosition) {
        return new ProtoWriter()
                .writeMessage(QUEUE_ADD_ENDPOINT_QUEUE_TARGET_FIELD, new ProtoWriter().writeString(queueTargetField, id))
                .writeVarint(QUEUE_ADD_ENDPOINT_INSERT_POSITION_FIELD, insertPosition)
                .toByteArray();
    }
}
