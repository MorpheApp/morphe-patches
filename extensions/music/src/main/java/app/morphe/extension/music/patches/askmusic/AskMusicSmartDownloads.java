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
import java.util.HashMap;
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
import app.morphe.extension.music.shared.metadata.MetadataRules;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.OfflineVideoExporter;

/**
 * Lets the AI of Ask Music answer questions about Smart downloads, and control it.
 */
final class AskMusicSmartDownloads {

    private static final int MAX_DOWNLOADED_SONGS = 20;
    private static final int MAX_OTHER_SONGS = 15;
    private static final int MAX_MATCHING_SONGS = 10;
    private static final int MAX_ARTISTS = 5;
    private static final int MIN_WORD_LENGTH = 3;
    private static final long BYTES_PER_MB = 1024L * 1024L;
    private static final String ACTION_RESUME = "resume";

    private static final String PROMPT = """
            Also add "smartDownloads": {"action": "none", "videoId": ""} to JSON. \
            action: "download" (one song), "download_all" (all songs of tracks), "pin", "unpin", or "pause" \
            only when user asks, else "none". videoId is empty for the only song of tracks, or Playing now \
            if tracks is empty; for any other song use its exact ID without brackets. Never remove downloads. \
            Downloaded songs come from play threshold (65%+ plays >= threshold), like boost (liked with fewer \
            plays), pin, or recommendations/Ask Music (recommended). Never guess from Playing now.
            """;

