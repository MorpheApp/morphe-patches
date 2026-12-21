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
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.patches.ExportLyricsTags;

/**
 * Supplies the lyrics shown on screen, or the saved offline copy when another song is exported,
 * to the shared audio exporter, which embeds them as tags.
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
            Lyrics lyrics = null;
            int offsetMs = 0;
            List<SkipSegments.Seg> segs = null;
            // The on-screen offset and segments only apply to the lyrics of the playing song.
            if (videoId.equals(manager.getActiveVideoId())) {
                lyrics = manager.getCurrentLyrics();
                offsetMs = manager.getTemporaryOffsetMs();
                segs = manager.exportSegs();
            }
            if (lyrics == null || lyrics.isEmpty()) {
                lyrics = DownloadedLyricsStore.load(videoId);
                offsetMs = 0;
                segs = null;
            }
            if (lyrics == null || lyrics.isEmpty()) {
                return null;
            }
            // SpicyLyrics' terms forbid offering its syncs as a downloadable file.
            if (LyricsMatch.isSpicyLyricsName(lyrics.providerName())) {
                return null;
            }
            final String ttml = TTMLGenerator.generate(lyrics, null, null,
                    null, null, null, null, offsetMs, segs);
            final String lrc = LRCGenerator.generate(lyrics, offsetMs, segs);
            if (ttml == null && lrc == null) {
                return null;
            }
            return new ExportLyricsTags(ttml, lrc);
        } catch (Exception ex) {
            Logger.printException(() -> "Could not provide the lyrics to export: " + videoId, ex);
            return null;
        }
    }
}
