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
 * Writes synced lyrics as an enhanced LRC file with only the cleaned original text. Unlike
 * {@link TTMLGenerator}, no translations or romanizations are written. The lines are written
 * in the form {@link LRCParser} reads back, including sections, agents and word timings.
 */
public final class LRCGenerator {

    private final int lyricOffsetMs;
    @Nullable
    private final List<SkipSegments.Seg> segs;
    private final boolean stripPunctuation = Settings.LYRICS_STRIP_TRAILING_PUNCTUATION.get();
    private final int hanMode = LyricsPresentation.hanMode();

    private LRCGenerator(int lyricOffsetMs, @Nullable List<SkipSegments.Seg> segs) {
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
        final LRCGenerator generator = new LRCGenerator(lyricOffsetMs, segs);
        final StringBuilder sb = new StringBuilder(50 * lyrics.lines().size());
        for (LyricsLine line : lyrics.lines()) {
            sb.append(LRCParser.formatLine(generator.exportLine(line))).append('\n');
        }
        return sb.toString();
    }

    /**
     * The line with cleaned text and its times moved to the video timeline.
     */
    private LyricsLine exportLine(LyricsLine line) {
        final List<Word> words = line.words();
        final List<Word> cleaned = new ArrayList<>(words.size());
        for (Word word : words) {
            cleaned.add(new Word(videoTime(word.startMs()), videoTime(word.endMs()),
                    clean(word.text()), word.romaji(), word.endsWithSpace(), word.ruby()));
        }
        return new LyricsLine(videoTime(line.startTimeMs()), videoTime(line.endTimeMs()),
                clean(line.text()), cleaned, line.agentId(), line.isDuet(), line.isBG(),
                line.songPart());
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
