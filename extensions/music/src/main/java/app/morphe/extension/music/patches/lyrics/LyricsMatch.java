/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3851
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics;

import androidx.annotation.Nullable;

import java.util.List;

import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsFilter;
import app.morphe.extension.music.patches.lyrics.model.LyricsFilterDefaults;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.MiniLyricsTimeline;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.requests.LyricsPlusProvider;
import app.morphe.extension.music.patches.lyrics.requests.LyricsProvider;
import app.morphe.extension.music.settings.Settings;

public final class LyricsMatch {

    private static final String SPICY_DISPLAY_NAME = "Spicy Lyrics";

    private LyricsMatch() {
    }

    public static boolean isValidLyrics(@Nullable Lyrics lyrics, @Nullable TrackInfo track) {
        if (lyrics == null || lyrics == Lyrics.NOT_FOUND || lyrics.isEmpty()) {
            return false;
        }
        Lyrics filtered = LyricsFilter.filterCreditLines(lyrics, track);
        filtered = LyricsFilter.filterLyricsText(filtered);
        return !filtered.isEmpty();
    }

    /** Whether to show that the track is an instrumental, because the lyrics say nothing else. */
    public static boolean isInstrumental(@Nullable Lyrics lyrics, @Nullable TrackInfo track) {
        return LyricsFilterDefaults.LYRICS_SHOW_INSTRUMENTAL.get()
                && MiniLyricsTimeline.isInstrumentalContent(lyrics, track);
    }

    /** Whether to show that the track is an instrumental without looking for lyrics. */
    static boolean isInstrumentalTitle(@Nullable TrackInfo track) {
        return LyricsFilterDefaults.LYRICS_SHOW_INSTRUMENTAL.get()
                && track != null && MiniLyricsTimeline.isInstrumentalTitle(track.title());
    }

    /** Whether a lyrics provider name refers to SpicyLyrics data, including "(via ...)" qualifiers. */
    public static boolean isSpicyLyricsName(@Nullable String providerName) {
        if (providerName == null) {
            return false;
        }
        return providerName.startsWith("SpicyLyrics")
                || providerName.startsWith("Spicy Lyrics")
                || providerName.contains("RMM Revival");
    }

    public static String formatProviderName(@Nullable String providerName) {
        if (providerName == null) {
            return SPICY_DISPLAY_NAME;
        }
        if (providerName.contains("RMM Revival")) {
            return SPICY_DISPLAY_NAME + " (via RMM Revival)";
        }
        if (providerName.startsWith("SpicyLyrics") || providerName.startsWith("Spicy Lyrics")) {
            final int via = providerName.indexOf("(via ");
            if (via >= 0) {
                return SPICY_DISPLAY_NAME + " " + providerName.substring(via);
            }
            return SPICY_DISPLAY_NAME;
        }
        return providerName;
    }

    /**
     * The id the cache stores this under: the name shown to the user, minus any qualifier such
     * as "(via Lyrically)", so the cache keeps one entry per provider.
     */
    public static String cacheSourceFor(@Nullable Lyrics lyrics) {
        if (lyrics == null) {
            return "";
        }
        String providerName = lyrics.providerName();
        if (isSpicyLyricsName(providerName)) {
            return "SpicyLyrics";
        }
        for (String id : LyricsProviders.PROVIDER_ORDER) {
            if (providerName.equals(id)) {
                return id;
            }
        }
        for (String id : LyricsProviders.PROVIDER_ORDER) {
            if (providerName.startsWith(id + " ")) {
                return id;
            }
        }
        return providerName;
    }

    static String fingerprint(Lyrics lyrics) {
        if (lyrics == null) return "";
        String provider = lyrics.providerName();
        String raw = lyrics.rawFormat();
        // The JSON of LyricsPlus also says how long the request took, so it is never the same.
        if (raw != null && !raw.isEmpty()
                && !LyricsPlusProvider.FORMAT_TYPE.equals(lyrics.formatType())) {
            return provider + "|" + raw.hashCode();
        }
        StringBuilder sb = new StringBuilder();
        for (LyricsLine line : lyrics.lines()) {
            sb.append(line.text());
        }
        return provider + "|" + sb.toString().hashCode();
    }

    /**
     * Returns a copy of {@code track} with its duration reduced by the given SponsorBlock segments.
     * <p>
     * This aligns the video's runtime with the official audio release so that lyrics timed against
     * the studio track can pass the duration filter. Returns {@code track} unchanged if
     * {@link Settings#LYRICS_SB_MATCHING} is disabled or no valid segments are present.
     */
    static TrackInfo withEffectiveDuration(TrackInfo track,
                                           @Nullable List<SkipSegments.Seg> segs) {
        if (!Settings.LYRICS_SB_MATCHING.get()) {
            return track;
        }
        if (segs == null || segs.isEmpty() || track.durationSeconds() <= 0) {
            return track;
        }
        long contentMs = SkipSegments.effectiveDurationMs(track.durationSeconds() * 1000L, segs);
        int contentSeconds = (int) (contentMs / 1000);
        if (contentSeconds <= 0 || contentSeconds == track.durationSeconds()) {
            return track;
        }
        return new TrackInfo(track.title(), track.artist(), track.album(), contentSeconds);
    }

    /**
     * Whether these lyrics were fetched by video id, and so are written against the timeline the
     * player reports: playback time is already their clock, and the SponsorBlock segments must not
     * be subtracted from it. Results matched by title come from the released audio and always get the
     * subtraction; Captions matches by prefix because its ASR track carries a name of its own.
     */
    static boolean isVideoIdMatchedLyrics(@Nullable Lyrics lyrics) {
        if (lyrics == null) {
            return false;
        }
        String provider = lyrics.providerName();
        return (provider != null && provider.startsWith(Lyrics.CAPTIONS_PROVIDER))
                || "Unison".equals(provider)
                || "SimpMusic".equals(provider)
                || (provider != null && provider.startsWith("YouTube Music"));
    }

    static boolean isBlindProvider(LyricsProvider provider) {
        return switch (provider.name()) {
            case "Spotify", "AMLL", "bLyrics", "LyricsPlus", "Lyricify" -> true;
            default -> false;
        };
    }
}
