/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6159
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.casting;

import static app.morphe.extension.shared.StringRef.str;

import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.cast.CastConnection;
import app.morphe.extension.shared.cast.CastDeviceFinder;

/**
 * A Cast device that plays the audio stream with the Default Media Receiver, so no ads are inserted.
 */
final class CastSpeaker implements Speaker {

    private static final String WAV_CONTENT_TYPE = "audio/wav";
    private static final String PLAYER_STATE_IDLE = "IDLE";
    private static final String PLAYER_STATE_PLAYING = "PLAYING";
    private static final int MAX_VOLUME = 100;

    /**
     * The Cast devices found, by their id.
     */
    private static final Map<String, CastSpeaker> found = new ConcurrentHashMap<>();

    /**
     * Sends commands such as the volume, which the UI changes on the main thread.
     */
    private static final ExecutorService commandExecutor = Executors.newSingleThreadExecutor();

    private record Load(String streamUrl, @Nullable TrackInfo track) {
    }

    private final CastDeviceFinder.CastDevice device;
    /**
     * Connects, loads the stream and reads the status of the receiver until the next load.
     */
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicReference<Load> pendingLoad = new AtomicReference<>();
    @Nullable
    private volatile CastConnection connection;
    /**
     * If the worker reads from the connection, and {@link CastConnection#stopReading()} makes it return.
     */
    private volatile boolean reading;
    private volatile boolean stopped;
    private volatile String contentId = "";
    private final AtomicReference<String> playerState = new AtomicReference<>("");
    /**
     * Seconds of the stream played at {@link #statusTimeMillis}, or a negative value if unknown.
     */
    private volatile double statusPlayedSeconds = -1;
    /**
     * When the last media status came, in {@link SystemClock#elapsedRealtime}.
     */
    private volatile long statusTimeMillis;

    private CastSpeaker(CastDeviceFinder.CastDevice device) {
        this.device = device;
    }

    /**
     * Asks a device the Cast device finder found if it can play, and updates the devices found.
     *
     * @param onUpdated Called on the main thread once the device answered.
     */
    static void onFound(CastDeviceFinder.CastDevice device, Runnable onUpdated) {
        Utils.runOnBackgroundThread(() -> {
            @Nullable Boolean canPlay = canPlay(device);
            Utils.runOnMainThread(() -> {
                update(device, canPlay);
                onUpdated.run();
            });
        });
    }

    /**
     * Adds a device that can play, or replaces it if its name or address changed. Removes a device that
     * no longer can play, such as after it was paired.
     * If it is the active speaker, the replaced one keeps its connection until it is disconnected.
     *
     * @param canPlay Null if the device did not answer. It is listed, but replaces nothing, as this can be
     *                the old address of a speaker group that moved, which times out after the new one answered.
     */
    static void update(CastDeviceFinder.CastDevice device, @Nullable Boolean canPlay) {
        if (canPlay == null) {
            found.putIfAbsent(device.id(), new CastSpeaker(device));
        } else if (canPlay) {
            found.compute(device.id(), (id, speaker) ->
                    speaker != null && speaker.device.equals(device) ? speaker : new CastSpeaker(device));
        } else {
            found.remove(device.id());
        }
    }

    /**
     * @return False if the device answers that it cannot play, such as a speaker of a stereo pair.
     *         Null if it does not answer.
     */
    @Nullable
    private static Boolean canPlay(CastDeviceFinder.CastDevice device) {
        try (CastConnection castConnection = new CastConnection(device.host(), device.port())) {
            final boolean canLaunch = castConnection.canLaunch();
            if (!canLaunch) {
                Logger.printDebug(() -> "Cast device cannot play: " + device);
            }
            return canLaunch;
        } catch (IOException | JSONException ex) {
            Logger.printInfo(() -> "Could not ask if the Cast device can play: " + device, ex);
            return null;
        }
    }

    static List<CastSpeaker> getFound() {
        List<CastSpeaker> speakers = new ArrayList<>(found.values());
        speakers.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
        return speakers;
    }

