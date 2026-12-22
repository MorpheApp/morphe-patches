/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics;

import android.content.Context;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Where the lyrics feature keeps what it has fetched, under the app's own files rather than the
 * cache directory: a dictionary costs tens of megabytes and minutes to build, and lyrics that
 * vanish leave the song without them when there is no network to fetch them back. The two sit in
 * separate directories because they are not spent together.
 *
 * <p>Dictionaries live under {@link Context#getNoBackupFilesDir()} so Android's auto backup does not
 * copy hundreds of megabytes of rebuildable data. What an older version wrote under the plain files
 * directory is moved there on first access, so an upgrade keeps the user's dictionaries without
 * asking them to download again.
 */
public final class LyricsDirectories {

    public static final String ROMAN_DICT = "romandict";
    public static final String WORD_DICT = "worddict";
    public static final String OFFLINE = "offline";
    public static final String DOWNLOADED = "downloaded";
    public static final String FONT = "font";
    public static final String BACKGROUND = "background";
    public static final String IMPORTED = "imported";

    private static final String ROOT_NAME = "morphe_lyrics";
    private static final List<String> NO_BACKUP_NAMES = Arrays.asList(ROMAN_DICT, WORD_DICT);
    private static final int COPY_BUFFER_BYTES = 1 << 16;

    private LyricsDirectories() {
    }

    @Nullable
    public static File directory(String name) {
        return directory(Utils.getContext(), name);
    }

    @Nullable
    public static File directory(@Nullable Context context, String name) {
        try {
            if (context == null) return null;
            final File directory;
            if (NO_BACKUP_NAMES.contains(name)) {
                directory = new File(new File(context.getNoBackupFilesDir(), ROOT_NAME), name);
                moveLegacyDictionaries(context, directory);
            } else {
                directory = new File(new File(context.getFilesDir(), ROOT_NAME), name);
            }
            if (!directory.exists() && !directory.mkdirs()) return null;
            return directory;
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not reach the lyrics directory " + name, ex);
            return null;
        }
    }

    /**
     * Moves dictionaries written before the no-backup switch into the new directory. Only does
     * work while the old directory exists, and a move that fails is tried again on the next
     * access, so the data is never lost.
     */
    private static void moveLegacyDictionaries(Context context, File newDirectory) {
        final String name = newDirectory.getName();
        File oldDirectory = new File(new File(context.getFilesDir(), ROOT_NAME), name);
        if (!oldDirectory.isDirectory()) return;
        File[] oldFiles = oldDirectory.listFiles();
        if (oldFiles == null) return;
        if (!newDirectory.exists() && !newDirectory.mkdirs()) return;
        for (File oldFile : oldFiles) {
            File newFile = new File(newDirectory, oldFile.getName());
            // A file already in the new location wins. The old copy is left untouched so a
            // partially moved directory never loses data.
            if (!newFile.exists()) {
                move(oldFile, newFile);
            }
        }
        File[] remaining = oldDirectory.listFiles();
        if (remaining != null && remaining.length == 0 && !oldDirectory.delete()) {
            Logger.printDebug(() -> "Could not remove the legacy lyrics directory " + name);
        }
    }

    private static void move(File source, File target) {
        if (source.renameTo(target)) return;
        try {
            if (source.isDirectory()) {
                if (!target.mkdirs()) return;
                File[] children = source.listFiles();
                if (children != null) {
                    for (File child : children) {
                        move(child, new File(target, child.getName()));
                    }
                }
            } else {
                try (InputStream in = new FileInputStream(source);
                     OutputStream out = new FileOutputStream(target)) {
                    byte[] buffer = new byte[COPY_BUFFER_BYTES];
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                    }
                }
            }
            if (source.exists()) {
                Utils.deleteQuietly(source);
            }
        } catch (IOException ex) {
            Logger.printDebug(() -> "Could not move the lyrics file " + source.getName(), ex);
        }
    }
}
