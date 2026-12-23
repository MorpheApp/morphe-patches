/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.utils;

import androidx.annotation.Nullable;

import java.io.File;
import java.util.List;
import java.util.function.Predicate;

import app.morphe.extension.shared.Utils;

/**
 * Reads the content of folders. {@link File#listFiles()} returns null for a folder that does not exist.
 */
public final class Folders {

    private Folders() {
    }

    /**
     * @return The files and folders in the folder, or an empty list if the folder is null or can not be read.
     */
    public static List<File> list(@Nullable File folder) {
        return list(folder, name -> true);
    }

    /**
     * @param nameFilter The names of the files and folders to list.
     */
    public static List<File> list(@Nullable File folder, Predicate<String> nameFilter) {
        File[] files = folder == null ? null : folder.listFiles((parent, name) -> nameFilter.test(name));
        return files == null ? List.of() : List.of(files);
    }

    public static void deleteFiles(@Nullable File folder) {
        list(folder).forEach(Utils::deleteQuietly);
    }

    /**
     * @param nameFilter The names of the files to delete.
     */
    public static void deleteFiles(@Nullable File folder, Predicate<String> nameFilter) {
        list(folder, nameFilter).forEach(Utils::deleteQuietly);
    }
}
