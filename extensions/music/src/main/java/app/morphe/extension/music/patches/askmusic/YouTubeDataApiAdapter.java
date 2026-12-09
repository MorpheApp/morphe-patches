package app.morphe.extension.music.patches.askmusic;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

public final class YouTubeDataApiAdapter implements MusicBackendAdapter {

    private static final String YT_BASE = "https://www.googleapis.com/youtube/v3";
    private final String youtubeApiKey;
    private final String oauthAccessToken;
    private final String privacyStatus;

    public YouTubeDataApiAdapter(String youtubeApiKey, String oauthAccessToken, String privacyStatus) {
        this.youtubeApiKey = youtubeApiKey == null ? "" : youtubeApiKey.trim();
        this.oauthAccessToken = oauthAccessToken == null ? "" : oauthAccessToken.trim();
        this.privacyStatus = (privacyStatus == null || privacyStatus.isEmpty()) ? "private" : privacyStatus;
    }

    @Override
    public String resolveTrackId(PlaylistPlan.TrackSuggestion track) throws Exception {
        if (youtubeApiKey.isEmpty() && oauthAccessToken.isEmpty()) {
            throw new IllegalStateException("YouTube Data API Key or OAuth token is required.");
        }

        String encodedQuery = URLEncoder.encode(track.getSearchQuery(), "UTF-8");
        StringBuilder urlBuilder = new StringBuilder(YT_BASE)
                .append("/search?part=snippet&type=video&videoCategoryId=10&maxResults=1&q=")
                .append(encodedQuery);

        if (!youtubeApiKey.isEmpty()) {
            urlBuilder.append("&key=").append(URLEncoder.encode(youtubeApiKey, "UTF-8"));
        }

        String response = executeRequest("GET", urlBuilder.toString(), null, !oauthAccessToken.isEmpty());
        JSONObject root = new JSONObject(response);
        JSONArray items = root.optJSONArray("items");
        if (items == null || items.length() == 0) {
            return null;
        }
        String videoId = items.getJSONObject(0).getJSONObject("id").optString("videoId", null);
        track.setResolvedVideoId(videoId);
        return videoId;
    }

    @Override
    public String savePlaylist(PlaylistPlan plan) throws Exception {
        if (oauthAccessToken.isEmpty()) {
            throw new IllegalStateException("YouTube OAuth token is required to save to your YouTube account.");
        }

        JSONObject createPayload = new JSONObject()
                .put("snippet", new JSONObject()
                        .put("title", plan.getTitle())
                        .put("description", plan.getDescription()))
                .put("status", new JSONObject()
                        .put("privacyStatus", privacyStatus));

        String createResp = executeRequest("POST", YT_BASE + "/playlists?part=snippet,status",
                createPayload.toString(), true);
        String playlistId = new JSONObject(createResp).getString("id");

        for (PlaylistPlan.TrackSuggestion track : plan.getTracks()) {
            String videoId = track.getResolvedVideoId();
            if (videoId == null || videoId.isEmpty()) {
                videoId = resolveTrackId(track);
            }
            if (videoId == null || videoId.isEmpty()) {
                continue;
            }

            JSONObject itemPayload = new JSONObject()
                    .put("snippet", new JSONObject()
                            .put("playlistId", playlistId)
                            .put("resourceId", new JSONObject()
                                    .put("kind", "youtube#video")
                                    .put("videoId", videoId)));

            executeRequest("POST", YT_BASE + "/playlistItems?part=snippet", itemPayload.toString(), true);
        }

        return playlistId;
    }

    private String executeRequest(String method, String urlString, String jsonBody, boolean useOAuth)
            throws IOException {
        URL url = new URL(urlString);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        try {
            conn.setRequestMethod(method);
            conn.setConnectTimeout(15_000);
            conn.setReadTimeout(15_000);
            if (useOAuth && !oauthAccessToken.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + oauthAccessToken);
            }
            if (jsonBody != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(jsonBody.getBytes(StandardCharsets.UTF_8));
                }
            }

            int code = conn.getResponseCode();
            InputStream stream = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            String resp = readAll(stream);
            if (code < 200 || code >= 300) {
                throw new IOException("YouTube Data API error (" + code + "): " + resp);
            }
            return resp;
        } finally {
            conn.disconnect();
        }
    }

    private static String readAll(InputStream stream) throws IOException {
        if (stream == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line);
            }
        }
        return sb.toString();
    }
}
