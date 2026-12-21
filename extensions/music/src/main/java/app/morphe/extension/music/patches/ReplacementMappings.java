/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6279
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;

import java.net.URI;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Saved song replacements of this device. Each source video ID maps to the queue renderer
 * of its replacement, which holds everything needed to show and play the replacement.
 */
final class ReplacementMappings {
    private static final String PREFERENCES_NAME = "morphe_music_song_replacements";
    private static final Pattern VIDEO_ID = Pattern.compile("[A-Za-z0-9_-]{11}");
    private static final int MAX_RENDERER_BYTES = 128 * 1024;
    private static final int MAX_ARTWORK_WIDTH = 512;

    // Fields of the queue renderer (PlaylistPanelVideoRenderer).
    private static final int RENDERER_TITLE = 1;
    private static final int RENDERER_SHORT_BYLINE = 2;
    private static final int RENDERER_THUMBNAILS = 3;
    private static final int RENDERER_LENGTH = 4;
    private static final int RENDERER_NAVIGATION = 7;
    private static final int RENDERER_VIDEO_ID = 10;
    private static final int RENDERER_LONG_BYLINE = 12;
    private static final int RENDERER_MENU = 19;
    private static final int MENU_RENDERER = 66_439_850;
    private static final int WATCH_ENDPOINT = 48_687_757;
    private static final int THUMBNAIL_URL = 1;
    private static final int THUMBNAIL_WIDTH = 2;

    record Track(String title, String artist, String artwork, long seconds) {
        String subtitle() {
            long remainder = seconds % 60;
            return artist + " • " + seconds / 60 + (remainder < 10 ? ":0" : ":") + remainder;
        }
    }

    record Selection(String target, Track track, byte[] renderer) {}

    @Nullable
    private static SharedPreferences preferences;
    private static final Map<String, Selection> selections = new HashMap<>();

    /**
     * Changes on every save, restore and clear, so cached renders know they are outdated.
     */
    static volatile long version;

    private ReplacementMappings() {
    }

    static boolean isVideoId(@Nullable String id) {
        return id != null && VIDEO_ID.matcher(id).matches();
    }

    private static boolean load() {
        if (preferences != null) return true;
        Context context = Utils.getContext();
        if (context == null) return false;
        preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE);
        for (var saved : preferences.getAll().entrySet()) {
            if (!(saved.getValue() instanceof String encoded)) continue;
            try {
                Selection selection = selection(saved.getKey(), Base64.getDecoder().decode(encoded));
                if (selection != null) selections.put(saved.getKey(), selection);
            } catch (IllegalArgumentException ex) {
                Logger.printException(() -> "Invalid saved song replacement: " + saved.getKey(), ex);
            }
        }
        return true;
    }

    static synchronized boolean isEmpty() {
        return !load() || selections.isEmpty();
    }

    @Nullable
    static synchronized Selection selection(String source) {
        return load() ? selections.get(source) : null;
    }

    @Nullable
    static String target(String source) {
        Selection selection = selection(source);
        return selection == null ? null : selection.target();
    }

    /**
     * @return If the renderer is a valid replacement and was saved.
     */
    static synchronized boolean put(String source, String target, @Nullable byte[] renderer) {
        if (!load() || renderer == null || source.equals(target)) return false;
        Selection selection = selection(source, renderer);
        if (selection == null || !selection.target().equals(target)) return false;

        preferences.edit().putString(source, Base64.getEncoder().encodeToString(renderer)).apply();
        selections.put(source, selection);
        changed(source);
        return true;
    }

    static synchronized void remove(String source) {
        if (!load()) return;
        preferences.edit().remove(source).apply();
        selections.remove(source);
        changed(source);
    }

    static synchronized void clear() {
        if (!load()) return;
        preferences.edit().clear().apply();
        selections.clear();
        changed(null);
    }

    private static void changed(@Nullable String source) {
        version++;
        ManualSongReplacementPatch.queueChanged();
        Utils.runOnMainThread(() -> PlaylistShelfBinding.refresh(source));
    }

    /**
     * @return The replacement held by a queue renderer, or null if the renderer is incomplete.
     */
    @Nullable
    private static Selection selection(String source, byte[] renderer) {
        if (!isVideoId(source) || renderer.length > MAX_RENDERER_BYTES) return null;
        try {
            var row = new ProtoMessage(renderer);
            String target = row.stringField(RENDERER_VIDEO_ID);
            if (!isVideoId(target) || source.equals(target)
                    || !target.equals(row.messagePath(RENDERER_NAVIGATION, WATCH_ENDPOINT).stringField(1))
                    || row.messagePath(RENDERER_MENU, MENU_RENDERER).isEmpty()) return null;

            Track track = track(row);
            return track == null ? null : new Selection(target, track, renderer);
        } catch (IllegalArgumentException ex) {
            Logger.printDebug(() -> "Invalid replacement renderer", ex);
            return null;
        }
    }

    @Nullable
    private static Track track(ProtoMessage row) {
        long seconds = seconds(text(row.messageField(RENDERER_LENGTH)));
        var byline = row.messageField(RENDERER_LONG_BYLINE);
        if (byline.isEmpty()) byline = row.messageField(RENDERER_SHORT_BYLINE);
        // The short byline can end with a bullet and the duration.
        String artist = text(byline).split(" • ", 2)[0].trim();
        String title = text(row.messageField(RENDERER_TITLE));

        String artwork = "";
        long width = 0;
        for (var image : row.messageField(RENDERER_THUMBNAILS).repeatedMessageField(1)) {
            String url = image.stringField(THUMBNAIL_URL);
            long imageWidth = image.varintField(THUMBNAIL_WIDTH);
            if (isHttps(url) && (artwork.isEmpty() || imageWidth > width && imageWidth <= MAX_ARTWORK_WIDTH)) {
                artwork = url;
                width = imageWidth;
            }
        }

        return seconds <= 0 || title.isBlank() || artist.isBlank() || artwork.isEmpty()
                ? null : new Track(title, artist, artwork, seconds);
    }

    private static String text(ProtoMessage text) {
        String runs = AndroidAutoBrowseResponseParser.textRuns(text);
        // Accessibility label, used by some renderers instead of runs.
        return runs.isEmpty() ? text.stringField(4) : runs;
    }

    /**
     * @return Seconds of a duration such as 3:05 or 1:02:03, or 0 if it is not a duration.
     */
    private static long seconds(String duration) {
        if (!duration.matches("\\d{1,3}(:\\d{2}){1,2}")) return 0;
        String[] parts = duration.split(":");
        long seconds = Integer.parseInt(parts[0]);
        for (int i = 1; i < parts.length; i++) {
            int value = Integer.parseInt(parts[i]);
            if (value >= 60) return 0;
            seconds = seconds * 60 + value;
        }
        return seconds;
    }

    private static boolean isHttps(String url) {
        try {
            URI uri = URI.create(url);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }
}
