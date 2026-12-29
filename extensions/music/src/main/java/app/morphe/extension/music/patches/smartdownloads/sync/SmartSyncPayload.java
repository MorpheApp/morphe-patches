/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7246
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.smartdownloads.sync;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.zip.GZIPInputStream;

import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.utils.HashUtils;
import app.morphe.extension.shared.utils.StreamUtils;

/**
 * The songs of a backup, and the text they are saved as in the description of a playlist:
 * compressed JSON between two markers.
 */
public final class SmartSyncPayload {

    public static final int FLAG_CACHED = 1;
    public static final int FLAG_LIKED = 1 << 1;
    public static final int FLAG_PINNED = 1 << 2;
    public static final int FLAG_PROTECTED = 1 << 3;
    public static final int FLAG_EXCLUDED = 1 << 4;
    public static final int FLAG_RECOMMENDED = 1 << 5;

    static final String MARKER_START = "---MORPHE_SYNC_V1---";
    static final String MARKER_END = "---END---";
    /**
     * Tells a user who opens the playlist what it is. Never read, and not translated as it's not shown in the app.
     */
    private static final String DESCRIPTION_HEADER = "Morphe Smart Downloads Cloud Backup (Do not edit)\n";

    /**
     * YouTube allows 5000 characters.
     */
    static final int MAX_DESCRIPTION_LENGTH = 4800;
    /**
     * Far more than a description of a backup can hold.
     */
    private static final int MAX_JSON_BYTES = 512 * 1024;
    private static final int FORMAT_VERSION = 1;

    private static final int MAX_TITLE_LENGTH = 36;
    private static final int MAX_ARTIST_LENGTH = 24;

    /**
     * The first songs are the last ones to be left out if the songs do not fit.
     */
    private static final Comparator<SyncTrack> BY_IMPORTANCE = Comparator
            .comparing((SyncTrack track) -> !track.hasFlag(FLAG_PINNED | FLAG_PROTECTED))
            .thenComparing(track -> !track.hasFlag(FLAG_CACHED))
            .thenComparing(Comparator.comparingLong(SyncTrack::lastPlayedSec).reversed());

    /**
     * Songs that are saved with their names, from the most to the fewest names.
     */
    private static final List<Predicate<SyncTrack>> NAMED_TRACKS = List.of(
            track -> true,
            track -> track.hasFlag(FLAG_CACHED),
            track -> false
    );

    /**
     * @param title Can be empty or shortened, as is the artist.
     */
    public record SyncTrack(String videoId, int flags, int playCount, int activeDayCount,
                            long lastPlayedSec, String title, String artist) {

        /**
         * @return If the song has any of the flags.
         */
        public boolean hasFlag(int flag) {
            return (flags & flag) != 0;
        }

        /**
         * Adds what another backup knows about this song. Only this one tells if the song is excluded,
         * as playing a song again includes it again.
         */
        private SyncTrack mergedWith(SyncTrack other) {
            return new SyncTrack(
                    videoId,
                    hasFlag(FLAG_EXCLUDED) ? flags : (flags | other.flags) & ~FLAG_EXCLUDED,
                    Math.max(playCount, other.playCount),
                    Math.max(activeDayCount, other.activeDayCount),
                    Math.max(lastPlayedSec, other.lastPlayedSec),
                    title.isEmpty() ? other.title : title,
                    artist.isEmpty() ? other.artist : artist
            );
        }
    }

    /**
     * @param songCount The number of songs that fit in the description.
     */
    record Description(String text, int songCount) {
    }

    /**
     * Songs by their video id.
     */
    public final Map<String, SyncTrack> tracks = new LinkedHashMap<>();
    /**
     * When the backup was made, by the clock of the device that made it.
     */
    public final long createdSec;

    public SmartSyncPayload(long createdSec) {
        this.createdSec = createdSec;
    }

    public void add(SyncTrack track) {
        tracks.put(track.videoId(), track);
    }

    /**
     * @return The songs of both, where a song in both keeps the state of {@code songs}.
     */
    public static SmartSyncPayload merge(SmartSyncPayload songs, SmartSyncPayload other) {
        SmartSyncPayload merged = new SmartSyncPayload(songs.createdSec);
        merged.tracks.putAll(songs.tracks);
        for (SyncTrack track : other.tracks.values()) {
            merged.tracks.merge(track.videoId(), track, SyncTrack::mergedWith);
        }
        return merged;
    }

