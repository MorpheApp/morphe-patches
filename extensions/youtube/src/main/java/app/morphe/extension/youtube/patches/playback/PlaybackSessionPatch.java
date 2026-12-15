/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5436
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.playback;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.AtomicFile;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.protobuf.MessageLite;
import org.json.JSONException;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.queue.PlaylistQueueRenderer.NavigationEndpoint;
import app.morphe.extension.shared.innertube.queue.PlaylistQueueRenderer.Panel;
import app.morphe.extension.shared.innertube.queue.PlaylistQueueRenderer.WatchEndpoint;
import app.morphe.extension.youtube.patches.CommandRouterPatch;
import app.morphe.extension.youtube.patches.CommandRouterPatch.CommandRouter;
import app.morphe.extension.youtube.patches.MinimalMiniplayerPatch;
import app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerType;
import app.morphe.extension.youtube.patches.OpenShortsInRegularPlayerPatch.ShortsPlayerType;
import app.morphe.extension.youtube.patches.OpenVideosFullscreenHookPatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.captions.AutoCaptionsPatch.AutoCaptionsStyle;
import app.morphe.extension.youtube.patches.queue.NativePlaylistQueuePatch;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.ShortsPlayerState;

/** Saves and restores a single active player, independently of watch history. */
@SuppressWarnings("unused")
public final class PlaybackSessionPatch {
    private static final String RESTORE_CONTEXT = "app.morphe.continue_watching";
    private static final long SAVE_INTERVAL_MS = 5_000;
    private static final long STARTUP_TIMEOUT_MS = 10_000;
    private static final long STARTUP_POLL_MS = 250;
    private static final long EXPANDED_PLAY_TIMEOUT_MS = 5_000;

    public interface Descriptor {
        String patch_sessionVideoId();
        void patch_startSessionPaused();
        void patch_setSessionPosition(long positionMilliseconds);
        Descriptor patch_newSessionQueue(List<String> videoIds);
    }

    public interface AccountProvider {
        @Nullable Account patch_sessionAccount();
    }

    public interface CaptionSource {
        @Nullable String patch_sessionCaptionVideoId();
        boolean patch_sessionCaptionsEnabled();
    }

    public interface PlaylistReader {
        String patch_sessionPlaylistVideoId();
        @Nullable Object patch_sessionPlaylistPanel();
    }

    public record Account(String id, boolean incognito) {}

    // The router can queue a command. Give each attempt its own identity, even for the same saved video.
    record RestoreRequest(PlaybackSessionSnapshot snapshot) {}

    static final class RestoredWatch {
        final String videoId;
        volatile boolean startedPlaying;
        private boolean wasMinimized;
        private boolean playRequested;
        private long playDeadline;

        RestoredWatch(String videoId) {
            this.videoId = videoId;
        }

        long onPlayerTypeChanged(PlayerType type, long now) {
            if (type == PlayerType.WATCH_WHILE_MINIMIZED) {
                wasMinimized = true;
                playDeadline = 0;
            } else if (wasMinimized && type.isMaximizedOrFullscreen()) {
                wasMinimized = false;
                if (!startedPlaying && !playRequested) {
                    playDeadline = now + EXPANDED_PLAY_TIMEOUT_MS;
                    return playDeadline;
                }
            }
            return 0;
        }

        boolean canPlayOnExpand(PlayerType type, long deadline, long now) {
            return playDeadline == deadline && now < deadline && type.isMaximizedOrFullscreen()
                    && !startedPlaying && !playRequested;
        }

        void onPlayRequested() {
            playRequested = true;
        }
    }

    enum StartupPlayer {
        AVAILABLE, TRANSITIONING, OPEN
    }

