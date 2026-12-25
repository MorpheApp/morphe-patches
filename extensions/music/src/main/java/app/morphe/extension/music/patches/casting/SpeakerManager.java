/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4891
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.casting;

import static app.morphe.extension.shared.StringRef.str;

import android.graphics.Bitmap;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaMetadata;
import android.media.VolumeProvider;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.SystemClock;

import androidx.annotation.GuardedBy;
import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;

import app.morphe.extension.music.patches.SmartLoudnessPatch;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.cast.StreamingLocks;

/**
 * The connection to a speaker.
 */
final class SpeakerManager {

    private static final long POLL_INTERVAL_MILLIS = 2000;
    /**
     * Polls in a row that find the speaker not playing before the stream is started again.
     */
    private static final int STOPPED_POLLS_BEFORE_RESTART = 2;
    private static final int MAX_VOLUME = 100;
    private static final int UNKNOWN_VOLUME = -1;
    /**
     * The system moves the session volume by one step for each volume key press.
     */
    private static final int VOLUME_STEPS = 20;
    private static final int PERCENT_PER_VOLUME_STEP = MAX_VOLUME / VOLUME_STEPS;
    private static final int COVER_JPEG_QUALITY = 90;
    private static final String LOCK_TAG = "Morphe:Casting";
    /**
     * Volume of the phone tracks while casting. Not 0, since some devices such as HyperOS
     * PowerKeeper pause a track muted for 60 seconds even with the screen off, which stops
     * the streamed audio (#5611). About -60 dB, inaudible on the phone.
     */
    private static final float CASTING_TRACK_VOLUME = 0.001f;
    /**
     * How long the wake lock is held if it is not renewed. Every poll renews it, so it only times out
     * if polling stops without a disconnect.
     */
    private static final long WAKE_LOCK_TIMEOUT_MILLIS = TimeUnit.MINUTES.toMillis(1);
    /**
     * Lags measured in a row, of which the lowest is used. The time a speaker reports played can be
     * rounded down to the second, which makes a single measurement too high.
     */
    private static final int LAG_SAMPLES = 5;
    /**
     * Time a speaker plays after loading the stream before its lag is measured, as it plays less
     * than it gets while it starts.
     */
    private static final double LAG_MEASURE_AFTER_SECONDS = 2;
    /**
     * A position this far from where the playback should be is a seek.
     */
    private static final long SEEK_TOLERANCE_MILLIS = 1500;
    /**
     * Waits for more seeks, such as while dragging the seekbar, and for the position to stay where it
     * moved to. Around a track change, the position can briefly be that of the previous track again.
     */
    private static final long SEEK_RELOAD_DELAY_MILLIS = 500;
    /**
     * A position nearer the start is the start of a track, which is not a seek.
     */
    private static final long TRACK_START_MILLIS = 3000;
    /**
     * A track that ends earlier than this before its end was skipped.
     */
    private static final long TRACK_END_MILLIS = 3000;
    /**
     * How long before the metadata the playback state can already be that of the next track.
     */
    private static final long POSITION_JUMP_MILLIS = 2000;

    private static final ScheduledExecutorService pollExecutor = Executors.newSingleThreadScheduledExecutor();

    @Nullable
    private static volatile Speaker activeDevice;
    /**
     * How the active speaker changes tracks. Set when connecting, so a changed setting applies to
     * the next connection.
     */
    private static volatile TrackChange trackChange = TrackChange.QUEUE;
    @Nullable
    private static ScheduledFuture<?> pollTask;
    /**
     * Loads the stream after a track change. Only used on the poll thread.
     */
    @Nullable
    private static ScheduledFuture<?> trackLoadTask;
    private static int stoppedPolls;
    /**
     * If the speaker played the stream since connecting. Until then, it can still report the URI it
     * played before, which is not another app taking over.
     */
    private static boolean streamSeen;

    /**
     * Last speaker volume in percent that was set or read.
     */
    private static volatile int speakerVolume = UNKNOWN_VOLUME;
    @Nullable
    private static volatile IntConsumer volumeListener;

