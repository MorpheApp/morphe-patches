/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6183
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.storage;

import android.content.Context;
import android.net.Uri;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.InputStream;
import java.util.List;

import app.morphe.extension.music.patches.lyrics.LyricsDirectories;
import app.morphe.extension.music.patches.lyrics.LyricsMatch;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.parsers.LRCParser;
import app.morphe.extension.music.patches.lyrics.parsers.TTMLParser;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.utils.AtomicFiles;
import app.morphe.extension.shared.utils.StreamUtils;

/**
 * Lyrics files the user imported, one per video id. Both TTML and LRC files are accepted; the
 * format is sniffed from the content, and the file is kept as it was picked and parsed again on
 * every load, so parser fixes apply to files imported earlier.
 */
public final class ImportedLyricsStore {

    public static final String PROVIDER_NAME = "Imported";

    private static final String TTML_EXTENSION = ".ttml";
    private static final String LRC_EXTENSION = ".lrc";
    private static final String BOM = "\uFEFF";
    private static final long MAX_FILE_BYTES = 8L * 1024 * 1024;

    private ImportedLyricsStore() {
    }

    /**
     * Reads and parses the file, and keeps it for the video id if it holds lyrics. Replaces a
     * file imported earlier for the same video id. Blocks on file IO.
     *
     * @return The parsed lyrics, or null if the file could not be read or has no lyrics.
     */
    @Nullable
    public static Lyrics importFile(String videoId, Uri uri, TrackInfo track) {
        Utils.verifyOffMainThread();
        Context context = Utils.getContext();
        if (context == null || !isSafeVideoId(videoId)) {
            return null;
        }

        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) {
                Logger.printInfo(() -> "Could not open the lyrics file: " + uri);
                return null;
            }
            String text = stripBom(StreamUtils.readText(in, MAX_FILE_BYTES));
            Lyrics parsed = parse(text);
            if (parsed == null || !LyricsMatch.isValidLyrics(parsed, track)) {
                Logger.printInfo(() -> "The picked file has no usable lyrics: " + uri);
                return null;
            }

            final boolean isTtml = looksLikeTtml(text);
            File file = fileFor(videoId, isTtml);
            if (file == null) {
                Logger.printInfo(() -> "The imported lyrics directory is not available");
                return null;
            }
            AtomicFiles.writeText(file, text);
            // Remove a file of the other format, which load would otherwise pick up first.
            File other = fileFor(videoId, !isTtml);
            if (other != null && other.isFile()) {
                Utils.deleteQuietly(other);
            }
            return parsed;
        } catch (Exception ex) {
            Logger.printException(() -> "importFile failure", ex);
            return null;
        }
    }

    /**
     * Blocks on file IO.
     *
     * @return The lyrics imported for the video id, or null if there are none.
     */
    @Nullable
    public static Lyrics load(@Nullable String videoId) {
        if (!isSafeVideoId(videoId)) {
            return null;
        }
        File file = fileFor(videoId);
        if (file == null || !file.isFile() || file.length() > MAX_FILE_BYTES) {
            return null;
        }
        try {
            return parse(stripBom(StreamUtils.readText(file)));
        } catch (Exception ex) {
            Logger.printException(() -> "load failure", ex);
            return null;
        }
    }

    /** Removes the imported slot of a video id, in either format. Blocks on file IO. */
    public static boolean delete(@Nullable String videoId) {
        if (!isSafeVideoId(videoId)) {
            return false;
        }
        boolean deleted = false;
        for (boolean isTtml : new boolean[]{true, false}) {
            File file = fileFor(videoId, isTtml);
            if (file != null && file.isFile()) {
                deleted |= file.delete();
            }
        }
        return deleted;
    }

    @Nullable
    private static Lyrics parse(String text) {
        Lyrics lyrics;
        if (looksLikeTtml(text)) {
            lyrics = TTMLParser.ttmlToLyrics(text, PROVIDER_NAME, null);
        } else {
            List<LyricsLine> parsed = LRCParser.parseSynced(text, false);
            if (parsed.isEmpty()) {
                return null;
            }
            lyrics = new Lyrics(parsed, PROVIDER_NAME, true,
                    null, null, null, null, null, text, "lrc", null, null, null);
        }
        return lyrics == null || lyrics.isEmpty() ? null : lyrics;
    }

    private static boolean looksLikeTtml(String text) {
        String trimmed = text.trim();
        return trimmed.startsWith("<?xml") || trimmed.startsWith("<tt");
    }

    /** The file of a video id in the given format. */
    @Nullable
    private static File fileFor(String videoId, boolean isTtml) {
        File directory = LyricsDirectories.directory(LyricsDirectories.IMPORTED);
        if (directory == null) {
            return null;
        }
        return new File(directory, videoId + (isTtml ? TTML_EXTENSION : LRC_EXTENSION));
    }

    /** The imported file of a video id, in either format. */
    @Nullable
    private static File fileFor(String videoId) {
        File ttml = fileFor(videoId, true);
        return ttml == null || ttml.isFile() ? ttml : fileFor(videoId, false);
    }

    /** Whether the video id is usable as a file name inside the imported directory. */
    private static boolean isSafeVideoId(@Nullable String videoId) {
        return videoId != null && !videoId.isEmpty()
                && videoId.indexOf('/') < 0 && videoId.indexOf('\\') < 0
                && !videoId.equals(".") && !videoId.equals("..");
    }

    private static String stripBom(String text) {
        return text.startsWith(BOM) ? text.substring(BOM.length()) : text;
    }
}
