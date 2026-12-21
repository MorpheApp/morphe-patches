/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2625
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.session;

import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Objects;
import java.util.function.LongUnaryOperator;

import app.morphe.extension.music.patches.lyrics.LyricsDisplayState;
import app.morphe.extension.music.patches.lyrics.LyricsManager;
import app.morphe.extension.music.patches.lyrics.LyricsPresentation;
import app.morphe.extension.music.patches.lyrics.SkipSegments;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.MetadataCleaner;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.LocalMedia;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Publishes synced lyrics into the MediaSession through two independent channels, which may
 * be enabled together in a single metadata push: mirroring the currently sung line into the
 * title (shown on the lock screen, Android Auto and Bluetooth displays, with the artist
 * rewritten to {@code "artist - title"}), and the {@code lyricInfo} payload built by
 * {@link LyricInfoLockScreenLyrics} for consumers that read it.
 *
 * <p>Observed at the app's {@link MediaSession#setMetadata(MediaMetadata)} call site to capture
 * the session and the original metadata; modified metadata is pushed from a ticker via the
 * framework directly, so it never re-enters the hooked call site and the lyrics/scrobbling
 * observers reading the original metadata are unaffected. Other fields, notably album art, are
 * preserved by copying the original metadata, including the display variants of title and artist.
 *
 * <p>Android 11+ only: Android 10 lock screens render the media notification (text baked into the
 * RemoteViews at post time) instead of session metadata, so a pushed line would never be shown.
 */
@SuppressWarnings("unused")
public final class LockScreenLyrics {

    private static final long MAX_NUDGE_RECEIPT_AGE_MS = 6 * 60 * 60 * 1000L;
    @Nullable
    private static volatile WeakReference<MediaSession> sessionRef;
    @Nullable
    private static volatile MediaMetadata originalMetadata;
    @Nullable
    private static volatile String realTitle;
    @Nullable
    private static volatile String realArtist;
    @Nullable
    private static String cachedCleanedTitle;
    @Nullable
    private static String cachedCleanedArtist;
    /** Title and artist pushed on the last tick, to avoid redundant {@code setMetadata} calls. */
    @Nullable
    private static volatile String lastPushedTitle;
    @Nullable
    private static String lastPushedArtist;
    /** {@code lyricInfo} payload pushed on the last tick, or null when it was not pushed. */
    @Nullable
    private static volatile String lastPushedLyricInfo;
    /** LRC written next to the last pushed {@code lyricInfo}. */
    @Nullable
    private static String lastPushedLyricsWhole;
    /** Signature of the pushed {@code lyricInfo} content, so it is pushed again only when it changes. */
    @Nullable
    private static String lastLyricInfoSignature;
    /** Bumped on every push so the app's lyric loader never sees a repeated song id. */
    private static int lyricPushSeq;
    /** Set when the app pushes fresh metadata, so the next tick pushes it again. */
    private static volatile boolean needsRepush;
    @Nullable
    private static volatile PlaybackState playbackState;

    /** Drives the periodic check that mirrors the current line into the MediaSession. */
    private static final LyricsTicker ticker = new LyricsTicker(LockScreenLyrics::tick);
    private static volatile long observedPositionMs;
    private static volatile long observedAtElapsedMs;

    /**
     * Re-arms the ticker whenever lyrics arrive or disappear, so a late lookup does not
     * leave the mirror stuck on the track title, and when the offset changes outside the panel.
     */
    private static final LyricsManager.Listener lyricsListener = new LyricsManager.Listener() {
        @Override
        public void onLyricsChanged(LyricsManager.State state, @Nullable Lyrics lyrics) {
            if (state == LyricsManager.State.LOADED || state == LyricsManager.State.NOT_FOUND) {
                ticker.schedule();
            }
        }

        @Override
        public void onTemporaryOffsetChanged(int offsetMs) {
            ticker.schedule();
        }
    };

    /** Re-pushes at once when the panel changes what it shows, such as romaji or translation. */
    private static final LyricsDisplayState.Listener displayStateListener = () -> ticker.schedule();

    private LockScreenLyrics() {
    }

    private static boolean titleLyricsEnabled() {
        return Settings.LYRICS_ENABLED.get() && Settings.LYRICS_MEDIASESSION.get();
    }

    private static boolean anyLyricsEnabled() {
        return titleLyricsEnabled() || LyricInfoLockScreenLyrics.isEnabled();
    }