    private static final Application.ActivityLifecycleCallbacks LIFECYCLE = new Application.ActivityLifecycleCallbacks() {
        @Override public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle state) {}
        @Override public void onActivityStarted(@NonNull Activity activity) {}
        @Override public void onActivityResumed(@NonNull Activity activity) {
            if (activity == owner.get() && checkingStartup && startupDeadline == 0) {
                startupDeadline = SystemClock.elapsedRealtime() + STARTUP_TIMEOUT_MS;
                Utils.runOnMainThread(() -> restoreIfReady(activity));
            }
        }
        @Override public void onActivityPrePaused(Activity activity) {
            // Flush while the activity still owns its player and playback clock.
            if (activity == owner.get()) save(true);
        }
        // The patch requires YouTube 21.30+, which requires Android 10, so onActivityPrePaused is always called.
        @Override public void onActivityPaused(@NonNull Activity activity) {}
        @Override public void onActivityStopped(@NonNull Activity activity) {
            if (activity == owner.get()) save(true);
        }
        @Override public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle state) {}
        @Override public void onActivityDestroyed(@NonNull Activity activity) {
            if (activity == owner.get()) {
                cancelStartup();
                owner.clear();
            }
        }
    };

    private static WeakReference<Activity> owner = new WeakReference<>(null);
    private static volatile WeakReference<View> watchPlayerView = new WeakReference<>(null);
    private static volatile WeakReference<AccountProvider> accountProvider = new WeakReference<>(null);
    private static volatile WeakReference<MediaSession> mediaSession = new WeakReference<>(null);
    private static volatile WeakReference<PlaylistReader> playlist = new WeakReference<>(null);
    private static volatile WeakReference<CaptionSource> captions = new WeakReference<>(null);
    @Nullable private static AtomicFile storage;
    @Nullable private static PlaybackSessionSnapshot saved;
    @Nullable private static RestoreRequest restoring;
    @Nullable private static String dismissedVideo;
    @Nullable private static volatile RestoredWatch restoredWatch;
    private static volatile boolean keepMiniplayerControls;
    @Nullable private static volatile PlaybackSessionSnapshot restoringCaptions;
    @Nullable private static volatile String restoredShort;
    private static boolean initialized;
    private static boolean checkingStartup;
    private static boolean miniplayerTouchReleased;
    private static long startupDeadline;
    private static long lastSaveTime;
    @Nullable private static String startupWaitReason;

    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    private static boolean enabled() {
        return isPatchIncluded() && Settings.MINIPLAYER_RESTORE_SESSION.get();
    }

    public static void initialize(Activity activity, @Nullable Bundle state) {
        try {
            if (enabled()) initializeActivity(activity, state);
        } catch (Exception ex) {
            Logger.printException(() -> "Playback session initialization failed", ex);
        }
    }

    static void initializeActivity(Activity activity, @Nullable Bundle state) {
        if (activity == owner.get()) return;
        boolean firstActivity = !initialized;
        if (firstActivity) {
            storage = new AtomicFile(new File(activity.getNoBackupFilesDir(), "morphe_playback_session.json"));
            saved = read();
            activity.getApplication().registerActivityLifecycleCallbacks(LIFECYCLE);
            PlayerType.getOnChange().addObserver(PlaybackSessionPatch::playerTypeChanged);
            VideoInformation.onVideoIdChange.addObserver(PlaybackSessionPatch::onVideoChanged);
            initialized = true;
        }

        // Swiping the task away can destroy the activity while keeping this process alive.
        // A recreation during the same launch must not drop a startup check already pending.
        boolean wasCheckingStartup = checkingStartup;
        cancelStartup();
        owner = new WeakReference<>(activity);
        startupDeadline = 0;
        Intent intent = activity.getIntent();
        if ((firstActivity || state == null || wasCheckingStartup)
                && intent != null && Intent.ACTION_MAIN.equals(intent.getAction())
                && intent.getData() == null) {
            checkingStartup = saved != null;
            Logger.printDebug(() -> checkingStartup ? "Saved playback session found on launch"
                    : "No saved playback session on launch");
        }
    }

    public static void attachAccount(AccountProvider provider) {
        if (enabled()) accountProvider = new WeakReference<>(provider);
    }

    public static void observeWatchPlayer(View view) {
        if (enabled() && watchPlayerView.get() != view) watchPlayerView = new WeakReference<>(view);
    }

    public static void attachMediaSession(MediaSession session) {
        if (enabled()) mediaSession = new WeakReference<>(session);
    }

    public static void attachPlaylist(PlaylistReader reader) {
        if (!enabled()) return;
        PlaylistReader previous = playlist.get();
        String playing = VideoInformation.getVideoId();
        if (previous == null || playing.equals(reader.patch_sessionPlaylistVideoId())
                || !playing.equals(previous.patch_sessionPlaylistVideoId())) {
            playlist = new WeakReference<>(reader);
        }
    }

    public static void attachCaptions(CaptionSource source) {
        if (enabled() && captions.get() != source) captions = new WeakReference<>(source);
    }

    public static boolean restoreCaptionPreference(boolean original, CaptionSource source) {
        return restoreCaptionPreference(original, source, () -> Settings.HIDE_CAPTIONS_BUTTON.get()
                || Settings.AUTO_CAPTIONS_STYLE.get() == AutoCaptionsStyle.BOTH_DISABLED);
    }

    static boolean restoreCaptionPreference(boolean original, CaptionSource source, BooleanSupplier captionsHidden) {
        var snapshot = restoringCaptions;
        if (snapshot == null || !snapshot.videoId().equals(source.patch_sessionCaptionVideoId())) return original;
        restoringCaptions = null;
        return snapshot.hadCaptionsEnabled() && !captionsHidden.getAsBoolean();
    }

    @Nullable
    private static String currentAccount() {
        AccountProvider provider = accountProvider.get();
        Account account = provider == null ? null : provider.patch_sessionAccount();
        return account == null || account.incognito() || account.id() == null || account.id().isEmpty()
                ? null : account.id();
    }

    @Nullable
    private static PlaybackSessionSnapshot read() {
        try {
            return PlaybackSessionSnapshot.fromJson(new String(storage.readFully(), StandardCharsets.UTF_8));
        } catch (FileNotFoundException ex) {
            return null;
        } catch (IOException | JSONException | IllegalArgumentException ex) {
            Logger.printException(() -> "Could not read the playback session", ex);
            storage.delete();
            return null;
        }
    }

    private static void update(@Nullable PlaybackSessionSnapshot snapshot) {
        if (storage == null || Objects.equals(saved, snapshot)) return;
        if (snapshot == null) {
            storage.delete();
            saved = null;
            return;
        }
        FileOutputStream stream = null;
        try {
            byte[] bytes = snapshot.toJson().getBytes(StandardCharsets.UTF_8);
            stream = storage.startWrite();
            stream.write(bytes);
            storage.finishWrite(stream);
            saved = snapshot;
            Logger.printDebug(() -> "Saved " + describeSession(snapshot)
                    + " at " + snapshot.positionMilliseconds() + " ms");
        } catch (IOException | JSONException ex) {
            if (stream != null) storage.failWrite(stream);
            Logger.printException(() -> "Could not save the playback session", ex);
        }
    }

    private static String describeSession(PlaybackSessionSnapshot snapshot) {
        var queue = snapshot.queue();
        return "playback session (" + snapshot.kind()
                + (queue == null ? "" : ", remaining queue items=" + (queue.videoIds().size() - queue.selectedIndex() - 1))
                + ")";
    }

    public static void videoTimeChanged(long ignoredTime) {
        if (enabled()) Utils.runOnMainThreadNowOrLater(() -> save(false));
    }

    private static void save(boolean flush) {
        try {
            if (!enabled() || owner.get() == null || checkingStartup || restoring != null) return;
            final long now = SystemClock.elapsedRealtime();
            String videoId = VideoInformation.getVideoId();
            if (!VideoInformation.isVideoId(videoId) || videoId.equals(dismissedVideo)) return;
            if (!flush && saved != null && videoId.equals(saved.videoId())
                    && now - lastSaveTime < SAVE_INTERVAL_MS) return;
            PlayerType type = PlayerType.getCurrent();
            final boolean shorts = ShortsPlayerState.isOpen() && !type.isMaximizedOrFullscreen();
            if (!shorts && (type.isNoneOrHidden() || type == PlayerType.INLINE_MINIMAL)) return;
            String account = currentAccount();
            final long position = VideoInformation.getVideoTime();
            if (account == null || position < 0) {
                if (flush) {
                    Logger.printDebug(() -> "Playback session not saved on exit. Account ready=" + (account != null)
                            + ", playback time ready=" + (position >= 0));
                }
                return;
            }
            PlaybackSessionSnapshot.Kind kind;
            final boolean sameSavedVideo = saved != null && account.equals(saved.account())
                    && videoId.equals(saved.videoId());
            final boolean knownLive = videoId.equals(VideoInformation.getPlayerResponseVideoId())
                    && VideoInformation.isLiveStream();
            if (knownLive || sameSavedVideo && saved.kind() == PlaybackSessionSnapshot.Kind.LIVE) {
                kind = PlaybackSessionSnapshot.Kind.LIVE;
            } else if (shorts || VideoInformation.lastVideoIdIsShort()
                    || sameSavedVideo && saved.kind() == PlaybackSessionSnapshot.Kind.SHORT) {
                kind = PlaybackSessionSnapshot.Kind.SHORT;
            } else {
                kind = PlaybackSessionSnapshot.Kind.VIDEO;
            }
            lastSaveTime = now;
            if (kind == PlaybackSessionSnapshot.Kind.SHORT && Settings.DISABLE_SHORTS_RESUMING_ON_STARTUP.get()) {
                update(null);
                return;
            }
            String playlistId = kind == PlaybackSessionSnapshot.Kind.SHORT ? "" : VideoInformation.getPlaylistId();
            CapturedQueue captured = kind == PlaybackSessionSnapshot.Kind.SHORT
                    ? null : captureQueue(videoId, playlistId);
            if (captured != null) playlistId = captured.playlistId();
            final boolean usesKeptQueue = !playlistId.isEmpty() && Settings.QUEUE_RESTORE.get()
                    && playlistId.equals(Settings.QUEUE_PLAYLIST_ID.get());
            var queue = usesKeptQueue || captured == null ? null : captured.queue();
            if (queue == null && !usesKeptQueue && sameSavedVideo) {
                // The native panel may be detached or still loading after the saved queue was reopened.
                queue = saved.queueWhilePanelUnavailable(playlistId, showRestoredSessionFor(videoId));
            }
            CaptionSource captionSource = captions.get();
            Boolean captionsEnabled = sameSavedVideo ? saved.captionsEnabled() : null;
            if (captionSource != null && videoId.equals(captionSource.patch_sessionCaptionVideoId())
                    && (restoringCaptions == null || !videoId.equals(restoringCaptions.videoId()))) {
                captionsEnabled = captionSource.patch_sessionCaptionsEnabled();
            }
            update(new PlaybackSessionSnapshot(account, videoId, position, kind,
                    usesKeptQueue ? "" : playlistId, usesKeptQueue, queue, captionsEnabled));
        } catch (Exception ex) {
            Logger.printException(() -> "Could not capture playback session", ex);
        }
    }

    private record CapturedQueue(String playlistId, @Nullable PlaybackSessionSnapshot.Queue queue) {}

    @Nullable
    private static CapturedQueue captureQueue(String videoId, String playlistId) {
        var nativeQueue = NativePlaylistQueuePatch.captureSessionQueue(videoId);
        // The current video may still report the source playlist after the user made a local queue.
        if (nativeQueue != null) return new CapturedQueue("", nativeQueue);
        PlaylistReader reader = playlist.get();
        if (reader == null || !videoId.equals(reader.patch_sessionPlaylistVideoId())
                || !(reader.patch_sessionPlaylistPanel() instanceof MessageLite message)) return null;
        try {
            Panel panel = Panel.parseFrom(message.toByteArray());
            if (!playlistId.isEmpty() && !panel.getPlaylistId().isEmpty()
                    && !playlistId.equals(panel.getPlaylistId())) return null;
            return new CapturedQueue(playlistId.isEmpty() ? panel.getPlaylistId() : playlistId,
                    PlaybackSessionSnapshot.Queue.fromPanel(panel, videoId));
        } catch (Exception ex) {
            Logger.printException(() -> "Could not capture the active playlist", ex);
            return null;
        }
    }

    private static boolean showRestoredSessionFor(String videoId) {
        RestoredWatch watch = restoredWatch;
        return watch != null && watch.videoId.equals(videoId);
    }

    /** Called before native code tears down a miniplayer explicitly closed by the user. */
    public static void onMiniplayerDismissed() {
        Activity activity = owner.get();
        if (!enabled() || activity == null || !activity.hasWindowFocus()) return;
        try {
            dismissedVideo = VideoInformation.getVideoId();
            cancelStartup();
            update(null);
        } catch (Exception ex) {
            Logger.printException(() -> "Could not clear the playback session", ex);
        }
    }

    // The native touch handler can take the same close branch on ACTION_CANCEL and ACTION_UP.
    public static void observeMiniplayerTouch(MotionEvent event) {
        miniplayerTouchReleased = event.getActionMasked() == MotionEvent.ACTION_UP;
    }

    public static void onMiniplayerTouchDismissed() {
        if (miniplayerTouchReleased) {
            miniplayerTouchReleased = false;
            onMiniplayerDismissed();
        }
    }

    public static boolean suppressNativeResume() {
        if (!enabled()) return false;
        try {
            String account = currentAccount();
            return (checkingStartup || restoring != null) && saved != null && account != null
                    && account.equals(saved.account()) && canRestore(saved);
        } catch (Exception ex) {
            Logger.printException(() -> "Could not check native playback resume", ex);
            return false;
        }
    }

    public static boolean isShortAwaitingPlay() {
        return restoredShort != null && enabled() && ShortsPlayerState.isOpen()
                && restoredShort.equals(VideoInformation.getVideoId());
    }

    public static void onPlayerStatus(@Nullable Enum<?> status) {
        if (status == null || !"VIDEO_PLAYING".equals(status.name())) return;
        String videoId = VideoInformation.getVideoId();
        if (restoredShort != null && restoredShort.equals(videoId)) {
            restoredShort = null;
        }
        var watch = restoredWatch;
        PlayerType type = PlayerType.getCurrent();
        if (watch != null && !watch.startedPlaying && watch.videoId.equals(videoId)
                && !type.isNoneOrHidden() && type != PlayerType.INLINE_MINIMAL
                && !ShortsPlayerState.isOpen()) {
            restoredWatchStartedPlaying(watch);
        }
    }

    private static void restoredWatchStartedPlaying(RestoredWatch watch) {
        watch.startedPlaying = true;
        RestoredMiniplayerControls.refresh();
        Utils.runOnMainThreadNowOrLater(() -> {
            if (restoredWatch == watch) MinimalMiniplayerPatch.refreshPlaybackButton();
        });
    }

    private static void onVideoChanged(String videoId) {
        var watch = restoredWatch;
        if (watch == null || watch.videoId.equals(videoId)) return;
        Utils.runOnMainThreadNowOrLater(() -> {
            PlayerType type = PlayerType.getCurrent();
            if (restoredWatch == watch && videoId.equals(VideoInformation.getVideoId())
                    && !type.isNoneOrHidden() && type != PlayerType.INLINE_MINIMAL && !ShortsPlayerState.isOpen()) {
                clearRestoredWatch();
            }
        });
    }

    public static boolean showRestoredMiniplayer(PlayerType type) {
        return restoredWatch != null && type == PlayerType.WATCH_WHILE_MINIMIZED;
    }

    public static boolean showMiniplayerPlaybackControls(PlayerType type) {
        return keepMiniplayerControls && type == PlayerType.WATCH_WHILE_MINIMIZED;
    }

    public static boolean restoredWatchAwaitingPlayback() {
        var watch = restoredWatch;
        return watch != null && !watch.startedPlaying;
    }

    @Nullable
    static View restoredMiniplayerDecor() {
        Activity activity = owner.get();
        return activity == null || !showRestoredMiniplayer(PlayerType.getCurrent())
                ? null : activity.getWindow().peekDecorView();
    }

    @Nullable
    static View observedWatchPlayer() {
        return watchPlayerView.get();
    }

    static boolean ownsMiniplayerControls(View view) {
        Activity activity = owner.get();
        View decor = activity == null ? null : activity.getWindow().peekDecorView();
        IBinder window = view.getWindowToken();
        return decor != null && window != null && window.equals(decor.getWindowToken());
    }

    private static boolean canRestore(PlaybackSessionSnapshot snapshot) {
        if (snapshot.kind() == PlaybackSessionSnapshot.Kind.SHORT
                && Settings.DISABLE_SHORTS_RESUMING_ON_STARTUP.get()) return false;
        return usesShortsPlayer(snapshot) || Settings.MINIPLAYER_TYPE.get() != MiniplayerType.DISABLED;
    }

    private static boolean usesShortsPlayer(PlaybackSessionSnapshot snapshot) {
        return snapshot.kind() == PlaybackSessionSnapshot.Kind.SHORT
                && Settings.SHORTS_PLAYER_TYPE.get() == ShortsPlayerType.SHORTS_PLAYER;
    }

    static StartupPlayer startupPlayer(PlayerType type, boolean shortsOpen,
                                       @Nullable IBinder watchWindow, @Nullable IBinder startupWindow) {
        if (shortsOpen) return StartupPlayer.OPEN;
        if (type.isNoneOrHidden() || type == PlayerType.INLINE_MINIMAL || watchWindow == null) {
            return StartupPlayer.AVAILABLE;
        }
        if (!watchWindow.equals(startupWindow) || type == PlayerType.WATCH_WHILE_SLIDING_MINIMIZED_DISMISSED
                || type == PlayerType.WATCH_WHILE_SLIDING_FULLSCREEN_DISMISSED) {
            return StartupPlayer.TRANSITIONING;
        }
        return StartupPlayer.OPEN;
    }

    private static void restoreIfReady(Activity activity) {
        try {
            if (!checkingStartup || activity != owner.get()) return;
            var snapshot = saved;
            if (!enabled() || snapshot == null || activity.isFinishing() || activity.isDestroyed()) {
                cancelStartup();
                return;
            }
            String account = currentAccount();
            CommandRouter router = CommandRouterPatch.getCommandRouter(activity);
            boolean focused = activity.hasWindowFocus();
            if (SystemClock.elapsedRealtime() >= startupDeadline) {
                Logger.printDebug(() -> "Playback session startup timed out");
                cancelStartup();
                return;
            }
            boolean routerReady = router != null || usesShortsPlayer(snapshot);
            PlayerType type = PlayerType.getCurrent();
            View watch = watchPlayerView.get();
            View decor = activity.getWindow().peekDecorView();
            // PlayerType is process-wide. The old player may retain its last type after the task is gone.
            IBinder watchWindow = watch == null || watch.getWindowVisibility() != View.VISIBLE
                    ? null : watch.getWindowToken();
            StartupPlayer player = startupPlayer(type, ShortsPlayerState.isOpen(), watchWindow,
                    decor == null ? null : decor.getWindowToken());
            if (account == null || !routerReady || !focused || player == StartupPlayer.TRANSITIONING) {
                String readiness = "account ready=" + (account != null)
                        + ", command router ready=" + routerReady + ", window focused=" + focused
                        + ", player=" + player;
                if (!readiness.equals(startupWaitReason)) {
                    startupWaitReason = readiness;
                    Logger.printDebug(() -> "Waiting to restore playback session: " + readiness);
                }
                Utils.runOnMainThreadDelayed(() -> restoreIfReady(activity), STARTUP_POLL_MS);
                return;
            }
            if (!account.equals(snapshot.account())) {
                cancelStartup();
                Logger.printDebug(() -> "Playback session belongs to a different account");
                return;
            }
            if (!canRestore(snapshot)) {
                cancelStartup();
                Logger.printDebug(() -> "Playback session restore disabled for this player");
                if (snapshot.kind() == PlaybackSessionSnapshot.Kind.SHORT
                        && Settings.DISABLE_SHORTS_RESUMING_ON_STARTUP.get()) update(null);
                return;
            }
            if (player == StartupPlayer.OPEN) {
                // The old player can still report as open from the destroyed activity.
                // Poll until the startup deadline instead of dropping the restore at once.
                String readiness = "player=" + player;
                if (!readiness.equals(startupWaitReason)) {
                    startupWaitReason = readiness;
                    Logger.printDebug(() -> "Waiting to restore playback session: " + readiness);
                }
                Utils.runOnMainThreadDelayed(() -> restoreIfReady(activity), STARTUP_POLL_MS);
                return;
            }
            var request = beginRestore();
            // The signed-in player is authoritative for livestream availability, including archived replays.
            if (request != null) start(activity, router, request);
        } catch (Exception ex) {
            cancelStartup();
            Logger.printException(() -> "Could not restore playback session", ex);
        }
    }

    @Nullable
    static RestoreRequest beginRestore() {
        if (!checkingStartup || saved == null) return null;
        checkingStartup = false;
        restoring = new RestoreRequest(saved);
        return restoring;
    }

    private static void start(Activity activity, @Nullable CommandRouter router, RestoreRequest request) {
        try {
            if (activity != owner.get() || restoring != request) return;
            var snapshot = request.snapshot();
            if (!enabled() || !activity.hasWindowFocus()
                    || SystemClock.elapsedRealtime() >= startupDeadline
                    || !snapshot.account().equals(currentAccount())) {
                cancelStartup();
                return;
            }
            Utils.runOnMainThreadDelayed(() -> {
                if (activity == owner.get() && restoring == request) {
                    Logger.printDebug(() -> "Playback session command did not reach the player");
                    cancelStartup();
                }
            }, STARTUP_TIMEOUT_MS);
            Logger.printDebug(() -> "Opening saved " + describeSession(snapshot)
                    + " at " + snapshot.positionMilliseconds() + " ms");
            if (usesShortsPlayer(snapshot)) {
                var uri = Uri.parse("https://www.youtube.com/shorts/" + snapshot.videoId());
                activity.startActivity(new Intent(Intent.ACTION_VIEW, uri).setPackage(activity.getPackageName()));
                return;
            }
            if (router == null) {
                cancelStartup();
                return;
            }
            dispatchSavedWatch(router, request);
        } catch (Exception ex) {
            cancelStartup();
            Logger.printException(() -> "Could not open the saved video", ex);
        }
    }

    static void dispatchSavedWatch(CommandRouter router, RestoreRequest request) {
        var snapshot = request.snapshot();
        var watch = WatchEndpoint.newBuilder().setVideoId(snapshot.videoId());
        if (snapshot.queueForRestore() == null) {
            String playlistId = snapshot.usesKeptQueue() && Settings.QUEUE_RESTORE.get()
                    ? Settings.QUEUE_PLAYLIST_ID.get() : snapshot.playlistId();
            if (!playlistId.isEmpty()) {
                watch.setPlaylistId(playlistId);
                var queue = snapshot.queue();
                if (queue != null && queue.playlistIndex() != null) watch.setIndex(queue.playlistIndex());
            }
        }
        var command = NavigationEndpoint.newBuilder().setWatchEndpoint(watch).build();
        Map<String, Object> context = new HashMap<>();
        context.put(RESTORE_CONTEXT, request);
        context.put("start_watch_minimized", true);
        // The same video can still be selected by the background playback engine after task removal.
        context.put("ALLOW_RELOAD", true);
        router.patch_executeCommand(command.toByteArray(), context);
    }

    @Nullable
    public static Object prepareWatchDescriptor(Object original, @Nullable Map<?, ?> context) {
        try {
            if (context == null || !(context.get(RESTORE_CONTEXT) instanceof RestoreRequest request)) {
                if (enabled()) onRegularWatchCommand(original);
                return original;
            }
            if (!enabled() || request != restoring) return null;
            var snapshot = request.snapshot();
            if (!(original instanceof Descriptor descriptor) || !snapshot.account().equals(currentAccount())
                    || !snapshot.videoId().equals(descriptor.patch_sessionVideoId())) {
                Logger.printDebug(() -> "Playback session watch descriptor no longer matches the restore request");
                cancelStartup();
                return null;
            }
            descriptor = applyRestoredWatch(descriptor, request);
            OpenVideosFullscreenHookPatch.keepVideoMinimized(snapshot.videoId());
            RestoredMiniplayerControls.refresh();
            Logger.printDebug(() -> "Prepared paused playback session in the miniplayer");
            return descriptor;
        } catch (Exception ex) {
            cancelStartup();
            Logger.printException(() -> "Could not prepare paused watch session", ex);
            return null;
        }
    }

    static void onRegularWatchCommand(Object original) {
        var watch = restoredWatch;
        if (watch != null && original instanceof Descriptor descriptor
                && watch.videoId.equals(descriptor.patch_sessionVideoId())) return;
        if (checkingStartup || restoring != null) {
            Logger.printDebug(() -> "Playback session restore canceled by another watch command");
        }
        // The new video may reuse the same overlay when the watch player minimizes again.
        cancelStartup(true);
        dismissedVideo = null;
    }

    static Descriptor applyRestoredWatch(Descriptor descriptor, RestoreRequest request) {
        var snapshot = request.snapshot();
        var queue = snapshot.queueForRestore();
        if (queue != null && !NativePlaylistQueuePatch.prepareSessionQueue(queue, snapshot.positionMilliseconds())) {
            descriptor = descriptor.patch_newSessionQueue(queue.upcoming());
        }
        descriptor.patch_startSessionPaused();
        // Let Remember live stream playback position apply its own setting and DVR checks.
        if (snapshot.kind() != PlaybackSessionSnapshot.Kind.LIVE) {
            descriptor.patch_setSessionPosition(snapshot.positionMilliseconds());
        }
        restoredWatch = new RestoredWatch(snapshot.videoId());
        keepMiniplayerControls = true;
        restoringCaptions = snapshot;
        restoring = null;
        RestoredMiniplayerLabel.refresh();
        return descriptor;
    }

    public static void prepareShortsDescriptor(Object original, @Nullable Map<?, ?> ignoredContext) {
        if (!enabled()) return;
        try {
            var request = restoring;
            var snapshot = request == null ? null : request.snapshot();
            if (snapshot != null && usesShortsPlayer(snapshot) && original instanceof Descriptor descriptor
                    && snapshot.videoId().equals(descriptor.patch_sessionVideoId())) {
                descriptor.patch_startSessionPaused();
                restoredShort = snapshot.videoId();
                restoringCaptions = snapshot;
                restoring = null;
            } else {
                cancelStartup();
                dismissedVideo = null;
            }
        } catch (Exception ex) {
            cancelStartup();
            Logger.printException(() -> "Could not prepare paused Shorts session", ex);
        }
    }

    private static void playerTypeChanged(PlayerType type) {
        RestoredMiniplayerControls.refresh();
        RestoredMiniplayerLabel.refresh();
        Utils.runOnMainThreadNowOrLater(() -> {
            var watch = restoredWatch;
            if (watch == null || type != PlayerType.getCurrent()) return;
            long deadline = watch.onPlayerTypeChanged(type, SystemClock.elapsedRealtime());
            if (deadline != 0) playExpandedVideo(watch, deadline);
        });
    }

    private static void playExpandedVideo(RestoredWatch watch, long deadline) {
        try {
            if (!enabled() || restoredWatch != watch || !watch.canPlayOnExpand(
                    PlayerType.getCurrent(), deadline, SystemClock.elapsedRealtime())) return;
            MediaSession session = mediaSession.get();
            if (watch.videoId.equals(VideoInformation.getVideoId()) && session != null && session.isActive()) {
                var controller = session.getController();
                PlaybackState state = controller.getPlaybackState();
                if (state != null && state.getState() == PlaybackState.STATE_PAUSED) {
                    controller.getTransportControls().play();
                    watch.onPlayRequested();
                    return;
                }
                if (state != null && state.getState() == PlaybackState.STATE_PLAYING) {
                    restoredWatchStartedPlaying(watch);
                    return;
                }
            }
            Utils.runOnMainThreadDelayed(() -> playExpandedVideo(watch, deadline), STARTUP_POLL_MS);
        } catch (Exception ex) {
            Logger.printException(() -> "Could not play the expanded session", ex);
        }
    }

    private static void clearRestoredWatch() {
        if (restoredWatch != null) {
            restoredWatch = null;
            OpenVideosFullscreenHookPatch.keepVideoMinimized(null);
        }
        RestoredMiniplayerControls.refresh();
        RestoredMiniplayerLabel.refresh();
    }

    private static void cancelStartup() {
        cancelStartup(false);
    }

    private static void cancelStartup(boolean preserveMiniplayerControls) {
        if (!preserveMiniplayerControls) keepMiniplayerControls = false;
        checkingStartup = false;
        startupWaitReason = null;
        restoring = null;
        restoringCaptions = null;
        restoredShort = null;
        clearRestoredWatch();
    }

    private PlaybackSessionPatch() {}
}
