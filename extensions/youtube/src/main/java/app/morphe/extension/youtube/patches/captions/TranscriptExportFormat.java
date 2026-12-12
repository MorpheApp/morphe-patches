/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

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

    String format(List<Line> lines) {
        StringBuilder result = new StringBuilder();
        if (this != TXT) {
            lines = new ArrayList<>(lines);
            lines.sort(Comparator.comparingLong(Line::startMs));
        }
        int cue = 0;
        for (Line line : lines) {
            long start = line.startMs();
            long duration = line.durationMs();
            String text = line.text().replace("\r\n", "\n").replace('\r', '\n');
            if (start < 0 || text.trim().isEmpty()) continue;
            if (this == TXT) {
                if (result.length() != 0) result.append('\n');
                result.append(text);
                continue;
            }
            if (duration <= 0 || start > Long.MAX_VALUE - duration) continue;
            if (cue == 0 && this == WEBVTT) result.append("WEBVTT\n\n");
            if (this == SRT) result.append(cue + 1).append('\n');
            result.append(timestamp(start)).append(" --> ").append(timestamp(start + duration)).append('\n');
            if (this == WEBVTT) {
                text = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
            }
            // A blank line would end the cue. Keep its visual line break with an invisible character.
            for (String row : text.split("\n", -1)) {
                result.append(row.trim().isEmpty() ? row + '\u200B' : row).append('\n');
            }
            result.append('\n');
            cue++;
        }
        return result.toString();
    }

    private String timestamp(long ms) {
        return String.format(Locale.ROOT, "%02d:%02d:%02d%c%03d", ms / 3600000, ms / 60000 % 60,
                ms / 1000 % 60, this == SRT ? ',' : '.', ms % 1000);
    }
}
