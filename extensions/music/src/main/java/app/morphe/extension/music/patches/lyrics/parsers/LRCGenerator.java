/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6790
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.parsers;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.music.patches.lyrics.SkipSegments;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.LyricsTextFormatter;
import app.morphe.extension.music.patches.lyrics.model.Word;

/**
 * Writes lyrics as an enhanced LRC file. Unlike {@link TTMLGenerator}, only the original text and
 * its times are written. Section, background and duet markers are left out, because other players
 * show them as text.
 */
public final class LRCGenerator {

    private LRCGenerator() {
    }

    /**
     * @return The LRC text, or null when the lyrics are unsynced or have no timestamps.
     */
    @Nullable
    public static String generate(@Nullable Lyrics lyrics, LyricsFileFormat format) {
        if (lyrics == null || lyrics.isEmpty() || !lyrics.synced() || !hasAnyTiming(lyrics)) {
            return null;
        }
        final StringBuilder sb = new StringBuilder(50 * lyrics.lines().size());
        for (LyricsLine line : lyrics.lines()) {
            final LyricsLine exported = exportLine(line, format);
            sb.append(exported.startTimeMs() == LyricsLine.NO_TIME
                    ? exported.text()
                    : LRCParser.formatLine(exported, LRCParser::formatMilliseconds)).append('\n');
        }
        return sb.toString();
    }

    /** Whether any line or word has a timestamp. */
    public static boolean hasAnyTiming(Lyrics lyrics) {
        for (LyricsLine line : lyrics.lines()) {
            if (startTimeMs(line) != LyricsLine.NO_TIME) {
                return true;
            }
        }
        return false;
    }

    /** The start of the line, or of its first timed word if only the words have times. */
    private static long startTimeMs(LyricsLine line) {
        if (line.startTimeMs() != LyricsLine.NO_TIME) {
            return line.startTimeMs();
        }
        for (Word word : line.words()) {
            if (word.startMs() != LyricsLine.NO_TIME) {
                return word.startMs();
            }
        }
        return LyricsLine.NO_TIME;
    }

    /** The line without markers, with formatted text and its times moved to the video timeline. */
    private static LyricsLine exportLine(LyricsLine line, LyricsFileFormat format) {
        final List<Word> words = line.words();
        final List<String> texts = LyricsTextFormatter.formatWords(
                words, format.capitalize(), format.hanMode());
        final List<Word> exported = new ArrayList<>(words.size());
        for (int i = 0; i < words.size(); i++) {
            final Word word = words.get(i);
            exported.add(new Word(videoTime(word.startMs(), format), videoTime(word.endMs(), format),
                    texts.get(i), null, word.endsWithSpace()));
        }
        final String text = line.text() == null ? "" : format.formatLine(line.text()).trim();
        return new LyricsLine(videoTime(startTimeMs(line), format),
                videoTime(line.endTimeMs(), format), text, exported);
    }

    private static long videoTime(long lyricMs, LyricsFileFormat format) {
        return lyricMs == LyricsLine.NO_TIME
                ? LyricsLine.NO_TIME
                : SkipSegments.remapTimestamp(Math.max(0, lyricMs + format.offsetMs()), format.segs());
    }
}
