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

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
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
    private static final long MAX_TTML_BYTES = 8L * 1024 * 1024;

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
                Logger.printInfo(() -> "Could not open the TTML file: " + uri);
                return null;
            }
            String text = stripBom(readFully(in));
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
            // Remove the other format's slot so switching formats cannot leave a stale copy that
            // load() would pick up first.
            File other = fileFor(videoId, !isTtml);
            if (other != null && other.isFile()) {
                Utils.deleteQuietly(other);
            }
            writeAtomically(file, text.getBytes(StandardCharsets.UTF_8));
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
        if (file == null || !file.isFile() || file.length() > MAX_TTML_BYTES) {
            return null;
        }
        try {
            return parse(stripBom(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)));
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
        File directory = LyricsDirectories.directory(LyricsDirectories.IMPORTED);
        if (directory == null) {
            return false;
        }
        boolean deleted = false;
        for (String extension : new String[]{TTML_EXTENSION, LRC_EXTENSION}) {
            File file = new File(directory, videoId + extension);
            if (file.isFile()) {
                deleted |= file.delete();
            }
        }
        return deleted;
    }

    @Nullable
    private static Lyrics parse(String text) {
        final Lyrics lyrics;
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
        final String trimmed = text.trim();
        return trimmed.startsWith("<?xml") || trimmed.startsWith("<tt");
    }

    /** Picks the slot used for import, replacing whichever slot the video id already had. */
    @Nullable
    private static File fileFor(String videoId, boolean isTtml) {
        File directory = LyricsDirectories.directory(LyricsDirectories.IMPORTED);
        if (directory == null) {
            return null;
        }
        return new File(directory, videoId + (isTtml ? TTML_EXTENSION : LRC_EXTENSION));
    }

    /** Finds the existing slot of a video id, regardless of format. */
    @Nullable
    private static File fileFor(String videoId) {
        File directory = LyricsDirectories.directory(LyricsDirectories.IMPORTED);
        if (directory == null) {
            return null;
        }
        File ttml = new File(directory, videoId + TTML_EXTENSION);
        if (ttml.isFile()) {
            return ttml;
        }
        return new File(directory, videoId + LRC_EXTENSION);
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

    private static String readFully(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > MAX_TTML_BYTES) {
                throw new IOException("The TTML file is too large");
            }
            out.write(buffer, 0, read);
        }
        return out.toString(StandardCharsets.UTF_8.name());
    }

    /**
     * Writes a file through a temporary file, so a failed write leaves the old file as it is.
     */
    static void writeAtomically(File target, byte[] data) throws IOException {
        File temporary = new File(target.getParentFile(), target.getName() + ".tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(temporary)) {
                out.write(data);
            }
            try {
                Files.move(temporary.toPath(), target.toPath(),
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temporary.toPath(), target.toPath(),
                        StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            if (temporary.exists()) {
                Utils.deleteQuietly(temporary);
            }
        }
    }
}
