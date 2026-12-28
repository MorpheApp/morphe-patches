/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7246
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.smartdownloads.sync;

import android.util.Base64;
import androidx.annotation.Nullable;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

public final class SmartSyncPayload {
    public static final String MARKER_START = "---MORPHE_SYNC_V1---";
    public static final String MARKER_END = "---END---";
    private static final int MAX_DESC_CHARS = 4800;

    public static final int FLAG_CACHED = 1;
    public static final int FLAG_LIKED = 1 << 1;
    public static final int FLAG_PINNED = 1 << 2;
    public static final int FLAG_PROTECTED = 1 << 3;
    public static final int FLAG_EXCLUDED = 1 << 4;
    public static final int FLAG_RECOMMENDED = 1 << 5;

    public static final class SyncTrack {
        public final String videoId;
        public int flags, playCount, activeDayCount;
        public long lastPlayedSec;
        public String title, artist;

        public SyncTrack(String videoId, int flags, int playCount, int activeDayCount,
                         long lastPlayedSec, String title, String artist) {
            this.videoId = videoId;
            this.flags = flags;
            this.playCount = playCount;
            this.activeDayCount = activeDayCount;
            this.lastPlayedSec = lastPlayedSec;
            this.title = title == null ? "" : title;
            this.artist = artist == null ? "" : artist;
        }

        public boolean hasFlag(int flag) { return (flags & flag) != 0; }
        public void setFlag(int flag, boolean on) { flags = on ? (flags | flag) : (flags & ~flag); }
    }

    public final Map<String, SyncTrack> tracks = new LinkedHashMap<>();
    public long lastModifiedSec;

    public static SmartSyncPayload merge(SmartSyncPayload local, SmartSyncPayload remote) {
        SmartSyncPayload out = new SmartSyncPayload();
        out.lastModifiedSec = Math.max(local.lastModifiedSec, remote.lastModifiedSec);
        for (SyncTrack l : local.tracks.values()) out.tracks.put(l.videoId, copy(l));
        for (SyncTrack r : remote.tracks.values()) {
            SyncTrack cur = out.tracks.get(r.videoId);
            if (cur == null) {
                out.tracks.put(r.videoId, copy(r));
            } else {
                cur.playCount = Math.max(cur.playCount, r.playCount);
                cur.activeDayCount = Math.max(cur.activeDayCount, r.activeDayCount);
                cur.lastPlayedSec = Math.max(cur.lastPlayedSec, r.lastPlayedSec);
                cur.flags |= r.flags;
                if (cur.title.isEmpty()) cur.title = r.title;
                if (cur.artist.isEmpty()) cur.artist = r.artist;
            }
        }
        return out;
    }

    private static SyncTrack copy(SyncTrack s) {
        return new SyncTrack(s.videoId, s.flags, s.playCount, s.activeDayCount, s.lastPlayedSec, s.title, s.artist);
    }

    public String encodeForDescription() throws Exception {
        List<SyncTrack> sorted = new ArrayList<>(tracks.values());
        sorted.sort(Comparator
                .comparing((SyncTrack t) -> t.hasFlag(FLAG_PINNED | FLAG_PROTECTED)).reversed()
                .thenComparing(Comparator.comparing((SyncTrack t) -> t.hasFlag(FLAG_CACHED)).reversed())
                .thenComparingLong((SyncTrack t) -> t.lastPlayedSec).reversed());

        String out = wrap(sorted, true, true);
        if (out.length() <= MAX_DESC_CHARS) return out;
        if ((out = wrap(sorted, false, true)).length() <= MAX_DESC_CHARS) return out;
        if ((out = wrap(sorted, false, false)).length() <= MAX_DESC_CHARS) return out;

        List<SyncTrack> trimmed = new ArrayList<>(sorted);
        while (out.length() > MAX_DESC_CHARS && trimmed.size() > 10) {
            trimmed.remove(trimmed.size() - 1);
            out = wrap(trimmed, false, false);
        }
        return out;
    }

    private String wrap(List<SyncTrack> list, boolean namesUncached, boolean namesCached) throws Exception {
        JSONArray arr = new JSONArray();
        for (SyncTrack t : list) {
            if (t.videoId == null || t.videoId.isEmpty()) continue;
            JSONArray item = new JSONArray().put(t.videoId).put(t.flags)
                    .put(t.playCount).put(t.activeDayCount).put(t.lastPlayedSec);
            boolean keep = t.hasFlag(FLAG_CACHED) ? namesCached : namesUncached;
            if (keep && (!t.title.isEmpty() || !t.artist.isEmpty())) {
                item.put(t.title.length() > 36 ? t.title.substring(0, 36) : t.title);
                item.put(t.artist.length() > 24 ? t.artist.substring(0, 24) : t.artist);
            }
            arr.put(item);
        }
        byte[] raw = new JSONObject().put("v", 1).put("ts", lastModifiedSec).put("t", arr)
                .toString().getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(baos)) { gz.write(raw); }
        return "Morphe Smart Downloads Cloud Backup (Do not edit)\n"
                + MARKER_START + "\n" + Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                + "\n" + MARKER_END;
    }

    @Nullable
    public static SmartSyncPayload decodeFromDescription(@Nullable String desc) throws Exception {
        if (desc == null) return null;
        int s = desc.indexOf(MARKER_START), e = desc.indexOf(MARKER_END);
        if (s == -1 || e <= s) return null;

        byte[] gz = Base64.decode(desc.substring(s + MARKER_START.length(), e).trim(), Base64.DEFAULT);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPInputStream gis = new GZIPInputStream(new ByteArrayInputStream(gz))) {
            byte[] buf = new byte[1024];
            for (int n; (n = gis.read(buf)) != -1; ) out.write(buf, 0, n);
        }
        JSONObject root = new JSONObject(out.toString("UTF-8"));
        SmartSyncPayload p = new SmartSyncPayload();
        p.lastModifiedSec = root.optLong("ts", 0L);
        JSONArray arr = root.optJSONArray("t");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONArray it = arr.optJSONArray(i);
                if (it == null || it.length() < 3) continue;
                String vid = it.optString(0, "");
                if (!vid.isEmpty()) {
                    p.tracks.put(vid, new SyncTrack(vid, it.optInt(1, 0), it.optInt(2, 0),
                            it.optInt(3, 0), it.optLong(4, 0L), it.optString(5, ""), it.optString(6, "")));
                }
            }
        }
        return p;
    }

    public String computeContentHash() {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            List<SyncTrack> list = new ArrayList<>(tracks.values());
            list.sort(Comparator.comparing(t -> t.videoId));
            StringBuilder sb = new StringBuilder();
            for (SyncTrack t : list) sb.append(t.videoId).append(':').append(t.flags).append(':').append(t.playCount).append(';');
            return Base64.encodeToString(md.digest(sb.toString().getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
        } catch (Exception e) {
            return String.valueOf(tracks.size());
        }
    }
}
