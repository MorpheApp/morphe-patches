/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3114
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.series;

import static app.morphe.extension.youtube.series.TrackerModels.Episode;
import static app.morphe.extension.youtube.series.TrackerModels.Progress;
import static app.morphe.extension.youtube.series.TrackerModels.Series;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.youtube.patches.VideoInformation;

/**
 * Series library backup. Does not include consents, account identities or YouTube History state.
 */
final class LibraryBackup {
    static final int MAX_CHARS = 8 * 1024 * 1024;
    static final int MAX_SERIES = 500, MAX_EPISODES = 50_000;

    record Data(List<Series> series) {
        Data {
            series = Collections.unmodifiableList(series);
        }
    }

    static String encode(List<Series> library) {
        try {
            if (library.size() > MAX_SERIES) throw invalid();
            int episodeCount = 0;
            for (Series s : library) episodeCount += s.episodes().size();
            if (episodeCount > MAX_EPISODES) throw invalid();
            JSONObject document = new JSONObject().put("format", "series-tracker")
                    .put("version", 1);
            JSONArray series = new JSONArray();
            JSONObject progress = new JSONObject();
            for (Series s : library) {
                JSONObject row = new JSONObject()
                        .put("id", s.id())
                        .put("name", s.name())
                        .put("complete", s.complete())
                        .put("reverse", s.reverseOrder())
                        .put("hideWatched", s.hideWatched())
                        .put("hiddenEpisodes", new JSONArray(s.hiddenEpisodeIds()))
                        .put("watchedOnAdvance", s.watchedOnAdvance())
                        .put("cursor", s.cursorId())
                        .put("ordinal", s.cursorOrdinal())
                        .put("cursorValid", s.cursorRevision() == s.revision())
                        .put("bookmark", s.bookmarkId())
                        .put("startHere", s.startHere())
                        .put("fetchedAt", s.fetchedAt())
                        .put("activity", s.activity())
                        .put("recovery", s.recoveryId());
                JSONArray episodes = new JSONArray();
                List<Episode> ordered = new ArrayList<>(s.episodes());
                ordered.sort(Comparator.comparingInt(e -> e.ordinal));
                for (Episode e : ordered) {
                    episodes.put(new JSONObject()
                            .put("ordinal", e.ordinal)
                            .put("id", e.videoId)
                            .put("title", e.title)
                            .put("info", e.videoInfo)
                            .put("duration", e.durationMs)
                            .put("available", e.available));
                }
                row.put("episodes", episodes);
                series.put(row);
                for (Progress p : s.progress().values()) {
                    progress.put(p.videoId(),
                            new JSONObject()
                                    .put("position", p.positionMs())
                                    .put("duration", p.durationMs())
                                    .put("completed", p.autoCompleted())
                                    .put("override", p.override().name())
                                    .put("playedAt", p.playedAt()));
                }
            }
            String text = document.put("series", series).put("progress", progress).toString();
            if (text.length() > MAX_CHARS) {
                throw invalid();
            }
            return text;
        } catch (JSONException ex) {
            throw invalid(ex);
        }
    }