    /**
     * Not the address, as a speaker group or stereo pair has the address of one of its speakers.
     */
    @Override
    public String id() {
        return "cast:" + device.id();
    }

    @Override
    public String name() {
        return device.name();
    }

    @Override
    public String ip() {
        return device.host().getHostAddress();
    }

    @Override
    public String description() {
        return str("morphe_music_casting_cast_device") + " · " + ip();
    }

    /**
     * The receiver needs some time to start each load, which would cut the start of each track or add
     * to the lag. Most Cast speakers have no screen to show the track.
     */
    @Override
    public boolean loadsEachTrack() {
        return false;
    }

    @Override
    public TrackChange trackChange() {
        return Settings.CASTING_CAST_TRACK_CHANGE.get();
    }

    /**
     * Adds the stream to the queue of the receiver, which shows the track once it plays. Loading the
     * stream instead would stop the audio the receiver still buffered.
     */
    @Override
    public boolean playNextStream(String streamUrl, @Nullable TrackInfo track) {
        CastConnection castConnection = connection;
        // Without a loaded stream there is no queue to add to.
        if (castConnection == null || !reading || contentId.isEmpty() || isStopped()) {
            return false;
        }
        try {
            return castConnection.queueNext(streamUrl, WAV_CONTENT_TYPE, media(track));
        } catch (IOException | JSONException ex) {
            Logger.printInfo(() -> "Could not queue the next track on " + this, ex);
            return false;
        }
    }

    @Override
    public void playStream(String streamUrl, @Nullable TrackInfo track) {
        stopped = false;
        pendingLoad.set(new Load(streamUrl, track));
        CastConnection castConnection = connection;
        if (castConnection != null && reading) {
            castConnection.stopReading();
        }
        worker.execute(this::loadPending);
    }

    private void loadPending() {
        @Nullable Load load = pendingLoad.getAndSet(null);
        if (load == null || stopped) {
            return;
        }
        try {
            CastConnection castConnection = connection;
            if (castConnection == null || castConnection.isClosed()) {
                castConnection = launch();
                connection = castConnection;
                if (stopped) {
                    // Stopped during the launch, when there was no connection to stop yet.
                    closeReceiverApp();
                    return;
                }
            }

            CastConnection.Listener listener = createListener();
            contentId = "";
            playerState.set("");
            statusPlayedSeconds = -1;
            reading = true;
            try {
                if (!castConnection.loadAndWait(load.streamUrl(), WAV_CONTENT_TYPE, media(load.track()), listener)) {
                    if (pendingLoad.get() == null && !stopped) {
                        onFailed();
                    }
                    return;
                }
                contentId = load.streamUrl();
                castConnection.readUntilClosed(listener);
            } finally {
                reading = false;
            }

            // The reader returns for the next load, or once the receiver app or the connection closed.
            if (pendingLoad.get() == null && !stopped) {
                Logger.printInfo(() -> "Receiver app closed on " + this);
                closeConnection();
                SpeakerManager.onSpeakerLost(this, true);
            }
        } catch (IOException | JSONException ex) {
            Logger.printInfo(() -> "Could not cast to " + this, ex);
            if (!stopped) {
                onFailed();
            }
        }
    }

    private CastConnection launch() throws IOException, JSONException {
        CastConnection castConnection = new CastConnection(device.host(), device.port());
        try {
            castConnection.launch();
            return castConnection;
        } catch (IOException | JSONException ex) {
            castConnection.close();
            throw ex;
        }
    }

    private void onFailed() {
        Utils.showToastLong(str("morphe_music_casting_connection_failed", name()));
        SpeakerManager.onSpeakerLost(this, false);
        closeReceiverApp();
    }

