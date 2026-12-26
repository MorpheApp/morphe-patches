/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7079
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.askmusic;

import static app.morphe.extension.shared.StringRef.str;

import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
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
 * Lets the AI of Ask Music read Smart downloads state/listening tiers and control it.
 */
final class AskMusicSmartDownloads {

    private static final int MAX_DOWNLOADED = 30;
    private static final int MAX_LIST = 10;
    private static final int MAX_ARTISTS = 5;
    private static final long BYTES_PER_MB = 1024L * 1024L;
    private static final String ACTION_RESUME = "resume";

    private static final String PROMPT = """
            Also add "smartDownloads": {"action": "none", "videoId": ""} to the JSON object. \
            action is "download" (the picked song or Playing now), "download_all" (all songs of tracks), \
            "pin", "unpin" or "pause", only when the user asks, or else "none". \
            videoId is empty for the picked song or Playing now, or else the exact [id] of a song below. \
            You cannot remove downloads. Never guess downloaded/played/opened songs from Playing now; \
            use only [downloaded=yes] tags and the exact lists below.
            """;

    private static final String PROMPT_TURNED_OFF = """
            Also add "smartDownloads": {"action": "none"} to the JSON object. Smart downloads is turned off, \
            so you cannot download songs, and do not know which ones are downloaded. \
            action is "resume" only when the user asks to turn on Smart downloads.
            """;

    private AskMusicSmartDownloads() {}

    private static boolean isTurnedOn() {
        return SmartDownloadsPatch.isPatchIncluded() && Settings.SMART_DOWNLOADS.get();
    }

    static String getTag(String videoId) {
        if (!isTurnedOn() || videoId.isEmpty()) return "";

        SmartDownloadTrack track = SmartDownloadsManager.getInstance().getTrack(videoId);
        boolean smart = track != null && track.isCached;
        StringBuilder tag = new StringBuilder(" [downloaded=");
        if (smart) {
            tag.append("yes, by Smart downloads");
        } else {
            tag.append(OfflineVideoExporter.isExportable(videoId) ? "yes, by the user" : "no");
        }
        if (track != null) {
            if (track.isDownloading) tag.append(", downloading now");
            if (track.isPinned) tag.append(", pinned");
            if (track.isExcluded) tag.append(", excluded");
            else if (!smart && !track.isDownloading) {
                tag.append(track.playCount > 0
                        ? ", plays=" + track.playCount + '/' + SmartDownloadsManager.getPlayThreshold()
                        : ", opened 0/" + SmartDownloadsManager.getPlayThreshold());
            }
        }
        return tag.append(']').toString();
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

        List<SmartDownloadTrack> downloaded = new ArrayList<>();
        List<SmartDownloadTrack> played = new ArrayList<>();
        List<SmartDownloadTrack> opened = new ArrayList<>();
        List<String> pinned = new ArrayList<>();
        List<String> downloading = new ArrayList<>();
        List<String> excluded = new ArrayList<>();
        SmartDownloadTrack first = null;

        for (SmartDownloadTrack t : tracks) {
            if (t.isCached) {
                downloaded.add(t);
                if (first == null || (t.cachedAtMs > 0 && (first.cachedAtMs <= 0 || t.cachedAtMs < first.cachedAtMs))) {
                    first = t;
                }
            }
            if (t.isPinned && pinned.size() < MAX_LIST) pinned.add(entry(t, null));
            if (t.isDownloading && downloading.size() < MAX_LIST) downloading.add(entry(t, null));
            if (t.isExcluded) {
                if (excluded.size() < MAX_LIST) excluded.add(t.displayName());
            } else if (!t.isCached && !t.isDownloading && !pendingIds.contains(t.videoId)) {
                if (t.playCount > 0) played.add(t);
                else opened.add(t);
            }
        }

        downloaded.sort(Comparator.comparingLong((SmartDownloadTrack t) -> t.cachedAtMs).reversed());
        played.sort(Comparator.comparingInt((SmartDownloadTrack t) -> t.playCount)
                .thenComparingLong(t -> t.lastPlayedMs).reversed());
        opened.sort(Comparator.comparingLong((SmartDownloadTrack t) -> t.lastPlayedMs).reversed());

        StringBuilder p = new StringBuilder(PROMPT)
                .append("\nSmart downloads: songs=").append(downloaded.size())
                .append('/').append(SmartDownloadsManager.getMaxSongs())
                .append(", storage=").append(manager.getUsedStorageBytes() / BYTES_PER_MB)
                .append('/').append(SmartDownloadsManager.getMaxStorageBytes() / BYTES_PER_MB).append(" MB")
                .append(", queued=").append(manager.getQueuedCount())
                .append(", wifiOnly=").append(Settings.SMART_DOWNLOADS_WIFI_ONLY.get()).append('\n');
        if (first != null) p.append("First downloaded: ").append(entry(first, null)).append('\n');

        appendTracks(p, "downloadedSongs (latest first)", downloaded, MAX_DOWNLOADED, null);
        appendList(p, "Downloading", downloading);
        appendList(p, "Waiting in queue", waiting);
        appendList(p, "Pinned", pinned);
        appendTracks(p, "Played (not downloaded yet)", played, MAX_LIST, threshold);
        appendTracks(p, "Opened only (0/" + threshold + ", not 65% played)", opened, MAX_LIST, null);
        appendList(p, "Excluded", excluded);

        SmartTasteProfile profile = SmartRecommendationEngine.getInstance().createProfile(tracks);
        appendNames(p, "Most played artists", profile.topArtists(), MAX_ARTISTS);
        appendNames(p, "Styles", List.copyOf(profile.styles()), MAX_LIST);
        return p.toString();
    }

