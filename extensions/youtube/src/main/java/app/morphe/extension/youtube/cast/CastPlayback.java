/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5484
 * https://github.com/MorpheApp/morphe-patches/pull/7178
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.cast;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.youtube.cast.CastAdFreeService.ACTION_PAUSE;
import static app.morphe.extension.youtube.cast.CastAdFreeService.ACTION_PLAY;
import static app.morphe.extension.youtube.cast.CastAdFreeService.ACTION_STOP;
import static app.morphe.extension.youtube.cast.CastAdFreeService.EXTRA_DEVICE_ADDRESS;
import static app.morphe.extension.youtube.cast.CastAdFreeService.EXTRA_DEVICE_HAS_VIDEO;
import static app.morphe.extension.youtube.cast.CastAdFreeService.EXTRA_DEVICE_NAME;
import static app.morphe.extension.youtube.cast.CastAdFreeService.EXTRA_DEVICE_PORT;
import static app.morphe.extension.youtube.cast.CastAdFreeService.EXTRA_START_SECONDS;
import static app.morphe.extension.youtube.cast.CastAdFreeService.EXTRA_VIDEO_ID;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.cast.CastConnection;
import app.morphe.extension.shared.cast.StreamingLocks;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.ShortsPlayerState;

/**
 * Keeps a cast running while the app is in the background: serves the streams of the video to the
 * Cast device and shows a notification to pause or stop.
 * <p>
 * The Cast device downloads the streams through this device while it plays,
 * so the service runs until the receiver app closes or the user stops the cast.
 */
final class CastPlayback {

    private record Video(String id, double startSeconds) {
    }

    private static final String DASH_CONTENT_TYPE = "application/dash+xml";
    private static final String MP4_CONTENT_TYPE = "video/mp4";

    private static final String NOTIFICATION_CHANNEL = "morphe_cast_ad_free";
    /**
     * Notification icon of the Cast library of the app.
     */
    private static final int NOTIFICATION_ICON = ResourceUtils.getIdentifier(
            ResourceType.DRAWABLE, "cast_ic_notification_small_icon");
    private static final int NOTIFICATION_ID = NOTIFICATION_CHANNEL.hashCode();
    private static final int PROGRESS_MAX = 100;
    private static final String CAST_FOLDER = "morphe_cast";
    private static final String LOCK_TAG = "Morphe:CastAdFree";
    /**
     * The stream urls expire after about 6 hours, so no cast lasts longer.
     */
    private static final long MAX_CAST_MILLISECONDS = 6 * 60 * 60 * 1000L;

    /**
     * The captions the app shows, or empty for none. Kept for the next videos, as the app sends them once.
     */
    private static volatile String captionsVssId = "";
    /**
     * If the changes of the playback speed are observed. Used on the main thread.
     */
    private static boolean observingSpeed;
    /**
     * Sends the commands in order, so the last speed or volume is the one that stays.
     */
    private static final ExecutorService commandExecutor = Executors.newSingleThreadExecutor();
    /**
     * How long the device can still report the volume of before a change.
     */
    private static final long VOLUME_SETTLE_MILLISECONDS = 1_000;
    /**
     * A device can round the volume to its own steps. Taking over the rounded volume would undo a change that is
     * smaller than a step, and the volume keys would never get past it.
     */
    private static final double VOLUME_ROUNDING = 0.07;

    /**
     * Shows the captions on the Cast device.
     *
     * @param vssId Captions the app shows, such as ".en", or empty for none.
     */
    static void setCaptions(String vssId) {
        captionsVssId = vssId;
        CastPlayback playback = CastAdFreeService.current();
        @Nullable CastStreams streams = playback == null ? null : playback.castStreams;
        if (streams != null && playback.deviceHasVideo) {
            final int trackId = captionsTrackId(streams.captionsIndex(vssId));
            command(connection -> connection.setActiveTextTrack(trackId));
        }
    }

    private static int captionsTrackId(int captionsIndex) {
        return captionsIndex < 0 ? CastConnection.NO_TRACK : captionsIndex + 1;
    }

    /**
     * Changes the volume of the Cast device. The app handles the volume keys while it is open and does not show
     * the volume, so the volume bar of the system is shown.
     *
     * @param level From 0 to 1.
     */
    static void changeVolume(double level) {
        CastPlayback playback = CastAdFreeService.current();
        if (playback == null) {
            return;
        }
        CastMediaSession session = playback.mediaSession;
        CastConnection castConnection = playback.connection;
        if (session != null) {
            session.changeVolume(level);
        } else if (castConnection != null && castConnection.isLaunched()) {
            // No video is loaded yet. Before the launch the app does not know the volume of the device and
            // assumes 100%, so a volume key could make a quiet device loud.
            playback.sendCommand(connection -> connection.setVolume(level));
        }
    }

