/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.patches.captions.CaptionTrackRequest.Line;

enum TranscriptExportFormat {
    TXT("txt", "text/plain"),
    SRT("srt", "application/x-subrip"),
    WEBVTT("vtt", "text/vtt");

    final String extension;
    final String mimeType;

    TranscriptExportFormat(String extension, String mimeType) {
        this.extension = extension;
        this.mimeType = mimeType;
    }

    interface Destination {
        OutputStream open() throws IOException;
    }

    static final class DestinationFailure extends IOException {
        DestinationFailure(Exception cause) { super(cause); }
    }

    /** Finish encoding before opening the user's document, which may be an existing replacement target. */
    boolean save(File cache, List<Line> lines, Destination destination) throws IOException {
        if (this == WEBVTT) {
            for (Line line : lines) {
                if (line.text().indexOf('\0') >= 0) throw new IOException("NUL in WebVTT payload");
            }
        }
        var path = Files.createTempFile(cache.toPath(), "morphe-transcript-", ".tmp");
        boolean committed = false;
        try (var input = Files.newInputStream(path)) {
            // Both handles refer to the same private file. Remove its name before writing
            // any text. No cleanup after a successful copy can reclassify that copy.
            try (Writer writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
                Files.delete(path);
                if (!write(lines, writer)) return false;
            }
            byte[] buffer = new byte[8192];
            int count = input.read(buffer);
            if (count < 0) return false;
            try (OutputStream output = destination.open()) {
                if (output == null) throw new IOException("Document provider returned no stream");
                do {
                    output.write(buffer, 0, count);
                    count = input.read(buffer);
                } while (count != -1);
            } catch (IOException | RuntimeException ex) {
                // Once opened, even a local read error may leave a partial user document.
                throw new DestinationFailure(ex);
            }
            committed = true; // The document provider has closed successfully.
            return true;
        } catch (IOException | RuntimeException ex) {
            if (committed) {
                Logger.printInfo(() -> "Private transcript input close failed: " + ex.getClass().getSimpleName());
                return true;
            }
            // Only setup failures can leave a private directory entry.
            try {
                Files.deleteIfExists(path);
            } catch (IOException | RuntimeException cleanup) {
                ex.addSuppressed(cleanup);
            }
            throw ex;
        }
    }

    boolean write(List<Line> lines, Writer output) throws IOException {
        if (this != TXT) {
            boolean ordered = true;
            long previous = Long.MIN_VALUE;
            for (Line line : lines) {
                if (line.text().trim().isEmpty()) continue;
                // Refuse the entire timed export before emitting a header or opening the destination.
                if (line.startMs() < 0 || line.durationMs() <= 0
                        || line.startMs() > Long.MAX_VALUE - line.durationMs()) return false;
                if (line.startMs() < previous) ordered = false;
                previous = line.startMs();
            }
            if (!ordered) {
                lines = new ArrayList<>(lines);
                lines.sort(Comparator.comparingLong(Line::startMs));
            }
        }
        int count = 0;
        for (Line line : lines) {
            final long start = line.startMs(), duration = line.durationMs();
            if (line.text().trim().isEmpty()) continue;
            String text = line.text().replace("\r\n", "\n").replace('\r', '\n');
            if (this == TXT) {
                if (count++ > 0) output.write('\n');
                output.write(text);
                continue;
            }
            if (count++ == 0 && this == WEBVTT) output.write("WEBVTT\n\n");
            if (this == SRT) {
                output.write(Integer.toString(count));
                output.write('\n');
            }
            timestamp(output, start);
            output.write(" --> ");
            timestamp(output, start + duration);
            output.write('\n');
            if (this == WEBVTT) text = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
            for (String row : text.split("\n", -1)) {
                output.write(row);
                if (row.trim().isEmpty()) output.write('\u200B');
                output.write('\n');
            }
            output.write('\n');
        }
        return count != 0;
    }

    private void timestamp(Writer output, long ms) throws IOException {
        final long hours = ms / 3_600_000;
        if (hours < 10) output.write('0');
        output.write(Long.toString(hours));
        pair(output, ms / 60_000 % 60);
        pair(output, ms / 1_000 % 60);
        output.write(this == SRT ? ',' : '.');
        output.write('0' + (int) (ms / 100 % 10));
        output.write('0' + (int) (ms / 10 % 10));
        output.write('0' + (int) (ms % 10));
    }

    private static void pair(Writer output, long n) throws IOException {
        output.write(':');
        output.write('0' + (int) (n / 10));
        output.write('0' + (int) (n % 10));
    }
}