    /** Pushes the current line again, as a lyrics setting changed how it is shown. */
    public static void onSettingsChanged() {
        lastLyricInfoSignature = null;
        needsRepush = true;
        tick();
    }

    /**
     * Observed at the app's {@code MediaSession.setMetadata} call site. Captures the session
     * and original metadata and (re)starts the ticker when the feature is enabled.
     */
    public static void onMediaSessionSetMetadata(MediaSession session, MediaMetadata original) {
        try {
            if (session == null || original == null) {
                return;
            }

            sessionRef = new WeakReference<>(session);
            originalMetadata = original;

            String rt = original.getString(MediaMetadata.METADATA_KEY_TITLE);
            String ra = original.getString(MediaMetadata.METADATA_KEY_ARTIST);
            if (!Objects.equals(rt, realTitle) || !Objects.equals(ra, realArtist)) {
                LyricsPresentation.resetTrackCycle();
            }
            realTitle = rt;
            realArtist = ra;

            String[] parsed = MetadataCleaner.parseCleanTitleAndArtist(rt, ra);
            cachedCleanedTitle = parsed[1];
            cachedCleanedArtist = parsed[0];

            if (!anyLyricsEnabled()) {
                LyricsManager.getInstance().removeListener(lyricsListener);
                LyricsManager.displayState().removeListener(displayStateListener);
                ticker.stop();
                lastPushedTitle = null;
                lastPushedLyricInfo = null;
                lastPushedLyricsWhole = null;
                lastLyricInfoSignature = null;
                return;
            }

            Uri mediaUri = LocalMedia.getMediaUri(original);
            LyricsManager.getInstance().onDisplayedTrackChanged(rt, ra, mediaUri);
            LyricsManager.getInstance().addListener(lyricsListener);
            LyricsDisplayState displayState = LyricsManager.displayState();
            displayState.removeListener(displayStateListener);
            displayState.addListener(displayStateListener);
            lastPushedTitle = null;
            lastPushedLyricInfo = null;
            lastPushedLyricsWhole = null;
            needsRepush = true;
            ticker.schedule();
        } catch (Exception ex) {
            Logger.printException(() -> "onMediaSessionSetMetadata failure", ex);
        }
    }

    /**
     * Observed at the app's {@code MediaSession.setPlaybackState} call site. Captures the
     * latest playback state so a refresh nudge can be attached to line pushes, and revives
     * the ticker when the feature is enabled, because state updates keep arriving while no
     * metadata pushes are running.
     */
    public static void onPlaybackState(@Nullable PlaybackState state) {
        if (state == null) {
            return;
        }

        observedPositionMs = state.getPosition();
        observedAtElapsedMs = SystemClock.elapsedRealtime();
        playbackState = state;

        if (anyLyricsEnabled() && sessionRef != null) {
            ticker.schedule();
        }
    }

    private static void tick() {
        try {
            push();
        } catch (Exception ex) {
            Logger.printException(() -> "tick failure", ex);
            lastPushedTitle = null;
            lastPushedLyricInfo = null;
            ticker.schedule();
        }
    }