    private static final VolumeProvider volumeProvider = new VolumeProvider(
            VolumeProvider.VOLUME_CONTROL_ABSOLUTE, VOLUME_STEPS, 0) {
        @Override
        public void onSetVolumeTo(int steps) {
            if (speakerVolume != UNKNOWN_VOLUME) {
                onSessionVolume(steps * PERCENT_PER_VOLUME_STEP);
            }
        }

        @Override
        public void onAdjustVolume(int direction) {
            final int volume = speakerVolume;
            // Releasing a volume key adjusts by 0.
            if (direction != 0 && volume != UNKNOWN_VOLUME) {
                onSessionVolume((toVolumeSteps(volume) + direction) * PERCENT_PER_VOLUME_STEP);
            }
        }
    };
    @Nullable
    private static volatile MediaSession mediaSession;
    private static final Object sessionLock = new Object();
    @GuardedBy("sessionLock")
    @Nullable
    private static MediaSession remoteSession;
    @GuardedBy("sessionLock")
    @Nullable
    private static AudioAttributes localAudioAttributes;
    /**
     * The last audio focus change while connected, delivered to the app after disconnecting.
     * Only used on the main thread.
     */
    @Nullable
    private static AudioManager.OnAudioFocusChangeListener deferredFocusListener;
    private static int deferredFocusChange;

    @Nullable
    private static volatile MediaMetadata metadata;
    /**
     * Title and artist of the track the phone plays, to notice track changes. Only set on the thread
     * the app updates its media session on.
     */
    @Nullable
    private static volatile String playingTrackKey;
    /**
     * When that track started, in {@link SystemClock#elapsedRealtime}.
     */
    private static volatile long trackChangeTime;
    @Nullable
    private static volatile PlaybackState playbackState;
    /**
     * When the playback last moved to another position, in {@link SystemClock#elapsedRealtime}, and
     * the position it moved from, or 0 if the track changed since.
     */
    private static volatile long positionJumpTime;
    private static volatile long positionBeforeJump;
    /**
     * The state after the last seek, or null if the track changed since.
     */
    @Nullable
    private static volatile PlaybackState lastSeek;
    /**
     * How far the speaker plays behind the stream, or -1 if not known yet.
     */
    private static volatile long speakerLagMillis = -1;
    /**
     * Only used on the poll thread.
     */
    private static final ArrayDeque<Long> lagSamples = new ArrayDeque<>();
    private static int coverVersion;

    private static final PcmConverter converter = new PcmConverter();
    /**
     * The track that is streamed. Guarded by {@link #retiredTracks}.
     */
    @Nullable
    private static WeakReference<AudioTrack> streamedTrack;
    /**
     * When that track was first written to, in {@link SystemClock#elapsedRealtime}, how much was
     * written since, and how much its buffer holds. Guarded by {@link #retiredTracks}.
     */
    private static long streamedTrackTime;
    private static long streamedFrames;
    private static long streamedBufferMillis;
    /**
     * Tracks that were streamed before the current one. A crossfade keeps writing to the outgoing
     * track for a while, and only the incoming one is streamed.
     */
    private static final Map<AudioTrack, Boolean> retiredTracks = new WeakHashMap<>();
    /**
     * Volume the player set for each track, to restore it after disconnecting.
     */
    private static final Map<AudioTrack, Float> playerVolumes = new WeakHashMap<>();

    @Nullable
    private static volatile StreamingLocks locks;

    private SpeakerManager() {
    }

    static boolean isConnected() {
        return activeDevice != null;
    }

    @Nullable
    static Speaker getActiveDevice() {
        return activeDevice;
    }

    /**
     * @return The speaker volume in percent, or -1 if not known yet.
     */
    static int getSpeakerVolume() {
        return speakerVolume;
    }

    /**
     * @param listener Called on the main thread when the speaker volume changes, or null to remove it.
     */
    static void setVolumeListener(@Nullable IntConsumer listener) {
        volumeListener = listener;
    }

