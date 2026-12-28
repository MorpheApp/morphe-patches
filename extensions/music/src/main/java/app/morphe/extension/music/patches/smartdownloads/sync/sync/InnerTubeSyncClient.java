/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7246
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.smartdownloads.sync;

import androidx.annotation.Nullable;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Locale;

public final class InnerTubeSyncClient {
    public static final String SYNC_PLAYLIST_TITLE = "Morphe Smart Downloads Backup";

    @Nullable
    public String findSyncPlaylistId() throws Exception {
        JSONObject resp = post("/youtubei/v1/browse?prettyPrint=false",
                baseBody().put("browseId", "FEmusic_liked_playlists"));
        return findPlaylistId(resp);
    }

    @Nullable
    public String createSyncPlaylist(String desc) throws Exception {
        JSONObject body = baseBody().put("title", SYNC_PLAYLIST_TITLE).put("privacyStatus", "PRIVATE");
        if (desc != null && !desc.isEmpty()) body.put("description", desc);
        String id = post("/youtubei/v1/playlist/create?prettyPrint=false", body).optString("playlistId", "");
        return id.isEmpty() ? null : stripVl(id);
    }

    public boolean updatePlaylistDescription(String playlistId, String desc) throws Exception {
        JSONObject action = new JSONObject()
                .put("action", "ACTION_SET_PLAYLIST_DESCRIPTION")
                .put("playlistDescription", desc);
        JSONObject body = baseBody().put("playlistId", stripVl(playlistId)).put("actions", new JSONArray().put(action));
        return "STATUS_SUCCEEDED".equals(post("/youtubei/v1/browse/edit_playlist?prettyPrint=false", body).optString("status", ""));
    }

    @Nullable
    public SmartSyncPayload fetchRemotePayload(String playlistId) throws Exception {
        JSONObject resp = post("/youtubei/v1/browse?prettyPrint=false",
                baseBody().put("browseId", "VL" + stripVl(playlistId)));
        String desc = findDesc(resp);
        return desc == null ? null : SmartSyncPayload.decodeFromDescription(desc);
    }

    private JSONObject baseBody() throws Exception {
        return new JSONObject().put("context", new JSONObject().put("client", new JSONObject()
                .put("clientName", InnerTubeAuthCache.resolveClientNameString())
                .put("clientVersion", InnerTubeAuthCache.clientVersion)
                .put("hl", Locale.getDefault().getLanguage())));
    }

    private JSONObject post(String path, JSONObject body) throws Exception {
        if (!InnerTubeAuthCache.isAuthenticated()) throw new IllegalStateException("Session not authenticated");
        HttpURLConnection c = (HttpURLConnection) new URL(InnerTubeAuthCache.baseUrl + path).openConnection();
        try {
            c.setRequestMethod("POST");
            c.setConnectTimeout(15_000);
            c.setReadTimeout(20_000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            c.setRequestProperty("Authorization", InnerTubeAuthCache.authorization);
            c.setRequestProperty("X-Goog-AuthUser", InnerTubeAuthCache.authUser);
            c.setRequestProperty("X-YouTube-Client-Name", InnerTubeAuthCache.clientName);
            c.setRequestProperty("X-YouTube-Client-Version", InnerTubeAuthCache.clientVersion);
            if (InnerTubeAuthCache.cookie != null) c.setRequestProperty("Cookie", InnerTubeAuthCache.cookie);
            if (InnerTubeAuthCache.visitorId != null) c.setRequestProperty("X-Goog-Visitor-Id", InnerTubeAuthCache.visitorId);
            if (InnerTubeAuthCache.apiKey != null) c.setRequestProperty("X-Goog-Api-Key", InnerTubeAuthCache.apiKey);
            if (InnerTubeAuthCache.userAgent != null) c.setRequestProperty("User-Agent", InnerTubeAuthCache.userAgent);

            try (OutputStream os = c.getOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            int code = c.getResponseCode();
            InputStream in = (code >= 200 && code < 300) ? c.getInputStream() : c.getErrorStream();
            StringBuilder sb = new StringBuilder();
            if (in != null) {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                    for (String line; (line = br.readLine()) != null; ) sb.append(line);
                }
            }
            if (code < 200 || code >= 300) throw new IllegalStateException("HTTP " + code + ": " + sb);
            return new JSONObject(sb.toString());
        } finally {
            c.disconnect();
        }
    }

    @Nullable
    private String findPlaylistId(@Nullable Object node) {
        if (node instanceof JSONObject obj) {
            if (SYNC_PLAYLIST_TITLE.equals(extractText(obj.opt("title")))) {
                String pid = obj.optString("playlistId", "");
                if (!pid.isEmpty()) return stripVl(pid);
                String bid = findBrowseId(obj);
                if (bid != null) return stripVl(bid);
            }
            for (Iterator<String> it = obj.keys(); it.hasNext(); ) {
                String found = findPlaylistId(obj.opt(it.next()));
                if (found != null) return found;
            }
        } else if (node instanceof JSONArray arr) {
            for (int i = 0; i < arr.length(); i++) {
                String found = findPlaylistId(arr.opt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    @Nullable
    private String findBrowseId(@Nullable Object node) {
        if (node instanceof JSONObject obj) {
            String bid = obj.optString("browseId", "");
            if (bid.startsWith("VL")) return bid;
            for (Iterator<String> it = obj.keys(); it.hasNext(); ) {
                String found = findBrowseId(obj.opt(it.next()));
                if (found != null) return found;
            }
        } else if (node instanceof JSONArray arr) {
            for (int i = 0; i < arr.length(); i++) {
                String found = findBrowseId(arr.opt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    @Nullable
    private String findDesc(@Nullable Object node) {
        if (node instanceof String s && s.contains(SmartSyncPayload.MARKER_START) && s.contains(SmartSyncPayload.MARKER_END)) {
            return s;
        } else if (node instanceof JSONObject obj) {
            String joined = extractText(obj);
            if (joined != null && joined.contains(SmartSyncPayload.MARKER_START)) return joined;
            for (Iterator<String> it = obj.keys(); it.hasNext(); ) {
                String found = findDesc(obj.opt(it.next()));
                if (found != null) return found;
            }
        } else if (node instanceof JSONArray arr) {
            for (int i = 0; i < arr.length(); i++) {
                String found = findDesc(arr.opt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    @Nullable
    private String extractText(@Nullable Object val) {
        if (val instanceof String s) return s;
        if (val instanceof JSONObject obj) {
            if (obj.has("simpleText")) return obj.optString("simpleText", null);
            JSONArray runs = obj.optJSONArray("runs");
            if (runs != null) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < runs.length(); i++) {
                    JSONObject r = runs.optJSONObject(i);
                    if (r != null) sb.append(r.optString("text", ""));
                }
                return sb.toString();
            }
        }
        return null;
    }

    private static String stripVl(@Nullable String id) {
        return id != null && id.startsWith("VL") ? id.substring(2) : id;
    }
}
