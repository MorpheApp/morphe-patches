/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics;

import androidx.annotation.Nullable;

import app.morphe.extension.music.patches.lyrics.derive.SectionDetector;
import app.morphe.extension.music.patches.lyrics.model.CreditInfo;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.parsers.LRCGenerator;
import app.morphe.extension.music.patches.lyrics.parsers.TTMLGenerator;
import app.morphe.extension.music.patches.lyrics.storage.DownloadedLyricsStore;
import app.morphe.extension.shared.patches.ExportLyricsTags;
import app.morphe.extension.shared.Logger;

import java.util.List;

/**
 * Supplies the lyrics currently shown on screen (or the preferred saved copy when the lyrics
 * panel was never opened) to the shared audio exporter, which embeds them as TTMLLYRIC/LYRICS.
 */
public final class ExportLyricsProvider implements ExportLyricsTags.Provider {

    public static void register() {
        ExportLyricsTags.register(new ExportLyricsProvider());
    }

    private ExportLyricsProvider() {
    }

    @Override
    @Nullable
    public ExportLyricsTags provide(String videoId) {
        if (videoId == null || videoId.isEmpty()) {
            return null;
        }
        try {
            final LyricsManager manager = LyricsManager.getInstance();
            final LyricsDisplayState.Snapshot snapshot = LyricsManager.displayState().snapshot();
            final boolean live = videoId.equals(snapshot.videoId())
                    && videoId.equals(manager.getActiveVideoId());
            Lyrics lyrics = live ? snapshot.exportLyrics() : null;
            boolean fromStore = false;
            if (lyrics == null || lyrics.isEmpty()) {
                lyrics = manager.getCurrentLyrics();
                if (lyrics == null || lyrics.isEmpty() || !videoId.equals(manager.getActiveVideoId())) {
                    lyrics = DownloadedLyricsStore.load(videoId);
                    fromStore = lyrics != null;
                }
            }
            if (lyrics == null || lyrics.isEmpty()) {
                return null;
            }
            if (fromStore) {
                lyrics = withSavedSections(videoId, lyrics);
            }
            // SpicyLyrics' terms forbid offering its syncs as a downloadable file.
            if (LyricsMatch.isSpicyLyricsName(lyrics.providerName())) {
                return null;
            }
            if (live) {
                return tagsFor(snapshot, lyrics);
            }
            final int offsetMs = manager.getTemporaryOffsetMs();
            final List<SkipSegments.Seg> segs = manager.exportSegs();
            final TrackInfo track = videoId.equals(manager.getActiveVideoId())
                    ? manager.getCurrentTrack() : null;
            return tagsFor(track, lyrics, null, null, null, null, null,
                    offsetMs, segs,
                    app.morphe.extension.music.settings.Settings.LYRICS_FORCE_CAPITALIZE.get(),
                    app.morphe.extension.music.settings.Settings.LYRICS_STRIP_TRAILING_PUNCTUATION.get(),
                    LyricsPresentation.hanMode());
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not provide lyrics for export: " + videoId, ex);
            return null;
        }
    }

    static Lyrics withSavedSections(String videoId, Lyrics lyrics) {
        final List<String> sections = DownloadedLyricsStore.loadSections(videoId, lyrics.lines().size());
        if (sections == null) {
            return lyrics;
        }
        final Lyrics restored = SectionDetector.applySections(lyrics, sections);
        return restored != null ? restored : lyrics;
    }

    static ExportLyricsTags tagsFor(LyricsDisplayState.Snapshot snapshot, Lyrics lyrics) {
        return tagsFor(snapshot.trackProvider(), lyrics,
                snapshot.creditInfo(), snapshot.translatedLines(), snapshot.romanizedLines(),
                snapshot.translatedLang(), snapshot.romanizedLang(),
                snapshot.offsetMs(), snapshot.segs(),
                snapshot.capitalize(), snapshot.stripPunctuation(), snapshot.hanMode());
    }

    static ExportLyricsTags tagsFor(@Nullable TrackInfo track, Lyrics lyrics,
                                    @Nullable CreditInfo creditInfo,
                                    @Nullable List<String> translatedLines,
                                    @Nullable List<LyricsLine> romanizedLines,
                                    @Nullable String translatedLang,
                                    @Nullable String romanizedLang,
                                    int offsetMs, @Nullable List<SkipSegments.Seg> segs,
                                    boolean capitalize, boolean stripPunctuation, int hanMode) {
        final String ttml = TTMLGenerator.generate(lyrics, track, creditInfo,
                translatedLines, romanizedLines, translatedLang, romanizedLang,
                offsetMs, segs, capitalize, stripPunctuation, hanMode);
        final String lrc = LRCGenerator.generate(lyrics, offsetMs, segs,
                capitalize, stripPunctuation, hanMode);
        if (ttml == null && lrc == null) {
            return null;
        }
        return new ExportLyricsTags(ttml, lrc);
    }
}
