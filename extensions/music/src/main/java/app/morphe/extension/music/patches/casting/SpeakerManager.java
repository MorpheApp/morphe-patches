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
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.cast.StreamingLocks;

/**
 * The connection to a speaker.
 */
final class SpeakerManager {

    private static final long POLL_INTERVAL_MILLIS = 2000;
    /**
     * Polls in a row that find the speaker stopped before the stream is started again.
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
     * More lag than any speaker buffers, such as when a speaker reports no time played.
     */
    private static final long MAX_LAG_MILLIS = 10_000;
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

    private static final ScheduledExecutorService pollExecutor = Executors.newSingleThreadScheduledExecutor();

    @Nullable
    private static volatile Speaker activeDevice;
    @Nullable
    private static ScheduledFuture<?> pollTask;
    /**
     * Loads the stream again from the mark, after a seek or a track change. Only used on the poll thread.
     */
    @Nullable
    private static ScheduledFuture<?> reloadTask;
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
     * Title and artist of the track the phone plays, to notice track changes. Only used on the thread
     * the app updates its media session on.
     */
    @Nullable
    private static String playingTrackKey;
    @Nullable
    private static volatile PlaybackState playbackState;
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
        final Speaker previousDevice = activeDevice;
        if (previousDevice != null) {
            // Switch speakers without giving the playback back to the phone in between.
            previousDevice.stop();
            stopStreaming(previousDevice);
        }

        try {
            LocalStreamServer.start(device.ip());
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
        final StreamingLocks streamingLocks = new StreamingLocks(Utils.getContext(), LOCK_TAG);
        streamingLocks.acquire(WAKE_LOCK_TIMEOUT_MILLIS);
        locks = streamingLocks;
        syncSessionPlayback();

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
        final Speaker device = activeDevice;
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
        final MediaSession session = mediaSession;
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
        pollExecutor.execute(SpeakerManager::cancelReload);
        LocalStreamServer.stop();
        final StreamingLocks streamingLocks = locks;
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
        final AudioManager.OnAudioFocusChangeListener listener = deferredFocusListener;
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
        final Speaker device = activeDevice;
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
        final IntConsumer listener = volumeListener;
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
            final MediaSession session = isConnected() ? mediaSession : null;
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

            final MediaController.PlaybackInfo info = session.getController().getPlaybackInfo();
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
            final AudioTrack current = (streamedTrack == null) ? null : streamedTrack.get();
            if (track != current) {
                if (retiredTracks.containsKey(track)) {
                    return;
                }
                if (current != null) {
                    retiredTracks.put(current, Boolean.TRUE);
                }
                streamedTrack = new WeakReference<>(track);
                converter.reset();
                Logger.printDebug(() -> "Streaming track with encoding: " + track.getAudioFormat()
                        + " channels: " + track.getChannelCount() + " sample rate: " + track.getSampleRate());
            }

            final byte[] converted = converter.convert(audio, track.getAudioFormat(),
                    track.getChannelCount(), track.getSampleRate());
            if (converted != null) {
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

        metadata = newMetadata;
        final String trackKey = getTitle(newMetadata) + '\n' + getArtist(newMetadata);
        if (trackKey.equals(playingTrackKey)) {
            return;
        }
        playingTrackKey = trackKey;
        final Speaker device = activeDevice;
        if (device != null && device.loadsEachTrack()) {
            // The speaker plays the end of the previous track from its buffer first.
            LocalStreamServer.markStart();
            final long lag = Math.max(0, speakerLagMillis);
            scheduleReload(lag, lag, null);
        }
    }

    /**
     * Loads the stream again after a seek, so the speaker does not play the audio it buffered before.
     */
    static void onPlaybackState(PlaybackState state) {
        final PlaybackState previous = playbackState;
        playbackState = state;
        // Another queue item is a track change, which the metadata handles.
        if (!isConnected() || previous == null || state.getPosition() < TRACK_START_MILLIS
                || state.getActiveQueueItemId() != previous.getActiveQueueItemId()
                || isAt(state, previous)) {
            return;
        }

        Logger.printDebug(() -> "Seek from " + previous.getPosition() + " ms to " + state.getPosition()
                + " ms, state: " + state.getState() + " queue item: " + state.getActiveQueueItemId());
        LocalStreamServer.markStart();
        scheduleReload(SEEK_RELOAD_DELAY_MILLIS, 0, state);
    }

    /**
     * @return If the playback is where it would be had it continued from the earlier state.
     */
    private static boolean isAt(PlaybackState state, PlaybackState earlier) {
        if (state.getActiveQueueItemId() != earlier.getActiveQueueItemId()) {
            return false;
        }
        final long elapsed = earlier.getState() == PlaybackState.STATE_PLAYING
                ? (long) ((state.getLastPositionUpdateTime() - earlier.getLastPositionUpdateTime())
                * earlier.getPlaybackSpeed())
                : 0;
        return Math.abs(state.getPosition() - (earlier.getPosition() + elapsed)) <= SEEK_TOLERANCE_MILLIS;
    }

    /**
     * Loads the stream again, beginning at the last mark. Replaces a reload that is still waiting.
     *
     * @param maxLagMillis The most audio from the mark the speaker gets at once.
     * @param seek         The playback state after a seek, which is skipped if the playback did not
     *                     stay there, or null for a track change.
     */
    private static void scheduleReload(long delayMillis, long maxLagMillis, @Nullable PlaybackState seek) {
        final Speaker device = activeDevice;
        if (device == null) {
            return;
        }
        pollExecutor.execute(() -> {
            cancelReload();
            reloadTask = pollExecutor.schedule(() -> {
                try {
                    reloadTask = null;
                    final PlaybackState current = playbackState;
                    if (seek != null && current != null && !isAt(current, seek)) {
                        Logger.printDebug(() -> "Playback did not stay at " + seek.getPosition() + " ms");
                        return;
                    }
                    if (device == activeDevice && !disconnectIfTakenOver(device)) {
                        LocalStreamServer.playFromMark(maxLagMillis);
                        resetLag();
                        sendTrack();
                    }
                } catch (Exception ex) {
                    Logger.printException(() -> "Reload failure", ex);
                }
            }, delayMillis, TimeUnit.MILLISECONDS);
        });
    }

    private static void cancelReload() {
        if (reloadTask != null) {
            reloadTask.cancel(false);
            reloadTask = null;
        }
    }

    private static String getTitle(MediaMetadata metadata) {
        final String title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE);
        return (title != null) ? title : "";
    }

