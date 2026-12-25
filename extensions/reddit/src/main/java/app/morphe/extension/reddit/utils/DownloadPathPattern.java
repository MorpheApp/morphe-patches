/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.utils;

import android.os.Environment;

import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import app.morphe.extension.shared.Utils;

/**
 * Download folders and the subfolder and file name pattern.
 * <p>
 * The part of a pattern after the last separator is the file name, and the part before it are subfolders,
 * such as "{subreddit}/{author}_{date}". A pattern that ends with a separator keeps Reddit's file names.
 */
public final class DownloadPathPattern {

    public static final String TOKEN_ACCOUNT = "{account}";
    public static final String TOKEN_SUBREDDIT = "{subreddit}";
    public static final String TOKEN_AUTHOR = "{author}";
    public static final String TOKEN_POST_ID = "{postid}";
    public static final String TOKEN_TITLE = "{title}";
    public static final String TOKEN_INDEX = "{index}";
    public static final String TOKEN_TYPE = "{type}";
    public static final String TOKEN_ORIGINAL = "{original}";
    public static final String TOKEN_DATE = "{date}";
    public static final String TOKEN_TIME = "{time}";
    public static final String[] TOKENS = {
            TOKEN_ACCOUNT, TOKEN_SUBREDDIT, TOKEN_AUTHOR, TOKEN_POST_ID, TOKEN_TITLE,
            TOKEN_INDEX, TOKEN_TYPE, TOKEN_ORIGINAL, TOKEN_DATE, TOKEN_TIME
    };

    private static final String UNKNOWN_TOKEN_VALUE = "unknown";

    /**
     * Titles have up to 300 characters.
     */
    private static final int MAX_TITLE_LENGTH = 60;

    /**
     * File systems only allow names of up to 255 bytes. This leaves room for the extension, the number that
     * is added to duplicate names, and the prefix of files that are not finished downloading.
     */
    private static final int MAX_NAME_BYTES = 200;

    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd", Locale.US);
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HHmmss", Locale.US);

    /**
     * Shared folders where the media store allows both images and videos without storage permissions.
     */
    public static final String[] ROOT_FOLDERS = {
            Environment.DIRECTORY_DOWNLOADS,
            Environment.DIRECTORY_PICTURES,
            Environment.DIRECTORY_DCIM
    };

    /**
     * Null values are replaced with {@link #UNKNOWN_TOKEN_VALUE}.
     */
    public record Values(@Nullable String account, @Nullable String subreddit, @Nullable String author,
                         @Nullable String postId, @Nullable String title, int index, @Nullable String type,
                         @Nullable String original, LocalDateTime time) {
    }

    /**
     * @param subfolder Empty if the pattern has no subfolder.
     * @param fileName  Empty if the pattern keeps Reddit's file names. It has no extension.
     */
    public record Expanded(String subfolder, String fileName) {
    }

    private DownloadPathPattern() {
    }

    public static Expanded expand(String pattern, Values values) {
        final int separatorIndex = pattern.lastIndexOf('/');
        return new Expanded(
                expandPath(pattern.substring(0, Math.max(separatorIndex, 0)), values),
                expandName(pattern.substring(separatorIndex + 1), values)
        );
    }

    /**
     * @return Reddit's file name for a time, without an extension.
     */
    public static String getRedditFileName(LocalDateTime time) {
        return "RDT_" + time.format(DATE_FORMAT) + "_" + time.format(TIME_FORMAT);
    }

    /**
     * @return The folder in a root folder with normalized separators and the system's root folder name,
     *         or null if it's not in one of the {@link #ROOT_FOLDERS}.
     */
    @Nullable
    public static String normalizeFolder(String folder) {
        StringBuilder normalized = new StringBuilder();
        for (String segment : folder.split("/")) {
            segment = sanitizeName(segment);
            if (segment.isEmpty() || segment.equals(".")) continue;
            if (segment.equals("..")) return null;

            if (Utils.isEmpty(normalized)) {
                segment = getRootFolder(segment);
                if (segment == null) return null;
            } else {
                normalized.append('/');
            }

            normalized.append(segment);
        }

        return Utils.isEmpty(normalized) ? null : normalized.toString();
    }

