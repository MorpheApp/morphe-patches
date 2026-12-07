/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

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
     * QueueInsertPosition.INSERT_AFTER_CURRENT_VIDEO, sent by the 'Play next' menu item.
     */
    private static final int QUEUE_INSERT_POSITION_AFTER_CURRENT_VIDEO = 1;
    /**
     * QueueInsertPosition.INSERT_AT_END, sent by the 'Add to queue' menu item.
     */
    private static final int QUEUE_INSERT_POSITION_AT_END = 2;

    private static final int WIRE_TYPE_VARINT = 0;
    private static final int WIRE_TYPE_LENGTH_DELIMITED = 2;

    private QueueAddEndpoints() {
    }

    /**
     * @return QueueAddEndpoint that appends the video to the end of the queue.
     */
    public static byte[] videoAtEnd(String videoId) {
        return endpoint(QUEUE_TARGET_VIDEO_ID_FIELD, videoId, QUEUE_INSERT_POSITION_AT_END);
    }

    /**
     * @return QueueAddEndpoint that plays the video after the current one.
     */
    public static byte[] videoNext(String videoId) {
        return endpoint(QUEUE_TARGET_VIDEO_ID_FIELD, videoId, QUEUE_INSERT_POSITION_AFTER_CURRENT_VIDEO);
    }

    /**
     * @return QueueAddEndpoint that appends the videos of the playlist to the end of the queue.
     */
    public static byte[] playlistAtEnd(String playlistId) {
        return endpoint(QUEUE_TARGET_PLAYLIST_ID_FIELD, playlistId, QUEUE_INSERT_POSITION_AT_END);
    }

    private static byte[] endpoint(int queueTargetField, String id, int insertPosition) {
        ByteArrayOutputStream queueTarget = new ByteArrayOutputStream();
        writeLengthDelimited(queueTarget, queueTargetField, id.getBytes(StandardCharsets.UTF_8));

        ByteArrayOutputStream queueAddEndpoint = new ByteArrayOutputStream();
        writeLengthDelimited(queueAddEndpoint, QUEUE_ADD_ENDPOINT_QUEUE_TARGET_FIELD, queueTarget.toByteArray());
        writeVarint(queueAddEndpoint, (QUEUE_ADD_ENDPOINT_INSERT_POSITION_FIELD << 3) | WIRE_TYPE_VARINT);
        writeVarint(queueAddEndpoint, insertPosition);
        return queueAddEndpoint.toByteArray();
    }

    private static void writeLengthDelimited(ByteArrayOutputStream stream, int field, byte[] value) {
        writeVarint(stream, (field << 3) | WIRE_TYPE_LENGTH_DELIMITED);
        writeVarint(stream, value.length);
        stream.write(value, 0, value.length);
    }

    private static void writeVarint(ByteArrayOutputStream stream, int value) {
        while ((value & ~0x7F) != 0) {
            stream.write((value & 0x7F) | 0x80);
            value >>>= 7;
        }
        stream.write(value);
    }
}
