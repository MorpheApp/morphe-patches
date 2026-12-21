/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6158
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.session;

import android.annotation.SuppressLint;
import android.media.MediaMetadata;

import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.util.List;
import java.util.Locale;
import java.util.function.LongUnaryOperator;
import java.util.regex.Pattern;

import app.morphe.extension.music.patches.lyrics.LyricsPresentation;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.ui.LyricsSpanBuilder;
import app.morphe.extension.music.patches.lyrics.ui.LyricsTextUtils;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;

/**
 * Publishes the full timed-lyric timeline in the {@code lyricInfo} metadata key for consumers
 * that read it: the native ColorOS (OPPO systems) lock-screen lyric page and third-party
 * lyric modules that consume {@code lyricInfo}. Publishing is append-only onto the host
 * metadata and every field is preserved, so consumers that do not read the key ignore it.
 * Some systems only accept the key from specific package names.
 */
public final class LyricInfoLockScreenLyrics {

    /** Lock-screen lyric payload. */
    private static final String EXTRA_LYRIC_INFO = "lyricInfo";
    /** Full line-timed LRC, the key the ColorOS immersive lyric page reads. */
    private static final String EXTRA_LYRICS_WHOLE = "ucar.media.metadata.LYRICS_WHOLE";
    /** OPlus switch read by some lock-screen lyric builds. */
    private static final String EXTRA_OPLUS_MEDIA_CONFIG = "oplus.media.config";
    /** Keep the shared Binder transaction well under its ~1 MiB limit. */
    private static final int MAX_LRC_CHARS = 32_000;
    private static final Pattern LINE_BREAKS = Pattern.compile("[\\r\\n]+");
    /** Line-timed LRC; per-word karaoke would go in the optional rawLyric field, not here. */
    private static final int LYRIC_TYPE_LINE_TIMED = 0;

    private LyricInfoLockScreenLyrics() {
    }

    /** @return Whether {@code lyricInfo} lock-screen lyrics are enabled. */
    public static boolean isEnabled() {
        return Settings.LYRICS_ENABLED.get() && Settings.LYRICS_LYRICINFO_LOCKSCREEN.get();
    }

    /** Adds the {@code lyricInfo} payload (and the OPlus media switch) to {@code builder}. */
    @SuppressLint("WrongConstant") // Custom keys read by lock screens that show lyrics.
    static void putInto(MediaMetadata.Builder builder, String lyricInfo, @Nullable String lyricsWhole) {
        builder.putString(EXTRA_LYRIC_INFO, lyricInfo);
        if (lyricsWhole != null) {
            builder.putString(EXTRA_LYRICS_WHOLE, lyricsWhole);
        }
        builder.putString(EXTRA_OPLUS_MEDIA_CONFIG, "1");
    }

    /** Builds {@code lyricInfo}; returns null only if JSON encoding itself fails. */
    @Nullable
    static String lyricInfoJson(String songName, String artist, String songId,
                                @Nullable String lineLrc, String provider) {
        return lyricInfoJson(songName, artist, songId, lineLrc, null, provider);
    }

    /** Builds {@code lyricInfo}; returns null only if JSON encoding itself fails. */
    @Nullable
    static String lyricInfoJson(String songName, String artist, String songId, @Nullable String lineLrc,
                                @Nullable String translationLyric, String provider) {
        boolean hasLyric = lineLrc != null && !lineLrc.isEmpty();
        boolean hasTranslation = translationLyric != null && !translationLyric.isEmpty();
        try {
            JSONObject info = new JSONObject();
            info.put("songName", songName == null ? "" : songName);
            info.put("artist", artist == null ? "" : artist);
            info.put("songId", songId == null ? "" : songId);
            info.put("lyricType", LYRIC_TYPE_LINE_TIMED);
            if (hasLyric) {
                info.put("lyric", lineLrc);
            }
            if (hasTranslation) {
                info.put("translationLyric", translationLyric);
            }
            info.put("noLyric", !hasLyric);
            info.put("provider", provider == null ? "" : provider);
            return info.toString();
        } catch (Exception ex) {
            Logger.printException(() -> "lyricInfoJson failure", ex);
            return null;
        }
    }

    /** Two line-timed LRC lanes with identical timestamps on any emitted secondary line. */
    public record TimedLyricTracks(String lyric, @Nullable String translationLyric) {
    }

    /** Serializes synced lines as LRC; background, empty and untimed lines are dropped. */
    static String toLineLrc(@Nullable List<LyricsLine> lines) {
        return toLineLrcWithSecondary(lines, new LyricsPresentation.RenderState(
                "NONE", false, false, false, null, null)).lyric();
    }

    /** Builds original + secondary LRC according to the panel's current rendering mode. */
    public static TimedLyricTracks toLineLrcWithSecondary(@Nullable Lyrics lyrics,
                                                          LyricsPresentation.RenderState renderState) {
        return toLineLrcWithSecondary(lyrics, renderState, timeMs -> timeMs);
    }

