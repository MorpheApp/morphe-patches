/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.utils;

import static org.junit.Assert.assertEquals;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.util.List;

public class FoldersTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void missingFolderIsEmpty() {
        assertEquals(List.of(), Folders.list(null));
        assertEquals(List.of(), Folders.list(new File(folder.getRoot(), "missing")));
    }

    @Test
    public void onlyFilesOfTheFilterAreDeleted() throws IOException {
        folder.newFile("player_old.js");
        File current = folder.newFile("player_new.js");
        File other = folder.newFile("other.js");

        Folders.deleteFiles(folder.getRoot(), name -> name.startsWith("player_") && !name.equals(current.getName()));

        assertEquals(List.of(other, current), Folders.list(folder.getRoot()).stream().sorted().toList());
    }
}