    static void connect(Speaker device) {
        Speaker previousDevice = activeDevice;
        if (previousDevice != null) {
            // Switch speakers without giving the playback back to the phone in between.
            previousDevice.stop();
            stopStreaming(previousDevice);
        }

        try {
            trackChange = device.trackChange();
            LocalStreamServer.start(device.ip(), trackChange.splitsStream(),
                    !device.loadsEachTrack() && trackChange == TrackChange.QUEUE);
        } catch (IOException ex) {
            Logger.printInfo(() -> "Could not start the stream server", ex);
            Utils.showToastLong(str("morphe_music_casting_connection_failed", device.name()));
            restorePhone();
            return;
        }

        Logger.printInfo(() -> "Connecting to " + device);
        activeDevice = device;
        speakerVolume = UNKNOWN_VOLUME;
        stoppedPolls = 0;
        streamSeen = false;
        speakerLagMillis = -1;
        pollExecutor.execute(SpeakerManager::resetLag);

        applyPlayerVolumes(true);
        SmartLoudnessPatch.onSpeakerRouteChanged();
        StreamingLocks streamingLocks = new StreamingLocks(Utils.getContext(), LOCK_TAG);
        streamingLocks.acquire(WAKE_LOCK_TIMEOUT_MILLIS);
        locks = streamingLocks;
        syncSessionPlayback();
        CastingPatch.refreshCastButtons();

        sendTrack();
        // Read the volume now, as the volume keys do nothing until it is known.
        pollExecutor.execute(() -> {
            try {
                pollVolume(device);
            } catch (Exception ex) {
                Logger.printException(() -> "pollVolume failure", ex);
            }
        });
        pollTask = pollExecutor.scheduleWithFixedDelay(SpeakerManager::poll,
                POLL_INTERVAL_MILLIS, POLL_INTERVAL_MILLIS, TimeUnit.MILLISECONDS);
    }

    static void disconnect() {
        Speaker device = activeDevice;
        if (device != null) {
            device.stop();
            stopStreaming(device);
            restorePhone();
        }
    }

    /**
     * Disconnects without stopping the speaker, which now plays for another app.
     */
    private static void onSpeakerTakenOver(Speaker device) {
        stopStreaming(device);
        MediaSession session = mediaSession;
        if (session != null) {
            session.getController().getTransportControls().pause();
        }
        restorePhone();
    }

    /**
     * The speaker ended the playback by itself, such as a Cast device whose receiver app was closed,
     * or could not play the stream.
     *
     * @param pause If the phone pauses, as when another app takes over the speaker.
     */
    static void onSpeakerLost(Speaker device, boolean pause) {
        Utils.runOnMainThread(() -> {
            if (device != activeDevice) {
                return;
            }
            if (pause) {
                onSpeakerTakenOver(device);
            } else {
                stopStreaming(device);
                restorePhone();
            }
        });
    }

    private static void stopStreaming(Speaker device) {
        Logger.printInfo(() -> "Disconnecting from " + device);
        activeDevice = null;
        if (pollTask != null) {
            pollTask.cancel(false);
            pollTask = null;
        }
        pollExecutor.execute(SpeakerManager::cancelTrackLoad);
        LocalStreamServer.stop();
        CastingPatch.refreshCastButtons();
        StreamingLocks streamingLocks = locks;
        if (streamingLocks != null) {
            locks = null;
            streamingLocks.release();
        }
    }

    /**
     * Gives the playback back to the phone. A deferred audio focus loss pauses the app before
     * the phone is unmuted.
     */
    private static void restorePhone() {
        deliverDeferredFocusChange();
        syncSessionPlayback();
        applyPlayerVolumes(false);
        SmartLoudnessPatch.onSpeakerRouteChanged();
    }

    private static void deliverDeferredFocusChange() {
        AudioManager.OnAudioFocusChangeListener listener = deferredFocusListener;
        if (listener != null) {
            deferredFocusListener = null;
            listener.onAudioFocusChange(deferredFocusChange);
        }
    }

