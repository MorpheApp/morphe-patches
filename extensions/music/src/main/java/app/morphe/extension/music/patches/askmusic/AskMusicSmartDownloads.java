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
 * <p>
 * The AI is only told about the songs while Smart downloads is on.
 */
final class AskMusicSmartDownloads {

    /** Songs of each list sent to the AI. */
    private static final int MAX_DOWNLOADED_SONGS = 20;
    private static final int MAX_OTHER_SONGS = 15;
    private static final int MAX_MATCHING_SONGS = 10;
    private static final int MAX_ARTISTS = 5;
    /** Shorter words are in too many titles. */
    private static final int MIN_WORD_LENGTH = 3;
    private static final long BYTES_PER_MB = 1024L * 1024L;

    private static final String ACTION_RESUME = "resume";

    private static final String PROMPT = """
            Also add "smartDownloads": {"action": "none", "videoId": ""} to the JSON object. \
            action is "download" (one song), "download_all" (all songs of tracks), \
            "pin", "unpin" or "pause", only when the user asks for it, or else "none". \
            videoId is empty for the only song of tracks, or for Playing now if tracks is empty. For any other song \
            it is the exact ID below, without the brackets. \
            You cannot remove downloads. A song is downloaded if its line has [downloaded=yes] or it is in \
            Downloaded. Never guess what is downloaded from Playing now.
            """;

    private static final String PROMPT_TURNED_OFF = """
            Also add "smartDownloads": {"action": "none"} to the JSON object. Smart downloads is turned off, \
            so you cannot download songs, and do not know which ones are downloaded. \
            action is "resume" only when the user asks to turn on Smart downloads.
            """;

    private AskMusicSmartDownloads() {
    }

    private static boolean isTurnedOn() {
        return SmartDownloadsPatch.isPatchIncluded() && Settings.SMART_DOWNLOADS.get();
    }

    /**
     * @return Text after a song in the prompt, or an empty string while Smart downloads is off.
     */
    static String getTag(String videoId) {
        if (!isTurnedOn() || videoId.isEmpty()) return "";

        SmartDownloadTrack track = SmartDownloadsManager.getInstance().getTrack(videoId);
        final boolean smart = track != null && track.isCached;
        StringBuilder tag = new StringBuilder(" [downloaded=");
        if (smart) {
            tag.append("yes, by Smart downloads");
        } else {
            tag.append(OfflineVideoExporter.isExportable(videoId) ? "yes, by the user" : "no");
        }
        if (track != null) {
            if (track.isDownloading) tag.append(", downloading now");
            if (track.isPinned) tag.append(", pinned");
            if (track.isExcluded) {
                tag.append(", excluded");
            } else if (!smart && !track.isDownloading) {
                tag.append(", plays=").append(getPlays(track));
            }
        }
        return tag.append(']').toString();
    }

    private static String getPlays(SmartDownloadTrack track) {
        return track.playCount + "/" + SmartDownloadsManager.getPlayThreshold();
    }

