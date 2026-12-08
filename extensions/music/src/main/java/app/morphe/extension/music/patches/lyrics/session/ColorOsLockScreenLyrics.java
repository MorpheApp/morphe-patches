/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.session;

import android.content.Context;
import android.content.res.Configuration;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.os.Build;

import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import app.morphe.extension.music.patches.lyrics.LyricsPresentation;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.ui.LyricsSpanBuilder;
import app.morphe.extension.music.patches.lyrics.ui.LyricsTextUtils;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;

/**
 * On ColorOS / OPlus tablets, publishes the full timed-lyric timeline into the native lock-screen
 * lyric page instead of mirroring one line into the title. Lyrics are shipped once per change in
 * ColorOS's {@code lyricInfo} metadata key, which any other OPlus consumer ignores; publishing is
 * append-only onto the host metadata and every field is preserved. Devices that do not qualify
 * fall back to {@link LockScreenLyrics}'s title mirroring.
 */
public final class ColorOsLockScreenLyrics {

    /** ColorOS lock-screen lyric payload. */
    private static final String EXTRA_LYRIC_INFO = "lyricInfo";
    /** OPlus switch read by some lock-screen lyric builds. */
    private static final String EXTRA_OPLUS_MEDIA_CONFIG = "oplus.media.config";
    /** Legacy UCar whole-lyrics mirror of the LRC body. */
    private static final String EXTRA_UCAR_LYRICS_WHOLE = "ucar.media.metadata.LYRICS_WHOLE";
    /** Legacy UCar lyrics availability flag: 101 = lyrics, 102 = none. */
    private static final String EXTRA_UCAR_LYRICS_STATUS = "ucar.media.metadata.LYRICS_STATUS";
    private static final long LYRICS_STATUS_ON = 101L;
    private static final long LYRICS_STATUS_OFF = 102L;
    /** Keep the shared Binder transaction well under its ~1 MiB limit. */
    private static final int MAX_LRC_CHARS = 32_000;
    /** Smallest width in dp at which Android treats a device as a tablet. */
    private static final int TABLET_SMALLEST_WIDTH_DP = 600;
    private static final Set<String> OPLUS_BRANDS = Set.of("oppo", "oneplus", "realme");
    private static final Pattern LINE_BREAKS = Pattern.compile("[\\r\\n]+");
    /** Line-timed LRC; per-word karaoke would go in the optional rawLyric field, not here. */
    private static final int LYRIC_TYPE_LINE_TIMED = 0;

    private static volatile boolean published;

    private ColorOsLockScreenLyrics() {
    }

    /** @return Whether this device can show ColorOS native lock-screen lyrics. */
    public static boolean isSupported(@Nullable Context context) {
        if (context == null || !Settings.LYRICS_COLOROS_LOCKSCREEN.get()) {
            return false;
        }
        return isOplusRom(context) && isTablet(context);
    }

    static boolean isOplusRom(Context context) {
        try {
            if (isOplusBrand(Build.BRAND, Build.MANUFACTURER)) {
                return true;
            }
            if (!systemProperty("ro.oplus.os.public_version").isEmpty()) {
                return true;
            }
            return !systemProperty("ro.build.version.opporom").isEmpty();
        } catch (Throwable ex) {
            return false;
        }
    }

    /** Pure brand check, split out for tests. */
    static boolean isOplusBrand(@Nullable String brand, @Nullable String manufacturer) {
        String b = brand == null ? "" : brand.toLowerCase(Locale.ROOT);
        String m = manufacturer == null ? "" : manufacturer.toLowerCase(Locale.ROOT);
        return OPLUS_BRANDS.contains(b) || OPLUS_BRANDS.contains(m);
    }

    static boolean isTablet(Context context) {
        try {
            Configuration configuration = context.getResources().getConfiguration();
            return isTabletWidth(configuration == null ? 0 : configuration.smallestScreenWidthDp);
        } catch (Throwable ex) {
            return false;
        }
    }

    /** Pure width check, split out for tests. */
    static boolean isTabletWidth(int smallestScreenWidthDp) {
        return smallestScreenWidthDp >= TABLET_SMALLEST_WIDTH_DP;
    }

    private static String systemProperty(String key) {
        try {
            Class<?> props = Class.forName("android.os.SystemProperties");
            String value = (String) props.getMethod("get", String.class).invoke(null, key);
            return value == null ? "" : value;
        } catch (Throwable ignored) {
            return "";
        }
    }