    /**
     * Like with Cast, other apps playing on the phone do not pause the speaker.
     *
     * @return If the change is deferred and the app must not handle it now.
     */
    static boolean deferAudioFocusChange(AudioManager.OnAudioFocusChangeListener listener, int focusChange) {
        if (!isConnected()) {
            return false;
        }
        deferredFocusListener = listener;
        deferredFocusChange = focusChange;
        return true;
    }

    static void setSpeakerVolume(int volume) {
        Speaker device = activeDevice;
        if (device != null) {
            updateSpeakerVolume(volume);
            device.setVolume(volume);
        }
    }

    private static void updateSpeakerVolume(int volume) {
        speakerVolume = volume;
        volumeProvider.setCurrentVolume(toVolumeSteps(volume));
    }

    private static int toVolumeSteps(int volume) {
        return Math.round(volume / (float) PERCENT_PER_VOLUME_STEP);
    }

    private static void onSessionVolume(int volume) {
        final int clampedVolume = Math.max(0, Math.min(MAX_VOLUME, volume));
        setSpeakerVolume(clampedVolume);
        Utils.runOnMainThread(() -> notifyVolumeListener(clampedVolume));
    }

    private static void notifyVolumeListener(int volume) {
        IntConsumer listener = volumeListener;
        if (listener != null) {
            listener.accept(volume);
        }
    }

    /**
     * Makes the media session remote while connected, so the volume keys and the system volume
     * panel change the speaker volume instead of the phone volume.
     */
    private static void syncSessionPlayback() {
        synchronized (sessionLock) {
            MediaSession session = isConnected() ? mediaSession : null;
            if (session == remoteSession) {
                return;
            }

            if (remoteSession != null && localAudioAttributes != null) {
                remoteSession.setPlaybackToLocal(localAudioAttributes);
            }
            remoteSession = null;
            localAudioAttributes = null;
            if (session == null) {
                return;
            }

            MediaController.PlaybackInfo info = session.getController().getPlaybackInfo();
            if (info.getPlaybackType() != MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL) {
                return;
            }
            localAudioAttributes = info.getAudioAttributes();
            session.setPlaybackToRemote(volumeProvider);
            remoteSession = session;
        }
    }

    /**
     * @return The volume to apply to the track.
     */
    static float onPlayerVolume(AudioTrack track, float volume) {
        synchronized (playerVolumes) {
            playerVolumes.put(track, volume);
        }
        return isConnected() ? CASTING_TRACK_VOLUME : volume;
    }

    /**
     * Silences all tracks for casting, or restores the volume of the player.
     */
    private static void applyPlayerVolumes(boolean mute) {
        synchronized (playerVolumes) {
            for (Map.Entry<AudioTrack, Float> entry : playerVolumes.entrySet()) {
                entry.getKey().setVolume(mute ? CASTING_TRACK_VOLUME : entry.getValue());
            }
        }
    }

    static void onAudioWritten(AudioTrack track, ByteBuffer audio) {
        synchronized (retiredTracks) {
            AudioTrack current = (streamedTrack == null) ? null : streamedTrack.get();
            if (track != current) {
                if (retiredTracks.containsKey(track)) {
                    return;
                }
                if (current != null) {
                    retiredTracks.put(current, Boolean.TRUE);
                }
                streamedTrack = new WeakReference<>(track);
                streamedTrackTime = SystemClock.elapsedRealtime();
                streamedFrames = 0;
                streamedBufferMillis = track.getBufferSizeInFrames() * 1000L / track.getSampleRate();
                converter.reset();
                Logger.printDebug(() -> "Streaming track with encoding: " + track.getAudioFormat()
                        + " channels: " + track.getChannelCount() + " sample rate: " + track.getSampleRate());
            }

            byte[] converted = converter.convert(audio, track.getAudioFormat(),
                    track.getChannelCount(), track.getSampleRate());
            if (converted != null) {
                streamedFrames += converted.length / PcmConverter.OUTPUT_BYTES_PER_FRAME;
                LocalStreamServer.offer(converted);
            }
        }
    }

