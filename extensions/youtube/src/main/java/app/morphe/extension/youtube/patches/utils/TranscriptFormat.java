/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5783
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import app.morphe.extension.youtube.patches.utils.requests.CaptionTrackRequest.Line;

/**
 * Formats a transcript as text. Kept apart from the patch, which needs app resources to load.
 */
public final class TranscriptFormat {

    /**
     * @param startMs Start of the chapter. Chapters must be sorted by start.
     */
    public record Chapter(long startMs, String title) {
    }

    /**
     * A line that is only sound descriptions, such as {@code [Music]} or {@code [Music] [Applause]},
     * and not a line that also has words, such as {@code (laughs) okay (laughs)}.
     */
    private static final Pattern SOUND_DESCRIPTION = Pattern.compile(
            "(?:\\[[^\\]]*\\]|\\([^)]*\\))(?:\\s*(?:\\[[^\\]]*\\]|\\([^)]*\\)))*");

    /**
     * @param chapters Chapters of the video, or empty. A chapter is placed before the first line
     *                 that starts at or after the chapter, after a blank line.
     */
    public static String format(List<Line> lines, List<Chapter> chapters, boolean withTimestamps) {
        StringBuilder builder = new StringBuilder();
        int nextChapter = 0;
        for (Line line : lines) {
            String text = line.text();
            if (SOUND_DESCRIPTION.matcher(text).matches()) continue;

            while (nextChapter < chapters.size() && chapters.get(nextChapter).startMs() <= line.startMs()) {
                Chapter chapter = chapters.get(nextChapter++);
                if (builder.length() > 0) builder.append("\n\n");
                append(builder, chapter.startMs(), chapter.title(), withTimestamps);
            }

            if (builder.length() > 0) builder.append('\n');
            append(builder, line.startMs(), text, withTimestamps);
        }
        return builder.toString();
    }

    private static void append(StringBuilder builder, long startMs, String text, boolean withTimestamps) {
        if (withTimestamps) builder.append(formatTimestamp(startMs)).append(' ');
        builder.append(text);
    }

    private static String formatTimestamp(long timeMs) {
        final long totalSeconds = timeMs / 1000;
        final long hours = totalSeconds / 3600;
        final long minutes = (totalSeconds % 3600) / 60;
        final long seconds = totalSeconds % 60;
        return hours > 0
                ? String.format(Locale.US, "[%d:%02d:%02d]", hours, minutes, seconds)
                : String.format(Locale.US, "[%02d:%02d]", minutes, seconds);
    }
}