    /**
     * The app keeps the speed to itself while casting, but shows the time as if the device played at that speed.
     */
    private static void onSpeedChanged(float speed) {
        if (CastAdFreeService.current() == null) {
            return;
        }
        final float castSpeed = castSpeed(speed);
        command(connection -> connection.setPlaybackRate(castSpeed));
        // The Shorts player keeps its own speed, and would change it back each time.
        if (castSpeed != speed && !ShortsPlayerState.isOpen()) {
            // Once every observer got this speed.
            Utils.runOnMainThread(() -> VideoInformation.changePlaybackSpeed(castSpeed));
        }
    }

    /**
     * @return The nearest speed the Cast device can play.
     */
    static float castSpeed(float speed) {
        return Utils.clamp(speed, CastConnection.MIN_PLAYBACK_RATE, CastConnection.MAX_PLAYBACK_RATE);
    }

    /**
     * Sends a command to the running cast, if any.
     */
    static void command(Command command) {
        CastPlayback playback = CastAdFreeService.current();
        if (playback != null) {
            playback.sendCommand(command);
        }
    }

    /**
     * The service that keeps the cast running.
     */
    final Service service;
    /**
     * Id of the last start command of the service.
     */
    int startId;
    @Nullable
    private volatile Thread worker;
    @Nullable
    private volatile CastConnection connection;
    @Nullable
    private volatile CastStreams castStreams;
    /**
     * A video to cast after the current one, on the same receiver app.
     */
    private final AtomicReference<Video> nextVideo = new AtomicReference<>();
    @Nullable
    private volatile InetAddress castHost;
    private volatile int castPort;
    /**
     * If the device shows video. A speaker gets only the audio.
     */
    private volatile boolean deviceHasVideo;
    /**
     * Last volume set by the user on this phone, and when.
     */
    private volatile double requestedVolume;
    private volatile long volumeRequestedMillis;
    @Nullable
    private CastStreamServer server;
    @Nullable
    private volatile CastMediaSession mediaSession;
    @Nullable
    private StreamingLocks locks;
    private String deviceName = "";
    private volatile boolean paused;
    private int lastProgress = -1;

    CastPlayback(Service service) {
        this.service = service;
    }

    void startCast(Intent intent) throws UnknownHostException {
        String videoId = intent.getStringExtra(EXTRA_VIDEO_ID);
        InetAddress host = InetAddress.getByAddress(intent.getByteArrayExtra(EXTRA_DEVICE_ADDRESS));
        final int port = intent.getIntExtra(EXTRA_DEVICE_PORT, 0);
        final double startSeconds = intent.getDoubleExtra(EXTRA_START_SECONDS, 0);

        // Another video on the same device is loaded into the running receiver app, which then does not
        // close and show its splash screen again.
        CastConnection current = connection;
        Thread currentWorker = worker;
        if (current != null && currentWorker != null && currentWorker.isAlive() && !current.isClosed()
                && host.equals(castHost) && port == castPort) {
            Logger.printDebug(() -> "Casting " + videoId + " on the running receiver");
            synchronized (this) {
                nextVideo.set(new Video(videoId, startSeconds));
                current.stopReading();
            }
            return;
        }

        // A new cast replaces the previous one.
        closeCast(true);
        deviceName = intent.getStringExtra(EXTRA_DEVICE_NAME);
        castHost = host;
        castPort = port;
        deviceHasVideo = intent.getBooleanExtra(EXTRA_DEVICE_HAS_VIDEO, true);

        Notification notification = buildProgressNotification(0);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            service.startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            service.startForeground(NOTIFICATION_ID, notification);
        }

        if (!observingSpeed) {
            observingSpeed = true;
            VideoInformation.onPlaybackSpeedChange.addObserver(CastPlayback::onSpeedChanged);
        }

        locks = new StreamingLocks(service, LOCK_TAG);
        locks.acquire(MAX_CAST_MILLISECONDS);