    /**
     * If the songs do not fit, the names are left out first, and then the least important songs.
     */
    Description encode() throws IOException, JSONException {
        List<SyncTrack> sorted = new ArrayList<>(tracks.values());
        sorted.sort(BY_IMPORTANCE);

        for (Predicate<SyncTrack> isNamed : NAMED_TRACKS) {
            String text = encode(sorted, isNamed);
            if (text.length() <= MAX_DESCRIPTION_LENGTH) return new Description(text, sorted.size());
        }

        Description longest = new Description(encode(List.of(), track -> false), 0);
        int tooMany = sorted.size();
        while (tooMany - longest.songCount() > 1) {
            final int songCount = (tooMany + longest.songCount()) / 2;
            String text = encode(sorted.subList(0, songCount), track -> false);
            if (text.length() <= MAX_DESCRIPTION_LENGTH) {
                longest = new Description(text, songCount);
            } else {
                tooMany = songCount;
            }
        }
        return longest;
    }

    private String encode(List<SyncTrack> songs, Predicate<SyncTrack> isNamed) throws IOException, JSONException {
        JSONArray array = new JSONArray();
        for (SyncTrack track : songs) {
            JSONArray item = new JSONArray()
                    .put(track.videoId())
                    .put(track.flags())
                    .put(track.playCount())
                    .put(track.activeDayCount())
                    .put(track.lastPlayedSec());
            if (isNamed.test(track)) {
                item.put(shorten(track.title(), MAX_TITLE_LENGTH));
                item.put(shorten(track.artist(), MAX_ARTIST_LENGTH));
            }
            array.put(item);
        }
        byte[] json = new JSONObject()
                .put("v", FORMAT_VERSION)
                .put("ts", createdSec)
                .put("t", array)
                .toString()
                .getBytes(StandardCharsets.UTF_8);
        return DESCRIPTION_HEADER
                + MARKER_START + '\n'
                + Base64.getEncoder().encodeToString(StreamUtils.compressGzip(json)) + '\n'
                + MARKER_END;
    }

    private static String shorten(String text, int maxLength) {
        if (text.length() <= maxLength) return text;
        // Half of an emoji cannot be saved.
        final boolean splitsPair = Character.isHighSurrogate(text.charAt(maxLength - 1));
        return text.substring(0, splitsPair ? maxLength - 1 : maxLength);
    }

    static boolean hasMarkers(String text) {
        return text.contains(MARKER_START) && text.contains(MARKER_END);
    }

    /**
     * @param description Can be anything, as the user can edit it.
     * @return The backup, or null if the text has none that can be read.
     */
    @Nullable
    static SmartSyncPayload decode(String description) {
        final int markerIndex = description.indexOf(MARKER_START);
        if (markerIndex < 0) return null;
        final int start = markerIndex + MARKER_START.length();
        final int end = description.indexOf(MARKER_END, start);
        if (end < 0) return null;

        JSONObject root;
        // Ignores line breaks.
        try (InputStream json = new GZIPInputStream(new ByteArrayInputStream(
                Base64.getMimeDecoder().decode(description.substring(start, end))))) {
            root = new JSONObject(StreamUtils.readText(json, MAX_JSON_BYTES));
        } catch (IOException | JSONException | IllegalArgumentException ex) {
            // Without the message, which can have the songs of the user.
            Logger.printInfo(() -> "Backup is damaged: " + ex.getClass().getSimpleName());
            return null;
        }

        final int version = root.optInt("v");
        if (version != FORMAT_VERSION) {
            Logger.printInfo(() -> "Backup has an unknown format: " + version);
            return null;
        }

        SmartSyncPayload payload = new SmartSyncPayload(root.optLong("ts"));
        JSONArray array = root.optJSONArray("t");
        for (int i = 0, length = array == null ? 0 : array.length(); i < length; i++) {
            JSONArray item = array.optJSONArray(i);
            // The id is also used as a file name.
            if (item == null || !VideoInformation.isVideoId(item.optString(0))) continue;
            payload.add(new SyncTrack(
                    item.optString(0),
                    item.optInt(1),
                    Math.max(0, item.optInt(2)),
                    Math.max(0, item.optInt(3)),
                    Math.max(0, item.optLong(4)),
                    item.optString(5),
                    item.optString(6)
            ));
        }
        return payload;
    }

    /**
     * @return A hash that changes if a song was added, removed, played or changed by the user.
     */
    String getContentHash() {
        StringBuilder content = new StringBuilder();
        for (SyncTrack track : new TreeMap<>(tracks).values()) {
            content.append(track.videoId()).append(':').append(track.flags()).append(':')
                    .append(track.playCount()).append(';');
        }
        return HashUtils.hashHex(HashUtils.SHA_256, content.toString());
    }
}