    static void onMetadata(MediaSession session, @Nullable MediaMetadata newMetadata) {
        if (session != mediaSession) {
            mediaSession = session;
            syncSessionPlayback();
        }

        // YouTube Music also sets metadata without an artist in the middle of a track.
        if (newMetadata == null || getArtist(newMetadata) == null) {
            return;
        }

        MediaMetadata previousMetadata = metadata;
        metadata = newMetadata;
        Speaker device = activeDevice;
        String trackKey = getTitle(newMetadata) + '\n' + getArtist(newMetadata);
        if (trackKey.equals(playingTrackKey)) {
            // The app can set the cover after the title, and the speaker was already given the URL of it.
            if (device != null && trackChange.splitsStream() && getCoverBitmap(newMetadata) != null) {
                pollExecutor.execute(() -> {
                    try {
                        updateCoverArt(newMetadata);
                    } catch (Exception ex) {
                        Logger.printException(() -> "updateCoverArt failure", ex);
                    }
                });
            }
            return;
        }
        playingTrackKey = trackKey;
        final boolean isSkip = isBeforeEnd(previousMetadata);
        trackChangeTime = SystemClock.elapsedRealtime();
        positionBeforeJump = 0;
        if (device != null) {
            changeTrack(device, isSkip);
        }
    }

    /**
     * Makes the speaker play the next track.
     *
     * @param isSkip If the previous track did not play to its end.
     */
    private static void changeTrack(Speaker device, boolean isSkip) {
        final boolean splitsStream = trackChange.splitsStream();
        if (!splitsStream && !device.loadsEachTrack()) {
            // The stream plays on.
            return;
        }
        // The next track replaces a seek in the previous one.
        lastSeek = null;
        final long lag = Math.max(0, speakerLagMillis);
        if (!splitsStream) {
            // The speaker plays the end of the previous track from its buffer first.
            LocalStreamServer.markStart();
            scheduleTrackLoad(device, lag, () -> LocalStreamServer.playFromMark(lag));
            return;
        }

        final long writtenMillis = getWrittenMillis(isSkip);
        LocalStreamServer.startNextStream(writtenMillis);
        if (isSkip) {
            // The speaker does not play the rest of the skipped track. Waits for more skips.
            scheduleTrackLoad(device, SEEK_RELOAD_DELAY_MILLIS, LocalStreamServer::playFromStreamStart);
            return;
        }
        // The end of the previous track that was held back is now sent at once.
        final long loadDelay = lag + LocalStreamServer.HELD_MILLIS - writtenMillis;
        if (trackChange == TrackChange.LOAD) {
            scheduleTrackLoad(device, loadDelay, LocalStreamServer::playFromStreamStart);
            return;
        }
        String url = LocalStreamServer.getStreamUrl();
        final long loadTime = SystemClock.elapsedRealtime() + loadDelay;
        pollExecutor.execute(() -> playNextTrack(device, url, loadTime));
    }

    /**
     * @return How much audio of the next track the app already wrote when it tells of the track change.
     */
    private static long getWrittenMillis(boolean isSkip) {
        synchronized (retiredTracks) {
            final long streamedMillis = streamedFrames * 1000 / PcmConverter.OUTPUT_SAMPLE_RATE;
            final long writtenMillis;
            if (isSkip) {
                // The player makes a new AudioTrack for the next track, once it has audio of it. One
                // from before the skip is that of the skipped track.
                final boolean isNextTrack = streamedTrackTime >= positionJumpTime
                        && SystemClock.elapsedRealtime() - positionJumpTime < POSITION_JUMP_MILLIS;
                writtenMillis = isNextTrack ? streamedMillis : 0;
            } else {
                // The app keeps the buffer of the AudioTrack full, and the phone played it up to the
                // start of the next track. The player can also make a new AudioTrack for that one.
                writtenMillis = Math.min(streamedMillis,
                        streamedBufferMillis + Settings.CASTING_TRACK_START_CORRECTION.get());
            }
            return Math.max(0, Math.min(LocalStreamServer.HELD_MILLIS, writtenMillis));
        }
    }

