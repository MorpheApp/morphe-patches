/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7079
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.askmusic;

import static app.morphe.extension.shared.StringRef.str;

import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.music.patches.askmusic.AskMusicData.Track;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadTrack;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadWorker;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsManager;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsPatch;
import app.morphe.extension.music.patches.smartdownloads.SmartRecommendationEngine;
import app.morphe.extension.music.patches.smartdownloads.SmartTasteProfile;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.OfflineVideoExporter;

/**
 * Lets Ask Music read Smart downloads state, search local history, and run safe download/pin actions.
 */
final class AskMusicSmartDownloads {

    private static final int MAX_DOWNLOADED = 20;
    private static final int MAX_LIST = 15;
    private static final int MAX_MATCHES = 10;
    private static final int MAX_ARTISTS = 5;
    private static final long BYTES_PER_MB = 1024L * 1024L;
    private static final String ACTION_RESUME = "resume";

    private static final String PROMPT = """
            Also add "smartDownloads": {"action": "none", "videoId": ""} to JSON. \
            action: "download" (picked/Playing now), "download_all", "pin", "unpin", "pause", or "none". \
            videoId: empty for picked/Playing now, else exact [id] below. Never remove downloads. \
            Never guess from Playing now; use only [downloaded=yes] tags and the exact lists below.
            """;

    private static final String PROMPT_TURNED_OFF = """
            Also add "smartDownloads": {"action": "none"} to JSON. Smart downloads is off; \
            action is "resume" only if user asks to turn it on.
            """;

    private AskMusicSmartDownloads() {}

    private static boolean isTurnedOn() {
        return SmartDownloadsPatch.isPatchIncluded() && Settings.SMART_DOWNLOADS.get();
    }

    static String getTag(String videoId) {
        if (!isTurnedOn() || videoId.isEmpty()) return "";
        SmartDownloadTrack t = SmartDownloadsManager.getInstance().getTrack(videoId);
        boolean smart = t != null && t.isCached;
        StringBuilder tag = new StringBuilder(" [downloaded=")
                .append(smart ? "yes, smart" : (OfflineVideoExporter.isExportable(videoId) ? "yes, manual" : "no"));
        if (t != null) {
            if (t.isDownloading) tag.append(", downloading");
            if (t.isPinned) tag.append(", pinned");
            if (t.isExcluded) tag.append(", excluded");
            else if (!smart && !t.isDownloading) tag.append(", plays=").append(t.playCount).append('/').append(SmartDownloadsManager.getPlayThreshold());
        }
        return tag.append(']').toString();
    }

    /** Searches all local Smart Downloads tracks (even #1000+) matching query tokens, keeping token usage low. */
    static String searchLocal(List<String> queries) {
        if (!isTurnedOn() || queries.isEmpty()) return "";
        List<String> tokens = new ArrayList<>();
        for (String q : queries) {
            if (q == null) continue;
            for (String w : q.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{Nd}]+", " ").trim().split("\\s+")) {
                if (w.length() >= 3 && !tokens.contains(w)) tokens.add(w);
            }
        }
        if (tokens.isEmpty()) return "";

