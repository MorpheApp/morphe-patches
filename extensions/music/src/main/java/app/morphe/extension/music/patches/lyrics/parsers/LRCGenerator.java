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

import app.morphe.extension.music.patches.lyrics.LyricsPresentation;
import app.morphe.extension.music.patches.lyrics.SkipSegments;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.LyricsTextFormatter;
import app.morphe.extension.music.patches.lyrics.model.Word;
import app.morphe.extension.music.settings.Settings;

/**
 * Writes lyrics as an enhanced LRC file with only the cleaned original text. Unlike
 * {@link TTMLGenerator}, no derived content is written; line structure is preserved in the form
 * {@link LRCParser} reads back. Unsynced lyrics return {@code null}.
 */
public final class LRCGenerator {

    private final List<LyricsLine> lines;
    private final int lyricOffsetMs;
    @Nullable
    private final List<SkipSegments.Seg> segs;
    private final boolean stripPunctuation = Settings.LYRICS_STRIP_TRAILING_PUNCTUATION.get();
    private final int hanMode = LyricsPresentation.hanMode();

    private LRCGenerator(Lyrics lyrics, int lyricOffsetMs,
                         @Nullable List<SkipSegments.Seg> segs) {
        this.lines = lyrics.lines();
        this.lyricOffsetMs = lyricOffsetMs;
        this.segs = segs;
    }

    /**
     * @param lyricOffsetMs How much later than its timestamps the lyrics are shown.
     * @param segs          Segments beyond the released audio, for the video timeline.
     * @return The LRC text, or null when the lyrics are unsynced.
     */
    @Nullable
    public static String generate(@Nullable Lyrics lyrics, int lyricOffsetMs,
                                  @Nullable List<SkipSegments.Seg> segs) {
        if (lyrics == null || lyrics.isEmpty() || !lyrics.synced()) {
            return null;
        }
        return new LRCGenerator(lyrics, lyricOffsetMs, segs).build();
    }

    private String build() {
        final StringBuilder sb = new StringBuilder(50 * lines.size());
        for (LyricsLine line : lines) {
            // Write the timestamp, [bg:1], [section], agent/duet markers and word timings in the
            // exact form LRCParser reads back; only the text needs cleaning and the times need
            // remapping first.
            sb.append('[').append(LRCParser.formatCentiseconds(videoTime(line.startTimeMs())))
                    .append(']');
            sb.append(markers(line));
            final List<Word> words = line.words();
            if (words != null && !words.isEmpty()) {
                final List<Word> cleaned = new ArrayList<>(words.size());
                for (Word word : words) {
                    cleaned.add(new Word(videoTime(word.startMs()), videoTime(word.endMs()),
                            clean(word.text()), word.romaji(), word.endsWithSpace(), word.ruby()));
                }
                sb.append(formatWordTimes(cleaned));
            } else {
                sb.append(clean(line.text()));
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    /** Writes the structural markers in the same form {@link LRCParser} reads them back. */
    private String markers(LyricsLine line) {
        final StringBuilder sb = new StringBuilder();
        if (line.isBG()) {
            sb.append("[bg:1]");
        }
        final String songPart = line.songPart();
        if (songPart != null && !songPart.isEmpty()) {
            sb.append('[').append(songPart).append(']');
        }
        final String agent = agentMarker(line.agentId() == null ? null : line.agentId() + ":");
        if (agent != null) {
            sb.append(agent);
        } else if (line.isDuet()) {
            sb.append("[duet]");
        }
        return sb.toString();
    }

    /** Writes enhanced-LRC word timings, preserving inter-word spaces. */
    private String formatWordTimes(List<Word> words) {
        final StringBuilder sb = new StringBuilder();
        for (Word word : words) {
            sb.append('<').append(LRCParser.formatCentiseconds(word.startMs())).append('>')
                    .append(word.text());
            if (word.endsWithSpace()) {
                sb.append(' ');
            }
        }
        final Word last = words.get(words.size() - 1);
        if (last.endMs() > last.startMs()) {
            sb.append('<').append(LRCParser.formatCentiseconds(last.endMs())).append('>');
        }
        return sb.toString();
    }

    /** {@code v1:}-style marker from an agent id, or null when it is not an enhanced-LRC agent. */
    @Nullable
    private static String agentMarker(@Nullable String agentId) {
        if (agentId == null || !agentId.startsWith("v")) {
            return null;
        }
        int index = 1;
        while (index < agentId.length() && Character.isDigit(agentId.charAt(index))) {
            index++;
        }
        return index > 1 && index < agentId.length() && agentId.charAt(index) == ':'
                ? agentId.substring(0, index + 1) : null;
    }

    private String clean(@Nullable String text) {
        if (text == null) {
            return "";
        }
        return LyricsTextFormatter.format(text, false, stripPunctuation, hanMode).text().trim();
    }

    private long videoTime(long lyricMs) {
        if (lyricMs == LyricsLine.NO_TIME) {
            return LyricsLine.NO_TIME;
        }
        return SkipSegments.remapTimestamp(lyricMs + lyricOffsetMs, segs);
    }
}