    /**
     * @return If the playback was not at the end of the track when the next one started.
     */
    private static boolean isBeforeEnd(@Nullable MediaMetadata previousMetadata) {
        PlaybackState state = playbackState;
        final long duration = (previousMetadata == null)
                ? 0
                : previousMetadata.getLong(MediaMetadata.METADATA_KEY_DURATION);
        if (state == null || duration <= 0) {
            return false;
        }
        final long now = SystemClock.elapsedRealtime();
        long position = getPosition(state, now);
        if (now - positionJumpTime < POSITION_JUMP_MILLIS) {
            // The state can already be that of the next track. If it is not, the playback moved to
            // the end of the track, such as when SponsorBlock skips the last segment.
            position = Math.max(position, positionBeforeJump);
        }
        return position < duration - TRACK_END_MILLIS;
    }

    /**
     * Gives the speaker the stream of the next track, while it plays the end of the previous track
     * from its buffer.
     *
     * @param loadTime When the speaker is done with the previous track, in {@link SystemClock#elapsedRealtime}.
     */
    private static void playNextTrack(Speaker device, @Nullable String url, long loadTime) {
        try {
            // Skipping several tracks starts several streams, of which only the last has audio.
            if (device != activeDevice || url == null || !url.equals(LocalStreamServer.getStreamUrl())
                    || disconnectIfTakenOver(device)) {
                return;
            }
            cancelTrackLoad();
            resetLag();
            if (!device.playNextStream(url, getTrack())) {
                Logger.printInfo(() -> "Loading the next track, as it could not be queued on " + device);
                scheduleTrackLoad(device, Math.max(0, loadTime - SystemClock.elapsedRealtime()),
                        LocalStreamServer::playFromStreamStart);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "playNextTrack failure", ex);
        }
    }

    /**
     * Loads the stream again after a seek, so the speaker does not play the audio it buffered before.
     */
    static void onPlaybackState(PlaybackState state) {
        PlaybackState previous = playbackState;
        playbackState = state;
        if (previous != null && !isAt(state, previous)) {
            final long now = SystemClock.elapsedRealtime();
            final long position = getPosition(previous, state.getLastPositionUpdateTime());
            // The position can jump back and forth around a track change.
            positionBeforeJump = now - positionJumpTime < POSITION_JUMP_MILLIS
                    ? Math.max(positionBeforeJump, position)
                    : position;
            positionJumpTime = now;
        }
        Speaker device = activeDevice;
        // Another queue item is a track change, which the metadata handles.
        if (device == null || previous == null || state.getPosition() < TRACK_START_MILLIS
                || state.getActiveQueueItemId() != previous.getActiveQueueItemId()
                || isAt(state, previous)) {
            return;
        }

        Logger.printDebug(() -> "Seek from " + previous.getPosition() + " ms to " + state.getPosition()
                + " ms, state: " + state.getState() + " queue item: " + state.getActiveQueueItemId());
        lastSeek = state;
        LocalStreamServer.markStart();
        pollExecutor.schedule(() -> loadAfterSeek(device, state), SEEK_RELOAD_DELAY_MILLIS, TimeUnit.MILLISECONDS);
    }

    private static void loadAfterSeek(Speaker device, PlaybackState seek) {
        try {
            // Another seek or a track change came after it.
            if (seek != lastSeek) {
                return;
            }
            PlaybackState current = playbackState;
            if (current != null && !isAt(current, seek)) {
                // The speaker must still load the track if a load waits.
                Logger.printDebug(() -> "Playback did not stay at " + seek.getPosition() + " ms");
                return;
            }
            loadStream(device, () -> LocalStreamServer.playFromMark(0));
        } catch (Exception ex) {
            Logger.printException(() -> "loadAfterSeek failure", ex);
        }
    }

    /**
     * @return If the playback is where it would be had it continued from the earlier state.
     */
    private static boolean isAt(PlaybackState state, PlaybackState earlier) {
        if (state.getActiveQueueItemId() != earlier.getActiveQueueItemId()) {
            return false;
        }
        return Math.abs(state.getPosition() - getPosition(earlier, state.getLastPositionUpdateTime()))
                <= SEEK_TOLERANCE_MILLIS;
    }

