/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.utils;

import android.util.AtomicFile;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

import app.morphe.extension.shared.Utils;

/**
 * Writes files that are replaced only once the new content is written completely,
 * so a failed write leaves the old file as it is.
 */
public final class AtomicFiles {

    /**
     * Ends the name of the temporary file that is renamed once it is complete.
     */
    public static final String PARTIAL_SUFFIX = ".part";

    public interface Writer {
        void write(OutputStream output) throws IOException;
    }

    private AtomicFiles() {
    }

    public static void write(File file, Writer writer) throws IOException {
        File partial = new File(file.getPath() + PARTIAL_SUFFIX);
        try {
            try (OutputStream output = new FileOutputStream(partial)) {
                writer.write(output);
            }
            // Unlike File.renameTo() this also replaces a file on Windows, where the unit tests can run.
            Files.move(partial.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Utils.deleteQuietly(partial);
        }
    }

    /**
     * Writes the text as UTF-8.
     */
    public static void writeText(File file, String text) throws IOException {
        write(file, output -> output.write(text.getBytes(StandardCharsets.UTF_8)));
    }

    /**
     * Writes the text as UTF-8.
     */
    public static void writeText(AtomicFile file, String text) throws IOException {
        FileOutputStream output = file.startWrite();
        try {
            output.write(text.getBytes(StandardCharsets.UTF_8));
            file.finishWrite(output);
        } catch (IOException | RuntimeException ex) {
            file.failWrite(output);
            throw ex;
        }
    }

    /**
     * @return The content of the file, decoded as UTF-8.
     */
    public static String readText(AtomicFile file) throws IOException {
        return new String(file.readFully(), StandardCharsets.UTF_8);
    }
}
