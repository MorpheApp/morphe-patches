/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 * https://github.com/MorpheApp/morphe-patches/pull/7060
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.discordrpc;

import static app.morphe.extension.shared.patches.AppCheckPatch.IS_YOUTUBE_MUSIC;
import static app.morphe.extension.shared.spoof.ClientType.WEB;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.media.ThumbnailUtils;
import android.net.Uri;
import android.os.Build;
import android.util.Size;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.utils.JsonUtils;

/**
 * Finds the artwork of a track or video as a public image URL, which the media session does not have,
 * the animated preview of a video, and the cover of a local file.
 */
final class TrackArtwork {

    private static final String PLAYER_URL = "https://music.youtube.com/youtubei/v1/player?prettyPrint=false";
    private static final String CLIENT_NAME = "WEB_REMIX";
    private static final String CLIENT_VERSION = "1.20260914.01.00";
    private static final String PREVIEW_VIDEO_FIELD = "contents.twoColumnSearchResultsRenderer.primaryContents"
            + ".sectionListRenderer.contents.itemSectionRenderer.contents.videoRenderer";
    private static final String PREVIEW_URL = "https://www.youtube.com/youtubei/v1/search?prettyPrint=false"
            + "&fields=" + PREVIEW_VIDEO_FIELD + ".videoId"
            + "," + PREVIEW_VIDEO_FIELD + ".richThumbnail.movingThumbnailRenderer.movingThumbnailDetails.thumbnails.url";
    private static final int TIMEOUT_MS = 8_000;
    private static final int COVER_SIZE = 512;
    private static final int COVER_QUALITY = 80;

    private TrackArtwork() {
    }

    /**
     * @return On YouTube Music, the largest square thumbnail, which is the album art of songs.
     * Video thumbnail if there is none or the request fails, and on YouTube.
     */
    static String getThumbnailUrl(String videoId) {
        Utils.verifyOffMainThread();
        // Unlike hqdefault this thumbnail has no black bars above and below the video,
        // and unlike maxresdefault it exists for every video.
        if (!IS_YOUTUBE_MUSIC) return "https://i.ytimg.com/vi/" + videoId + "/mqdefault.jpg";

        try {
            JSONObject response = request(openConnection(PLAYER_URL), CLIENT_NAME, CLIENT_VERSION,
                    new JSONObject().put("videoId", videoId));
            // The video does not have to be playable with this client, the details are still there.
            JSONObject details = JsonUtils.findObject(response, "videoDetails");
            String url = details == null ? null : getLargestSquareThumbnail(details);
            if (url != null) return url;
        } catch (IOException | JSONException ex) {
            Logger.printDebug(() -> "Thumbnail request failed", ex);
        }

        return "https://i.ytimg.com/vi/" + videoId + "/hqdefault.jpg";
    }

    @Nullable
    static String getLargestSquareThumbnail(JSONObject videoDetails) throws JSONException {
        JSONArray thumbnails = JsonUtils.findArray(videoDetails, "thumbnail", "thumbnails");
        if (thumbnails == null) return null;

        String bestUrl = null;
        int bestWidth = 0;
        for (int i = 0, length = thumbnails.length(); i < length; i++) {
            JSONObject candidate = thumbnails.getJSONObject(i);
            final int width = candidate.optInt("width");
            if (width > bestWidth && width == candidate.optInt("height")) {
                bestWidth = width;
                bestUrl = candidate.getString("url");
            }
        }
        return bestUrl;
    }

    /**
     * Fetches the animated preview of a video, a few seconds long, which the website plays while the
     * mouse is over a thumbnail. Its link is signed, and only the lists of the desktop website have it.
     * The request has no account, so it does not change the search history.
     *
     * @return Animated WebP image, or null if there is none. Songs without a video have none.
     */
    @Nullable
    static byte[] fetchAnimatedPreview(String videoId) throws IOException, JSONException {
        Utils.verifyOffMainThread();
        HttpURLConnection searchConnection = openConnection(PREVIEW_URL);
        searchConnection.setRequestProperty("User-Agent", WEB.getUserAgent());
        // Without the quotes a video id that starts with a dash is excluded from the results.
        JSONObject response = request(searchConnection, WEB.clientName, WEB.getClientVersion(),
                new JSONObject().put("query", '"' + videoId + '"'));
        String url = response == null ? null : findPreviewUrl(response, videoId);
        if (url == null) {
            Logger.printDebug(() -> "No animated preview of: " + videoId);
            return null;
        }

        HttpURLConnection connection = openConnection(url);
        final int status = connection.getResponseCode();
        if (status != Requester.HTTP_STATUS_CODE_SUCCESS) {
            // Some videos have a link but no preview.
            Logger.printDebug(() -> "Animated preview of: " + videoId + " failed with HTTP " + status);
            connection.disconnect();
            return null;
        }
        return Requester.parseBytes(connection);
    }