    static Data decode(String text) {
        if (text == null || text.length() > MAX_CHARS) throw invalid();
        try {
            JSONObject doc = new JSONObject(text);
            if (!"series-tracker".equals(doc.getString("format")) || doc.getInt("version") != 1)
                throw invalid();
            JSONArray rows = doc.getJSONArray("series");
            JSONObject positions = doc.getJSONObject("progress");
            if (rows.length() > MAX_SERIES || positions.length() > MAX_EPISODES) throw invalid();
            List<Series> series = new ArrayList<>();
            Set<String> playlistIds = new HashSet<>();
            int count = 0;
            for (int i = 0; i < rows.length(); i++) {
                JSONObject r = rows.getJSONObject(i);
                String id = string(r, "id", 128);
                if (!id.matches("[A-Za-z0-9_-]{2,128}") || !playlistIds.add(id)) throw invalid();
                String name = string(r, "name", 2048);
                if (name.trim().isEmpty()) throw invalid();
                String cursor = video(r, "cursor"), bookmark = video(r, "bookmark");
                JSONArray entries = r.getJSONArray("episodes");
                count += entries.length();
                if (count > MAX_EPISODES) throw invalid();
                List<Episode> episodes = new ArrayList<>();
                Set<String> references = new HashSet<>();
                if (!cursor.isEmpty()) references.add(cursor);
                if (!bookmark.isEmpty()) references.add(bookmark);
                int previous = 0;
                for (int j = 0; j < entries.length(); j++) {
                    JSONObject e = entries.getJSONObject(j);
                    int ordinal = e.getInt("ordinal");
                    if (ordinal <= previous || ordinal > 1_000_000) throw invalid();
                    previous = ordinal;
                    String video = video(e, "id");
                    if (!video.isEmpty()) references.add(video);
                    boolean available = e.getBoolean("available");
                    if (available && video.isEmpty()) throw invalid();
                    episodes.add(
                            new Episode(
                                    ordinal,
                                    video,
                                    string(e, "title", 2048),
                                    duration(e, "duration"),
                                    available,
                                    string(e, "info", 240)));
                }
                // Missing in backups of earlier versions.
                JSONArray hidden = r.optJSONArray("hiddenEpisodes");
                Set<String> hiddenEpisodes = new HashSet<>();
                if (hidden != null) {
                    if (hidden.length() > MAX_EPISODES) throw invalid();
                    for (int j = 0; j < hidden.length(); j++) {
                        String video = hidden.getString(j);
                        if (!VideoInformation.isVideoId(video)) throw invalid();
                        hiddenEpisodes.add(video);
                    }
                }
                Map<String, Progress> progress = new HashMap<>();
                for (String video : references) {
                    JSONObject p = positions.optJSONObject(video);
                    if (p == null) continue;
                    long duration = duration(p, "duration"), position = duration(p, "position");
                    if (duration > 0 && position > duration) throw invalid();
                    progress.put(
                            video,
                            new Progress(
                                    video,
                                    position,
                                    duration,
                                    p.getBoolean("completed"),
                                    TrackerModels.Override.valueOf(p.getString("override")),
                                    timestamp(p, "playedAt"),
                                    0));
                }
                boolean complete = r.getBoolean("complete");
                if (!complete && !episodes.isEmpty()) throw invalid();
                int ordinal = r.getInt("ordinal");
                if (ordinal < -1 || ordinal > 1_000_000) throw invalid();
                Series restored =
                        new Series(
                                id,
                                name,
                                "",
                                complete ? 1 : 0,
                                cursor,
                                ordinal,
                                r.getBoolean("cursorValid") ? (complete ? 1 : 0) : -1,
                                bookmark,
                                complete ? "complete" : "bookmark",
                                "",
                                timestamp(r, "fetchedAt"),
                                timestamp(r, "activity"),
                                episodes,
                                progress,
                                r.getBoolean("startHere"),
                                0,
                                r.getBoolean("reverse"),
                                r.getBoolean("hideWatched"),
                                // Missing in backups of earlier versions.
                                r.optBoolean("watchedOnAdvance"),
                                video(r, "recovery"),
                                hiddenEpisodes);
                series.add(restored);
            }
            return new Data(series);
        } catch (JSONException | IllegalArgumentException ex) {
            throw invalid(ex);
        }
    }

    private static String string(JSONObject object, String key, int limit) throws JSONException {
        Object raw = object.get(key);
        if (!(raw instanceof String) || ((String) raw).length() > limit) throw invalid();
        return (String) raw;
    }

    private static String video(JSONObject object, String key) throws JSONException {
        String value = string(object, key, 11);
        if (!value.isEmpty() && !VideoInformation.isVideoId(value)) throw invalid();
        return value;
    }

    private static long duration(JSONObject object, String key) throws JSONException {
        long value = object.getLong(key);
        if (value < 0 || value > 604_800_000L) throw invalid();
        return value;
    }

    private static long timestamp(JSONObject object, String key) throws JSONException {
        long value = object.getLong(key);
        if (value < 0 || value > 32_503_680_000_000L) throw invalid();
        return value;
    }

    private static IllegalArgumentException invalid() {
        return invalid(null);
    }

    private static IllegalArgumentException invalid(@Nullable Exception cause) {
        return new IllegalArgumentException("morphe_series_tracker_error_backup_invalid", cause);
    }

    private LibraryBackup() {}
}
