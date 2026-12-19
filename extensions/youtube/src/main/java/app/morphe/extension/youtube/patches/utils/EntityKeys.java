/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils;

import android.net.Uri;
import android.util.Base64;

import com.google.protobuf.ByteString;

import app.morphe.extension.shared.innertube.Offline.EntityKey;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LikeStatusEntityKey;

public final class EntityKeys {

    /**
     * Entity of the playlists that a video is saved to, which the save buttons of the video show.
     */
    public static final int SAVE_TO_PLAYLIST_LIST_ENTITY_TYPE = 231;

    private static final int PERSISTENCE = 1;
    private static final int VIDEO_KEY_VERSION = 1;

    /**
     * @return The key of the entity, as the app encodes it.
     */
    public static String key(int entityType, ByteString entityId) {
        EntityKey key = EntityKey.newBuilder()
                .setEntityId(entityId)
                .setEntityType(entityType)
                .setPersistence(PERSISTENCE)
                .build();
        return encode(key.toByteArray());
    }

    /**
     * @return The key of an entity of a video, such as its like status.
     */
    public static String videoKey(int entityType, String videoId) {
        LikeStatusEntityKey key = LikeStatusEntityKey.newBuilder()
                .setVideoId(videoId)
                .setEntityType(entityType)
                .setVersion(VIDEO_KEY_VERSION)
                .build();
        return encode(key.toByteArray());
    }

    private static String encode(byte[] key) {
        return Uri.encode(Base64.encodeToString(key, Base64.URL_SAFE | Base64.NO_WRAP));
    }
}
