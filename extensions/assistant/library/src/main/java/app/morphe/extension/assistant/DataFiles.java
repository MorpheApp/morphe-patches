/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

import app.morphe.extension.shared.utils.AtomicFiles;

/**
 * Binary files that are replaced only once the new content is written completely.
 */
final class DataFiles {

    interface Writer {
        void write(DataOutputStream out) throws IOException;
    }

    private DataFiles() {
    }

    static DataInputStream open(File file) throws IOException {
        return new DataInputStream(new BufferedInputStream(new FileInputStream(file)));
    }

    static void write(File file, Writer writer) throws IOException {
        AtomicFiles.write(file, output -> {
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(output));
            writer.write(out);
            out.flush();
        });
    }
}