    private static final String PROMPT_TURNED_OFF = """
            Also add "smartDownloads": {"action": "none"} to JSON. Smart downloads is off; \
            action is "resume" only when the user asks to turn it on.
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
                .append(smart ? "yes, by Smart downloads" : (OfflineVideoExporter.isExportable(videoId) ? "yes, by the user" : "no"));
        if (t != null) {
            if (t.isDownloading) tag.append(", downloading");
            if (t.isPinned) tag.append(", pinned");
            if (t.isLiked) tag.append(", liked");
            if (t.isRecommended) tag.append(", recommended");
            if (t.isExcluded) tag.append(", excluded");
            else tag.append(", plays=").append(getPlays(t));
        }
        return tag.append(']').toString();
    }

    private static String getPlays(SmartDownloadTrack track) {
        return track.playCount + "/" + SmartDownloadsManager.getPlayThreshold();
    }

    static String getPrompt(List<String> searchedTexts) {
        if (!SmartDownloadsPatch.isPatchIncluded()) return "";
        if (!isTurnedOn()) return PROMPT_TURNED_OFF;

        SmartDownloadsManager manager = SmartDownloadsManager.getInstance();
        List<SmartDownloadTrack> tracks = manager.getAllTracksSorted();
        List<SmartDownloadTrack> waiting = new ArrayList<>();
        Set<String> waitingIds = new HashSet<>();
        for (SmartDownloadWorker.QueueItem item : manager.getPendingQueue()) {
            SmartDownloadTrack track = manager.getTrack(item.videoId);
            if (track != null && waitingIds.add(item.videoId)) waiting.add(track);
        }

        List<SmartDownloadTrack> downloaded = new ArrayList<>(), downloading = new ArrayList<>(),
                pinned = new ArrayList<>(), played = new ArrayList<>(), opened = new ArrayList<>(), excluded = new ArrayList<>();
        for (SmartDownloadTrack t : tracks) {
            if (t.isPinned) pinned.add(t);
            if (t.isCached) downloaded.add(t);
            else if (t.isDownloading) downloading.add(t);
            else if (t.isExcluded) excluded.add(t);
            else if (!waitingIds.contains(t.videoId)) (t.playCount > 0 ? played : opened).add(t);
        }
        downloaded.sort(Comparator.comparingLong((SmartDownloadTrack t) -> t.cachedAtMs).reversed());
        played.sort(Comparator.comparingInt((SmartDownloadTrack t) -> t.playCount).thenComparingLong(t -> t.lastPlayedMs).reversed());
        opened.sort(Comparator.comparingLong((SmartDownloadTrack t) -> t.lastPlayedMs).reversed());

        StringBuilder p = new StringBuilder(PROMPT)
                .append("\nSmart downloads: songs=").append(downloaded.size()).append('/').append(SmartDownloadsManager.getMaxSongs())
                .append(", storage=").append(manager.getUsedStorageBytes() / BYTES_PER_MB)
                .append('/').append(SmartDownloadsManager.getMaxStorageBytes() / BYTES_PER_MB).append(" MB")
                .append(", queued=").append(manager.getQueuedCount())
                .append(", wifiOnly=").append(Settings.SMART_DOWNLOADS_WIFI_ONLY.get())
                .append(", likeBoost=").append(Settings.SMART_DOWNLOADS_LIKE_BOOST.get()).append('\n');

        SmartDownloadTrack first = null;
        for (SmartDownloadTrack t : downloaded) if (t.cachedAtMs > 0) first = t;
        if (first != null) appendSongs(p, "First downloaded", List.of(first), 1, true);
        appendSongs(p, "Downloaded (latest first)", downloaded, MAX_DOWNLOADED_SONGS, true);
        appendSongs(p, "Downloading", downloading, MAX_OTHER_SONGS, true);
        appendSongs(p, "Waiting in queue", waiting, MAX_OTHER_SONGS, true);
        appendSongs(p, "Pinned", pinned, MAX_OTHER_SONGS, false);
        appendSongs(p, "Played (not downloaded)", played, MAX_OTHER_SONGS, true);
        appendSongs(p, "Only opened", opened, MAX_OTHER_SONGS, false);
        appendSongs(p, "Excluded", excluded, MAX_OTHER_SONGS, false);

        SmartTasteProfile profile = SmartRecommendationEngine.getInstance().createProfile(tracks);
        append(p, "Most played artists", profile.topArtists(), MAX_ARTISTS);
        append(p, "Styles", List.copyOf(profile.styles()), MAX_OTHER_SONGS);

        List<String> matching = new ArrayList<>();
        for (SmartDownloadTrack t : findMatching(tracks, searchedTexts)) {
            matching.add(t.displayName() + getTag(t.videoId) + " [" + t.videoId + ']');
        }
        append(p, "Known songs matching message", matching, MAX_MATCHING_SONGS);
        return p.toString();
    }

    private static List<SmartDownloadTrack> findMatching(List<SmartDownloadTrack> tracks, List<String> texts) {
        Set<String> words = new HashSet<>();
        for (String text : texts) {
            for (String w : MetadataRules.normalizeForCatalog(text, false).split(" ")) {
                if (w.length() >= MIN_WORD_LENGTH) words.add(w);
            }
        }
        if (words.isEmpty()) return List.of();
        Map<SmartDownloadTrack, Integer> matches = new HashMap<>();
        for (SmartDownloadTrack t : tracks) {
            String names = MetadataRules.normalizeForCatalog(t.title + ' ' + t.artist, false);
            int c = 0;
            for (String w : words) if (names.contains(w)) c++;
            if (c > 0) matches.put(t, c);
        }
        List<SmartDownloadTrack> out = new ArrayList<>(matches.keySet());
        out.sort(Comparator.comparingInt((SmartDownloadTrack t) -> matches.get(t)).reversed());
        return out.subList(0, Math.min(MAX_MATCHING_SONGS, out.size()));
    }

    private static void appendSongs(StringBuilder p, String label, List<SmartDownloadTrack> tracks, int max, boolean details) {
        List<String> songs = new ArrayList<>();
        for (SmartDownloadTrack t : tracks.subList(0, Math.min(max, tracks.size()))) {
            String meta = details ? formatMeta(t) : (t.isLiked ? " (liked)" : "");
            songs.add(t.displayName() + meta + " [" + t.videoId + ']');
        }
        append(p, label, songs, max);
    }

    private static String formatMeta(SmartDownloadTrack t) {
        StringBuilder m = new StringBuilder();
        if (t.isLiked) m.append("liked, ");
        if (t.isRecommended) m.append("recommended, ");
        if (t.isPinned) m.append("pinned, ");
        m.append(getPlays(t));
        return " (" + m + ')';
    }

    private static void append(StringBuilder p, String label, List<String> texts, int max) {
        if (!texts.isEmpty()) {
            p.append(label).append(": ").append(String.join("; ", texts.subList(0, Math.min(max, texts.size())))).append('\n');
        }
    }

    static void apply(@Nullable JSONObject json, List<Track> tracks, boolean hasPickedSongs,
                      @Nullable Track playing, Map<String, Track> songs) {
        if (json == null || !SmartDownloadsPatch.isPatchIncluded()) return;
        String action = json.optString("action").trim();
        if (!isTurnedOn() && !ACTION_RESUME.equals(action)) return;

        SmartDownloadsManager manager = SmartDownloadsManager.getInstance();
        switch (action) {
            case "pause" -> { manager.setEnabled(false); Utils.showToastShort(str("morphe_music_smart_downloads_toast_turned_off")); }
            case ACTION_RESUME -> { manager.setEnabled(true); Utils.showToastShort(str("morphe_music_smart_downloads_toast_turned_on")); }
            case "download_all" -> Utils.runOnBackgroundThread(() -> downloadAll(manager, tracks));
            case "download" -> {
                Track track = findTarget(json, tracks, hasPickedSongs, playing, songs);
                String id = track == null ? null : AskMusicPlaylists.videoId(track);
                if (id == null) { Utils.showToastLong(str("morphe_music_ask_music_not_found")); return; }
                manager.requestDownload(id, track.title(), track.artist(), !track.equals(playing));
                Utils.showToastShort(str("morphe_music_smart_downloads_toast_queued_critical"));
            }
            case "pin", "unpin" -> {
                Track track = findTarget(json, tracks, hasPickedSongs, playing, songs);
                String id = track == null ? null : AskMusicPlaylists.videoId(track);
                if (id == null) { Utils.showToastLong(str("morphe_music_ask_music_not_found")); return; }
                boolean pin = "pin".equals(action);
                if (manager.isPinned(id) != pin) manager.togglePin(id, track.title(), track.artist());
                Utils.showToastShort(str(pin ? "morphe_music_smart_downloads_toast_pinned" : "morphe_music_smart_downloads_toast_unpinned"));
            }
            case "", "none" -> {}
            default -> Logger.printDebug(() -> "Unknown action: " + action);
        }
    }

    private static void downloadAll(SmartDownloadsManager manager, List<Track> tracks) {
        int queued = 0;
        for (Track t : tracks) {
            String id = AskMusicPlaylists.videoId(t);
            if (id == null) continue;
            manager.requestDownload(id, t.title(), t.artist(), true);
            queued++;
        }
        Utils.showToastShort(queued == 0 ? str("morphe_music_ask_music_not_found")
                : str("morphe_music_smart_downloads_toast_queued_songs", queued));
    }

    @Nullable
    private static Track findTarget(JSONObject json, List<Track> tracks, boolean hasPickedSongs,
                                    @Nullable Track playing, Map<String, Track> songs) {
        String id = json.optString("videoId").trim();
        if (!id.isEmpty()) {
            Track named = songs.get(id);
            if (named != null) return named;
            SmartDownloadTrack known = SmartDownloadsManager.getInstance().getTrack(id);
            return known == null ? null : new Track(known.title, known.artist, id);
        }
        if (tracks.size() == 1) return tracks.get(0);
        return hasPickedSongs ? null : playing;
    }
}