    private static void push() {
        WeakReference<MediaSession> reference = sessionRef;
        MediaMetadata original = originalMetadata;
        if (!anyLyricsEnabled() || reference == null || original == null) {
            restoreIfPushed();
            LyricsManager.getInstance().removeListener(lyricsListener);
            LyricsManager.displayState().removeListener(displayStateListener);
            ticker.stop();
            return;
        }

        MediaSession session = reference.get();
        if (session == null) {
            // The session was released; wait for the next metadata update.
            ticker.stop();
            lastPushedTitle = null;
            lastPushedLyricInfo = null;
            lastPushedLyricsWhole = null;
            lastLyricInfoSignature = null;
            return;
        }

        @Nullable
        String lyricInfo = null;
        @Nullable
        String lyricsWhole = null;
        if (LyricInfoLockScreenLyrics.isEnabled()) {
            try {
                LyricInfoPayload payload = buildLyricInfo(original);
                if (payload != null) {
                    final String signature = payload.signature();
                    if (!signature.equals(lastLyricInfoSignature) || lastPushedLyricInfo == null) {
                        lastLyricInfoSignature = signature;
                        lyricPushSeq++;
                        lyricInfo = LyricInfoLockScreenLyrics.lyricInfoJson(
                                payload.songName(), payload.artist(),
                                payload.songIdBase() + '#' + lyricPushSeq,
                                payload.lyric(), payload.translation(), payload.provider());
                        lyricsWhole = payload.lyric();
                    } else {
                        lyricInfo = lastPushedLyricInfo;
                        lyricsWhole = lastPushedLyricsWhole;
                    }
                }
            } catch (Exception ex) {
                // Payload building failed; keep the plain title-mirroring channel working.
                Logger.printException(() -> "lyricInfo lock screen lyrics failed, using title mirroring", ex);
            }
        }

        @Nullable
        String newTitle = null;
        @Nullable
        String artist = null;
        if (titleLyricsEnabled() && lyricsMatch()) {
            newTitle = getCurrentLine();
            artist = getTrackLine();
        }

        if (lyricInfo == null && newTitle == null) {
            restoreIfPushed();
            ticker.schedule();
            return;
        }

        if (!needsRepush && Objects.equals(lyricInfo, lastPushedLyricInfo)
                && Objects.equals(newTitle, lastPushedTitle)
                && Objects.equals(artist, lastPushedArtist)) {
            ticker.schedule();
            return;
        }

        MediaMetadata.Builder builder = new MediaMetadata.Builder(original);
        if (lyricInfo != null) {
            LyricInfoLockScreenLyrics.putInto(builder, lyricInfo, lyricsWhole);
        }
        if (newTitle != null) {
            builder.putString(MediaMetadata.METADATA_KEY_TITLE, newTitle);
            builder.putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, newTitle);
            builder.putString(MediaMetadata.METADATA_KEY_ARTIST, artist);
            builder.putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, artist);
        }
        MediaMetadata metadata = builder.build();

        boolean titleWasPushed = lastPushedTitle != null;
        session.setMetadata(metadata);
        if (newTitle != null) {
            LyricsNotificationRefresh.refresh(session, newTitle,
                    metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE));
        } else if (titleWasPushed) {
            refreshNotificationWithOriginal(session, original);
        }
        lastPushedLyricInfo = lyricInfo;
        lastPushedLyricsWhole = lyricsWhole;
        lastPushedTitle = newTitle;
        lastPushedArtist = artist;
        needsRepush = false;
        if (newTitle != null || titleWasPushed) {
            nudgePlaybackState(session);
        }

        ticker.schedule();
    }

    private static void refreshNotificationWithOriginal(MediaSession session, MediaMetadata original) {
        String title = original.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
        String text = original.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
        LyricsNotificationRefresh.refresh(session,
                title != null ? title : original.getString(MediaMetadata.METADATA_KEY_TITLE),
                text != null ? text : original.getString(MediaMetadata.METADATA_KEY_ARTIST));
    }

    /**
     * Re-dispatches the app's playback state with a rebased position so media surfaces that
     * refresh only on a state change pick up the line just pushed. The position continues from
     * the receipt-time reading on the {@link SystemClock#elapsedRealtime} timebase
     * {@link PlaybackState} mandates, so the seek bar keeps advancing instead of jumping
     * backwards. Pushed through the framework, so the hooked app call site is not re-entered.
     */
    private static void nudgePlaybackState(MediaSession session) {
        PlaybackState captured = playbackState;
        if (captured == null) {
            return;
        }

        final long now = SystemClock.elapsedRealtime();
        final long receiptAge = now - observedAtElapsedMs;
        final float speed = captured.getPlaybackSpeed();

        if (captured.getState() != PlaybackState.STATE_PLAYING || speed <= 0f
                || observedAtElapsedMs == 0
                || receiptAge < 0 || receiptAge > MAX_NUDGE_RECEIPT_AGE_MS) {
            session.setPlaybackState(captured);
            return;
        }

        long position = observedPositionMs + (long) (receiptAge * speed);
        PlaybackState nudged = new PlaybackState.Builder(captured)
                .setState(captured.getState(), position, speed, now)
                .build();
        session.setPlaybackState(nudged);
    }

    private static void restoreIfPushed() {
        WeakReference<MediaSession> reference = sessionRef;
        MediaSession session = reference != null ? reference.get() : null;
        MediaMetadata original = originalMetadata;
        boolean titleWasPushed = lastPushedTitle != null;
        boolean lyricInfoWasPushed = lastPushedLyricInfo != null;
        lastPushedTitle = null;
        lastPushedLyricInfo = null;
        lastPushedLyricsWhole = null;
        lastPushedArtist = null;
        lastLyricInfoSignature = null;
        needsRepush = false;
        if (session == null || original == null || (!titleWasPushed && !lyricInfoWasPushed)) {
            return;
        }
        session.setMetadata(original);
        if (titleWasPushed) {
            refreshNotificationWithOriginal(session, original);
            nudgePlaybackState(session);
        }
    }

    @Nullable
    public static MediaSession mediaSession() {
        WeakReference<MediaSession> reference = sessionRef;
        return reference != null ? reference.get() : null;
    }

    /**
     * The {@code lyricInfo} content for the current track, timed like the panel: the offset and
     * the skipped SponsorBlock segments are applied to every line, so all lyric surfaces agree.
     */
    @Nullable
    private static LyricInfoPayload buildLyricInfo(MediaMetadata original) {
        LyricsManager manager = LyricsManager.getInstance();
        boolean match = trackMatches();
        boolean hasSynced = match && manager.areLyricsSynced();
        String lineLrc = null;
        String translationLyric = null;
        if (hasSynced) {
            final long effectiveOffsetMs = Settings.LYRICS_OFFSET_MS.get()
                    + (long) manager.getTemporaryOffsetMs();
            final List<SkipSegments.Seg> segs = manager.exportSegs();
            final LongUnaryOperator timeMapper = lyricTimeMs -> {
                final long shifted = Math.max(0L, lyricTimeMs + effectiveOffsetMs);
                return SkipSegments.remapTimestamp(shifted, segs);
            };
            LyricInfoLockScreenLyrics.TimedLyricTracks tracks =
                    LyricInfoLockScreenLyrics.toLineLrcWithSecondary(
                            manager.getCurrentLyrics(), LyricsPresentation.renderState(), timeMapper);
            String lyric = tracks.lyric();
            if (!lyric.isEmpty()) {
                lineLrc = lyric;
                translationLyric = tracks.translationLyric();
            }
        }

        String songName = realTitle;
        if (songName == null || songName.isEmpty()) {
            songName = original.getString(MediaMetadata.METADATA_KEY_TITLE);
        }
        if (songName == null) {
            songName = "";
        }
        String artistName = realArtist;
        if (artistName == null || artistName.isEmpty()) {
            artistName = original.getString(MediaMetadata.METADATA_KEY_ARTIST);
        }
        if (artistName == null) {
            artistName = "";
        }

        String songId = VideoInformation.getVideoId();
        if (songId == null || songId.isEmpty()) {
            songId = songName + " - " + artistName;
        }
        Context context = Utils.getContext();
        String provider = context != null ? context.getPackageName() : "";
        String currentLine = hasSynced ? manager.getCurrentLineText() : null;

        return new LyricInfoPayload(songName, artistName, songId,
                lineLrc, translationLyric, provider, currentLine);
    }

    /** The {@code lyricInfo} content, with a signature that changes whenever anything shown changes. */
    private record LyricInfoPayload(String songName, String artist, String songIdBase,
                                    @Nullable String lyric, @Nullable String translation,
                                    String provider, @Nullable String currentLine) {
        String signature() {
            return songIdBase + '|' + provider + '|' + songName + '|' + artist + '|'
                    + lyric + '|' + translation + '|' + currentLine;
        }
    }

    private static boolean lyricsMatch() {
        return trackMatches() && LyricsManager.getInstance().areLyricsSynced();
    }

    private static boolean trackMatches() {
        LyricsManager manager = LyricsManager.getInstance();
        TrackInfo track = manager.getCurrentTrack();
        if (track == null) {
            return false;
        }
        return Objects.equals(track.title(), cachedCleanedTitle)
                && Objects.equals(track.artist(), cachedCleanedArtist);
    }

    private static String getCurrentLine() {
        String line = LyricsManager.getInstance().getCurrentLineText();
        if (line == null) {
            String rt = realTitle;
            return rt == null ? "" : rt;
        }
        return line;
    }

    /** The track format shown as the artist, or the plain artist if the title is unknown. */
    private static String getTrackLine() {
        String ra = realArtist;
        String artist = ra == null ? "" : ra;
        String rt = realTitle;
        return rt == null || rt.isEmpty() ? artist : LyricsPresentation.trackLabel(rt, artist);
    }
}
