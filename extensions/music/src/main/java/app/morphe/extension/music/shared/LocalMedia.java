/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6644
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared;

import android.media.MediaMetadata;
import android.net.Uri;

import androidx.annotation.Nullable;

/**
 * Tells local files apart from streamed YouTube videos by the media session metadata.
 */
public final class LocalMedia {

    private LocalMedia() {
    }

    /**
     * @return The media URI of the metadata, or null if it has none.
     */
    @Nullable
    public static Uri getMediaUri(MediaMetadata metadata) {
        String uri = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_URI);
        return uri == null ? null : Uri.parse(uri);
    }

    /**
     * @return If the URI is a local file ({@code file://} or {@code content://}),
     *         as opposed to a streamed YouTube video ({@code http(s)://}).
     */
    public static boolean isLocalUri(@Nullable Uri uri) {
        if (uri == null) return false;
        String scheme = uri.getScheme();
        return "file".equals(scheme) || "content".equals(scheme);
    }

    /**
     * @return If the metadata is of a local file.
     */
    public static boolean isLocalFile(MediaMetadata metadata) {
        return isLocalUri(getMediaUri(metadata));
    }
}