    /**
     * @return The position at the time, if the playback continues from the state.
     */
    private static long getPosition(PlaybackState state, long time) {
        final long elapsed = state.getState() == PlaybackState.STATE_PLAYING
                ? (long) ((time - state.getLastPositionUpdateTime()) * state.getPlaybackSpeed())
                : 0;
        return state.getPosition() + elapsed;
    }

    /**
     * Loads the stream after a track change. Replaces a load that is still waiting.
     *
     * @param setStart Sets where the speaker begins to play the stream.
     */
    private static void scheduleTrackLoad(Speaker device, long delayMillis, Runnable setStart) {
        pollExecutor.execute(() -> {
            cancelTrackLoad();
            trackLoadTask = pollExecutor.schedule(() -> {
                try {
                    loadStream(device, setStart);
                } catch (Exception ex) {
                    Logger.printException(() -> "Track load failure", ex);
                }
            }, delayMillis, TimeUnit.MILLISECONDS);
        });
    }

    private static void cancelTrackLoad() {
        if (trackLoadTask != null) {
            trackLoadTask.cancel(false);
            trackLoadTask = null;
        }
    }

    /**
     * Makes the speaker load the current stream. Only called on the poll thread.
     */
    private static void loadStream(Speaker device, Runnable setStart) {
        cancelTrackLoad();
        if (device == activeDevice && !disconnectIfTakenOver(device)) {
            setStart.run();
            resetLag();
            sendTrack();
        }
    }