    /**
     * @param searchedTexts The message of the user and what is searched for it, to find the songs they are about.
     * @return The part of the prompt about Smart downloads, or an empty string if it is not included.
     */
    static String getPrompt(List<String> searchedTexts) {
        if (!SmartDownloadsPatch.isPatchIncluded()) return "";
        if (!isTurnedOn()) return PROMPT_TURNED_OFF;

        SmartDownloadsManager manager = SmartDownloadsManager.getInstance();
        List<SmartDownloadTrack> tracks = manager.getAllTracksSorted();
        // In the order of the queue.
        List<SmartDownloadTrack> waiting = new ArrayList<>();
        Set<String> waitingIds = new HashSet<>();
        for (SmartDownloadWorker.QueueItem item : manager.getPendingQueue()) {
            SmartDownloadTrack track = manager.getTrack(item.videoId);
            if (track != null && waitingIds.add(item.videoId)) waiting.add(track);
        }
        List<SmartDownloadTrack> downloaded = new ArrayList<>();
        List<SmartDownloadTrack> downloading = new ArrayList<>();
        List<SmartDownloadTrack> pinned = new ArrayList<>();
        List<SmartDownloadTrack> played = new ArrayList<>();
        List<SmartDownloadTrack> opened = new ArrayList<>();
        List<SmartDownloadTrack> excluded = new ArrayList<>();
        for (SmartDownloadTrack track : tracks) {
            if (track.isPinned) pinned.add(track);

            if (track.isCached) {
                downloaded.add(track);
            } else if (track.isDownloading) {
                downloading.add(track);
            } else if (track.isExcluded) {
                excluded.add(track);
            } else if (!waitingIds.contains(track.videoId)) {
                (track.playCount > 0 ? played : opened).add(track);
            }
        }
        downloaded.sort(Comparator.comparingLong((SmartDownloadTrack track) -> track.cachedAtMs).reversed());
        played.sort(Comparator.comparingInt((SmartDownloadTrack track) -> track.playCount)
                .thenComparingLong(track -> track.lastPlayedMs).reversed());
        opened.sort(Comparator.comparingLong((SmartDownloadTrack track) -> track.lastPlayedMs).reversed());

        StringBuilder prompt = new StringBuilder(PROMPT)
                .append("\nSmart downloads: songs=").append(downloaded.size())
                .append('/').append(SmartDownloadsManager.getMaxSongs())
                .append(", storage=").append(manager.getUsedStorageBytes() / BYTES_PER_MB)
                .append('/').append(SmartDownloadsManager.getMaxStorageBytes() / BYTES_PER_MB).append(" MB")
                .append(", queued=").append(manager.getQueuedCount())
                .append(", wifiOnly=").append(Settings.SMART_DOWNLOADS_WIFI_ONLY.get()).append('\n');

        SmartDownloadTrack firstDownloaded = null;
        for (SmartDownloadTrack track : downloaded) {
            // The time is not known for songs that were downloaded before it was saved.
            if (track.cachedAtMs > 0) firstDownloaded = track;
        }
        if (firstDownloaded != null) appendSongs(prompt, "First downloaded", List.of(firstDownloaded), 1, false);
        appendSongs(prompt, "Downloaded, the latest first", downloaded, MAX_DOWNLOADED_SONGS, false);
        appendSongs(prompt, "Downloading", downloading, MAX_OTHER_SONGS, false);
        appendSongs(prompt, "Waiting in the queue", waiting, MAX_OTHER_SONGS, false);
        appendSongs(prompt, "Pinned", pinned, MAX_OTHER_SONGS, false);
        appendSongs(prompt, "Played, but not downloaded", played, MAX_OTHER_SONGS, true);
        appendSongs(prompt, "Only opened", opened, MAX_OTHER_SONGS, false);
        appendSongs(prompt, "Excluded from Smart downloads", excluded, MAX_OTHER_SONGS, false);

        SmartTasteProfile profile = SmartRecommendationEngine.getInstance().createProfile(tracks);
        append(prompt, "Most played artists", profile.topArtists(), MAX_ARTISTS);
        append(prompt, "Styles of the played songs", List.copyOf(profile.styles()), MAX_OTHER_SONGS);

        // The lists above only have some of the songs.
        List<String> matching = new ArrayList<>();
        for (SmartDownloadTrack track : findMatching(tracks, searchedTexts)) {
            matching.add(track.displayName() + getTag(track.videoId) + " [" + track.videoId + ']');
        }
        append(prompt, "Known songs with words of the message", matching, MAX_MATCHING_SONGS);
        return prompt.toString();
    }

    /**
     * @return The songs with the most words of the texts in their title and artist.
     */
    private static List<SmartDownloadTrack> findMatching(List<SmartDownloadTrack> tracks, List<String> texts) {
        Set<String> words = new HashSet<>();
        for (String text : texts) {
            for (String word : MetadataRules.normalizeForCatalog(text, false).split(" ")) {
                if (word.length() >= MIN_WORD_LENGTH) words.add(word);
            }
        }

        Map<SmartDownloadTrack, Integer> matches = new HashMap<>();
        for (SmartDownloadTrack track : tracks) {
            String names = MetadataRules.normalizeForCatalog(track.title + ' ' + track.artist, false);
            int count = 0;
            for (String word : words) {
                if (names.contains(word)) count++;
            }
            if (count > 0) matches.put(track, count);
        }
        List<SmartDownloadTrack> matching = new ArrayList<>(matches.keySet());
        matching.sort(Comparator.comparingInt((SmartDownloadTrack track) -> matches.get(track)).reversed());
        return matching.subList(0, Math.min(MAX_MATCHING_SONGS, matching.size()));
    }

