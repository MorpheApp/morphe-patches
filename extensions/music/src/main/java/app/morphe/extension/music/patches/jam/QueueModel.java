/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3014
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.jam;

import java.net.URI;

import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.innertube.utils.ProtoWriter;

/** Sanitized native display model: content ID and public display metadata only. */
@SuppressWarnings("unused")
public final class QueueModel {

    // Protobuf field numbers verified against the YT Music 9.15.51 InnerTube wire schema.
    // The large values are extension numbers, not Java/DEX names.
    private static final int WATCH_ENDPOINT_FIELD = 48_687_757;
    private static final int MUSIC_RESPONSIVE_LIST_ITEM_RENDERER_FIELD =
        51_779_701;
    private static final int LABEL_TEXT_FIELD = 4;
    private static final int RENDERER_TITLE_FIELD = 1;
    private static final int RENDERER_SUBTITLE_FIELD = 2;
    private static final int RENDERER_THUMBNAIL_FIELD = 3;
    private static final int RENDERER_NAVIGATION_ENDPOINT_FIELD = 7;
    private static final int RENDERER_VIDEO_ID_FIELD = 10;
    private static final int RENDERER_SECONDARY_SUBTITLE_FIELD = 12;
    private static final int WRAPPER_RENDERER_FIELD = 1;
    private static final int WATCH_VIDEO_ID_FIELD = 1;
    private static final int THUMBNAIL_LIST_FIELD = 1;
    private static final int THUMBNAIL_URL_FIELD = 1;

    private static ProtoWriter label(String value) {
        return new ProtoWriter().writeString(LABEL_TEXT_FIELD, value);
    }

    public static String thumbnail(String url, String video) {
        if (url != null && url.length() < 2048) try {
            URI uri = URI.create(url);
            String host = uri.getHost();
            if (
                "https".equals(uri.getScheme()) &&
                uri.getUserInfo() == null &&
                uri.getPort() == -1 &&
                host != null &&
                (host.equals("i.ytimg.com") ||
                    host.equals("lh3.googleusercontent.com") ||
                    host.equals("lh3.ggpht.com"))
            ) return url;
        } catch (IllegalArgumentException ex) {
            // Invalid artwork URLs use the known YouTube thumbnail fallback.
            Logger.printDebug(() -> "Invalid artwork URL: " + url, ex);
        }
        return "https://i.ytimg.com/vi/" + video + "/hqdefault.jpg";
    }

    public static byte[] encode(
        String video,
        String title,
        String artist,
        String picture
    ) {
        if (
            !VideoInformation.isVideoId(video)
        ) throw new IllegalArgumentException("Invalid video ID");
        /*
         * Native music-responsive-list-item shape used by the queue-item
         * constructor resolved by the patch.  The title/subtitle fields are
         * text runs; field 12 mirrors the artist in the secondary subtitle
         * slot used by this target; field 3 carries the thumbnail; field 7 is
         * its watch navigation endpoint; field 10 is the stable video ID.
         */
        ProtoWriter watch = new ProtoWriter().writeMessage(
            WATCH_ENDPOINT_FIELD,
            new ProtoWriter().writeString(WATCH_VIDEO_ID_FIELD, video)
        );
        ProtoWriter thumbnail = new ProtoWriter().writeMessage(
            THUMBNAIL_LIST_FIELD,
            new ProtoWriter().writeString(THUMBNAIL_URL_FIELD, thumbnail(picture, video))
        );
        ProtoWriter renderer = new ProtoWriter()
            .writeMessage(RENDERER_TITLE_FIELD, label(title))
            .writeMessage(RENDERER_SUBTITLE_FIELD, label(artist))
            .writeMessage(RENDERER_SECONDARY_SUBTITLE_FIELD, label(artist))
            .writeMessage(RENDERER_THUMBNAIL_FIELD, thumbnail)
            .writeMessage(RENDERER_NAVIGATION_ENDPOINT_FIELD, watch)
            .writeString(RENDERER_VIDEO_ID_FIELD, video);
        ProtoWriter wrapper = new ProtoWriter()
            .writeMessage(MUSIC_RESPONSIVE_LIST_ITEM_RENDERER_FIELD, renderer);
        return new ProtoWriter().writeMessage(WRAPPER_RENDERER_FIELD, wrapper).toByteArray();
    }
}