    private static String entry(SmartDownloadTrack t, @Nullable Integer threshold) {
        return t.displayName()
                + (threshold != null ? " (" + t.playCount + '/' + threshold + ')' : "")
                + " [" + t.videoId + ']';
    }

    private static void appendTracks(StringBuilder p, String label, List<SmartDownloadTrack> list,
                                     int max, @Nullable Integer threshold) {
        if (list.isEmpty()) return;
        p.append(label).append(": ");
        for (int i = 0, n = Math.min(max, list.size()); i < n; i++) {
            if (i > 0) p.append("; ");
            p.append(entry(list.get(i), threshold));
        }
        p.append('\n');
    }

    private static void appendList(StringBuilder p, String label, List<String> list) {
        appendNames(p, label, list, MAX_LIST);
    }

    private static void appendNames(StringBuilder p, String label, List<String> names, int max) {
        if (names.isEmpty()) return;
        p.append(label).append(": ")
                .append(String.join("; ", names.subList(0, Math.min(max, names.size())))).append('\n');
    }

    static void apply(@Nullable JSONObject json, List<Track> tracks, @Nullable Track playing,
                      Map<String, Track> songs) {
        if (json == null || !SmartDownloadsPatch.isPatchIncluded()) return;
        String action = json.optString("action").trim();
        if (!isTurnedOn() && !ACTION_RESUME.equals(action)) return;

        SmartDownloadsManager manager = SmartDownloadsManager.getInstance();
        switch (action) {
            case "pause" -> {
                manager.setEnabled(false);
                Utils.showToastShort(str("morphe_music_smart_downloads_toast_turned_off"));
            }
            case ACTION_RESUME -> {
                manager.setEnabled(true);
                Utils.showToastShort(str("morphe_music_smart_downloads_toast_turned_on"));
            }
            case "download_all" -> Utils.runOnBackgroundThread(() -> downloadAll(manager, tracks));
            case "download" -> {
                Track track = findTarget(json, tracks, playing, songs, manager);
                String videoId = track == null ? null : AskMusicPlaylists.videoId(track);
                if (videoId == null) {
                    Utils.showToastLong(str("morphe_music_ask_music_not_found"));
                    return;
                }
                String artist = resolveArtist(track, manager, videoId);
                manager.requestDownload(videoId, track.title(), artist, !track.equals(playing));
                Utils.showToastShort(str("morphe_music_smart_downloads_toast_queued_critical"));
            }
            case "pin", "unpin" -> {
                Track track = findTarget(json, tracks, playing, songs, manager);
                String videoId = track == null ? null : AskMusicPlaylists.videoId(track);
                if (videoId == null) {
                    Utils.showToastLong(str("morphe_music_ask_music_not_found"));
                    return;
                }
                boolean pin = "pin".equals(action);
                if (manager.isPinned(videoId) != pin) {
                    manager.togglePin(videoId, track.title(), resolveArtist(track, manager, videoId));
                }
                Utils.showToastShort(str(pin
                        ? "morphe_music_smart_downloads_toast_pinned"
                        : "morphe_music_smart_downloads_toast_unpinned"));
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
            String videoId = AskMusicPlaylists.videoId(track);
            if (videoId == null) continue;
            manager.requestDownload(videoId, track.title(), resolveArtist(track, manager, videoId), true);
            queued++;
        }
        Utils.showToastShort(queued == 0
                ? str("morphe_music_ask_music_not_found")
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