    private static CastConnection.Media media(@Nullable TrackInfo track) {
        if (track == null) {
            return new CastConnection.Media("", null, null, 0, true, 0,
                    Collections.emptyList(), CastConnection.NO_TRACK);
        }
        // The receiver only loads the next track early if it knows when the current one ends.
        final double duration = track.remainingSeconds();
        return new CastConnection.Media(track.title(), track.artist(), track.albumArtUrl(), 0, duration <= 0,
                duration, Collections.emptyList(), CastConnection.NO_TRACK);
    }

    private CastConnection.Listener createListener() {
        return new CastConnection.Listener() {
            @Override
            public void onMediaStatus(JSONObject status) {
                if (status.has("playerState")) {
                    playerState.updateAndGet(current -> status.optString("playerState", current));
                }
                if (status.has("currentTime")) {
                    statusPlayedSeconds = status.optDouble("currentTime");
                    statusTimeMillis = SystemClock.elapsedRealtime();
                }
            }

            @Override
            public void onLoadFailed() {
                playerState.set(PLAYER_STATE_IDLE);
            }

            @Override
            public void onClosed() {
                // Handled by the worker once the reader returns.
            }
        };
    }

    /**
     * Closes the receiver app, which otherwise stays open on the device. Only used on the worker.
     */
    private void closeReceiverApp() {
        CastConnection castConnection = connection;
        if (castConnection != null && !castConnection.isClosed()) {
            try {
                castConnection.stopReceiverAppAndWait();
            } catch (IOException | JSONException ex) {
                Logger.printInfo(() -> "Could not stop the receiver app of " + this, ex);
            }
        }
        closeConnection();
    }

    private void closeConnection() {
        CastConnection castConnection = connection;
        connection = null;
        if (castConnection != null) {
            castConnection.close();
        }
    }

    @Override
    public void stop() {
        stopped = true;
        pendingLoad.set(null);
        commandExecutor.execute(() -> {
            CastConnection castConnection = connection;
            if (castConnection == null) {
                return;
            }
            try {
                castConnection.stopReceiverApp();
            } catch (IOException | JSONException ex) {
                Logger.printInfo(() -> "Could not stop the receiver app of " + this, ex);
            }
            closeConnection();
        });
    }

    @Override
    public void setVolume(int volume) {
        final double level = Math.max(0, Math.min(MAX_VOLUME, volume)) / (double) MAX_VOLUME;
        commandExecutor.execute(() -> {
            CastConnection castConnection = connection;
            if (castConnection == null) {
                return;
            }
            try {
                castConnection.setVolume(level);
            } catch (IOException | JSONException ex) {
                Logger.printInfo(() -> "Could not set the volume of " + this, ex);
            }
        });
    }

    @Nullable
    @Override
    public Integer getVolume() {
        CastConnection castConnection = connection;
        return castConnection == null ? null : (int) Math.round(castConnection.getVolumeLevel() * MAX_VOLUME);
    }

    /**
     * Another sender that takes over the device closes the receiver app, which ends the cast.
     */
    @Override
    public Source getSource() {
        return LocalStreamServer.isStreamUrl(contentId) ? Source.STREAM : Source.NONE;
    }

    @Override
    public boolean isStopped() {
        return PLAYER_STATE_IDLE.equals(playerState.get());
    }

    /**
     * Asks for a new status for the next call, and returns the time played as of the last status.
     */
    @Nullable
    @Override
    public Double getPlayedSeconds() {
        commandExecutor.execute(() -> {
            CastConnection castConnection = connection;
            if (castConnection == null || !reading) {
                return;
            }
            try {
                castConnection.requestStatus();
            } catch (IOException | JSONException ex) {
                Logger.printInfo(() -> "Could not get the status of " + this, ex);
            }
        });

        final double played = statusPlayedSeconds;
        if (played < 0) {
            return null;
        }
        if (!PLAYER_STATE_PLAYING.equals(playerState.get())) {
            return played;
        }
        return played + (SystemClock.elapsedRealtime() - statusTimeMillis) / 1000.0;
    }

    @NonNull
    @Override
    public String toString() {
        return name() + " (" + ip() + ")";
    }
}