    private static String getTitle(MediaMetadata metadata) {
        String title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE);
        return (title != null) ? title : "";
    }

    @Nullable
    private static String getArtist(MediaMetadata metadata) {
        String artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST);
        return (artist != null) ? artist : metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
    }

    /**
     * Starts the stream with the current track, so the speaker apps show it.
     */
    private static synchronized void sendTrack() {
        Speaker device = activeDevice;
        String url = LocalStreamServer.getStreamUrl();
        if (device == null || url == null) {
            return;
        }

        device.playStream(url, getTrack());
    }

    @Nullable
    private static TrackInfo getTrack() {
        MediaMetadata currentMetadata = metadata;
        if (currentMetadata == null) {
            return null;
        }
        String artist = getArtist(currentMetadata);
        return new TrackInfo(getTitle(currentMetadata), (artist != null) ? artist : "",
                getAlbumArtUrl(currentMetadata), getRemainingMillis(currentMetadata) / 1000d);
    }

    private static long getRemainingMillis(MediaMetadata metadata) {
        if (trackChange != TrackChange.QUEUE) {
            return 0;
        }
        final long duration = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION);
        PlaybackState state = playbackState;
        // An earlier position is still that of the previous track.
        final long position = (state != null && state.getLastPositionUpdateTime() >= trackChangeTime)
                ? getPosition(state, SystemClock.elapsedRealtime())
                : 0;
        return Math.max(0, duration - position);
    }

    /**
     * @return The URL of the cover, or null if the track has none.
     */
    @Nullable
    private static String getAlbumArtUrl(MediaMetadata metadata) {
        for (String key : new String[]{MediaMetadata.METADATA_KEY_ALBUM_ART_URI, MediaMetadata.METADATA_KEY_ART_URI}) {
            String uri = metadata.getString(key);
            if (uri != null && uri.startsWith("http")) {
                return uri;
            }
        }

        // The app usually gives the cover as a bitmap, which the stream server then serves.
        updateCoverArt(metadata);
        // The next track is given to the speaker early, when the app may not have set the cover yet.
        return trackChange.splitsStream() || getCoverBitmap(metadata) != null
                ? LocalStreamServer.getCoverUrl(++coverVersion)
                : null;
    }

    @Nullable
    private static Bitmap getCoverBitmap(MediaMetadata metadata) {
        Bitmap bitmap = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (bitmap == null) {
            bitmap = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART);
        }
        return (bitmap == null || bitmap.isRecycled()) ? null : bitmap;
    }

    private static synchronized void updateCoverArt(MediaMetadata metadata) {
        Bitmap bitmap = getCoverBitmap(metadata);
        if (bitmap == null) {
            LocalStreamServer.setCoverArt(null);
            return;
        }

        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.JPEG, COVER_JPEG_QUALITY, jpeg);
        LocalStreamServer.setCoverArt(jpeg.toByteArray());
    }

    /**
     * Reads the volume that was changed in a speaker app or with the speaker buttons.
     */
    private static void pollVolume(Speaker device) {
        final int previousVolume = speakerVolume;
        Integer volume = device.getVolume();
        final boolean volumeSetDuringRead = previousVolume != speakerVolume;
        if (volume != null && volume != previousVolume && !volumeSetDuringRead && device == activeDevice) {
            updateSpeakerVolume(volume);
            Utils.runOnMainThread(() -> notifyVolumeListener(volume));
        }
    }

    /**
     * Blocks until the speaker answers.
     *
     * @return If another app plays on the speaker, which then disconnects on the main thread.
     */
    private static boolean disconnectIfTakenOver(Speaker device) {
        if (LocalStreamServer.getStreamUrl() == null) {
            return false;
        }
        Speaker.Source source = device.getSource();
        if (source == Speaker.Source.STREAM) {
            streamSeen = true;
            return false;
        }
        if (!streamSeen || source == Speaker.Source.NONE) {
            return false;
        }

        Logger.printInfo(() -> "Another app plays on " + device);
        Utils.runOnMainThread(() -> {
            if (device == activeDevice) {
                onSpeakerTakenOver(device);
            }
        });
        return true;
    }

    private static void poll() {
        try {
            Speaker device = activeDevice;
            if (device == null) {
                return;
            }
            StreamingLocks streamingLocks = locks;
            if (streamingLocks != null) {
                // Only moves the timeout of the wake lock.
                streamingLocks.acquire(WAKE_LOCK_TIMEOUT_MILLIS);
            }
            pollVolume(device);
            measureLag(device);
            if (disconnectIfTakenOver(device)) {
                return;
            }

            // The speaker stops playing when the connection drops. It can also stop at the end of a track,
            // or never play the next one, although it accepted the stream of it.
            final boolean isNextStream = LocalStreamServer.isNextStreamPending();
            if (LocalStreamServer.isNextStreamLate()
                    || device.isStopped() && (isNextStream || !LocalStreamServer.hasClients())) {
                if (++stoppedPolls >= STOPPED_POLLS_BEFORE_RESTART) {
                    stoppedPolls = 0;
                    Logger.printInfo(() -> "Restarting the stream on " + device);
                    if (isNextStream) {
                        if (trackChange == TrackChange.QUEUE) {
                            // Some speakers accept the next stream but never play it.
                            trackChange = TrackChange.LOAD;
                        }
                        loadStream(device, LocalStreamServer::playFromStreamStart);
                    } else {
                        sendTrack();
                    }
                }
            } else {
                stoppedPolls = 0;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "poll failure", ex);
        }
    }

    /**
     * Measures how far the speaker plays behind the stream, from the audio sent and the time it played.
     */
    private static void measureLag(Speaker device) {
        Double played = device.getPlayedSeconds();
        Double sent = LocalStreamServer.getSentSeconds();
        if (played == null || sent == null || played < LAG_MEASURE_AFTER_SECONDS) {
            return;
        }
        final long lag = Math.round((sent - played) * 1000);
        // The lag is too high if the speaker reports no time played.
        if (lag < 0 || lag > LocalStreamServer.MAX_LAG_MILLIS) {
            return;
        }

        lagSamples.addLast(lag);
        if (lagSamples.size() > LAG_SAMPLES) {
            lagSamples.removeFirst();
        }
        final long lowest = Collections.min(lagSamples);
        if (lowest != speakerLagMillis) {
            speakerLagMillis = lowest;
            Logger.printDebug(() -> "Speaker lag: " + lowest + " ms");
        }
    }

    /**
     * The lag changes when the speaker loads the stream again. The last one is used until a new one is measured.
     */
    private static void resetLag() {
        lagSamples.clear();
    }
}