    /**
     * Publishes full line-timed lyrics. {@code lineLrc} null/empty publishes {@code noLyric};
     * {@code translationLyric} is an optional same-timestamp translation or romanization lane.
     * Everything already in {@code original} is preserved. Skips publishing when the session
     * already carries exactly this payload.
     *
     * @return Whether the session carries the payload afterwards.
     */
    public static boolean publish(MediaSession session, MediaMetadata original, @Nullable String lineLrc,
                                  @Nullable String translationLyric, String songName, String artist,
                                  String songId, String provider) {
        if (session == null || original == null) {
            return false;
        }
        String lyric = lineLrc == null || lineLrc.isEmpty() ? null : lineLrc;
        String secondary = translationLyric == null || translationLyric.isEmpty() ? null : translationLyric;
        String info = lyricInfoJson(songName, artist, songId, lyric, secondary, provider);
        if (info == null) {
            return false;
        }
        long status = lyric == null ? LYRICS_STATUS_OFF : LYRICS_STATUS_ON;
        String whole = lyric == null ? "" : lyric;

        MediaMetadata current = sessionMetadata(session);
        if (info.equals(getString(current, EXTRA_LYRIC_INFO))
                && "1".equals(getString(current, EXTRA_OPLUS_MEDIA_CONFIG))
                && whole.equals(getString(current, EXTRA_UCAR_LYRICS_WHOLE))
                && getLong(current, EXTRA_UCAR_LYRICS_STATUS) == status) {
            published = true;
            return true;
        }

        try {
            MediaMetadata.Builder builder = new MediaMetadata.Builder(original);
            builder.putString(EXTRA_LYRIC_INFO, info);
            builder.putString(EXTRA_OPLUS_MEDIA_CONFIG, "1");
            builder.putString(EXTRA_UCAR_LYRICS_WHOLE, whole);
            builder.putLong(EXTRA_UCAR_LYRICS_STATUS, status);
            session.setMetadata(builder.build());
            published = true;
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "ColorOS lyric publication failed", ex);
            return false;
        }
    }

    /** Convenience overload for line-timed lyrics without a secondary track. */
    public static boolean publish(MediaSession session, MediaMetadata original, @Nullable String lineLrc,
                                  String songName, String artist, String songId, String provider) {
        return publish(session, original, lineLrc, null, songName, artist, songId, provider);
    }

    /** Removes what {@link #publish} added, restoring the app's original metadata. */
    public static void clearIfPushed(@Nullable MediaSession session, @Nullable MediaMetadata original) {
        boolean wasPublished = published;
        published = false;
        if (session == null || original == null || !wasPublished) {
            return;
        }
        try {
            session.setMetadata(original);
        } catch (Exception ex) {
            Logger.printException(() -> "ColorOS lyric restore failed", ex);
        }
    }

    /** Builds ColorOS {@code lyricInfo}; returns null only if JSON encoding itself fails. */
    @Nullable
    static String lyricInfoJson(String songName, String artist, String songId,
                                @Nullable String lineLrc, String provider) {
        return lyricInfoJson(songName, artist, songId, lineLrc, null, provider);
    }

    /** Builds ColorOS {@code lyricInfo}; returns null only if JSON encoding itself fails. */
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
            return null;
        }
    }

    /** Two line-timed LRC lanes with identical timestamps on any emitted secondary line. */
    public record TimedLyricTracks(String lyric, @Nullable String translationLyric) {
    }

    /** @return Single line-timed LRC for the filtered lyrics; empty when nothing is singable. */
    public static String toLineLrc(@Nullable Lyrics lyrics) {
        return lyrics == null ? "" : toLineLrc(lyrics.lines());
    }

    /** Serializes synced lines as LRC; background, empty and untimed lines are dropped. */
    static String toLineLrc(@Nullable List<LyricsLine> lines) {
        return toLineLrcWithSecondary(lines, new LyricsPresentation.RenderState(
                "NONE", false, false, false, null, null)).lyric();
    }

    /** Builds original + secondary LRC according to the panel's current rendering mode. */
    public static TimedLyricTracks toLineLrcWithSecondary(@Nullable Lyrics lyrics,
                                                          LyricsPresentation.RenderState renderState) {
        return lyrics == null
                ? new TimedLyricTracks("", null)
                : toLineLrcWithSecondary(lyrics.lines(), renderState);
    }

    /** Builds original + secondary LRC according to the panel's current rendering mode. */
    static TimedLyricTracks toLineLrcWithSecondary(@Nullable List<LyricsLine> lines,
                                                   LyricsPresentation.RenderState renderState) {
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
                        // ColorOS can carry original + one secondary; case5 asks for original only.
                        lyricText = original;
                    } else if (translationShown) {
                        secondary = translation;
                    } else if (romanizationShown) {
                        secondary = romaji;
                    }
                }
            }

            String timestamp = timestamp(line.startTimeMs());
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

    @Nullable
    private static MediaMetadata sessionMetadata(MediaSession session) {
        try {
            MediaController controller = session.getController();
            return controller == null ? null : controller.getMetadata();
        } catch (Throwable ex) {
            return null;
        }
    }

    @Nullable
    private static String getString(@Nullable MediaMetadata metadata, String key) {
        try {
            return metadata == null ? null : metadata.getString(key);
        } catch (Throwable ex) {
            return null;
        }
    }

    private static long getLong(@Nullable MediaMetadata metadata, String key) {
        try {
            return metadata == null ? 0L : metadata.getLong(key);
        } catch (Throwable ex) {
            return 0L;
        }
    }
}
