/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6790
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.parsers;

import androidx.annotation.Nullable;

import java.util.List;

import app.morphe.extension.music.patches.lyrics.LyricsManager;
import app.morphe.extension.music.patches.lyrics.LyricsPresentation;
import app.morphe.extension.music.patches.lyrics.SkipSegments;
import app.morphe.extension.music.patches.lyrics.model.LyricsTextFormatter;
import app.morphe.extension.music.settings.Settings;

/**
 * How the times and the text of lyrics are changed when they are written to a file.
 *
 * @param offsetMs How much later than its timestamps the lyrics are shown.
 * @param segs     The segments the video has beyond the released audio, so the file follows the
 *                 video timeline.
 * @param hanMode  One of the {@link LyricsTextFormatter} Han modes.
 */
public record LyricsFileFormat(int offsetMs, @Nullable List<SkipSegments.Seg> segs,
                               boolean capitalize, boolean stripPunctuation, int hanMode) {

    /** Writes the lyrics as they are. */
    public static final LyricsFileFormat UNCHANGED = new LyricsFileFormat(
            0, null, false, false, LyricsTextFormatter.HAN_NONE);

    /** The text is formatted as the panel shows it, and the times are left as they are. */
    public static LyricsFileFormat withoutTiming() {
        return withTiming(0, null);
    }

    /** The timing of the playing song, which must not be used for the lyrics of any other song. */
    public static LyricsFileFormat ofPlayingSong() {
        final LyricsManager manager = LyricsManager.getInstance();
        return withTiming(manager.getTemporaryOffsetMs(), manager.exportSegs());
    }

    private static LyricsFileFormat withTiming(int offsetMs, @Nullable List<SkipSegments.Seg> segs) {
        return new LyricsFileFormat(offsetMs, segs, Settings.LYRICS_FORCE_CAPITALIZE.get(),
                Settings.LYRICS_STRIP_TRAILING_PUNCTUATION.get(), LyricsPresentation.hanMode());
    }

    String formatLine(String text) {
        return LyricsTextFormatter.format(text, capitalize, stripPunctuation, hanMode).text();
    }
}