    /**
     * @return The preview of the video, and not of the other videos the search also finds.
     */
    @Nullable
    static String findPreviewUrl(JSONObject response, String videoId) {
        JSONArray sections = JsonUtils.findArray(response, "contents", "twoColumnSearchResultsRenderer",
                "primaryContents", "sectionListRenderer", "contents");
        for (JSONObject section : JsonUtils.objects(sections)) {
            JSONArray items = JsonUtils.findArray(section, "itemSectionRenderer", "contents");
            for (JSONObject item : JsonUtils.objects(items)) {
                JSONObject video = JsonUtils.findObject(item, "videoRenderer");
                if (video != null && videoId.equals(video.optString("videoId"))) {
                    JSONArray thumbnails = JsonUtils.findArray(video, "richThumbnail",
                            "movingThumbnailRenderer", "movingThumbnailDetails", "thumbnails");
                    return JsonUtils.findString(JsonUtils.findObject(thumbnails, 0), "url");
                }
            }
        }
        return null;
    }

    /**
     * @return WebP image of the cover, or null if the file has none.
     */
    // The replacement of the WEBP format needs Android 11.
    @SuppressWarnings("deprecation")
    @Nullable
    static byte[] readCover(Uri localFile) {
        Utils.verifyOffMainThread();
        Bitmap cover;
        try {
            cover = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                    // Also finds an image in the folder of the file.
                    ? Utils.getContext().getContentResolver().loadThumbnail(
                            localFile, new Size(COVER_SIZE, COVER_SIZE), null)
                    : readEmbeddedCover(localFile);
        } catch (IOException ex) {
            // Also if the file has no cover.
            Logger.printDebug(() -> "No cover of: " + localFile, ex);
            return null;
        }
        if (cover == null) return null;

        ByteArrayOutputStream image = new ByteArrayOutputStream();
        final boolean encoded = cover.compress(Bitmap.CompressFormat.WEBP, COVER_QUALITY, image);
        cover.recycle();
        return encoded ? image.toByteArray() : null;
    }

    @Nullable
    private static Bitmap readEmbeddedCover(Uri localFile) throws IOException {
        Context context = Utils.getContext();
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(context, localFile);
            byte[] picture = retriever.getEmbeddedPicture();
            Bitmap cover = picture == null ? null : BitmapFactory.decodeByteArray(picture, 0, picture.length);
            return cover == null ? null : ThumbnailUtils.extractThumbnail(
                    cover, COVER_SIZE, COVER_SIZE, ThumbnailUtils.OPTIONS_RECYCLE_INPUT);
        } finally {
            retriever.release();
        }
    }

    private static HttpURLConnection openConnection(String url) throws IOException {
        HttpURLConnection connection = Requester.openConnection(url);
        connection.setConnectTimeout(TIMEOUT_MS);
        connection.setReadTimeout(TIMEOUT_MS);
        return connection;
    }

    /**
     * @param body Body of the request, without the context.
     * @return The response, or null if the server did not accept the request.
     */
    @Nullable
    private static JSONObject request(HttpURLConnection connection, String clientName, String clientVersion,
                                      JSONObject body) throws IOException, JSONException {
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json");
        JSONObject client = new JSONObject()
                .put("clientName", clientName)
                .put("clientVersion", clientVersion);
        body.put("context", new JSONObject().put("client", client));
        Requester.writeBody(connection, body.toString().getBytes(StandardCharsets.UTF_8));

        final int status = connection.getResponseCode();
        if (status != Requester.HTTP_STATUS_CODE_SUCCESS) {
            Logger.printDebug(() -> connection.getURL().getPath() + " request failed with HTTP " + status);
            connection.disconnect();
            return null;
        }
        return Requester.parseJSONObjectAndDisconnect(connection);
    }
}
