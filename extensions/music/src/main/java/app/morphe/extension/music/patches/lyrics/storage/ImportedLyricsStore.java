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

import app.morphe.extension.music.patches.lyrics.LyricsDirectories;
import app.morphe.extension.music.patches.lyrics.LyricsMatch;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.parsers.TTMLParser;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * TTML files the user imported, one per video id. The file is kept as it was picked and parsed
 * again on every load, so parser fixes apply to files imported earlier.
 */
public final class ImportedLyricsStore {

    public static final String PROVIDER_NAME = "Imported";

    private static final String EXTENSION = ".ttml";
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
    public static Lyrics importFile(String videoId, Uri uri, @Nullable TrackInfo track) {
        Utils.verifyOffMainThread();
        Context context = Utils.getContext();
        if (context == null || !isSafeVideoId(videoId) || uri == null || track == null) {
            return null;
        }

        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) {
                Logger.printInfo(() -> "Could not open the TTML file: " + uri);
                return null;
            }
            String ttml = readFully(in);
            if (ttml.startsWith(BOM)) {
                ttml = ttml.substring(BOM.length());
            }
            Lyrics parsed = parse(ttml);
            if (parsed == null || !LyricsMatch.isValidLyrics(parsed, track)) {
                Logger.printInfo(() -> "The picked file has no usable TTML lyrics: " + uri);
                return null;
            }

            File file = fileFor(videoId);
            if (file == null) {
                Logger.printInfo(() -> "The imported lyrics directory is not available");
                return null;
            }
            writeAtomically(file, ttml);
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
            String ttml = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            if (ttml.startsWith(BOM)) {
                ttml = ttml.substring(BOM.length());
            }
            return parse(ttml);
        } catch (Exception ex) {
            Logger.printException(() -> "load failure", ex);
            return null;
        }
    }

    /** Removes the single imported slot of a video id. Blocks on file IO. */
    public static boolean delete(@Nullable String videoId) {
        if (!isSafeVideoId(videoId)) {
            return false;
        }
        File file = fileFor(videoId);
        if (file == null || !file.isFile()) {
            return false;
        }
        try {
            return file.delete();
        } catch (Exception ex) {
            Logger.printException(() -> "delete failure", ex);
            return false;
        }
    }

    @Nullable
    private static Lyrics parse(String ttml) {
        Lyrics lyrics = TTMLParser.ttmlToLyrics(ttml, PROVIDER_NAME, null);
        return lyrics == null || lyrics.isEmpty() ? null : lyrics;
    }

    @Nullable
    private static File fileFor(String videoId) {
        if (!isSafeVideoId(videoId)) {
            return null;
        }
        File directory = LyricsDirectories.directory(LyricsDirectories.IMPORTED);
        return directory == null ? null : new File(directory, videoId + EXTENSION);
    }

    private static boolean isSafeVideoId(@Nullable String videoId) {
        return videoId != null && !videoId.isEmpty()
                && videoId.indexOf('/') < 0 && videoId.indexOf('\\') < 0
                && !videoId.equals(".") && !videoId.equals("..")
                && !videoId.contains("../") && !videoId.contains("..\\");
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

    private static void writeAtomically(File target, String ttml) throws IOException {
        File temporary = new File(target.getParentFile(), target.getName() + ".tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(temporary)) {
                out.write(ttml.getBytes(StandardCharsets.UTF_8));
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
