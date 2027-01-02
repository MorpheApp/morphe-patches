/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7441
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.discordrpc;

import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;

/**
 * Excluded author IDs for Discord Rich Presence.
 * Each entry can be a channel ID, a handle, or a link to the artist/channel page.
 */
final class ExcludedAuthors {

    private static final Pattern CHANNEL_ID = Pattern.compile("UC[0-9A-Za-z_-]{22}");
    private static final Pattern HANDLE = Pattern.compile("@[0-9A-Za-z._-]+");

    private ExcludedAuthors() {
    }

    // Catalog tracks are uploaded by the artist Topic channel, so @yeat and
    // @Yeat-Topic must match each other.
    static String normalizeHandle(String handle) {
        String normalized = handle.toLowerCase(Locale.ROOT);
        if (normalized.endsWith("-topic")) {
            normalized = normalized.substring(0, normalized.length() - "-topic".length());
        }
        return normalized;
    }

    static Set<String> parseIds(String setting) {
        Set<String> ids = new HashSet<>();
        for (String line : setting.split("\\R")) {
            String entry = line.strip();
            if (entry.isEmpty()) continue;
            Matcher id = CHANNEL_ID.matcher(entry);
            if (id.find()) {
                ids.add(id.group());
                continue;
            }
            Matcher handle = HANDLE.matcher(entry);
            if (handle.find()) {
                ids.add(normalizeHandle(handle.group()));
            }
        }
        return ids;
    }

    /**
     * @return The author channel ID or handle for a video, from the public oEmbed endpoint.
     * Null if it cannot be found. Cached per video.
     */
    static final class AuthorInfo {
        @Nullable final String id;
        @Nullable final String name;
        AuthorInfo(@Nullable String id, @Nullable String name) { this.id = id; this.name = name; }
    }

    private static final ConcurrentHashMap<String, AuthorInfo> AUTHOR_BY_VIDEO = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, String> NAME_BY_HANDLE = new ConcurrentHashMap<>();

    @Nullable
    static AuthorInfo authorForVideo(String videoId) {
        AuthorInfo cached = AUTHOR_BY_VIDEO.get(videoId);
        if (cached != null) return cached;

        String authorId = null;
        String authorName = null;
        try {
            URL url = new URL("https://www.youtube.com/oembed?format=json&url="
                    + "https://www.youtube.com/watch?v=" + videoId);
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            StringBuilder body = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) body.append(line);
            }
            JSONObject json = new JSONObject(body.toString());
            String authorUrl = json.optString("author_url");
            authorName = json.optString("author_name");
            if (authorName != null && authorName.endsWith(" - Topic")) {
                authorName = authorName.substring(0, authorName.length() - " - Topic".length());
            }
            Matcher id = CHANNEL_ID.matcher(authorUrl);
            if (id.find()) {
                authorId = id.group();
            } else {
                Matcher handle = HANDLE.matcher(authorUrl);
                if (handle.find()) authorId = normalizeHandle(handle.group());
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not look up author ID for " + videoId, ex);
        }
        AuthorInfo info = new AuthorInfo(authorId, authorName);
        AUTHOR_BY_VIDEO.put(videoId, info);
        return info;
    }

    /**
     * @return Display name for a handle, from its channel page title. Cached.
     * Catalog tracks belong to the Topic channel, whose ID differs from the
     * artist channel ID, so handle entries are matched by resolved name.
     */
    @Nullable
    static String nameForHandle(String handle) {
        String cached = NAME_BY_HANDLE.get(handle);
        if (cached != null) return cached.isEmpty() ? null : cached;
        String name = null;
        try {
            URL url = new URL("https://www.youtube.com/" + handle);
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            connection.setRequestProperty("User-Agent", "Mozilla/5.0");
            StringBuilder body = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                char[] buffer = new char[8192];
                int read;
                while ((read = reader.read(buffer)) > 0 && body.length() < 200_000) {
                    body.append(buffer, 0, read);
                }
            }
            for (String pattern : new String[]{
                    "<title>([^<]+) - YouTube</title>",
                    "property=\"og:title\" content=\"([^\"]+)\"",
                    "\"channelName\":\"([^\"]+)\"",
                    "\"title\":\"([^\"]+)\",\"channelId\""}) {
                Matcher title = Pattern.compile(pattern).matcher(body);
                if (title.find()) {
                    name = title.group(1).strip();
                    break;
                }
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not resolve handle " + handle, ex);
        }
        NAME_BY_HANDLE.put(handle, name == null ? "" : name);
        return name;
    }

    static boolean matches(Set<String> excludedIds, @Nullable AuthorInfo author,
                           @Nullable String trackAuthor) {
        if (author == null) author = new AuthorInfo(null, trackAuthor);
        if (author.name == null && trackAuthor != null) {
            author = new AuthorInfo(author.id, trackAuthor);
        }
        if (author.id != null && excludedIds.contains(author.id)) return true;
        for (String entry : excludedIds) {
            if (!entry.startsWith("@")) continue;
            if (author.name != null) {
                String handleName = entry.substring(1).replaceAll("[^0-9A-Za-z]", "");
                String authorName = author.name.replaceAll("[^0-9A-Za-z]", "");
                if (handleName.equalsIgnoreCase(authorName)) return true;
                // Handles often append a short suffix to the name, such as
                // @travisscottxx for Travis Scott.
                String handleLower = handleName.toLowerCase(java.util.Locale.ROOT);
                String authorLower = authorName.toLowerCase(java.util.Locale.ROOT);
                if (authorLower.length() >= 4
                        && handleLower.startsWith(authorLower)
                        && handleLower.length() - authorLower.length() <= 3) return true;
                String resolved = nameForHandle(entry);
                if (resolved != null && resolved.equalsIgnoreCase(author.name)) return true;
            }
        }
        return false;
    }
}
