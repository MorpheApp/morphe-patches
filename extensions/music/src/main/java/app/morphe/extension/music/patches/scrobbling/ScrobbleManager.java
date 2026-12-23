/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/1856
 * https://github.com/MorpheApp/morphe-patches/pull/6591
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.scrobbling;

import android.media.MediaMetadata;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.util.Pair;

import androidx.annotation.Nullable;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.morphe.extension.music.patches.scrobbling.lastfm.LastFM;
import app.morphe.extension.music.patches.scrobbling.listenbrainz.ListenBrainz;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.TrackMetadataCleanup;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * All methods must be called on main thread.
 */
@SuppressWarnings("unused")
public class ScrobbleManager {
    private static ScrobbleManager instance;

    public static ScrobbleManager getInstance() {
        Utils.verifyOnMainThread();
        if (instance == null) {
            instance = new ScrobbleManager();
        }
        return instance;
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    /** Metadata of the current track, kept so it can be read again as the song of an album. */
    private MediaMetadata currentMetadata;

    private String currentTitle;
    private String currentArtist;
    private String currentAlbum;
    private String currentSongId;
    private int currentDurationSeconds;

    private long songStartedAtSeconds;
    private boolean songStarted;
    private boolean isPlayerPlaying;

    private final List<ScrobbleTimer> timers = List.of(
            new ScrobbleTimer(handler) {
                @Override
                boolean isEnabled() {
                    return Settings.LISTENBRAINZ_SCROBBLING.get();
                }

                @Override
                void updateNowPlaying() {
                    ListenBrainz.updateNowPlayingAsync(currentArtist, currentTitle, currentSongId,
                            currentAlbum, currentDurationSeconds);
                }

                @Override
                void sendScrobble() {
                    ListenBrainz.scrobbleAsync(currentArtist, currentTitle, songStartedAtSeconds,
                            currentSongId, currentAlbum, currentDurationSeconds);
                }
            },
            new ScrobbleTimer(handler) {
                @Override
                boolean isEnabled() {
                    return Settings.LASTFM_SCROBBLING.get() && !Settings.LASTFM_SESSION_KEY.get().isBlank();
                }

                @Override
                void updateNowPlaying() {
                    LastFM.updateNowPlaying(Settings.LASTFM_SESSION_KEY.get(), currentArtist, currentTitle,
                            currentAlbum, currentDurationSeconds);
                }

                @Override
                void sendScrobble() {
                    // The timer can still run after the user logged out.
                    String sessionKey = Settings.LASTFM_SESSION_KEY.get();
                    if (!sessionKey.isBlank()) {
                        LastFM.scrobble(sessionKey, currentArtist, currentTitle, currentAlbum,
                                currentDurationSeconds, songStartedAtSeconds);
                    }
                }
            }
    );

    private ScrobbleManager() {
        VideoInformation.addVideoIdListener(videoId -> reloadCurrentTrack());
    }

    /**
     * The video id of the app can land after the metadata of a track, so the track is read again
     * when it arrives.
     */
    private void reloadCurrentTrack() {
        Utils.runOnMainThread(() -> {
            MediaMetadata metadata = currentMetadata;
            if (metadata != null) {
                onSetMetadata(metadata);
            }
        });
    }

    private String cleanTitle(String title) {
        if (title == null) return null;
        String clean = title;
        if (Settings.SCROBBLING_METADATA_CLEANUP.get()) {
            clean = applyCustomRegex(TrackMetadataCleanup.removeTitleClutter(clean));
        }
        return TrackMetadataCleanup.normalizeWhitespace(clean);
    }

    private String cleanArtist(String artist) {
        if (artist == null) return null;
        String clean = artist;
        if (Settings.SCROBBLING_METADATA_CLEANUP.get()) {
            clean = applyCustomRegex(TrackMetadataCleanup.removeArtistClutter(clean));
        }
        return TrackMetadataCleanup.normalizeWhitespace(clean);
    }

    private String cleanAlbum(String album) {
        if (album == null) return null;
        String clean = album;
        if (Settings.SCROBBLING_METADATA_CLEANUP.get()) {
            clean = applyCustomRegex(TrackMetadataCleanup.removeAlbumClutter(clean));
        }
        return TrackMetadataCleanup.normalizeWhitespace(clean);
    }

    private Pair<String, String> resolveTitleAndArtist(String rawTitle, String rawArtist) {
        String title = cleanTitle(rawTitle);
        String artist = cleanArtist(rawArtist);

        if (Settings.SCROBBLING_PARSE_TITLE.get() && rawTitle != null) {
            String separator = " - ";
            final int separatorLength = separator.length();
            final int separatorIndex = rawTitle.indexOf(separator);
            if (separatorIndex > 0 && separatorIndex < rawTitle.length() - separatorLength) {
                String parsedArtist = cleanArtist(rawTitle.substring(0, separatorIndex).trim());
                String parsedTrack = cleanTitle(rawTitle.substring(separatorIndex + separatorLength).trim());
                if (!parsedArtist.isEmpty() && !parsedTrack.isEmpty()) {
                    title = parsedTrack;
                    artist = parsedArtist;
                }
            }
        }

        return new Pair<>(title, artist);
    }

    private static String applyCustomRegex(String input) {
        String customRegex = Settings.SCROBBLING_CUSTOM_REGEX.get();
        if (customRegex.isBlank()) return input;
        try {
            return input.replaceAll(customRegex, "");
        } catch (Exception ex) {
            Logger.printException(() -> "Error applying custom regex: " + customRegex, ex);
            return input;
        }
    }

    public void onSetMetadata(MediaMetadata metadata) {
        Utils.verifyOnMainThread();
        if (metadata == null) return;

        currentMetadata = metadata;

        try {
            String songId = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID);
            String album = cleanAlbum(metadata.getString(MediaMetadata.METADATA_KEY_ALBUM));
            String rawTitle = metadata.getString(MediaMetadata.METADATA_KEY_TITLE);
            String rawArtist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST);

            Pair<String, String> resolved = resolveTitleAndArtist(rawTitle, rawArtist);
            String title = resolved.first;
            String artist = resolved.second;
            final int duration = (int) (metadata.getLong(MediaMetadata.METADATA_KEY_DURATION) / 1000);
            if (title == null || title.isBlank() || artist == null || artist.isBlank()) {
                return;
            }

            // Check if it is a new song
            if (!title.equals(currentTitle) || !artist.equals(currentArtist)) {
                Logger.printDebug(() -> "new song detected: " + title + " - " + artist);
                timers.forEach(ScrobbleTimer::reset);
                songStarted = false;

                currentTitle = title;
                currentArtist = artist;
                currentAlbum = album;
                currentSongId = songId;
                currentDurationSeconds = duration;

                if (isPlayerPlaying) {
                    onSongStart();
                }
            } else {
                // If it is the same song, but some metadata got updated (e.g. duration, album, songId)
                boolean updated = false;
                if (duration > currentDurationSeconds) {
                    currentDurationSeconds = duration;
                    updated = true;
                    Logger.printDebug(() -> "Updated duration for " + title + ": " + duration + "s");
                }
                if (album != null && !album.isBlank() && (currentAlbum == null || currentAlbum.isBlank())) {
                    currentAlbum = album;
                    updated = true;
                    Logger.printDebug(() -> "Updated album for " + title + ": " + album);
                }
                if (songId != null && !songId.isBlank() && (currentSongId == null || currentSongId.isBlank())) {
                    currentSongId = songId;
                    updated = true;
                    Logger.printDebug(() -> "Updated songId for " + title + ": " + songId);
                }

                if (updated && songStarted && isPlayerPlaying) {
                    startTimers();
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onSetMetadata failure", ex);
        }
    }

    public void onSetPlaybackState(PlaybackState state) {
        Utils.verifyOnMainThread();
        if (state == null) return;
        isPlayerPlaying = state.getState() == PlaybackState.STATE_PLAYING;
        onPlayerStateChanged(isPlayerPlaying);
    }

    public void onLikeClicked(String serviceName, String videoId) {
        Utils.verifyOnMainThread();
        if (serviceName == null || videoId == null) return;
        Logger.printDebug(() -> "onLikeClicked - serviceName: " + serviceName + " videoId: " + videoId);

        // Check if Last.fm scrobbling and love-on-like are enabled
        if (!Settings.LASTFM_SCROBBLING.get() || !Settings.LASTFM_LOVE_ON_LIKE.get()) {
            return;
        }

        // We only care about the currently playing song
        if (currentSongId != null && !videoId.equals(currentSongId)) {
            return;
        }

        if (currentTitle == null || currentArtist == null) {
            return;
        }

        String sk = Settings.LASTFM_SESSION_KEY.get();
        if (sk.isBlank()) {
            return;
        }

        if ("like/like".equals(serviceName)) {
            LastFM.love(sk, currentArtist, currentTitle);
        } else if ("like/removelike".equals(serviceName) || "like/dislike".equals(serviceName)) {
            LastFM.unlove(sk, currentArtist, currentTitle);
        }
    }


    private void onPlayerStateChanged(boolean isPlaying) {
        Utils.verifyOnMainThread();
        if (currentTitle == null || currentArtist == null) return;

        if (isPlaying) {
            if (!songStarted) {
                onSongStart();
            } else {
                onSongResume();
            }
        } else {
            onSongPause();
        }
    }

    private void onSongStart() {
        Utils.verifyOnMainThread();
        songStartedAtSeconds = System.currentTimeMillis() / 1000;
        songStarted = true;
        startTimers();
    }

    private void startTimers() {
        for (ScrobbleTimer timer : timers) {
            if (!timer.isEnabled()) continue;

            // After a change of only the metadata, a timer is started if the duration of the song
            // was not known before.
            if (timer.isUnused()) {
                final long playMillis = scrobbleRemainingMillis();
                if (playMillis != Long.MAX_VALUE) {
                    timer.start(playMillis);
                }
            }
            if (Settings.SCROBBLING_NOW_PLAYING.get()) {
                timer.updateNowPlaying();
            }
        }
    }

    private void onSongResume() {
        for (ScrobbleTimer timer : timers) {
            if (timer.isEnabled()) {
                timer.resume();
            }
        }
    }

    private void onSongPause() {
        if (songStarted) {
            timers.forEach(ScrobbleTimer::pause);
        }
    }

    /**
     * @return Milliseconds of playing until the song is scrobbled, 0 or less if it is due now,
     *         or {@link Long#MAX_VALUE} if the song is too short to be scrobbled.
     */
    private long scrobbleRemainingMillis() {
        final int minSongDuration = Settings.SCROBBLING_MIN_SONG_DURATION.get();
        if (currentDurationSeconds <= minSongDuration) {
            Logger.printDebug(() -> "Duration " + currentDurationSeconds
                    + "s <= minimum " + minSongDuration + "s, skipping scrobble");
            return Long.MAX_VALUE;
        }

        final float delayPercent = Settings.SCROBBLING_DELAY_PERCENT.get() / 100.0f;
        final long thresholdMs = (long) (currentDurationSeconds * 1000L * delayPercent);
        final long totalDelayMs = Math.min(thresholdMs, Settings.SCROBBLING_DELAY_SECONDS.get() * 1000L);
        final long elapsedMs = Math.max(0, System.currentTimeMillis() - (songStartedAtSeconds * 1000L));
        return totalDelayMs - elapsedMs;
    }

    @Nullable
    public static String getEffectiveAlbum(String artist, String track, @Nullable String album) {
        if (album != null && !album.isBlank()) return album;
        if (!Settings.SCROBBLING_GUESS_ALBUM.get()) return null;
        return LastFM.fetchAlbum(artist, track);
    }

    /**
     * Safe to call from any thread.
     */
    public void runOnBackgroundThread(Runnable runnable) {
        executor.submit(runnable);
    }
}