    @Nullable
    private static String getArtist(MediaMetadata metadata) {
        final String artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST);
        return (artist != null) ? artist : metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
    }

    /**
     * Starts the stream with the current track, so the speaker apps show it.
     */
    private static synchronized void sendTrack() {
        final Speaker device = activeDevice;
        final String url = LocalStreamServer.getStreamUrl();
        if (device == null || url == null) {
            return;
        }

        final MediaMetadata currentMetadata = metadata;
        TrackInfo track = null;
        if (currentMetadata != null) {
            final String title = getTitle(currentMetadata);
            final String metadataArtist = getArtist(currentMetadata);
            final String artist = (metadataArtist != null) ? metadataArtist : "";
            track = new TrackInfo(title, artist, getAlbumArtUrl(currentMetadata));
        }

        device.playStream(url, track);
    }

    /**
     * @return The URL of the cover, or null if the track has none.
     */
    @Nullable
    private static String getAlbumArtUrl(MediaMetadata metadata) {
        for (String key : new String[]{MediaMetadata.METADATA_KEY_ALBUM_ART_URI, MediaMetadata.METADATA_KEY_ART_URI}) {
            final String uri = metadata.getString(key);
            if (uri != null && uri.startsWith("http")) {
                return uri;
            }
        }

        // The app usually gives the cover as a bitmap, which the stream server then serves.
        Bitmap bitmap = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (bitmap == null) {
            bitmap = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART);
        }
        if (bitmap == null || bitmap.isRecycled()) {
            LocalStreamServer.setCoverArt(null);
            return null;
        }

        final ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.JPEG, COVER_JPEG_QUALITY, jpeg);
        LocalStreamServer.setCoverArt(jpeg.toByteArray());
        return LocalStreamServer.getCoverUrl(++coverVersion);
    }

    /**
     * Reads the volume that was changed in a speaker app or with the speaker buttons.
     */
    private static void pollVolume(Speaker device) {
        final int previousVolume = speakerVolume;
        final Integer volume = device.getVolume();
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
        final String url = LocalStreamServer.getStreamUrl();
        if (url == null) {
            return false;
        }
        final Speaker.Source source = device.getSource(url);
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
            final Speaker device = activeDevice;
            if (device == null) {
                return;
            }
            final StreamingLocks streamingLocks = locks;
            if (streamingLocks != null) {
                // Only moves the timeout of the wake lock.
                streamingLocks.acquire(WAKE_LOCK_TIMEOUT_MILLIS);
            }
            pollVolume(device);
            measureLag(device);
            if (disconnectIfTakenOver(device)) {
                return;
            }

            // The speaker stops playing when the connection drops.
            if (device.isStopped() && !LocalStreamServer.hasClients()) {
                if (++stoppedPolls >= STOPPED_POLLS_BEFORE_RESTART) {
                    stoppedPolls = 0;
                    Logger.printInfo(() -> "Restarting the stream on " + device);
                    sendTrack();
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
        final Double played = device.getPlayedSeconds();
        final Double sent = LocalStreamServer.getSentSeconds();
        if (played == null || sent == null || played < LAG_MEASURE_AFTER_SECONDS) {
            return;
        }
        final long lag = Math.round((sent - played) * 1000);
        if (lag < 0 || lag > MAX_LAG_MILLIS) {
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
