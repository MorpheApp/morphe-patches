/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6790
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics;

import androidx.annotation.Nullable;

import java.util.List;

import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.parsers.LRCGenerator;
import app.morphe.extension.music.patches.lyrics.parsers.TTMLGenerator;
import app.morphe.extension.music.patches.lyrics.storage.DownloadedLyricsStore;
import app.morphe.extension.shared.patches.ExportLyricsTags;
import app.morphe.extension.shared.Logger;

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
            Lyrics lyrics = null;
            // Only use the on-screen state when it belongs to the track being exported.
            if (videoId.equals(manager.getActiveVideoId())) {
                lyrics = manager.getCurrentLyrics();
            }
            // Fall back to the saved preferred copy when panel state is absent or for a different id.
            if (lyrics == null || lyrics.isEmpty()) {
                lyrics = DownloadedLyricsStore.load(videoId);
            }
            if (lyrics == null || lyrics.isEmpty()) {
                return null;
            }
            // SpicyLyrics' terms forbid offering its syncs as a downloadable file.
            if (LyricsMatch.isSpicyLyricsName(lyrics.providerName())) {
                return null;
            }
            final int offsetMs = manager.getTemporaryOffsetMs();
            final List<SkipSegments.Seg> segs = manager.exportSegs();
            final String ttml = TTMLGenerator.generate(lyrics, null, null,
                    null, null, null, null, offsetMs, segs);
            final String lrc = LRCGenerator.generate(lyrics, offsetMs, segs);
            if (ttml == null && lrc == null) {
                return null;
            }
            return ExportLyricsTags.of(ttml, lrc);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not provide lyrics for export: " + videoId, ex);
            return null;
        }
    }
}