        SmartDownloadsManager m = SmartDownloadsManager.getInstance();
        int threshold = SmartDownloadsManager.getPlayThreshold();
        List<String> hits = new ArrayList<>(MAX_MATCHES);
        for (SmartDownloadTrack t : m.getAllTracksSorted()) {
            String hay = (t.title + " " + t.artist).toLowerCase(Locale.ROOT);
            boolean matched = false;
            for (String tok : tokens) if (hay.contains(tok)) { matched = true; break; }
            if (!matched) continue;
            String state = t.isCached ? "cached" : t.isDownloading ? "downloading"
                    : t.isExcluded ? "excluded" : t.playCount + "/" + threshold;
            hits.add(t.displayName() + " (" + state + (t.isPinned ? ", pinned" : "") + ") [" + t.videoId + ']');
            if (hits.size() >= MAX_MATCHES) break;
        }
        return hits.isEmpty() ? "" : "\nMatching local tracks: " + String.join("; ", hits) + '\n';
    }

    static String getPrompt() {
        if (!SmartDownloadsPatch.isPatchIncluded()) return "";
        if (!isTurnedOn()) return PROMPT_TURNED_OFF;

        SmartDownloadsManager manager = SmartDownloadsManager.getInstance();
        List<SmartDownloadTrack> tracks = manager.getAllTracksSorted();
        int threshold = SmartDownloadsManager.getPlayThreshold();

        List<SmartDownloadWorker.QueueItem> pending = manager.getPendingQueue();
        Set<String> pendingIds = new HashSet<>(pending.size());
        List<String> waiting = new ArrayList<>(Math.min(MAX_LIST, pending.size()));
        for (SmartDownloadWorker.QueueItem q : pending) {
            pendingIds.add(q.videoId);
            if (waiting.size() < MAX_LIST) {
                SmartDownloadTrack tr = manager.getTrack(q.videoId);
                waiting.add(tr != null ? entry(tr, null) : q.videoId + " [" + q.videoId + ']');
            }
        }

        List<SmartDownloadTrack> downloaded = new ArrayList<>(), played = new ArrayList<>(), opened = new ArrayList<>();
        List<String> pinned = new ArrayList<>(), downloading = new ArrayList<>(), excluded = new ArrayList<>();
        SmartDownloadTrack first = null;

        for (SmartDownloadTrack t : tracks) {
            if (t.isCached) {
                downloaded.add(t);
                if (first == null || (t.cachedAtMs > 0 && (first.cachedAtMs <= 0 || t.cachedAtMs < first.cachedAtMs))) first = t;
            }
            if (t.isPinned && pinned.size() < MAX_LIST) pinned.add(entry(t, null));
            if (t.isDownloading && downloading.size() < MAX_LIST) downloading.add(entry(t, null));
            if (t.isExcluded) {
                if (excluded.size() < MAX_LIST) excluded.add(t.displayName());
            } else if (!t.isCached && !t.isDownloading && !pendingIds.contains(t.videoId)) {
                if (t.playCount > 0) played.add(t); else opened.add(t);
            }
        }

        downloaded.sort(Comparator.comparingLong((SmartDownloadTrack t) -> t.cachedAtMs).reversed());
        played.sort(Comparator.comparingInt((SmartDownloadTrack t) -> t.playCount).thenComparingLong(t -> t.lastPlayedMs).reversed());
        opened.sort(Comparator.comparingLong((SmartDownloadTrack t) -> t.lastPlayedMs).reversed());

        StringBuilder p = new StringBuilder(PROMPT)
                .append("\nSmart downloads: songs=").append(downloaded.size()).append('/').append(SmartDownloadsManager.getMaxSongs())
                .append(", storage=").append(manager.getUsedStorageBytes() / BYTES_PER_MB)
                .append('/').append(SmartDownloadsManager.getMaxStorageBytes() / BYTES_PER_MB).append("MB")
                .append(", queued=").append(manager.getQueuedCount())
                .append(", wifiOnly=").append(Settings.SMART_DOWNLOADS_WIFI_ONLY.get()).append('\n');
        if (first != null) p.append("First downloaded: ").append(entry(first, null)).append('\n');

        appendTracks(p, "Downloaded", downloaded, MAX_DOWNLOADED, null);
        appendList(p, "Downloading", downloading);
        appendList(p, "Waiting", waiting);
        appendList(p, "Pinned", pinned);
        appendTracks(p, "Played", played, MAX_LIST, threshold);
        appendTracks(p, "Opened(0/" + threshold + ")", opened, MAX_LIST, null);
        appendList(p, "Excluded", excluded);

        SmartTasteProfile profile = SmartRecommendationEngine.getInstance().createProfile(tracks);
        appendList(p, "TopArtists", profile.topArtists().subList(0, Math.min(MAX_ARTISTS, profile.topArtists().size())));
        appendList(p, "Styles", List.copyOf(profile.styles()));
        return p.toString();
    }

    private static String entry(SmartDownloadTrack t, @Nullable Integer threshold) {
        return t.displayName() + (threshold != null ? " (" + t.playCount + '/' + threshold + ')' : "") + " [" + t.videoId + ']';
    }

    private static void appendTracks(StringBuilder p, String label, List<SmartDownloadTrack> list, int max, @Nullable Integer threshold) {
        if (list.isEmpty()) return;
        p.append(label).append(": ");
        for (int i = 0, n = Math.min(max, list.size()); i < n; i++) {
            if (i > 0) p.append("; ");
            p.append(entry(list.get(i), threshold));
        }
        p.append('\n');
    }

    private static void appendList(StringBuilder p, String label, List<String> list) {
        if (!list.isEmpty()) {
            p.append(label).append(": ").append(String.join("; ", list.subList(0, Math.min(MAX_LIST, list.size())))).append('\n');
        }
    }

    static void apply(@Nullable JSONObject json, List<Track> tracks, @Nullable Track playing, Map<String, Track> songs) {
        if (json == null || !SmartDownloadsPatch.isPatchIncluded()) return;
        String action = json.optString("action").trim();
        if (!isTurnedOn() && !ACTION_RESUME.equals(action)) return;

        SmartDownloadsManager manager = SmartDownloadsManager.getInstance();
        switch (action) {
            case "pause" -> { manager.setEnabled(false); Utils.showToastShort(str("morphe_music_smart_downloads_toast_turned_off")); }
            case ACTION_RESUME -> { manager.setEnabled(true); Utils.showToastShort(str("morphe_music_smart_downloads_toast_turned_on")); }
            case "download_all" -> Utils.runOnBackgroundThread(() -> downloadAll(manager, tracks));
            case "download" -> {
                Track track = findTarget(json, tracks, playing, songs, manager);
                String id = track == null ? null : AskMusicPlaylists.videoId(track);
                if (id == null) { Utils.showToastLong(str("morphe_music_ask_music_not_found")); return; }
                manager.requestDownload(id, track.title(), resolveArtist(track, manager, id), !track.equals(playing));
                Utils.showToastShort(str("morphe_music_smart_downloads_toast_queued_critical"));
            }
            case "pin", "unpin" -> {
                Track track = findTarget(json, tracks, playing, songs, manager);
                String id = track == null ? null : AskMusicPlaylists.videoId(track);
                if (id == null) { Utils.showToastLong(str("morphe_music_ask_music_not_found")); return; }
                boolean pin = "pin".equals(action);
                if (manager.isPinned(id) != pin) manager.togglePin(id, track.title(), resolveArtist(track, manager, id));
                Utils.showToastShort(str(pin ? "morphe_music_smart_downloads_toast_pinned" : "morphe_music_smart_downloads_toast_unpinned"));
            }
            case "", "none" -> {}
            default -> Logger.printDebug(() -> "Unknown action: " + action);
        }
    }

    private static String resolveArtist(Track track, SmartDownloadsManager manager, String videoId) {
        if (!track.artist().isEmpty()) return track.artist();
        SmartDownloadTrack stored = manager.getTrack(videoId);
        return stored != null ? stored.artist : "";
    }

    private static void downloadAll(SmartDownloadsManager manager, List<Track> tracks) {
        int queued = 0;
        for (Track track : tracks) {
            String id = AskMusicPlaylists.videoId(track);
            if (id == null) continue;
            manager.requestDownload(id, track.title(), resolveArtist(track, manager, id), true);
            queued++;
        }
        Utils.showToastShort(queued == 0 ? str("morphe_music_ask_music_not_found")
                : str("morphe_music_smart_downloads_toast_queued_songs", queued));
    }

    @Nullable
    private static Track findTarget(JSONObject json, List<Track> tracks, @Nullable Track playing,
                                    Map<String, Track> songs, SmartDownloadsManager manager) {
        String id = json.optString("videoId").trim();
        if (!id.isEmpty()) {
            Track named = songs.get(id);
            if (named != null) return named;
            SmartDownloadTrack stored = manager.getTrack(id);
            return stored != null ? new Track(stored.title, stored.artist, stored.videoId) : null;
        }
        return tracks.size() == 1 ? tracks.get(0) : playing;
    }
}