        Thread thread = new Thread(() -> runCast(new Video(videoId, startSeconds), host, port), "Morphe cast");
        worker = thread;
        thread.start();
    }

    /**
     * @return If the connection was set. Not set if the cast was stopped or replaced while the thread connected.
     */
    private synchronized boolean setConnection(CastConnection castConnection) {
        if (worker != Thread.currentThread()) {
            return false;
        }
        connection = castConnection;
        return true;
    }

    /**
     * @return If the server was set. Not set if the cast was stopped or replaced.
     */
    private synchronized boolean setServer(CastStreamServer streamServer) {
        if (worker != Thread.currentThread()) {
            return false;
        }
        server = streamServer;
        return true;
    }

    /**
     * @return The video asked for in the meantime, or null if there is none.
     */
    @Nullable
    private synchronized Video takeNextVideo(CastConnection castConnection) {
        if (worker != Thread.currentThread() || castConnection.isClosed()) {
            return null;
        }
        @Nullable Video next = nextVideo.getAndSet(null);
        if (next != null) {
            castConnection.clearStopReading();
        }
        return next;
    }

    /**
     * @return If a cast to the device is running, which can have been started again after it was stopped.
     */
    private static boolean isCastingTo(InetAddress host, int port) {
        CastPlayback current = CastAdFreeService.current();
        return current != null && current.worker != null && host.equals(current.castHost) && port == current.castPort;
    }

    private void runCast(Video first, InetAddress host, int port) {
        // A device that cannot play the next video would go on with the previous one.
        boolean failed = true;
        try {
            @Nullable CastConnection castConnection = null;
            @Nullable CastStreamServer streamServer = null;
            @Nullable Video video = first;
            for (int load = 0; video != null; load++) {
                if (castConnection != null) {
                    // Otherwise the previous video plays until the next one is loaded.
                    castConnection.pause();
                }
                CastStreams streams;
                try {
                    streams = CastStreams.fetch(video.id());
                } catch (CastStreams.NoStreamsException ex) {
                    @Nullable Video next = castConnection == null ? null : takeNextVideo(castConnection);
                    if (next == null) {
                        throw ex;
                    }
                    video = next;
                    continue;
                }
                if (castConnection == null) {
                    castConnection = new CastConnection(host, port);
                    if (!setConnection(castConnection)) {
                        castConnection.close();
                        return;
                    }
                    castConnection.launch();
                    if (worker != Thread.currentThread()) {
                        // Stopped or replaced during the launch, when the receiver app could not be stopped yet.
                        if (!isCastingTo(host, port)) {
                            castConnection.stopReceiverAppAndWait();
                        }
                        castConnection.close();
                        return;
                    }
                    CastMenuLounge.onVolume(castConnection.getVolumeLevel());

                    streamServer = new CastStreamServer(host);
                    if (!setServer(streamServer)) {
                        streamServer.close();
                        return;
                    }
                }

                // Loading a video that is no longer wanted would play it until the next one is fetched.
                @Nullable Video newerVideo = takeNextVideo(castConnection);
                if (newerVideo != null) {
                    video = newerVideo;
                    continue;
                }

                // Each video has its own urls, so the receiver does not reuse what it has of the previous one.
                @Nullable CastConnection.Listener listener = loadVideo(castConnection, streamServer, streams,
                        video, "video" + load + "/");
                if (listener == null) {
                    // A video asked for during the load replaces the video that was loading.
                    @Nullable Video next = takeNextVideo(castConnection);
                    if (next != null) {
                        video = next;
                        continue;
                    }
                    if (!Thread.currentThread().isInterrupted()) {
                        Utils.showToastLong(str("morphe_cast_ad_free_failed", deviceName));
                    }
                    return;
                }
                castConnection.readUntilClosed(listener);
                video = takeNextVideo(castConnection);
            }
            failed = false;
        } catch (CastStreams.NoStreamsException ex) {
            Logger.printInfo(() -> "Video cannot be cast: " + ex.getMessage());
            if (worker == Thread.currentThread()) {
                Utils.showToastLong(str("morphe_cast_ad_free_no_streams"));
            }
        } catch (IOException | JSONException ex) {
            if (!Thread.currentThread().isInterrupted()) {
                Logger.printException(() -> "Cast failed", ex);
                Utils.showToastLong(str("morphe_cast_ad_free_failed", deviceName));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "runCast failure", ex);
        } finally {
            Thread thread = Thread.currentThread();
            final boolean stopReceiverApp = failed;
            Utils.runOnMainThread(() -> {
                // The cast can be replaced before the main thread runs this.
                if (worker == thread) {
                    stopCast(stopReceiverApp);
                }
            });
        }
    }

    /**
     * Loads the video and waits until it plays.
     *
     * @param pathPrefix Prefix of the urls of the video.
     * @return The listener of the playing video, or null if the receiver does not play it,
     *         or if another video was asked for in the meantime.
     */
    @Nullable
    private CastConnection.Listener loadVideo(CastConnection castConnection, CastStreamServer streamServer,
                                              CastStreams streams, Video video, String pathPrefix)
            throws IOException, JSONException {
        final boolean hasVideo = deviceHasVideo;
        final int maxHeight = Settings.CAST_AD_FREE_QUALITY.get().maxHeight;
        final int minHeight = Settings.CAST_AD_FREE_MIN_QUALITY.get().minHeight;
        streamServer.putStreams(pathPrefix, streams, Settings.CAST_AD_FREE_READ_AHEAD.get());
        List<CastConnection.TextTrack> textTracks = new ArrayList<>();
        for (int i = 0; hasVideo && i < streams.captions.size(); i++) {
            CastStreams.Captions captions = streams.captions.get(i);
            String path = pathPrefix + CastStreamServer.captionsPath(i);
            streamServer.put(path, CastStreamServer.captions(captions.url(), streams.userAgent));
            textTracks.add(new CastConnection.TextTrack(captionsTrackId(i), streamServer.getUrl(path),
                    captions.languageCode()));
        }
        // The manifest names the streams by paths relative to itself.
        String manifest = hasVideo
                ? streams.dashManifest(maxHeight, Settings.CAST_AD_FREE_CODECS.get(), minHeight)
                : streams.audioManifest();
        streamServer.put(pathPrefix + CastStreamServer.MANIFEST_PATH, CastStreamServer.bytes(
                manifest.getBytes(StandardCharsets.UTF_8), DASH_CONTENT_TYPE));

        CastMediaSession session = new CastMediaSession(service, streams.title, createControls());
        session.setVolume(castConnection.getVolumeLevel());
        CastMediaSession previousSession;
        synchronized (this) {
            if (worker != Thread.currentThread()) {
                // Stopped or replaced.
                session.release();
                return null;
            }
            castStreams = streams;
            previousSession = mediaSession;
            mediaSession = session;
        }
        if (previousSession != null) {
            previousSession.release();
        }
        paused = false;
        CastConnection.Listener listener = createListener(castConnection, streams.title);
        CastConnection.Media media = new CastConnection.Media(streams.title, null, thumbnailUrl(video.id()),
                video.startSeconds(), false, 0, textTracks,
                hasVideo ? captionsTrackId(streams.captionsIndex(captionsVssId)) : CastConnection.NO_TRACK);

        // DASH plays the qualities of one codec, and adapts to the network.
        // Receivers without a DASH player get one file instead.
        boolean playing = castConnection.loadAndWait(streamServer.getUrl(pathPrefix + CastStreamServer.MANIFEST_PATH),
                DASH_CONTENT_TYPE, media, listener);
        if (!playing) {
            // Only the DASH streams are buffered.
            streamServer.stopReadAhead();
        }
        @Nullable CastStreams.Stream videoStream = hasVideo ? streams.progressiveVideo(maxHeight) : null;
        @Nullable CastStreams.Stream audio = streams.progressiveAudio();
        if (!playing && nextVideo.get() != null) {
            return null;
        }
        if (!playing && videoStream != null && audio != null) {
            Logger.printDebug(() -> "Receiver did not play DASH, casting a single file");
            streamServer.put(pathPrefix + CastStreamServer.MP4_PATH,
                    new VirtualMp4(videoStream, audio, streams.userAgent, streams.durationSeconds));
            playing = castConnection.loadAndWait(streamServer.getUrl(pathPrefix + CastStreamServer.MP4_PATH),
                    MP4_CONTENT_TYPE, media, listener);

            if (!playing && nextVideo.get() != null) {
                return null;
            }
            if (!playing && !Thread.currentThread().isInterrupted()) {
                Logger.printDebug(() -> "Receiver did not play a fragmented file, downloading the video");
                File file;
                try {
                    file = CastMediaFile.create(streams, videoStream, audio,
                            new File(service.getCacheDir(), CAST_FOLDER), this::showProgress,
                            () -> nextVideo.get() != null);
                } catch (CastMediaFile.CancelledException ex) {
                    return null;
                }
                streamServer.put(pathPrefix + CastStreamServer.FILE_PATH,
                        CastStreamServer.file(file, MP4_CONTENT_TYPE));
                playing = castConnection.loadAndWait(streamServer.getUrl(pathPrefix + CastStreamServer.FILE_PATH),
                        MP4_CONTENT_TYPE, media, listener);
            }
        }
        if (!playing) {
            return null;
        }
        // Each load resets the speed of the device.
        Utils.runOnMainThread(() -> {
            final float speed = VideoInformation.getPlaybackSpeed();
            if (speed != 1) {
                onSpeedChanged(speed);
            }
        });
        showPlaybackNotification(streams.title);
        return listener;
    }

    private CastConnection.Listener createListener(CastConnection castConnection, String title) {
        return new CastConnection.Listener() {
            private boolean started;

            @Override
            public void onMediaStatus(JSONObject status) {
                CastMediaSession session = mediaSession;
                if (session != null) {
                    session.update(status);
                }
                CastMenuLounge.onMediaStatus(status);
                String state = status.optString("playerState");
                if (state.equals("PLAYING") || state.equals("PAUSED")) {
                    started = true;
                }
                if (started && state.equals("IDLE") && status.has("idleReason")) {
                    String idleReason = status.optString("idleReason");
                    // A session of the Cast menu stays connected, so the app can cast the next video.
                    if (idleReason.equals("FINISHED") && CastMenuLounge.isConnected()) {
                        Logger.printDebug(() -> "Video finished, waiting for the next video");
                        started = false;
                        return;
                    }
                    // Finished, stopped from the device, or failed to play.
                    Logger.printDebug(() -> "Cast ended: " + idleReason);
                    castConnection.close();
                    return;
                }
                final boolean nowPaused = state.equals("PAUSED");
                if (started && nowPaused != paused) {
                    paused = nowPaused;
                    showPlaybackNotification(title);
                }
            }

            @Override
            public void onVolumeChanged(double level) {
                Utils.runOnMainThread(() -> onDeviceVolume(castConnection));
            }

            @Override
            public void onLoadFailed() {
                Utils.showToastLong(str("morphe_cast_ad_free_failed", deviceName));
            }

            @Override
            public void onClosed() {
            }
        };
    }

    /**
     * Takes over the volume of the device, such as when it was changed on the device. Called on the main thread.
     */
    private void onDeviceVolume(CastConnection castConnection) {
        if (castConnection != connection) {
            return;
        }
        final double level = castConnection.getVolumeLevel();
        final long settleMillis = volumeRequestedMillis + VOLUME_SETTLE_MILLISECONDS - System.currentTimeMillis();
        if (settleMillis > 0) {
            if (Math.abs(level - requestedVolume) > VOLUME_ROUNDING) {
                Utils.runOnMainThreadDelayed(() -> onDeviceVolume(castConnection), settleMillis);
            }
            return;
        }
        CastMediaSession session = mediaSession;
        if (session != null) {
            session.setVolume(level);
        }
        CastMenuLounge.onVolume(level);
    }

    private CastMediaSession.Controls createControls() {
        return new CastMediaSession.Controls() {
            @Override
            public void play() {
                setPaused(false);
            }

            @Override
            public void pause() {
                setPaused(true);
            }

            @Override
            public void seek(double seconds) {
                sendCommand(castConnection -> castConnection.seek(seconds));
            }

            @Override
            public void stop() {
                stopCast(true);
            }

            @Override
            public void setVolume(double level) {
                requestedVolume = level;
                volumeRequestedMillis = System.currentTimeMillis();
                CastMenuLounge.onVolume(level);
                sendCommand(castConnection -> castConnection.setVolume(level));
            }
        };
    }

    interface Command {
        void send(CastConnection castConnection) throws IOException, JSONException;
    }

    private void sendCommand(Command command) {
        CastConnection castConnection = connection;
        if (castConnection == null) {
            return;
        }
        commandExecutor.execute(() -> {
            try {
                command.send(castConnection);
            } catch (IOException | JSONException ex) {
                Logger.printException(() -> "Could not send cast command", ex);
            }
        });
    }

    void setPaused(boolean pause) {
        sendCommand(pause ? CastConnection::pause : CastConnection::play);
    }

    /**
     * @param stopReceiverApp If the receiver app is closed, which returns the device to its idle screen.
     */
    void stopCast(boolean stopReceiverApp) {
        CastAdFreeService.endCast(this, stopReceiverApp);
    }

    void closeCast(boolean stopReceiverApp) {
        nextVideo.set(null);
        Thread thread;
        CastConnection castConnection;
        CastStreamServer mediaServer;
        CastMediaSession session;
        synchronized (this) {
            thread = worker;
            worker = null;
            castConnection = connection;
            connection = null;
            mediaServer = server;
            server = null;
            session = mediaSession;
            mediaSession = null;
            castStreams = null;
        }
        if (thread != null) {
            thread.interrupt();
        }

        // The worker closes a connection that is still launching.
        if (castConnection != null && castConnection.isLaunched()) {
            Utils.runOnBackgroundThread(() -> {
                if (stopReceiverApp) {
                    try {
                        castConnection.stopReceiverAppAndWait();
                    } catch (IOException | JSONException ex) {
                        Logger.printInfo(() -> "Could not stop the receiver app", ex);
                    }
                }
                castConnection.close();
            });
        }

        if (session != null) {
            session.release();
        }

        if (mediaServer != null) {
            try {
                mediaServer.close();
            } catch (IOException ex) {
                Logger.printInfo(() -> "Could not close the cast server", ex);
            }
        }

        if (locks != null) {
            locks.release();
            locks = null;
        }
        paused = false;
        lastProgress = -1;

        File folder = new File(service.getCacheDir(), CAST_FOLDER);
        Utils.runOnBackgroundThread(() -> CastMediaFile.deleteFiles(folder));
    }

    private static String thumbnailUrl(String videoId) {
        return "https://i.ytimg.com/vi/" + videoId + "/hqdefault.jpg";
    }

    // The app declares the notification permission. Without it the notification is not shown,
    // and the cast still works.
    @SuppressLint("NotificationPermission")
    private void showProgress(float fraction) {
        final int progress = (int) (fraction * PROGRESS_MAX);
        if (worker != Thread.currentThread() || progress == lastProgress) {
            return;
        }
        lastProgress = progress;
        getManager().notify(NOTIFICATION_ID, buildProgressNotification(progress));
    }

    private Notification buildProgressNotification(int progress) {
        return createBuilder()
                .setContentTitle(str("morphe_cast_ad_free_preparing", deviceName))
                .setProgress(PROGRESS_MAX, progress, progress <= 0)
                .addAction(createAction(ACTION_STOP, str("morphe_cast_ad_free_stop")))
                .build();
    }

    @SuppressLint("NotificationPermission")
    private void showPlaybackNotification(String title) {
        if (worker != Thread.currentThread()) {
            // Stopped or replaced, and the notification is already removed.
            return;
        }
        Notification.Builder builder = createBuilder()
                .setContentTitle(title)
                .setContentText(str("morphe_cast_ad_free_casting", deviceName))
                .addAction(paused
                        ? createAction(ACTION_PLAY, str("morphe_cast_ad_free_play"))
                        : createAction(ACTION_PAUSE, str("morphe_cast_ad_free_pause")))
                .addAction(createAction(ACTION_STOP, str("morphe_cast_ad_free_stop")));
        CastMediaSession session = mediaSession;
        if (session != null) {
            // The system shows the media controls of the session, with a seek bar.
            builder.setStyle(new Notification.MediaStyle()
                    .setMediaSession(session.getToken())
                    .setShowActionsInCompactView(0, 1));
        }
        getManager().notify(NOTIFICATION_ID, builder.build());
    }

    private Notification.Builder createBuilder() {
        createChannel();
        return new Notification.Builder(service, NOTIFICATION_CHANNEL)
                .setSmallIcon(NOTIFICATION_ICON)
                .setOngoing(true)
                .setOnlyAlertOnce(true);
    }

    private Notification.Action createAction(String action, String title) {
        PendingIntent intent = PendingIntent.getService(service, action.hashCode(),
                new Intent(service, service.getClass()).setAction(action),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Action.Builder(null, title, intent).build();
    }

    private NotificationManager getManager() {
        return service.getSystemService(NotificationManager.class);
    }

    private void createChannel() {
        NotificationManager manager = getManager();
        if (manager.getNotificationChannel(NOTIFICATION_CHANNEL) == null) {
            manager.createNotificationChannel(new NotificationChannel(NOTIFICATION_CHANNEL,
                    str("morphe_cast_ad_free_notification_channel"),
                    NotificationManager.IMPORTANCE_LOW));
        }
    }
}
