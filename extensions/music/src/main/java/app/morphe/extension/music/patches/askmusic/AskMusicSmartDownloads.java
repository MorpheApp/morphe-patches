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
import java.util.List;
import java.util.Map;

import app.morphe.extension.music.patches.askmusic.AskMusicData.Track;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadTrack;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsManager;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsPatch;
import app.morphe.extension.music.patches.smartdownloads.SmartRecommendationEngine;
import app.morphe.extension.music.patches.smartdownloads.SmartTasteProfile;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.OfflineVideoExporter;

/**
 * Lets the AI of Ask Music answer questions about Smart downloads, and control it.
 * <p>
 * The AI is only told about the songs while Smart downloads is on.
 */
final class AskMusicSmartDownloads {

    /** Names of downloaded songs sent to the AI. */
    private static final int MAX_DOWNLOADED_SONGS = 30;
    private static final int MAX_OTHER_SONGS = 10;
    private static final int MAX_ARTISTS = 5;
    private static final long BYTES_PER_MB = 1024L * 1024L;

    private static final String ACTION_RESUME = "resume";

    private static final String PROMPT = """
            Also add "smartDownloads": {"action": "none", "videoId": ""} to the JSON object. \
            action is "download" (the picked song or Playing now), "download_all" (all songs of tracks), \
            "pin", "unpin" or "pause", only when the user asks for it, or else "none". \
            videoId is empty for the picked song or Playing now, or else the exact videoId of another song below. \
            You cannot remove downloads. A song is downloaded if its line has [downloaded=yes] or it is in \
            downloadedSongs. Never guess what is downloaded from Playing now.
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
        if (!isTurnedOn()) return "";

        SmartDownloadTrack track = SmartDownloadsManager.getInstance().getTrack(videoId);
        final boolean smart = track != null && track.isCached;
        StringBuilder tag = new StringBuilder(" [downloaded=");
        if (smart) {
            tag.append("yes, by Smart downloads");
        } else {
            tag.append(OfflineVideoExporter.isExportable(videoId) ? "yes, by the user" : "no");
        }
        if (track != null && track.isDownloading) tag.append(", downloading now");
        if (track != null && track.isPinned) tag.append(", pinned");
        return tag.append(']').toString();
    }

    /**
     * @return The part of the prompt about Smart downloads, or an empty string if it is not included.
     */
    static String getPrompt() {
        if (!SmartDownloadsPatch.isPatchIncluded()) return "";
        if (!isTurnedOn()) return PROMPT_TURNED_OFF;

        SmartDownloadsManager manager = SmartDownloadsManager.getInstance();
        List<SmartDownloadTrack> tracks = manager.getAllTracksSorted();
        List<SmartDownloadTrack> downloaded = new ArrayList<>();
        List<String> pinned = new ArrayList<>();
        List<String> downloading = new ArrayList<>();
        for (SmartDownloadTrack track : tracks) {
            if (track.isCached) downloaded.add(track);
            if (track.isPinned) pinned.add(track.displayName());
            if (track.isDownloading) downloading.add(track.displayName());
        }
        downloaded.sort(Comparator.comparingLong((SmartDownloadTrack track) -> track.cachedAtMs).reversed());
        List<String> names = new ArrayList<>();
        for (SmartDownloadTrack track : downloaded) names.add(track.displayName());

        StringBuilder prompt = new StringBuilder(PROMPT)
                .append("\nSmart downloads: songs=").append(names.size())
                .append('/').append(SmartDownloadsManager.getMaxSongs())
                .append(", storage=").append(manager.getUsedStorageBytes() / BYTES_PER_MB)
                .append('/').append(SmartDownloadsManager.getMaxStorageBytes() / BYTES_PER_MB).append(" MB")
                .append(", queued=").append(manager.getQueuedCount())
                .append(", wifiOnly=").append(Settings.SMART_DOWNLOADS_WIFI_ONLY.get()).append('\n');
        if (!names.isEmpty()) {
            prompt.append("First downloaded: ").append(names.get(names.size() - 1)).append('\n');
        }
        appendNames(prompt, "downloadedSongs, the latest first", names, MAX_DOWNLOADED_SONGS);
        appendNames(prompt, "Pinned", pinned, MAX_OTHER_SONGS);
        appendNames(prompt, "Downloading", downloading, MAX_OTHER_SONGS);

        SmartTasteProfile profile = SmartRecommendationEngine.getInstance().createProfile(tracks);
        appendNames(prompt, "Most played artists", profile.topArtists(), MAX_ARTISTS);
        appendNames(prompt, "Styles of the played songs", List.copyOf(profile.styles()), MAX_OTHER_SONGS);
        return prompt.toString();
    }

    private static void appendNames(StringBuilder prompt, String label, List<String> names, int maxNames) {
        if (names.isEmpty()) return;
        prompt.append(label).append(": ")
                .append(String.join("; ", names.subList(0, Math.min(maxNames, names.size())))).append('\n');
    }

    /**
     * Does what the AI answered. Called on a background thread.
     *
     * @param tracks The songs the AI picked.
     * @param songs  The songs the AI was given, by video ID.
     */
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
            // Finds the songs that were not searched yet, which would delay the reply.
            case "download_all" -> Utils.runOnBackgroundThread(() -> downloadAll(manager, tracks));
            case "download" -> {
                Track track = findTarget(json, tracks, playing, songs);
                String videoId = track == null ? null : AskMusicPlaylists.videoId(track);
                if (videoId == null) {
                    Utils.showToastLong(str("morphe_music_ask_music_not_found"));
                    return;
                }
                manager.requestDownload(videoId, track.title(), track.artist(), !track.equals(playing));
                Utils.showToastShort(str("morphe_music_smart_downloads_toast_queued_critical"));
            }
            case "pin", "unpin" -> {
                Track track = findTarget(json, tracks, playing, songs);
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
     */
    @Nullable
    private static Track findTarget(JSONObject json, List<Track> tracks, @Nullable Track playing,
                                    Map<String, Track> songs) {
        Track named = songs.get(json.optString("videoId").trim());
        if (named != null) return named;
        return tracks.size() == 1 ? tracks.get(0) : playing;
    }
}
