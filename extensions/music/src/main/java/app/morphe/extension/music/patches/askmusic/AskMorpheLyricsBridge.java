package app.morphe.extension.music.patches.askmusic;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.patches.lyrics.LyricsMatch;
import app.morphe.extension.music.patches.lyrics.LyricsProviders;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.requests.LyricsProvider;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;

public final class AskMorpheLyricsBridge {

    public static final class LyricsCardData {
        public final String title;
        public final String artist;
        public final String provider;
        public final String lyricsText;
        public final String meaningText;
        @Nullable public final String videoId;
        public final boolean showMeaningFirst;

        public LyricsCardData(String title, String artist, String provider,
                              String lyricsText, String meaningText,
                              @Nullable String videoId, boolean showMeaningFirst) {
            this.title = title;
            this.artist = artist;
            this.provider = provider;
            this.lyricsText = lyricsText;
            this.meaningText = meaningText;
            this.videoId = videoId;
            this.showMeaningFirst = showMeaningFirst;
        }
    }

    private AskMorpheLyricsBridge() {}

    @Nullable
    public static LyricsCardData fetchVerifiedLyrics(String rawTitle, String rawArtist) {
        String title = rawTitle == null ? "" : rawTitle.trim();
        String artist = rawArtist == null ? "" : rawArtist.trim();
        if (title.isEmpty()) return null;

        // If artist is missing, enrich from YouTube Music live search first
        String videoId = YouTubeMusicResolver.searchSongVideoId(
                artist.isEmpty() ? title : (title + " " + artist));

        if (artist.isEmpty()) {
            List<String> ytm = YouTubeMusicResolver.searchLiveCandidates(title, 1);
            if (!ytm.isEmpty() && ytm.get(0).contains("—")) {
                String[] parts = ytm.get(0).split("—", 2);
                String candidateTitle = parts[0].trim();
                String candidateArtist = parts[1].split("•", 2)[0].trim();
                if (!candidateTitle.isEmpty()) title = candidateTitle;
                if (!candidateArtist.isEmpty()) artist = candidateArtist;
            }
        }

        TrackInfo track = new TrackInfo(title, artist, "", 0);

        List<LyricsProvider> providers = LyricsProviders.searchableProviders(
                LyricsProviders.providersInOrder(Settings.LYRICS_SOURCE.get()));
        if (providers.isEmpty()) {
            providers = LyricsProviders.searchableProviders(
                    LyricsProviders.providersInOrder(Settings.DEFAULT_LYRICS_ORDER));
        }

        // Query searchable providers in fast parallel batches (respecting priority order)
        int batchSize = 6;
        for (int start = 0; start < providers.size(); start += batchSize) {
            int end = Math.min(providers.size(), start + batchSize);
            List<LyricsProvider> batch = providers.subList(start, end);

            ExecutorService pool = Executors.newFixedThreadPool(batch.size());
            try {
                List<Future<LyricsProvider.FetchResult>> futures = new ArrayList<>();
                for (LyricsProvider provider : batch) {
                    futures.add(pool.submit(() -> {
                        try {
                            LyricsProvider.FetchResult res = provider.fetchBySearch(track);
                            if (res != null && LyricsMatch.isValidLyrics(res.lyrics(), track)) {
                                return res;
                            }
                        } catch (Exception ex) {
                            Logger.printDebug(() -> "Ask Morphe lyrics provider "
                                    + provider.name() + " skipped: " + ex.getMessage());
                        }
                        return null;
                    }));
                }

                for (Future<LyricsProvider.FetchResult> f : futures) {
                    try {
                        LyricsProvider.FetchResult res = f.get(7, TimeUnit.SECONDS);
                        if (res != null && res.lyrics() != null) {
                            Lyrics lyrics = res.lyrics();
                            String plainLyrics = toPlainText(lyrics);
                            if (!plainLyrics.isEmpty()) {
                                String finalTitle = (res.sourceTitle() != null && !res.sourceTitle().isEmpty())
                                        ? res.sourceTitle() : title;
                                String finalArtist = (res.sourceArtist() != null && !res.sourceArtist().isEmpty())
                                        ? res.sourceArtist() : artist;
                                String source = lyrics.providerName() != null && !lyrics.providerName().isEmpty()
                                        ? lyrics.providerName() : "Lyrics Provider";
                                return new LyricsCardData(
                                        finalTitle,
                                        finalArtist,
                                        source,
                                        plainLyrics,
                                        "",
                                        videoId,
                                        false
                                );
                            }
                        }
                    } catch (Exception ignored) {
                    }
                }
            } finally {
                pool.shutdownNow();
            }
        }
        return null;
    }

    private static String toPlainText(Lyrics lyrics) {
        StringBuilder sb = new StringBuilder();
        for (LyricsLine line : lyrics.lines()) {
            if (line == null) continue;
            String text = line.text();
            if (text != null) {
                String trimmed = text.trim();
                if (!trimmed.isEmpty()) {
                    sb.append(trimmed).append("\n");
                }
            }
        }
        return sb.toString().trim();
    }
}