    /**
     * Same as {@link #toLineLrcWithSecondary(Lyrics, LyricsPresentation.RenderState)}, applying
     * {@code timeMapper} to every emitted timestamp so the payload follows the same timeline as
     * the panel (offset and skipped segments).
     */
    public static TimedLyricTracks toLineLrcWithSecondary(@Nullable Lyrics lyrics,
                                                          LyricsPresentation.RenderState renderState,
                                                          LongUnaryOperator timeMapper) {
        return lyrics == null
                ? new TimedLyricTracks("", null)
                : toLineLrcWithSecondary(lyrics.lines(), renderState, timeMapper);
    }

    /** Builds original + secondary LRC according to the panel's current rendering mode. */
    static TimedLyricTracks toLineLrcWithSecondary(@Nullable List<LyricsLine> lines,
                                                   LyricsPresentation.RenderState renderState) {
        return toLineLrcWithSecondary(lines, renderState, timeMs -> timeMs);
    }

    /** Builds original + secondary LRC, mapping every timestamp through {@code timeMapper}. */
    static TimedLyricTracks toLineLrcWithSecondary(@Nullable List<LyricsLine> lines,
                                                   LyricsPresentation.RenderState renderState,
                                                   LongUnaryOperator timeMapper) {
        if (lines == null || lines.isEmpty()) {
            return new TimedLyricTracks("", null);
        }
        String onlyMode = renderState.onlyMode() == null ? "NONE" : renderState.onlyMode();
        boolean translationShown = renderState.translationShown();
        boolean romanizationShown = renderState.romanizationShown();
        boolean swap = renderState.swapTransRoma();

        StringBuilder lyricOut = new StringBuilder();
        StringBuilder secondaryOut = new StringBuilder();
        for (int index = 0; index < lines.size(); index++) {
            LyricsLine line = lines.get(index);
            if (line.isBG() || line.startTimeMs() == LyricsLine.NO_TIME) {
                continue;
            }
            String originalDisplay = LyricsTextUtils.displayLineText(line);
            String original = originalDisplay == null ? "" : originalDisplay.trim();
            if (original.isEmpty()) {
                continue;
            }
            @Nullable
            String translation = nonBlank(LyricsSpanBuilder.translationAt(line, index, renderState.translatedLines()));
            @Nullable
            String romaji = nonBlank(LyricsSpanBuilder.romanizationForOnlyMode(line, index, renderState.romanizedLines()));

            String lyricText = original;
            @Nullable
            String secondary = null;
            switch (onlyMode) {
                case "TRANS" -> lyricText = translation != null ? translation : original;
                case "ROMA" -> lyricText = romaji != null ? romaji : original;
                case "BOTH" -> {
                    LyricsSpanBuilder.DualTracks dual = LyricsSpanBuilder.dualTracksFor(
                            line, index, translation, originalDisplay, renderState.romanizedLines(), swap);
                    lyricText = dual.main();
                    secondary = dual.secondary();
                }
                default -> {
                    if (translationShown && romanizationShown) {
                        // lyricInfo can carry original + one secondary; case5 asks for original only.
                        lyricText = original;
                    } else if (translationShown) {
                        secondary = translation;
                    } else if (romanizationShown) {
                        secondary = romaji;
                    }
                }
            }

            String timestamp = timestamp(timeMapper.applyAsLong(line.startTimeMs()));
            String lyricRendered = sanitizeLrcText(lyricText);
            if (lyricRendered.isEmpty()) {
                continue;
            }
            // The shared Binder transaction carries metadata plus artwork; cap the payload.
            if (lyricRendered.length() > MAX_LRC_CHARS - lyricOut.length() - timestamp.length() - 1) {
                break;
            }
            lyricOut.append(timestamp).append(lyricRendered).append('\n');

            String secondaryRendered = sanitizeLrcText(secondary);
            if (secondaryRendered.isEmpty()) {
                continue;
            }
            String secondaryLine = timestamp + secondaryRendered + "\n";
            if (secondaryLine.length() <= MAX_LRC_CHARS - secondaryOut.length()) {
                secondaryOut.append(secondaryLine);
            }
        }
        String lyricResult = lyricOut.toString();
        String secondaryResult = secondaryOut.toString();
        return new TimedLyricTracks(
                lyricResult,
                secondaryResult.isEmpty() ? null : secondaryResult);
    }

    private static String sanitizeLrcText(@Nullable String text) {
        if (text == null) {
            return "";
        }
        return LINE_BREAKS.matcher(text.trim()).replaceAll(" ");
    }

    @Nullable
    private static String nonBlank(@Nullable String value) {
        return value == null || value.trim().isEmpty() ? null : value;
    }

    /** {@code [mm:ss.mmm]}; anything before 0 clamps to 0. */
    static String timestamp(long timeMs) {
        long total = Math.max(0L, timeMs);
        long minutes = total / 60_000;
        long seconds = (total / 1_000) % 60;
        long milliseconds = total % 1_000;
        return String.format(Locale.ROOT, "[%02d:%02d.%03d]", minutes, seconds, milliseconds);
    }
}