    /**
     * Replaces characters that file systems of shared storage don't allow.
     */
    private static String sanitizeName(String name) {
        return name.replaceAll("[\\\\:*?\"<>|\\p{Cntrl}]", "_").trim();
    }

    private static String expandPath(String pattern, Values values) {
        StringBuilder path = new StringBuilder();
        for (String segment : pattern.split("/")) {
            String name = expandName(segment, values);
            if (name.isEmpty()) continue;

            if (Utils.isNotEmpty(path)) path.append('/');
            path.append(name);
        }
        return path.toString();
    }

    /**
     * @param pattern Pattern of one folder or file name, without separators.
     * @return The name, or an empty string if it can't be used as a name.
     */
    private static String expandName(String pattern, Values values) {
        String name = expandTokens(pattern, values);
        if (name.contains(TOKEN_TITLE)) {
            // Shorten the title and not the tokens after it, such as the index that keeps names unique.
            // Replaced last, because a title can contain the text of another token.
            final int otherBytes = getByteCount(name.replace(TOKEN_TITLE, ""));
            String title = shortenTitle(values.title, MAX_NAME_BYTES - otherBytes);
            name = name.replace(TOKEN_TITLE, getTokenValue(title));
        }

        name = shorten(sanitizeName(name), MAX_NAME_BYTES, MAX_NAME_BYTES).trim();
        return name.equals(".") || name.equals("..") ? "" : name;
    }

    /**
     * Expands all tokens except {@link #TOKEN_TITLE}.
     */
    private static String expandTokens(String pattern, Values values) {
        String expanded = values.index > 1
                ? pattern.replace(TOKEN_INDEX, String.valueOf(values.index))
                : pattern.replaceAll("[-_ .]\\{index\\}|\\{index\\}[-_ .]|\\{index\\}", "");
        return expanded
                .replace(TOKEN_ACCOUNT, getTokenValue(values.account))
                .replace(TOKEN_SUBREDDIT, getTokenValue(values.subreddit))
                .replace(TOKEN_AUTHOR, getTokenValue(values.author))
                .replace(TOKEN_POST_ID, getTokenValue(values.postId))
                .replace(TOKEN_TYPE, getTokenValue(values.type))
                .replace(TOKEN_ORIGINAL, getTokenValue(values.original))
                .replace(TOKEN_DATE, values.time.format(DATE_FORMAT))
                .replace(TOKEN_TIME, values.time.format(TIME_FORMAT));
    }

    @Nullable
    private static String shortenTitle(@Nullable String title, int maxBytes) {
        if (title == null) return null;

        // Names that start with a dot are hidden from the gallery,
        // and SD cards don't support folders that end with a dot.
        return shorten(title.replaceFirst("^[.\\s]+", ""), MAX_TITLE_LENGTH, maxBytes)
                .replaceFirst("[.\\s]+$", "");
    }

    /**
     * Shortens text without cutting an emoji in half.
     */
    private static String shorten(String text, int maxLength, int maxBytes) {
        int end = 0;
        int bytes = 0;
        while (end < text.length()) {
            final int nextEnd = text.offsetByCodePoints(end, 1);
            bytes += getByteCount(text.substring(end, nextEnd));
            if (nextEnd > maxLength || bytes > maxBytes) break;
            end = nextEnd;
        }
        return text.substring(0, end);
    }

    private static int getByteCount(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    private static String getTokenValue(@Nullable String value) {
        if (value == null || value.isEmpty()) return UNKNOWN_TOKEN_VALUE;
        // Token values must not create subfolders.
        return value.replace('/', '_');
    }

    @Nullable
    private static String getRootFolder(String segment) {
        for (String root : ROOT_FOLDERS) {
            if (root.equalsIgnoreCase(segment)) {
                return root;
            }
        }
        return null;
    }
}
