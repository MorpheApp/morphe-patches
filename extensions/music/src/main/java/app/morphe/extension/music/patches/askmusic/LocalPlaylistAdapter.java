package app.morphe.extension.music.patches.askmusic;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class LocalPlaylistAdapter implements MusicBackendAdapter {

    private final File storageFile;

    public LocalPlaylistAdapter(File appFilesDir) {
        this.storageFile = new File(appFilesDir, "ask_music_local_playlists.json");
    }

    @Override
    public String resolveTrackId(PlaylistPlan.TrackSuggestion track) {
        if (track.getResolvedVideoId() != null && !track.getResolvedVideoId().isEmpty()) {
            return track.getResolvedVideoId();
        }
        return "local:" + track.getSearchQuery();
    }

    @Override
    public synchronized String savePlaylist(PlaylistPlan plan) throws Exception {
        JSONArray allPlaylists = loadAllRaw();
        String localId = "ask_" + UUID.randomUUID().toString().substring(0, 8);

        JSONObject entry = new JSONObject();
        entry.put("id", localId);
        entry.put("title", plan.getTitle());
        entry.put("description", plan.getDescription());
        entry.put("accentColorHex", plan.getAccentColorHex());
        entry.put("createdAt", System.currentTimeMillis());

        JSONArray tracksJson = new JSONArray();
        for (PlaylistPlan.TrackSuggestion t : plan.getTracks()) {
            tracksJson.put(new JSONObject()
                    .put("title", t.getTitle())
                    .put("artist", t.getArtist())
                    .put("searchQuery", t.getSearchQuery())
                    .put("reason", t.getReason())
                    .put("videoId", t.getResolvedVideoId() == null ? "" : t.getResolvedVideoId()));
        }
        entry.put("tracks", tracksJson);
        allPlaylists.put(entry);

        writeAllRaw(allPlaylists);
        return localId;
    }

    public synchronized List<PlaylistPlan> loadAllPlaylists() throws IOException, JSONException {
        JSONArray arr = loadAllRaw();
        List<PlaylistPlan> result = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.getJSONObject(i);
            JSONArray tArr = obj.getJSONArray("tracks");
            List<PlaylistPlan.TrackSuggestion> tracks = new ArrayList<>();
            for (int j = 0; j < tArr.length(); j++) {
                JSONObject tj = tArr.getJSONObject(j);
                PlaylistPlan.TrackSuggestion ts = new PlaylistPlan.TrackSuggestion(
                        tj.getString("title"),
                        tj.getString("artist"),
                        tj.getString("searchQuery"),
                        tj.optString("reason", "")
                );
                String vid = tj.optString("videoId", "");
                if (!vid.isEmpty()) ts.setResolvedVideoId(vid);
                tracks.add(ts);
            }
            result.add(new PlaylistPlan(
                    obj.getString("title"),
                    obj.optString("description", ""),
                    obj.optString("accentColorHex", "#6D28D9"),
                    tracks
            ));
        }
        return result;
    }

    public String exportAsM3U(PlaylistPlan plan) {
        StringBuilder m3u = new StringBuilder("#EXTM3U\n");
        m3u.append("#PLAYLIST:").append(plan.getTitle()).append("\n");
        for (PlaylistPlan.TrackSuggestion t : plan.getTracks()) {
            m3u.append("#EXTINF:-1,").append(t.getArtist()).append(" - ").append(t.getTitle()).append("\n");
            if (t.getResolvedVideoId() != null && !t.getResolvedVideoId().isEmpty()) {
                m3u.append("https://music.youtube.com/watch?v=").append(t.getResolvedVideoId()).append("\n");
            } else {
                m3u.append("ytsearch:").append(t.getSearchQuery()).append("\n");
            }
        }
        return m3u.toString();
    }

    private JSONArray loadAllRaw() throws IOException, JSONException {
        if (!storageFile.exists()) {
            return new JSONArray();
        }
        try (FileInputStream fis = new FileInputStream(storageFile);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int len;
            while ((len = fis.read(buf)) != -1) {
                bos.write(buf, 0, len);
            }
            String content = bos.toString("UTF-8").trim();
            return content.isEmpty() ? new JSONArray() : new JSONArray(content);
        }
    }

    private void writeAllRaw(JSONArray array) throws IOException, JSONException {
        File parent = storageFile.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        try (FileOutputStream fos = new FileOutputStream(storageFile)) {
            fos.write(array.toString(2).getBytes(StandardCharsets.UTF_8));
        }
    }
}
