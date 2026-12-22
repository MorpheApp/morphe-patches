/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6790
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics;

import androidx.annotation.Nullable;

import java.util.List;

import app.morphe.extension.music.patches.lyrics.derive.SectionDetector;
import app.morphe.extension.music.patches.lyrics.model.CreditInfo;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.parsers.LRCGenerator;
import app.morphe.extension.music.patches.lyrics.parsers.LyricsFileFormat;
import app.morphe.extension.music.patches.lyrics.parsers.TTMLGenerator;
import app.morphe.extension.music.patches.lyrics.storage.DownloadedLyricsStore;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.patches.ExportLyricsTags;

/**
 * Supplies the lyrics of an exported song to the shared audio exporter: the lyrics on screen for
 * the playing song, and otherwise the lyrics saved with the download.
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
        if (!DownloadLyricsSync.isEnabled() || videoId == null || videoId.isEmpty()) {
            return null;
        }
        try {
            final LyricsManager manager = LyricsManager.getInstance();
            if (videoId.equals(manager.getActiveVideoId())) {
                final Lyrics current = manager.getCurrentLyrics();
                if (current != null && !current.isEmpty()) {
                    return playingSongTags(current, manager.getCurrentTrack(),
                            LyricsManager.displayState().snapshot(), LyricsFileFormat.ofPlayingSong());
                }
            }
            return savedSongTags(videoId);
        } catch (Exception ex) {
            Logger.printException(() -> "Could not provide the lyrics to export: " + videoId, ex);
            return null;
        }
    }

    @Nullable
    static ExportLyricsTags playingSongTags(Lyrics current, @Nullable TrackInfo track,
                                            LyricsDisplayState.Snapshot shown,
                                            LyricsFileFormat format) {
        if (shown.loadedLyrics() != current || shown.exportLyrics() == null) {
            // The panel was not opened for these lyrics.
            return tagsFor(current, track, null, null, null, null, null, format);
        }
        return tagsFor(shown.exportLyrics(), track, shown.creditInfo(),
                shown.translatedLines(), shown.romanizedLines(),
                shown.translatedLang(), shown.romanizedLang(), format);
    }

    @Nullable
    static ExportLyricsTags savedSongTags(String videoId) {
        final Lyrics saved = DownloadedLyricsStore.load(videoId);
        if (saved == null || saved.isEmpty()) {
            return null;
        }
        final Lyrics sectioned = SectionDetector.needsDetection(saved)
                ? SectionDetector.applySections(saved,
                        DownloadedLyricsStore.loadSections(videoId, saved.lines().size()))
                : null;
        final DownloadedLyricsStore.DerivedState derived =
                DownloadedLyricsStore.loadDerivedState(videoId, saved);
        final DownloadedLyricsStore.DerivedTranslation translation =
                derived == null ? null : derived.translation();
        final DownloadedLyricsStore.DerivedRomanization romanization =
                derived == null ? null : derived.romanization();
        final CreditInfo creditInfo = LyricsDisplayState.creditInfo(
                translation == null ? null : LyricsDisplayState.creditOf(translation.fromGoogle(),
                        translation.fromAI(), translation.model(), null),
                romanization == null ? null : LyricsDisplayState.creditOf(romanization.fromGoogle(),
                        romanization.fromAI(), romanization.model(), romanization.localDictionary()));
        // The saved translations are part of the loaded lyrics.
        return tagsFor(sectioned != null ? sectioned : saved, null, creditInfo, null,
                romanization == null ? null : romanization.lines(), null,
                romanization == null ? null : romanization.language(),
                LyricsFileFormat.withoutTiming());
    }

    @Nullable
    private static ExportLyricsTags tagsFor(Lyrics lyrics, @Nullable TrackInfo track,
                                            @Nullable CreditInfo creditInfo,
                                            @Nullable List<String> translatedLines,
                                            @Nullable List<LyricsLine> romanizedLines,
                                            @Nullable String translatedLang,
                                            @Nullable String romanizedLang,
                                            LyricsFileFormat format) {
        // SpicyLyrics' terms forbid offering its syncs as a downloadable file.
        if (LyricsMatch.isSpicyLyricsName(lyrics.providerName())) {
            return null;
        }
        final String ttml = TTMLGenerator.generate(lyrics, track, creditInfo,
                translatedLines, romanizedLines, translatedLang, romanizedLang, format);
        final String lrc = LRCGenerator.generate(lyrics, format);
        return ttml == null && lrc == null ? null : new ExportLyricsTags(ttml, lrc);
    }
}