    private static void appendSongs(StringBuilder prompt, String label, List<SmartDownloadTrack> tracks,
                                    int maxSongs, boolean showPlays) {
        List<String> songs = new ArrayList<>();
        for (SmartDownloadTrack track : tracks.subList(0, Math.min(maxSongs, tracks.size()))) {
            songs.add(track.displayName() + (showPlays ? " (plays=" + getPlays(track) + ')' : "")
                    + " [" + track.videoId + ']');
        }
        append(prompt, label, songs, maxSongs);
    }

    private static void append(StringBuilder prompt, String label, List<String> texts, int maxTexts) {
        if (texts.isEmpty()) return;
        prompt.append(label).append(": ")
                .append(String.join("; ", texts.subList(0, Math.min(maxTexts, texts.size())))).append('\n');
    }

    /**
     * Does what the AI answered. Called on a background thread.
     *
     * @param tracks         The songs the AI picked that are on YouTube Music.
     * @param hasPickedSongs If the AI picked songs, including those that are not on YouTube Music.
     * @param songs          The songs the AI was given or picked, by video ID.
     */
    static void apply(@Nullable JSONObject json, List<Track> tracks, boolean hasPickedSongs,
                      @Nullable Track playing, Map<String, Track> songs) {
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
            // Finds the songs that were not searched yet, which would delay the reply.
            case "download_all" -> Utils.runOnBackgroundThread(() -> downloadAll(manager, tracks));
            case "download" -> {
                Track track = findTarget(json, tracks, hasPickedSongs, playing, songs);
                String videoId = track == null ? null : AskMusicPlaylists.videoId(track);
                if (videoId == null) {
                    Utils.showToastLong(str("morphe_music_ask_music_not_found"));
                    return;
                }
                manager.requestDownload(videoId, track.title(), track.artist(), !track.equals(playing));
                Utils.showToastShort(str("morphe_music_smart_downloads_toast_queued_critical"));
            }
            case "pin", "unpin" -> {
                Track track = findTarget(json, tracks, hasPickedSongs, playing, songs);
                String videoId = track == null ? null : AskMusicPlaylists.videoId(track);
                if (videoId == null) {
                    Utils.showToastLong(str("morphe_music_ask_music_not_found"));
                    return;
                }
                final boolean pin = action.equals("pin");
                if (manager.isPinned(videoId) != pin) manager.togglePin(videoId, track.title(), track.artist());
                Utils.showToastShort(str(pin
                        ? "morphe_music_smart_downloads_toast_pinned"
                        : "morphe_music_smart_downloads_toast_unpinned"));
            }
            case "", "none" -> {
            }
            default -> Logger.printDebug(() -> "Unknown action: " + action);
        }
    }

    private static void downloadAll(SmartDownloadsManager manager, List<Track> tracks) {
        int queued = 0;
        for (Track track : tracks) {
            String videoId = AskMusicPlaylists.videoId(track);
            if (videoId == null) continue;
            manager.requestDownload(videoId, track.title(), track.artist(), true);
            queued++;
        }
        Utils.showToastShort(queued == 0
                ? str("morphe_music_ask_music_not_found")
                : str("morphe_music_smart_downloads_toast_queued_songs", queued));
    }

    /**
     * @return The song the AI named by its video ID, or else the only song it picked, or else the playing song.
     *         Null if it named or picked other songs, so no action is done on the wrong song.
     */
    @Nullable
    private static Track findTarget(JSONObject json, List<Track> tracks, boolean hasPickedSongs,
                                    @Nullable Track playing, Map<String, Track> songs) {
        String videoId = json.optString("videoId").trim();
        if (!videoId.isEmpty()) {
            Track named = songs.get(videoId);
            if (named != null) return named;
            SmartDownloadTrack known = SmartDownloadsManager.getInstance().getTrack(videoId);
            return known == null ? null : new Track(known.title, known.artist, videoId);
        }
        if (tracks.size() == 1) return tracks.get(0);
        return hasPickedSongs ? null : playing;
    }
}
