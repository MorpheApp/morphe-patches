/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3471
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.content.Context;
import android.media.AudioManager;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;

import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import app.morphe.extension.music.patches.jam.JamMirror;
import app.morphe.extension.music.patches.jam.QueueCommand;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.StringRef;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.OfflineVideoExporter;

@SuppressWarnings("unused")
public final class EnableAudioVideoSwitchPatch {

    public interface NativeClickAccess {
        boolean patch_atvCanSwitchNatively();
        void patch_atvRunNativeSwitch();
    }

    public interface NativeModeAccess {
        void patch_atvPublishMode(boolean video);
    }

    public interface NativeSilentModeAccess {
        void patch_atvSetModeSilently(boolean video);
    }

    public interface NativeModeReadAccess {
        boolean patch_atvIsAudioMode();
    }

    @Nullable private static volatile String confirmedFallbackId;

    public interface QueueAccess {
        void patch_atvEnqueue(byte[] command);
        Executor patch_atvExecutor();
        int patch_atvCurrentIndex();
        Object[] patch_atvItems();
        String patch_atvVideoId(Object item);
        void patch_atvRemove(Object item);
        void patch_atvMove(int from, int to);
        Object patch_atvPrimaryLane();
        void patch_atvAddListener(Object lane, Object listener);
        @SuppressWarnings("BooleanMethodIsAlwaysInverted")
        boolean patch_atvLocal();
    }

    public interface TrackMetadata {
        String patch_atvTitle();
        String patch_atvArtist();
    }

    public interface PillAppearance {
        void patch_atvRefreshIcons();
    }

    interface Condition {
        boolean ok();
    }

    static final String INNERTUBE_URL = "https://music.youtube.com/youtubei/v1/";
    // Public client key already used by the Morphe Music requests.
    static final String INNERTUBE_KEY_QUERY = "?key=AIzaSyAOghZGza2MQSZkY_zfZ370N-PUdXEo8AI";
    static final String SEARCH_URL = INNERTUBE_URL + "search" + INNERTUBE_KEY_QUERY;

    static final String AUDIO_TYPE = "MUSIC_VIDEO_TYPE_ATV";
    static final String VIDEO_TYPE = "MUSIC_VIDEO_TYPE_OMV";
    static final String OFFICIAL_MUSIC_TYPE = "MUSIC_VIDEO_TYPE_OFFICIAL_SOURCE_MUSIC";
    static final String USER_MUSIC_TYPE = "MUSIC_VIDEO_TYPE_UGC";

    // Main-thread render state. The weak keys are the native pill views.
    private static final Map<View, Float> pillAlphas = new WeakHashMap<>();
    private static final AtomicBoolean pillRefreshPosted = new AtomicBoolean();
    private static volatile boolean hasRenderedPill;

    private record Track(String id, String type) {
    }

    private record SwitchRequest(long operation, long cacheTicket, Track source, long durationMs, boolean toVideo, WeakReference<Object> dispatcher) {
    }

    record QueueOccurrence(QueueAccess queue, Object lane, Object item, int index) {
        @Nullable static QueueOccurrence capture(QueueAccess access) {
            int index = access.patch_atvCurrentIndex();
            Object item = itemAt(access, index);
            return item == null ? null : new QueueOccurrence(access, access.patch_atvPrimaryLane(), item, index);
        }

        boolean matches(@Nullable QueueAccess access) {
            return access == queue && access.patch_atvLocal() && !JamMirror.active()
                    && access.patch_atvPrimaryLane() == lane && access.patch_atvCurrentIndex() == index
                    && itemAt(access, index) == item;
        }
    }

    record VersionPair(String headphones, String picture, @Nullable Long offsetToPicture, QueueOccurrence at,
                       boolean videoPair) {
        VersionPair(String headphones, String picture, @Nullable Long offsetToPicture, QueueOccurrence at) {
            this(headphones, picture, offsetToPicture, at, false);
        }

        boolean has(String id) {
            return headphones.equals(id) || picture.equals(id);
        }

        String target(boolean toVideo) {
            return toVideo ? picture : headphones;
        }

        @Nullable Long offset(boolean toVideo) {
            return offsetToPicture == null || toVideo ? offsetToPicture
                    : offsetToPicture == Long.MIN_VALUE ? null : -offsetToPicture;
        }
    }

    // The native restoration callback carries the selected instance, not merely its video ID.
    record RestoredQueue(WeakReference<QueueAccess> queue, WeakReference<Object> item, int index) {
        boolean matches(QueueOccurrence at) {
            return queue.get() == at.queue() && item.get() == at.item() && index == at.index();
        }
    }

    private static final AtomicReference<RestoredQueue> restoredQueue = new AtomicReference<>();
    private static final AtomicBoolean restoringPair = new AtomicBoolean();
    private static final int MAX_SESSION_QUEUE_ITEMS = 512;

    public static void onQueueRestored(List<?> items, int index) {
        if (!Settings.ENABLE_AUDIO_VIDEO_SWITCH.get()) return;
        QueueAccess access = capturedQueue();
        if (access == null || index < 0 || index >= items.size()) return;
        Object item = items.get(index);
        if (item != null) restoredQueue.set(new RestoredQueue(new WeakReference<>(access), new WeakReference<>(item), index));
    }

    @Nullable
    private static String queueDigest(QueueOccurrence at) {
        QueueAccess access = at.queue();
        Object[] items = access.patch_atvItems();
        if (items == null || items.length > MAX_SESSION_QUEUE_ITEMS || at.index() < 0
                || at.index() >= items.length || items[at.index()] != at.item()) return null;
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            for (Object item : items) {
                String id = item == null ? null : access.patch_atvVideoId(item);
                if (!VideoInformation.isVideoId(id)) return null;
                digest.update(id.getBytes(StandardCharsets.US_ASCII));
            }
            if (!at.matches(access)) return null;
            var hex = new StringBuilder(64);
            for (byte value : digest.digest()) {
                hex.append(Character.forDigit((value >>> 4) & 15, 16)).append(Character.forDigit(value & 15, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    static @Nullable SmartVideoCache.SessionPair snapshotPair(VersionPair pair) {
        QueueOccurrence at = pair.at();
        String selected = at.queue().patch_atvVideoId(at.item());
        String digest = queueDigest(at);
        return digest == null || !pair.has(selected) ? null : new SmartVideoCache.SessionPair(
                pair.headphones(), pair.picture(), selected, at.index(), digest, pair.videoPair(), pair.offsetToPicture());
    }

    static @Nullable VersionPair bindRestoredPair(@Nullable SmartVideoCache.SessionPair saved, RestoredQueue restored,
                                                   QueueOccurrence at, String id, String type) {
        if (saved == null || !restored.matches(at) || !at.matches(at.queue()) || saved.index() != at.index()
                || !saved.selected().equals(id) || !id.equals(at.queue().patch_atvVideoId(at.item()))
                || !VideoInformation.isVideoId(saved.headphones()) || !VideoInformation.isVideoId(saved.picture())
                || saved.headphones().equals(saved.picture())) return null;
        boolean onHeadphones = saved.headphones().equals(id);
        if (!onHeadphones && !saved.picture().equals(id)) return null;
        boolean expectsAudio = onHeadphones && !saved.videoPair();
        if (expectsAudio != AUDIO_TYPE.equals(type) || !saved.queueDigest().equals(queueDigest(at))) return null;
        return new VersionPair(saved.headphones(), saved.picture(), saved.offsetMs(), at, saved.videoPair());
    }

    private static void savePair(VersionPair pair, long ticket) {
        if (versionPair != pair || !pair.at().matches(capturedQueue())) return;
        var saved = snapshotPair(pair);
        if (saved != null) {
            SmartVideoCache.saveSession(Utils.getContext(), ticket, saved, () -> versionPair == pair);
        }
    }

    private record VersionSelection(QueueOccurrence source, Object[] order,
                                    @Nullable VersionPair pair) {
        boolean current(@Nullable QueueAccess access) {
            return source.matches(access) && sameQueueOrder(order, source.queue().patch_atvItems());
        }
    }

    @Nullable private static volatile VersionPair versionPair;
    private static final AtomicReference<SwitchRequest> choosingVersion = new AtomicReference<>();
    private static final AtomicReference<SwitchRequest> movingVersion = new AtomicReference<>();

    @Nullable private static volatile Track currentTrack;
    private static final AtomicLong operationIds = new AtomicLong();
    private static final AtomicReference<SwitchRequest> pendingSwitch = new AtomicReference<>();

    // Only the pill's main-thread click handler reads and writes these fields.
    private static final long NATIVE_CLICK_INTERVAL_MS = 500;
    @Nullable private static Track lastNativeClickTrack;
    private static long lastNativeClickTime;
    private record NativeChoice(String source, long expires) {}
    @Nullable private static volatile NativeChoice nativeChoice;

    private static volatile WeakReference<QueueAccess> queue = new WeakReference<>(null);

    static final int SONG_VERSIONS_TO_REMEMBER = 300;

    /** Both versions of each track switched, so the toggle returns to the very same entry. */
    private static final Map<String, String> switchedVersions = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(SONG_VERSIONS_TO_REMEMBER));

    /** Only matters if a queue change doesn't get reported. */
    private static final long MAX_WAIT_FOR_QUEUE_CHANGE_MILLISECONDS = 100;

    private static final Object queueChanged = new Object();
    private static final AtomicLong playbackVideoRevision = new AtomicLong();
    private record DeferredFade(SwitchRequest request, Condition current, Condition ready, Runnable resume, long deadline) {}
    private static final AtomicReference<DeferredFade> waitingForFade = new AtomicReference<>();
    private static final AtomicBoolean fadeCheckPosted = new AtomicBoolean();
    private record NativeHandoff(Track source, QueueOccurrence at, Object[] order, boolean toVideo, long operation) {}
    @Nullable private static volatile NativeHandoff nativeHandoff;


    static {
        VideoInformation.addVideoIdListener(id -> {
            activePlayback = null;
            playbackVideoRevision.incrementAndGet();
            VersionPair pair = versionPair;
            if (pair != null && !pair.has(id) && movingVersion.get() == null) recheckVersionPair();
            observeNativeHandoff();
            if (!id.equals(confirmedFallbackId)) confirmedFallbackId = null;
            signalPlaybackChange();
            AudioVideoChoiceDialog.scheduleRecheck();
            NativeChoice choice = nativeChoice;
            if (choice != null && choice.expires() == Long.MAX_VALUE && !choice.source().equals(id)) nativeChoice = null;
            Track track = currentTrack;
            if (track != null && id.equals(track.id()) && Settings.CROSSFADE_ENABLED.isAvailable()) {
                CrossfadePatch.onSmartTrack(id, AUDIO_TYPE.equals(track.type()));
            }
        });
    }

    private EnableAudioVideoSwitchPatch() {
    }

    public static void capture(QueueAccess access) {
        if (capturedQueue() != access) activePlayback = null;
        queue = new WeakReference<>(access);
        observeNativeHandoff();
        recheckVersionPair();
        AudioVideoChoiceDialog.scheduleRecheck();
        signalPlaybackChange();
        Logger.printDebug(() -> "audio/video switch: captured queue " + access.hashCode());
    }

    enum PlaybackSource { UNKNOWN, ONLINE, OFFLINE }

    private record ActivePlayback(String id, PlaybackSource source, WeakReference<QueueAccess> queue,
                                  WeakReference<Object> lane, WeakReference<Object> item, int index) {}
    @Nullable private static volatile ActivePlayback activePlayback;

    static PlaybackSource playbackSource(QueueOccurrence at, String id) {
        ActivePlayback active = activePlayback;
        return active != null && active.id().equals(id) && id.equals(VideoInformation.getVideoId())
                && at.queue() == active.queue().get() && at.lane() == active.lane().get()
                && at.item() == active.item().get() && at.matches(capturedQueue())
                && (at.index() == active.index() || uniqueQueueObject(at))
                ? active.source() : PlaybackSource.UNKNOWN;
    }

    // Removing the preceding source moves the playing item one slot without reloading its media.
    private static boolean uniqueQueueObject(QueueOccurrence at) {
        Object[] items = at.queue().patch_atvItems();
        if (items == null || at.index() < 0 || at.index() >= items.length || items[at.index()] != at.item()) return false;
        for (int i = 0; i < items.length; i++) {
            if (i != at.index() && items[i] == at.item()) return false;
        }
        return true;
    }

    private static boolean stillPlayableSource(QueueOccurrence at, String id, PlaybackSource initial) {
        PlaybackSource current = playbackSource(at, id);
        return current != PlaybackSource.OFFLINE
                && (initial != PlaybackSource.ONLINE || current == PlaybackSource.ONLINE);
    }

    /** Receives the media type and offline flag from the current native player-response model. */
    public static void setCurrentTrack(String id, @Nullable String type, int nativeSource) {
        Track next = Settings.ENABLE_AUDIO_VIDEO_SWITCH.get() && VideoInformation.isVideoId(id)
                && (AUDIO_TYPE.equals(type) || VIDEO_TYPE.equals(type) || OFFICIAL_MUSIC_TYPE.equals(type)
                    || USER_MUSIC_TYPE.equals(type)) ? new Track(id, type) : null;
        QueueAccess access = capturedQueue();
        QueueOccurrence at = next == null || access == null || (nativeSource != 1 && nativeSource != 2)
                ? null : QueueOccurrence.capture(access);
        activePlayback = at != null && at.lane() != null && at.matches(access)
                && id.equals(VideoInformation.getVideoId()) && id.equals(access.patch_atvVideoId(at.item()))
                ? new ActivePlayback(id, nativeSource == 1 ? PlaybackSource.ONLINE : PlaybackSource.OFFLINE,
                        new WeakReference<>(access), new WeakReference<>(at.lane()), new WeakReference<>(at.item()), at.index())
                : null;
        if (!Objects.equals(currentTrack, next)) {
            currentTrack = next;
            if (next != null && id.equals(VideoInformation.getVideoId())) {
                if (Settings.CROSSFADE_ENABLED.isAvailable()) {
                    CrossfadePatch.onSmartTrack(id, AUDIO_TYPE.equals(next.type()));
                }
                NativeChoice choice = nativeChoice;
                if (choice != null && !AUDIO_TYPE.equals(next.type()) && !choice.source().equals(id)
                        && SystemClock.uptimeMillis() < choice.expires()) {
                    nativeChoice = new NativeChoice(id, Long.MAX_VALUE);
                }
            }
            observeNativeHandoff();
            refreshPills();
            AudioVideoChoiceDialog.scheduleRecheck();
            signalPlaybackChange();
        }
    }

    public static void resetCurrentTrack() {
        activePlayback = null;
        currentTrack = null;
        AudioVideoChoiceDialog.scheduleRecheck();
        signalPlaybackChange();
        nativeChoice = null;
        refreshPills();
    }

    public static boolean canHandlePillClick() {
        Track track = currentTrack;
        return track != null && isCurrentTrack(track);
    }

    public static void applyPillAlpha(View pill, float stockAlpha) {
        if (pill instanceof PillAppearance) {
            pillAlphas.put(pill, stockAlpha);
            hasRenderedPill = true;
        }
        pill.setAlpha(canHandlePillClick() ? 1.0f : stockAlpha);
    }

    public static boolean renderPillAvailable(View pill, boolean stockAvailable) {
        if (pill instanceof PillAppearance && !pillAlphas.containsKey(pill)) {
            // The icon-tint experiment bypasses the controller's whole-view alpha setter.
            pillAlphas.put(pill, null);
            hasRenderedPill = true;
        }
        return stockAvailable || canHandlePillClick();
    }

    static void refreshPills() {
        if (!hasRenderedPill || !pillRefreshPosted.compareAndSet(false, true)) return;
        Utils.runOnMainThread(() -> {
            pillRefreshPosted.set(false);
            boolean eligible = canHandlePillClick();
            for (Map.Entry<View, Float> entry : pillAlphas.entrySet()) {
                View pill = entry.getKey();
                if (!(pill instanceof PillAppearance appearance) || !pill.isAttachedToWindow()) continue;
                Float stockAlpha = entry.getValue();
                if (stockAlpha != null) pill.setAlpha(eligible ? 1.0f : stockAlpha);
                appearance.patch_atvRefreshIcons();
            }
        });
    }

    /**
     * Entry from the stock pill listener for touch, keyboard and accessibility.
     * On the stock path the app handles availability and its selected state.
     */
    public static boolean handlePillClick(
            Object dispatcher, boolean nativeAccess, boolean nativeAvailable, boolean audioSelected
    ) {
        Track track = currentTrack;
        if (track == null || !isCurrentTrack(track)) return false;
        SwitchRequest choosing = choosingVersion.getAndSet(null);
        if (choosing != null && pendingSwitch.compareAndSet(choosing, null)) {
            signalPlaybackChange();
            AudioVideoChoiceDialog.scheduleRecheck();
        }
        DeferredFade waiting = waitingForFade.getAndSet(null);
        if (waiting != null && pendingSwitch.compareAndSet(waiting.request(), null)) {
            lastNativeClickTrack = null;
            signalPlaybackChange();
        }
        SwitchRequest pending = pendingSwitch.get();
        if (pending != null) {
            if (pending.source() == track || AudioVideoSwitchPlayback.protectsTarget(track.id())) return true;
            releaseSwitch(pending);
            signalPlaybackChange();
        }
        VersionPair pair = versionPair;
        if (pair != null && pair.has(track.id()) && pair.at().matches(capturedQueue())) {
            requestVersion(track, dispatcher, pair);
            return true;
        }
        if (tryRestoredPair(track, dispatcher, nativeAccess, nativeAvailable, audioSelected)) return true;
        long clickedAt = SystemClock.uptimeMillis();
        if (lastNativeClickTrack == track && clickedAt - lastNativeClickTime < NATIVE_CLICK_INTERVAL_MS) return true;
        boolean stalePill = track.id().equals(confirmedFallbackId)
                && AUDIO_TYPE.equals(track.type()) != audioSelected;
        boolean headphones = dispatcher instanceof NativeModeReadAccess mode
                ? mode.patch_atvIsAudioMode() : audioSelected;
        if (nativeAccess && !AUDIO_TYPE.equals(track.type()) && headphones && !stalePill) {
            return runOrDeferNative(track, dispatcher, true, true);
        }
        if (nativeAccess && nativeAvailable && !stalePill) {
            return runOrDeferNative(track, dispatcher, headphones, false);
        }

        boolean toVideo = AUDIO_TYPE.equals(track.type());
        // An OMV can already be the current recording with its picture hidden. Switching
        // to Video in that mode requires the stock mode transition, not an ATV lookup.
        if (toVideo != audioSelected && !stalePill) {
            Utils.showToastShort(StringRef.str("morphe_music_audio_video_switch_unavailable"));
            return true;
        }

        SwitchRequest request = new SwitchRequest(operationIds.incrementAndGet(), SmartVideoCache.ticket(),
                track, VideoInformation.getVideoLength(), toVideo, new WeakReference<>(dispatcher));
        if (!pendingSwitch.compareAndSet(null, request)) return true;
        try {
            Utils.runOnBackgroundThread(() -> performSwitch(request));
        } catch (RuntimeException ex) {
            pendingSwitch.compareAndSet(request, null);
            Logger.printException(() -> "Could not schedule audio/video switch", ex);
        }
        return true;
    }

    private static boolean tryRestoredPair(Track track, Object dispatcher, boolean nativeAccess,
                                           boolean nativeAvailable, boolean audioSelected) {
        RestoredQueue restored = restoredQueue.get();
        if (restoringPair.get()) return true;
        QueueAccess access = capturedQueue();
        if (restored == null || access == null) return false;
        var at = QueueOccurrence.capture(access);
        if (at == null || !restored.matches(at) || !at.matches(access)
                || !track.id().equals(access.patch_atvVideoId(at.item()))) return false;
        if (!restoredQueue.compareAndSet(restored, null) || !restoringPair.compareAndSet(false, true)) return true;
        long ticket = SmartVideoCache.ticket();
        long revision = playbackVideoRevision.get();
        var handler = new WeakReference<>(dispatcher);
        try {
            Utils.runOnBackgroundThread(() -> {
                try {
                    var saved = SmartVideoCache.readSession(Utils.getContext(), ticket);
                    var pair = bindRestoredPair(saved, restored, at, track.id(), track.type());
                    Utils.runOnMainThread(() -> {
                        restoringPair.set(false);
                        Object currentDispatcher = handler.get();
                        if (currentDispatcher == null || pendingSwitch.get() != null || !isCurrentTrack(track)
                                || revision != playbackVideoRevision.get() || !at.matches(capturedQueue())) return;
                        if (pair != null && SmartVideoCache.current(ticket)) versionPair = pair;
                        if (!handlePillClick(currentDispatcher, nativeAccess, nativeAvailable, audioSelected)
                                && currentDispatcher instanceof NativeClickAccess click
                                && click.patch_atvCanSwitchNatively()) {
                            click.patch_atvRunNativeSwitch();
                        }
                    });
                } catch (RuntimeException ex) {
                    restoringPair.set(false);
                    Logger.printException(() -> "Could not restore the Audio/Video session pair", ex);
                }
            });
            return true;
        } catch (RuntimeException ex) {
            restoringPair.set(false);
            Logger.printException(() -> "Could not schedule Audio/Video session restoration", ex);
            return false;
        }
    }

    private static boolean requestVersion(Track track, Object dispatcher, VersionPair pair) {
        QueueAccess access = capturedQueue();
        if (access == null || !access.patch_atvLocal() || JamMirror.active()) return false;
        QueueOccurrence occurrence = QueueOccurrence.capture(access);
        if (occurrence == null || !track.id().equals(access.patch_atvVideoId(occurrence.item()))) return false;
        boolean toVideo = pair.headphones().equals(track.id());
        SwitchRequest request = new SwitchRequest(operationIds.incrementAndGet(), SmartVideoCache.ticket(), track,
                VideoInformation.getVideoLength(), toVideo, new WeakReference<>(dispatcher));
        Object[] order = queueOrder(access);
        if (order == null || !occurrence.matches(access)) return false;
        if (!pendingSwitch.compareAndSet(null, request)) return true;
        VersionSelection selection = new VersionSelection(occurrence, order, pair);
        choosingVersion.set(request);
        try {
            Utils.runOnBackgroundThread(() -> performSwitch(request, null, selection.source().item(), selection));
        } catch (RuntimeException ex) {
            releaseSwitch(request);
        }
        return true;
    }

    private static void recheckVersionPair() {
        VersionPair pair = versionPair;
        if (pair == null || movingVersion.get() != null || pair.at().matches(capturedQueue())) return;
        versionPair = null;
        // Queue wrapper recreation can occur during startup. Only retire the saved record
        // when a different selected item is actually published by the same live queue.
        QueueAccess access = capturedQueue();
        if (access == null || access != pair.at().queue()) return;
        var current = QueueOccurrence.capture(access);
        if (current == null || current.item() == pair.at().item()
                || !VideoInformation.getVideoId().equals(access.patch_atvVideoId(current.item()))) return;
        long ticket = SmartVideoCache.ticket();
        long operation = operationIds.get();
        Utils.runOnBackgroundThread(() -> SmartVideoCache.clearSession(Utils.getContext(), ticket,
                () -> versionPair == null && operationIds.get() == operation));
    }

    private static boolean runOrDeferNative(Track track, Object dispatcher, boolean video, boolean pictureOnly) {
        long operation = operationIds.incrementAndGet();
        if (dispatcher instanceof CrossfadePatch.VideoToggleAccess && video) {
            CrossfadePatch.SwitchGate gate = CrossfadePatch.smartSwitchGate();
            if (gate == CrossfadePatch.SwitchGate.CAST) return true;
            if (gate == CrossfadePatch.SwitchGate.WAIT) {
                QueueAccess access = capturedQueue();
                QueueOccurrence occurrence = access == null ? null : QueueOccurrence.capture(access);
                Object[] order = access == null ? null : queueOrder(access);
                if (occurrence == null || order == null || !track.id().equals(access.patch_atvVideoId(occurrence.item()))) {
                    debug(operation, () -> "FADE_SOURCE_UNSTABLE");
                    return true;
                }
                SwitchRequest request = new SwitchRequest(operation, SmartVideoCache.ticket(), track,
                        VideoInformation.getVideoLength(), video, new WeakReference<>(dispatcher));
                if (pendingSwitch.compareAndSet(null, request)) {
                    Condition current = () -> pendingSwitch.get() == request && isCurrentTrack(track)
                            && occurrence.matches(capturedQueue()) && sameQueueOrder(order, access.patch_atvItems());
                    deferForFade(request, current, () -> true, () -> {
                        pendingSwitch.compareAndSet(request, null);
                        Object handler = request.dispatcher().get();
                        if (handler != null) runNative(track, handler, video, pictureOnly, true, operation);
                    }, fadeDeadline());
                }
                return true;
            }
        }
        return runNative(track, dispatcher, video, pictureOnly, false, operation);
    }

    private static boolean runNative(Track track, Object dispatcher, boolean video, boolean pictureOnly,
                                     boolean replay, long operation) {
        NativeClickAccess click = dispatcher instanceof NativeClickAccess access ? access : null;
        if ((replay || pictureOnly) && (click == null || !click.patch_atvCanSwitchNatively())) {
            debug(operation, () -> "NATIVE_ACCESS_UNAVAILABLE");
            return true;
        }
        if (pictureOnly && dispatcher instanceof NativeModeReadAccess mode && !mode.patch_atvIsAudioMode()) {
            debug(operation, () -> "NATIVE_PICTURE_ALREADY_SELECTED");
            return true;
        }
        if (dispatcher instanceof CrossfadePatch.VideoToggleAccess toggle) {
            CrossfadePatch.observeNativeSmartSwitch(toggle, track.id(), video, pictureOnly);
        }
        if (pictureOnly) {
            nativeChoice = new NativeChoice(track.id(), Long.MAX_VALUE);
        } else {
            nativeChoice = video ? new NativeChoice(track.id(), SystemClock.uptimeMillis() + 4_000) : null;
            captureNativeHandoff(track, video, operation);
        }
        lastNativeClickTrack = track;
        lastNativeClickTime = SystemClock.uptimeMillis();
        if ((replay || pictureOnly) && click != null) click.patch_atvRunNativeSwitch();
        return replay || pictureOnly;
    }

    private static void captureNativeHandoff(Track source, boolean video, long operation) {
        QueueAccess access = capturedQueue();
        QueueOccurrence at = access == null ? null : QueueOccurrence.capture(access);
        Object[] order = at == null ? null : queueOrder(at.queue());
        if (at == null || order == null || !source.id().equals(at.queue().patch_atvVideoId(at.item()))) return;
        nativeHandoff = new NativeHandoff(source, at, order, video, operation);
        Utils.runOnMainThreadDelayed(() -> {
            NativeHandoff handoff = nativeHandoff;
            if (handoff != null && handoff.operation() == operation) nativeHandoff = null;
        }, 4_000);
    }

    private static void observeNativeHandoff() {
        NativeHandoff handoff = nativeHandoff;
        if (handoff == null) return;
        if (handoff.operation() != operationIds.get() || capturedQueue() != handoff.at().queue()) {
            nativeHandoff = null;
            return;
        }
        Track target = currentTrack;
        if (target == null || handoff.source().id().equals(target.id()) || !isCurrentTrack(target)
                || handoff.toVideo() == AUDIO_TYPE.equals(target.type())) return;
        QueueAccess access = handoff.at().queue();
        QueueOccurrence at = QueueOccurrence.capture(access);
        if (at == null || at.lane() != handoff.at().lane() || at.index() != handoff.at().index()
                || !target.id().equals(access.patch_atvVideoId(at.item()))
                || !sameWithReplacement(handoff.order(), access.patch_atvItems(), at.index(), at.item())) return;
        String source = handoff.source().id();
        var pair = handoff.toVideo()
                ? new VersionPair(source, target.id(), null, at, !AUDIO_TYPE.equals(handoff.source().type()))
                : new VersionPair(target.id(), source, null, at);
        versionPair = pair;
        nativeHandoff = null;
        long ticket = SmartVideoCache.ticket();
        Utils.runOnBackgroundThread(() -> savePair(pair, ticket));
    }

    private static long fadeDeadline() {
        return SystemClock.uptimeMillis() + CrossfadePatch.smartSwitchWaitBudgetMs();
    }

    private static void deferForFade(SwitchRequest request, Condition current, Condition ready, Runnable resume,
                                     long deadline) {
        debug(request.operation(), () -> "FADE_DEFERRED");
        DeferredFade deferred = new DeferredFade(request, current, ready, resume, deadline);
        if (pendingSwitch.get() != request) return;
        waitingForFade.set(deferred);
        signalPlaybackChange();
        Utils.runOnMainThreadDelayed(EnableAudioVideoSwitchPatch::checkDeferredFade,
                Math.max(0, deadline - SystemClock.uptimeMillis()));
    }

    private static void checkDeferredFade() {
        DeferredFade deferred = waitingForFade.get();
        if (deferred == null) return;
        CrossfadePatch.SwitchGate gate = CrossfadePatch.smartSwitchGate();
        long now = SystemClock.uptimeMillis();
        boolean valid = deferred.current().ok() && now < deferred.deadline() && gate != CrossfadePatch.SwitchGate.CAST;
        if (valid && shouldDeferFade(gate == CrossfadePatch.SwitchGate.WAIT, deferred.ready().ok())) return;
        if (!waitingForFade.compareAndSet(deferred, null)) return;
        if (valid) {
            deferred.resume().run();
        } else {
            debug(deferred.request().operation(), () -> "FADE_CANCELLED");
            releaseSwitch(deferred.request());
        }
    }

    static boolean shouldDeferFade(boolean transfer, boolean playbackReady) {
        return transfer || !playbackReady;
    }

    static void signalPlaybackChange() {
        synchronized (queueChanged) {
            queueChanged.notifyAll();
        }
        AudioVideoSwitchPlayback.onPlaybackChanged();
        if (waitingForFade.get() != null && fadeCheckPosted.compareAndSet(false, true)) {
            Utils.runOnMainThread(() -> {
                fadeCheckPosted.set(false);
                checkDeferredFade();
            });
        }
    }

    static boolean manualSwitchInProgress() {
        NativeChoice nativeSwitch = nativeChoice;
        return pendingSwitch.get() != null || nativeSwitch != null
                && nativeSwitch.expires() != Long.MAX_VALUE && SystemClock.uptimeMillis() < nativeSwitch.expires();
    }

    static boolean protectsManualSource(String id) {
        SwitchRequest request = pendingSwitch.get();
        return request != null && request.source().id().equals(id);
    }

    static boolean protectsNativeChoice(String id) {
        NativeChoice choice = nativeChoice;
        if (choice == null || SystemClock.uptimeMillis() >= choice.expires()) return false;
        Track track = currentTrack;
        return choice.source().equals(id) || track != null && id.equals(track.id()) && !AUDIO_TYPE.equals(track.type());
    }

    private static boolean isCurrentTrack(Track track) {
        return Settings.ENABLE_AUDIO_VIDEO_SWITCH.get() && currentTrack == track
                && track.id().equals(VideoInformation.getVideoId());
    }

    enum SourceFailure {
        SOURCE_ITEM_NULL, SOURCE_OCCURRENCE_MISMATCH, SOURCE_VIDEO_ID_MISMATCH, SOURCE_OFFLINE_BLOCKED
    }

    record SourceProbe(@Nullable Object item, @Nullable Object lane, int index, int size,
                       boolean stable, boolean occurrenceMatches, boolean videoIdMatches, boolean duplicate,
                       @Nullable Boolean savedCopy, PlaybackSource playbackSource) {
        @Nullable SourceFailure failure() {
            if (item == null) return SourceFailure.SOURCE_ITEM_NULL;
            if (!occurrenceMatches || duplicate) return SourceFailure.SOURCE_OCCURRENCE_MISMATCH;
            if (!videoIdMatches) return SourceFailure.SOURCE_VIDEO_ID_MISMATCH;
            if (!stable) return SourceFailure.SOURCE_OCCURRENCE_MISMATCH;
            if (playbackSource == PlaybackSource.OFFLINE
                    || playbackSource == PlaybackSource.UNKNOWN && Boolean.TRUE.equals(savedCopy)) {
                return SourceFailure.SOURCE_OFFLINE_BLOCKED;
            }
            return null;
        }

        SourceProbe withPlaybackSource(PlaybackSource source, @Nullable Boolean saved) {
            return new SourceProbe(item, lane, index, size, stable, occurrenceMatches, videoIdMatches, duplicate, saved, source);
        }
    }

    private static SourceProbe probeSource(QueueAccess access, String id, @Nullable Object expectedItem,
                                           Condition selectionCurrent, boolean recovering) {
        Object lane = access.patch_atvPrimaryLane();
        int index = access.patch_atvCurrentIndex();
        Object[] items = access.patch_atvItems();
        int size = items == null ? -1 : items.length;
        Object item = index >= 0 && index < size ? items[index] : null;
        boolean matches = (expectedItem == null || expectedItem == item) && selectionCurrent.ok();
        boolean idMatches = item != null && id.equals(access.patch_atvVideoId(item));
        boolean duplicate = false;
        if (recovering && idMatches) {
            // The index must point to the source. Other slots are inspected only to reject
            // an ambiguous recovery after a same-ID selection could have occurred.
            for (int slot = 0; slot < size; slot++) {
                if (slot != index && items[slot] != null && id.equals(access.patch_atvVideoId(items[slot]))) {
                    duplicate = true;
                    break;
                }
            }
        }
        boolean stable = index == access.patch_atvCurrentIndex() && lane == access.patch_atvPrimaryLane();
        return new SourceProbe(item, lane, index, size, stable, matches, idMatches, duplicate, null, PlaybackSource.UNKNOWN);
    }

    static SourceProbe resolveSource(QueueAccess access, String id, @Nullable Object expectedItem,
                                      Condition current, Condition selectionCurrent, BooleanSupplier hasSavedCopy,
                                      long operation, long timeoutMs) {
        SourceProbe initial = probeSource(access, id, expectedItem, selectionCurrent, false);
        SourceProbe resolved = initial;
        SourceFailure failure = initial.failure();
        if (failure != null) {
            logSourceProbe(operation, initial, "initial", current.ok());
            if (expectedItem == null && initial.lane() != null && initial.occurrenceMatches()
                    && (!initial.stable() || failure == SourceFailure.SOURCE_ITEM_NULL
                        || failure == SourceFailure.SOURCE_VIDEO_ID_MISMATCH)) {
                SourceProbe[] latest = {initial};
                // Reuse the existing current-track alignment budget and queue/playback notifications.
                boolean notified = await(() -> {
                    if (!current.ok() || access.patch_atvPrimaryLane() != initial.lane()) return true;
                    SourceProbe probe = probeSource(access, id, null, selectionCurrent, true);
                    if (probe.lane() != initial.lane()) return true;
                    latest[0] = probe;
                    return probe.failure() == null || !probe.occurrenceMatches() || probe.duplicate();
                }, timeoutMs);
                resolved = latest[0];
                if (resolved.lane() != access.patch_atvPrimaryLane() || !current.ok()) {
                    resolved = initial;
                }
                logSourceProbe(operation, resolved, notified ? "recheck" : "timeout", current.ok());
            }
        }
        if (resolved.failure() == null && current.ok()) {
            PlaybackSource source = playbackSource(new QueueOccurrence(access, resolved.lane(), resolved.item(), resolved.index()), id);
            Boolean saved = source == PlaybackSource.UNKNOWN ? hasSavedCopy.getAsBoolean() : null;
            resolved = resolved.withPlaybackSource(source, saved);
            logSourceProbe(operation, resolved, "playback-source", current.ok());
        }
        return resolved;
    }

    private static void logSourceProbe(long operation, SourceProbe probe, String phase, boolean playbackCurrent) {
        debug(operation, () -> (probe.failure() == null ? "SOURCE_ALIGNED" : probe.failure())
                + " phase=" + phase + " index=" + probe.index() + " size=" + probe.size()
                + " playbackCurrent=" + playbackCurrent + " queueStable=" + probe.stable()
                + " lanePresent=" + (probe.lane() != null) + " itemNull=" + (probe.item() == null)
                + " occurrenceMatches=" + probe.occurrenceMatches() + " videoIdMatches=" + probe.videoIdMatches()
                + " duplicate=" + probe.duplicate() + " savedCopy=" + probe.savedCopy()
                + " playbackSource=" + probe.playbackSource()
                + " crossfadeEnabled=" + (Settings.CROSSFADE_ENABLED.isAvailable() && Settings.CROSSFADE_ENABLED.get()));
    }

    private static void performSwitch(SwitchRequest request) {
        performSwitch(request, null, null, null);
    }

    private static void performSwitch(SwitchRequest request, @Nullable String query, @Nullable Object expectedItem,
                                      @Nullable VersionSelection selection) {
        Track source = request.source();
        boolean handedToPicker = false;
        try {
            QueueAccess access = capturedQueue();
            long playbackRevision = playbackVideoRevision.get();
            Condition requestCurrent = () -> pendingSwitch.get() == request && isCurrentTrack(source)
                    && playbackVideoRevision.get() == playbackRevision
                    && access == capturedQueue() && access != null && access.patch_atvLocal() && !JamMirror.active();
            if (access == null || !requestCurrent.ok()) return;
            Condition selectionCurrent = () -> selection == null || selection.source().matches(access)
                    && (movingVersion.get() == request || selection.current(access));
            SourceProbe resolved = resolveSource(access, source.id(), expectedItem, requestCurrent, selectionCurrent,
                    () -> OfflineVideoExporter.isExportable(source.id()), request.operation(),
                    AutoSongVersionPatch.WAIT_FOR_CURRENT_TRACK_MILLISECONDS);
            if (resolved.failure() != null || !requestCurrent.ok() || !selectionCurrent.ok()) {
                if (requestCurrent.ok() && !(Settings.CROSSFADE_ENABLED.isAvailable()
                        && CrossfadePatch.isTransferInProgress())) {
                    showSwitchMessage(source, "morphe_music_audio_video_switch_unavailable");
                }
                return;
            }

            Object sourceItem = resolved.item();
            QueueOccurrence sourceAt = new QueueOccurrence(access, resolved.lane(), sourceItem, resolved.index());
            Condition sameItem = () -> requestCurrent.ok() && selectionCurrent.ok()
                    && access.patch_atvPrimaryLane() == resolved.lane()
                    && itemAt(access, access.patch_atvCurrentIndex()) == sourceItem
                    && stillPlayableSource(sourceAt, source.id(), resolved.playbackSource());
            if (!sameItem.ok()) return;
            long operation = request.operation();
            long cacheTicket = request.cacheTicket();
            Context context = Utils.getContext();
            AudioVideoSearch.Direction direction = request.toVideo()
                    ? AudioVideoSearch.Direction.VIDEO : AudioVideoSearch.Direction.AUDIO;
            if (selection != null && selection.pair() != null) {
                handedToPicker = completeSwitch(request, access, sourceItem, sameItem, context,
                        new AudioVideoSearch.Result(AudioVideoSearch.Status.FOUND,
                                selection.pair().target(request.toVideo())), false, selection);
                return;
            }
            List<SmartVideoCache.Mapping> cached = selection != null ? List.of()
                    : SmartVideoCache.lookup(context, cacheTicket, source.id(), direction, operation);
            boolean persistedPair = !cached.isEmpty();
            AudioVideoSearch search = new AudioVideoSearch(new AudioVideoSearchClient(sameItem, operation), sameItem, operation);
            SmartVideoCache.Mapping validatedCache = query != null || selection != null ? null
                    : search.revalidateCache(direction, cached, pair -> {
                        if (persistedPair) SmartVideoCache.invalidate(context, cacheTicket, pair, operation);
                    });
            boolean cacheHit = validatedCache != null && SmartVideoCache.current(cacheTicket);
            AudioVideoSearch.Result result;
            if (cacheHit) {
                result = new AudioVideoSearch.Result(AudioVideoSearch.Status.FOUND,
                        validatedCache.target(direction), validatedCache);
            } else {
                AudioVideoSearch.Recording local = readSourceMetadata(access, sourceItem, source.id(), source.type(),
                        request.durationMs(), operation, sameItem);
                String known = SmartVideoCache.current(cacheTicket) ? switchedVersions.get(source.id()) : null;
                result = search.discover(source.id(), source.type(), request.durationMs(), direction, known, local, query);
            }
            debug(operation, () -> "search result=" + result.status() + " target=" + result.videoId());
            if (!sameItem.ok()) {
                debug(operation, () -> "queue skipped: operation changed");
                return;
            }
            if (!cacheHit && (!search.choices().isEmpty() || query != null
                    || result.status() == AudioVideoSearch.Status.NO_MATCH)) {
                Utils.runOnMainThread(() -> AudioVideoChoiceDialog.show(search.choices(), query, sameItem,
                        candidate -> Utils.runOnBackgroundThread(() -> {
                            boolean deferred = false;
                            try {
                                AudioVideoSearch.Result selected = search.confirmChoice(candidate, direction,
                                        new AudioVideoSearchClient(sameItem, request.operation()));
                                deferred = completeSwitch(request, access, sourceItem, sameItem, context, selected, false, selection);
                            } catch (Exception ex) {
                                Logger.printException(() -> "Manual audio/video selection failed", ex);
                            } finally {
                                if (!deferred) releaseSwitch(request);
                            }
                        }),
                        keywords -> Utils.runOnBackgroundThread(() -> performSwitch(request, keywords, sourceItem, selection)),
                        () -> releaseSwitch(request)));
                handedToPicker = true;
                return;
            }
            handedToPicker = completeSwitch(request, access, sourceItem, sameItem, context, result,
                    cacheHit && persistedPair, selection);
        } catch (Exception ex) {
            debug(request.operation(), () -> "switch failed exception=" + ex.getClass().getSimpleName());
            showSwitchMessage(source, "morphe_music_audio_video_switch_unavailable");
        } finally {
            if (!handedToPicker) releaseSwitch(request);
        }
    }

    private static void releaseSwitch(SwitchRequest request) {
        choosingVersion.compareAndSet(request, null);
        pendingSwitch.compareAndSet(request, null);
    }

    private static boolean completeSwitch(SwitchRequest request, QueueAccess access, Object sourceItem,
                                       Condition current, Context context, AudioVideoSearch.Result result,
                                       boolean cacheHit, @Nullable VersionSelection selection) {
        return completeSwitch(request, access, sourceItem, current, context, result, cacheHit, selection, 0);
    }

    private static boolean completeSwitch(SwitchRequest request, QueueAccess access, Object sourceItem,
                                       Condition current, Context context, AudioVideoSearch.Result result,
                                       boolean cacheHit, @Nullable VersionSelection selection, long deadline) {
        Track source = request.source();
        long operation = request.operation();
        String target = result.videoId();
        if (target == null) {
            String message = switch (result.status()) {
                case NETWORK_ERROR -> "morphe_music_audio_video_switch_network_error";
                case HTTP_ERROR, CLIENT_ERROR, RESPONSE_TOO_LARGE, INVALID_JSON, SCHEMA_ERROR -> "morphe_music_audio_video_switch_api_error";
                case PARTIAL_NO_MATCH -> "morphe_music_audio_video_switch_partial_no_match";
                case TIMEOUT, BUDGET_EXHAUSTED -> "morphe_music_audio_video_switch_timeout";
                case METADATA_MISSING -> "morphe_music_audio_video_switch_metadata_missing";
                case AUTH_REQUIRED -> "morphe_music_audio_video_switch_verification_sign_in";
                case UNPLAYABLE -> "morphe_music_audio_video_switch_unavailable";
                case CANCELLED -> null;
                default -> request.toVideo() ? "morphe_music_audio_video_switch_no_video"
                        : "morphe_music_audio_video_switch_no_audio";
            };
            if (message != null) showSwitchMessage(source, message);
            return false;
        }
        if (context == null || !current.ok()) return false;
        Long offset = result.evidence() == null ? null : result.evidence().offsetMs();
        if (offset != null && !request.toVideo()) offset = offset == Long.MIN_VALUE ? null : -offset;
        if (selection != null && selection.pair() != null) offset = selection.pair().offset(request.toVideo());
        AtomicBoolean preparedVideo = new AtomicBoolean();
        AtomicBoolean fadeBusy = new AtomicBoolean();
        boolean fadeEligible = Settings.CROSSFADE_ENABLED.isAvailable();
        if (fadeEligible && CrossfadePatch.smartSwitchGate() == CrossfadePatch.SwitchGate.WAIT) {
            return deferQueueSwitch(request, access, sourceItem, current, context, result, cacheHit, selection, deadline);
        }
        if (!current.ok() || selection != null && !choosingVersion.compareAndSet(request, null)) return false;
        movingVersion.set(request);
        Long switchOffset = offset;
        boolean scheduled = false;
        try {
            scheduled = AutoSongVersionPatch.switchManually(context, access, source.id(), target, sourceItem,
                    current, new ManualPlayback(request.toVideo(), offset, operation, request.dispatcher(),
                            preparedVideo, fadeBusy, selection == null ? null : selection.order(),
                            confirmed -> finishManualSwitch(request, access, context, result, cacheHit, selection,
                                    switchOffset, preparedVideo.get(), confirmed)));
            if (scheduled) return true;
        } finally {
            if (!scheduled) {
                movingVersion.compareAndSet(request, null);
                recheckVersionPair();
            }
        }
        if (fadeBusy.get()) {
            if (selection != null && pendingSwitch.get() == request) choosingVersion.set(request);
            return deferQueueSwitch(request, access, sourceItem, current, context, result, cacheHit, selection, deadline);
        }
        if (current.ok()) showSwitchMessage(source, "morphe_music_audio_video_switch_unavailable");
        return false;
    }

    private static void finishManualSwitch(SwitchRequest request, QueueAccess access, Context context,
                                           AudioVideoSearch.Result result, boolean cacheHit,
                                           @Nullable VersionSelection selection, @Nullable Long offset,
                                           boolean preparedVideo, @Nullable QueueOccurrence occurrence) {
        try {
            applyManualSwitch(request, access, context, result, cacheHit, selection, offset, preparedVideo, occurrence);
        } finally {
            movingVersion.compareAndSet(request, null);
            recheckVersionPair();
            releaseSwitch(request);
        }
    }

    private static void applyManualSwitch(SwitchRequest request, QueueAccess access, Context context,
                                          AudioVideoSearch.Result result, boolean cacheHit,
                                          @Nullable VersionSelection selection, @Nullable Long offset,
                                          boolean preparedVideo, @Nullable QueueOccurrence occurrence) {
        Track source = request.source();
        String target = result.videoId();
        long operation = request.operation();
        long cacheTicket = request.cacheTicket();
        boolean switched = occurrence != null && occurrence.matches(capturedQueue())
                && operationIds.get() == operation && target.equals(VideoInformation.getVideoId());
        debug(operation, () -> "queue " + source.id() + " -> " + target + " confirmed=" + switched);
        if (!switched) {
            if (pendingSwitch.get() == request) showSwitchMessage(source, "morphe_music_audio_video_switch_unavailable");
            return;
        }
        VersionPair previousPair = selection == null ? null : selection.pair();
        VersionPair savedPair;
        if (previousPair != null) {
            savedPair = new VersionPair(previousPair.headphones(), previousPair.picture(),
                    previousPair.offsetToPicture(), occurrence, previousPair.videoPair());
        } else if (request.toVideo()) {
            savedPair = new VersionPair(source.id(), target, offset, occurrence, selection != null);
        } else {
            savedPair = new VersionPair(target, source.id(), offset == null ? null : -offset, occurrence);
        }
        versionPair = savedPair;
        if (selection == null) confirmedFallbackId = target;
        Utils.runOnMainThread(() -> {
            if (operationIds.get() != operation || !Settings.ENABLE_AUDIO_VIDEO_SWITCH.get()
                    || capturedQueue() != access || !target.equals(VideoInformation.getVideoId())) return;
            Object dispatcher = request.dispatcher().get();
            if (selection != null) {
                if (dispatcher instanceof NativeModeAccess mode) mode.patch_atvPublishMode(request.toVideo());
                if (!request.toVideo() && Settings.CROSSFADE_ENABLED.isAvailable()) {
                    CrossfadePatch.onSmartHeadphones(target);
                }
            } else if (preparedVideo && dispatcher instanceof CrossfadePatch.VideoToggleAccess toggle) {
                try {
                    toggle.patch_restoreVideoMode();
                } catch (RuntimeException ex) {
                    debug(operation, () -> "Failed to publish prepared video mode: " + ex.getClass().getSimpleName());
                }
            } else {
                publishNativeMode(dispatcher, request.toVideo());
            }
        });
        if (selection != null) {
            savePair(savedPair, cacheTicket);
            return;
        }
        rememberSwitch(cacheTicket, source.id(), target);
        if (result.evidence() != null) {
            if (cacheHit) SmartVideoCache.touch(context, cacheTicket, result.evidence(), operation);
            else SmartVideoCache.saveConfirmed(context, cacheTicket, result.evidence(), switched, operation);
        }
        savePair(savedPair, cacheTicket);
    }

    private static boolean deferQueueSwitch(SwitchRequest request, QueueAccess access, Object item,
                                         Condition current, Context context, AudioVideoSearch.Result result,
                                         boolean cacheHit, @Nullable VersionSelection selection, long previousDeadline) {
        long deadline = previousDeadline == 0 ? fadeDeadline() : previousDeadline;
        Object[] order = queueOrder(access);
        if (order == null || SystemClock.uptimeMillis() >= deadline || !current.ok()) return false;
        deferForFade(request, () -> current.ok() && sameQueueOrder(order, access.patch_atvItems()),
                () -> AudioVideoSwitchPlayback.readyForSource(request.source().id()),
                () -> {
                    try {
                        Utils.runOnBackgroundThread(() -> {
                            boolean deferred = false;
                            try {
                                deferred = completeSwitch(request, access, item, current, context, result, cacheHit, selection, deadline);
                            } finally {
                                if (!deferred) releaseSwitch(request);
                            }
                        });
                    } catch (RuntimeException ex) {
                        releaseSwitch(request);
                    }
                }, deadline);
        return true;
    }

    static void publishNativeMode(@Nullable Object dispatcher, boolean video) {
        if (!(dispatcher instanceof NativeModeAccess mode)) return;
        try {
            if (!(dispatcher instanceof CrossfadePatch.VideoToggleAccess current)
                    || current.patch_isAudioMode() == video) mode.patch_atvPublishMode(video);
        } catch (RuntimeException ex) {
            Logger.printDebug(() -> "SmartAVSwitch native mode publication failed: " + ex.getClass().getSimpleName());
        }
    }

    @Nullable
    private static AudioVideoSearch.Recording readSourceMetadata(QueueAccess access, Object sourceItem,
                                                                 String id, String type, long duration,
                                                                 long operation, Condition current) {
        if (!(sourceItem instanceof TrackMetadata item)) return null;
        AudioVideoSearch.Recording[] result = new AudioVideoSearch.Recording[1];
        try {
            runOnQueueExecutor(access.patch_atvExecutor(), 300, () -> {
                if (!current.ok() || itemAt(access, access.patch_atvCurrentIndex()) != sourceItem
                        || !id.equals(access.patch_atvVideoId(sourceItem))) return;
                String title = item.patch_atvTitle();
                String artist = item.patch_atvArtist();
                if (current.ok() && itemAt(access, access.patch_atvCurrentIndex()) == sourceItem
                        && id.equals(access.patch_atvVideoId(sourceItem))) {
                    List<AudioVideoSearch.Artist> credits = artist == null || artist.trim().isEmpty()
                            ? List.of() : List.of(new AudioVideoSearch.Artist(artist, ""));
                    result[0] = new AudioVideoSearch.Recording(id, title == null ? "" : title, credits,
                            "", "", "", "", false, type, duration, true);
                }
            });
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (Exception ex) {
            debug(operation, () -> "native queue metadata exception=" + ex.getClass().getSimpleName());
        }
        return result[0];
    }

    /** Receives original native player request headers before other request hooks mutate them. */
    public static void capturePlayerSession(String url, Map<String, String> headers) {
        AudioVideoSearchClient.capturePlayerSession(url, headers);
    }

    static void debug(long operation, Logger.LogMessage message) {
        Logger.printDebug(() -> "SmartAVSwitch op=" + operation + " " + message.buildMessageString());
    }

    private static void showSwitchMessage(Track source, String message) {
        Utils.runOnMainThread(() -> {
            if (isCurrentTrack(source)) Utils.showToastShort(StringRef.str(message));
        });
    }

    @Nullable
    static QueueAccess capturedQueue() {
        return queue.get();
    }

    static void notifyQueueChanged() {
        ActivePlayback active = activePlayback;
        QueueAccess access = capturedQueue();
        if (active != null && (access == null || access != active.queue().get()
                || access.patch_atvPrimaryLane() != active.lane().get()
                || itemAt(access, access.patch_atvCurrentIndex()) != active.item().get())) activePlayback = null;
        observeNativeHandoff();
        recheckVersionPair();
        signalPlaybackChange();
        AudioVideoChoiceDialog.scheduleRecheck();
    }

    static void rememberSwitch(long cacheTicket, String firstId, String secondId) {
        SmartVideoCache.remember(cacheTicket, () -> {
            switchedVersions.put(firstId, secondId);
            switchedVersions.put(secondId, firstId);
        });
    }

    static void clearRamMappings() {
        restoredQueue.set(null);
        switchedVersions.clear();
    }

    record ManualPlayback(boolean toVideo, @Nullable Long offset, long operation,
                          WeakReference<Object> dispatcher, AtomicBoolean preparedVideo, AtomicBoolean fadeBusy,
                          @Nullable Object[] versionOrder, Consumer<QueueOccurrence> complete) {
        boolean version() {
            return versionOrder != null;
        }
    }

    static boolean switchInQueue(
            Context context,
            @Nullable QueueAccess access,
            String currentId,
            String targetId,
            @Nullable Object expectedSource,
            Condition stillCurrent,
            @Nullable ManualPlayback manual
    ) {
        if (access == null) return false;
        CrossfadePatch.SmartSwitch[] crossfade = new CrossfadePatch.SmartSwitch[1];
        boolean loadScheduled = false;
        Executor executor = access.patch_atvExecutor();
        Object[] inserted = new Object[1];
        int[] insertionSlot = {-1};
        boolean[] dispatched = {false};
        try {
            if (!access.patch_atvLocal() || !stillCurrent.ok()) {
                Logger.printDebug(() -> "audio/video switch: queue is not local");
                return false;
            }
            if (executor == null) return false;
            Object sourceLane = manual != null ? access.patch_atvPrimaryLane() : null;
            boolean coordinateCrossfade = manual != null && Settings.CROSSFADE_ENABLED.isAvailable();
            if (coordinateCrossfade) {
                CrossfadePatch.SwitchGate gate = CrossfadePatch.smartSwitchGate();
                if (gate != CrossfadePatch.SwitchGate.READY) {
                    manual.fadeBusy().set(gate == CrossfadePatch.SwitchGate.WAIT);
                    return false;
                }
                crossfade[0] = CrossfadePatch.startSmartSwitch(currentId, targetId, CrossfadePatch.smartSwitchWaitBudgetMs());
            }

            byte[] command = QueueCommand.encode(targetId, true);
            int[] queuedIndex = {-1};
            Object[] sourceItem = new Object[1];
            Object[][] original = new Object[1][];
            runOnQueueExecutor(executor, () -> {
                if (!stillCurrent.ok()) return;
                Object[] items = access.patch_atvItems();
                int index = access.patch_atvCurrentIndex();
                if (items == null || index < 0 || index >= items.length) return;
                if ((expectedSource != null && items[index] != expectedSource)
                        || !currentId.equals(access.patch_atvVideoId(items[index]))) {
                    Logger.printDebug(
                            () -> "audio/video switch: current queue item is not " + currentId);
                    return;
                }
                if (expectedSource != null && index + 1 < items.length
                        && targetId.equals(access.patch_atvVideoId(items[index + 1]))) {
                    // The target was already present. Advancing and removing the source would
                    // change the queue with no newly inserted item to replace it.
                    return;
                }
                if (manual != null) {
                    if (manual.version() && (access.patch_atvPrimaryLane() != sourceLane
                            || !sameQueueOrder(manual.versionOrder(), items))) return;
                    for (Object item : items) {
                        if (item != null && targetId.equals(access.patch_atvVideoId(item))) return;
                    }
                    original[0] = items.clone();
                }
                if (coordinateCrossfade && CrossfadePatch.isTransferInProgress()) {
                    manual.fadeBusy().set(true);
                    return;
                }
                if (manual != null && manual.version()) {
                    Object handler = manual.dispatcher().get();
                    if (handler instanceof NativeSilentModeAccess mode) {
                        mode.patch_atvSetModeSilently(manual.toVideo());
                        manual.preparedVideo().set(true);
                    } else if (handler == null || !AUDIO_TYPE.equals(currentTrack == null ? "" : currentTrack.type())
                            && manual.toVideo()) {
                        return;
                    }
                } else if (coordinateCrossfade && manual.toVideo() && Settings.CROSSFADE_ENABLED.get()
                        && manual.dispatcher().get() instanceof CrossfadePatch.VideoToggleAccess toggle) {
                    manual.preparedVideo().set(CrossfadePatch.prepareSmartVideoLoad(toggle));
                }
                access.patch_atvEnqueue(command);
                sourceItem[0] = items[index];
                queuedIndex[0] = index;
            });
            final int index = queuedIndex[0];
            if (index < 0) return false;

            if (!await(() -> !stillCurrent.ok()
                            || access.patch_atvCurrentIndex() != index
                            || targetId.equals(videoAt(access, index + 1)), 2_000)) {
                Logger.printDebug(() -> "audio/video switch: counterpart was not queued next");
                return false;
            }

            AudioVideoSwitchPlayback.Transition[] transition = new AudioVideoSwitchPlayback.Transition[1];
            long[] sourceRevision = new long[1];
            runOnQueueExecutor(executor, () -> {
                Object next = itemAt(access, index + 1);
                if (next == null || !targetId.equals(access.patch_atvVideoId(next))) return;
                // Establish ownership before checking selection, so a cancelled operation can undo its insertion.
                if (manual != null) {
                    if (capturedQueue() != access || !onlyInserted(original[0], access.patch_atvItems(), index + 1, next)) return;
                    inserted[0] = next;
                    insertionSlot[0] = index + 1;
                }
                if (access.patch_atvCurrentIndex() != index || itemAt(access, index) != sourceItem[0]
                        || !stillCurrent.ok()) return;
                inserted[0] = next;
                if (manual != null) {
                    transition[0] = AudioVideoSwitchPlayback.capture(currentId, targetId, manual.offset(), manual.operation());
                    if (transition[0] == null) {
                        manual.fadeBusy().set(coordinateCrossfade && stillCurrent.ok());
                        return;
                    }
                    if (!stillCurrent.ok()) return;
                    if (coordinateCrossfade) {
                        crossfade[0] = CrossfadePatch.startSmartSwitch(currentId, targetId, CrossfadePatch.smartSwitchReadyBudgetMs());
                    }
                    sourceRevision[0] = playbackVideoRevision.get();
                    dispatched[0] = true; // A failed Binder call may have been delivered.
                    transition[0].dispatch();
                } else {
                    dispatched[0] = dispatchMediaKeyEvent(context);
                }
            });
            if (!dispatched[0]) return false;
            if (manual != null) {
                Object next = inserted[0];
                Object source = sourceItem[0];
                Object[] order = original[0];
                Condition contextCurrent = () -> operationIds.get() == manual.operation()
                        && playbackVideoRevision.get() - sourceRevision[0] <= 1
                        && Settings.ENABLE_AUDIO_VIDEO_SWITCH.get() && capturedQueue() == access
                        && access.patch_atvLocal() && !JamMirror.active()
                        && access.patch_atvPrimaryLane() == sourceLane;
                Condition selected = () -> access.patch_atvCurrentIndex() == index + 1 && itemAt(access, index + 1) == next;
                AtomicBoolean sawTarget = new AtomicBoolean();
                Condition validLoad = () -> {
                    if (!contextCurrent.ok()) return false;
                    String playing = VideoInformation.getVideoId();
                    if (!currentId.equals(playing) && !targetId.equals(playing)) return false;
                    if (selected.ok()) {
                        sawTarget.set(true);
                        return true;
                    }
                    return !sawTarget.get() && access.patch_atvCurrentIndex() == index && itemAt(access, index) == source;
                };
                AudioVideoSwitchPlayback.Transition load = transition[0];
                CrossfadePatch.SmartSwitch hold = crossfade[0];
                load.awaitReady(validLoad, selected, ready -> {
                    if (hold != null && ready && manual.toVideo()) CrossfadePatch.finishSmartSwitch(hold, true);
                    Utils.runOnBackgroundThread(() ->
                            finishManualQueue(access, executor, index, source, currentId, next, targetId, order,
                                    contextCurrent, load, manual, hold, ready));
                }, CrossfadePatch.smartSwitchReadyBudgetMs());
                loadScheduled = true;
                return true;
            }
            if (!await(() -> access.patch_atvCurrentIndex() == index + 1 && itemAt(access, index + 1) == inserted[0],
                    3_000)) {
                Logger.printDebug(() -> "audio/video switch: playback did not advance to " + targetId);
                return false;
            }
            return finishSwitch(access, executor, index, sourceItem[0], targetId, false, inserted[0]);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception ex) {
            Logger.printException(() -> "switchInQueue failure", ex);
            return false;
        } finally {
            if (!loadScheduled && manual != null && (!dispatched[0] || manual.version()) && manual.preparedVideo().get()
                    && executor != null) {
                try {
                    runOnQueueExecutor(executor, 500, () -> {
                        if (capturedQueue() != access || !currentId.equals(VideoInformation.getVideoId())
                                || expectedSource != itemAt(access, access.patch_atvCurrentIndex())) return;
                        Object handler = manual.dispatcher().get();
                        if (manual.version() && handler instanceof NativeSilentModeAccess mode) {
                            mode.patch_atvSetModeSilently(!manual.toVideo());
                        } else if (stillCurrent.ok() && handler instanceof CrossfadePatch.VideoToggleAccess toggle) {
                            toggle.patch_forceAudioModeSilent();
                        }
                    });
                } catch (Exception ex) {
                    debug(manual.operation(), () -> "Could not restore the original load mode");
                }
            }
            if (crossfade[0] != null && !loadScheduled) CrossfadePatch.finishSmartSwitch(crossfade[0], false);
            if (manual != null && !dispatched[0] && executor != null && inserted[0] != null) {
                try {
                    runOnQueueExecutor(executor, 500, () -> {
                        if (capturedQueue() != access || !access.patch_atvLocal() || JamMirror.active()) return;
                        int selected = access.patch_atvCurrentIndex();
                        if (selected >= 0 && itemAt(access, selected) != inserted[0]
                                && itemAt(access, insertionSlot[0]) == inserted[0]) access.patch_atvRemove(inserted[0]);
                    });
                } catch (Exception ex) {
                    debug(manual.operation(), () -> "queue pre-dispatch cleanup deferred: " + ex.getClass().getSimpleName());
                }
            }
        }
    }

    private static void finishManualQueue(QueueAccess access, Executor executor, int index, Object source,
                                          String currentId, Object next, String targetId, Object[] original,
                                          Condition contextCurrent, AudioVideoSwitchPlayback.Transition load,
                                          ManualPlayback manual, @Nullable CrossfadePatch.SmartSwitch hold, boolean ready) {
        QueueOccurrence confirmed = null;
        try {
            if (ready && contextCurrent.ok() && access.patch_atvCurrentIndex() == index + 1
                    && onlyInserted(original, access.patch_atvItems(), index + 1, next)
                    && AutoSongVersionPatch.finishManualQueue(currentId, targetId, manual,
                        () -> finishSwitch(access, executor, index, source, targetId, true, next,
                                () -> contextCurrent.ok() && onlyInserted(original, access.patch_atvItems(), index + 1, next)))) {
                QueueOccurrence at = QueueOccurrence.capture(access);
                if (at != null && at.item() == next && at.index() == index && at.matches(capturedQueue())
                        && sameWithReplacement(original, access.patch_atvItems(), index, next)) {
                    confirmed = at;
                    load.synchronize(() -> contextCurrent.ok() && at.matches(capturedQueue()));
                }
            }
            if (confirmed == null && capturedQueue() == access) {
                runOnQueueExecutor(executor, 500, () -> {
                    if (!access.patch_atvLocal() || JamMirror.active() || access.patch_atvCurrentIndex() != index
                            || itemAt(access, index) != source || !currentId.equals(VideoInformation.getVideoId())
                            || !onlyInserted(original, access.patch_atvItems(), index + 1, next)) return;
                    access.patch_atvRemove(next);
                    if (operationIds.get() != manual.operation() || !manual.preparedVideo().get()) return;
                    Object handler = manual.dispatcher().get();
                    if (manual.version() && handler instanceof NativeSilentModeAccess mode) {
                        mode.patch_atvSetModeSilently(!manual.toVideo());
                    } else if (handler instanceof CrossfadePatch.VideoToggleAccess toggle) {
                        toggle.patch_forceAudioModeSilent();
                    }
                });
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (Exception ex) {
            debug(manual.operation(), () -> "queue completion failed: " + ex.getClass().getSimpleName());
        } finally {
            if (hold != null) CrossfadePatch.finishSmartSwitch(hold, false);
            AutoSongVersionPatch.releaseManualTarget(manual.operation());
            manual.complete().accept(confirmed);
        }
    }

    @Nullable
    private static Object[] queueOrder(QueueAccess access) {
        Object[] items = access.patch_atvItems();
        return items == null ? null : items.clone();
    }

    static boolean sameQueueOrder(@Nullable Object[] before, @Nullable Object[] after) {
        if (before == null || after == null || before.length != after.length) return false;
        for (int i = 0; i < before.length; i++) {
            if (before[i] != after[i]) return false;
        }
        return true;
    }

    static boolean sameWithReplacement(Object[] before, @Nullable Object[] after, int index, Object replacement) {
        if (after == null || before.length != after.length || index < 0 || index >= before.length) return false;
        for (int i = 0; i < before.length; i++) {
            if (after[i] != (i == index ? replacement : before[i])) return false;
        }
        return true;
    }

    static boolean onlyInserted(Object[] before, Object[] after, int position, Object inserted) {
        if (before == null || after == null || position < 0 || position > before.length
                || after.length != before.length + 1 || after[position] != inserted) return false;
        for (int i = 0; i < before.length; i++) {
            if (before[i] != after[i < position ? i : i + 1]) return false;
        }
        return true;
    }

    static boolean finishSwitch(QueueAccess access, Executor executor, int index, Object source,
                                String targetId, boolean verifyPlayer) throws Exception {
        return finishSwitch(access, executor, index, source, targetId, verifyPlayer, null);
    }

    private static boolean finishSwitch(QueueAccess access, Executor executor, int index, Object source,
                                        String targetId, boolean verifyPlayer, @Nullable Object expectedTarget) throws Exception {
        return finishSwitch(access, executor, index, source, targetId, verifyPlayer, expectedTarget, () -> true);
    }

    private static boolean finishSwitch(QueueAccess access, Executor executor, int index, Object source,
                                        String targetId, boolean verifyPlayer, @Nullable Object expectedTarget,
                                        Condition canRemove) throws Exception {
        Object[] target = new Object[1];
        runOnQueueExecutor(executor, () -> {
            if (capturedQueue() != access || !access.patch_atvLocal()
                    || access.patch_atvCurrentIndex() != index + 1
                    || itemAt(access, index) != source
                    || verifyPlayer && (JamMirror.active() || !targetId.equals(VideoInformation.getVideoId()))) return;
            Object next = itemAt(access, index + 1);
            if (next == null || expectedTarget != null && next != expectedTarget
                    || !targetId.equals(access.patch_atvVideoId(next))) return;
            if (!canRemove.ok()) return;
            access.patch_atvRemove(source);
            target[0] = next;
        });
        return target[0] != null && await(() -> {
            if (capturedQueue() != access || !access.patch_atvLocal()
                    || verifyPlayer && (JamMirror.active() || !targetId.equals(VideoInformation.getVideoId()))) return false;
            Object[] items = access.patch_atvItems();
            int selected = access.patch_atvCurrentIndex();
            if (items == null || selected < 0 || selected >= items.length || items[selected] != target[0]) return false;
            for (Object item : items) {
                if (item == source) return false;
            }
            return true;
        }, 500);
    }

    @Nullable
    private static Object itemAt(QueueAccess access, int index) {
        Object[] items = access.patch_atvItems();
        return items == null || index < 0 || index >= items.length ? null : items[index];
    }

    static String videoAt(QueueAccess access, int index) {
        Object item = itemAt(access, index);
        return item == null ? null : access.patch_atvVideoId(item);
    }

    /** Native queue mutations only ever run on YouTube Music's own queue executor. */
    static void runOnQueueExecutor(Executor executor, Runnable task) throws Exception {
        runOnQueueExecutor(executor, 5_000, task);
    }

    private static void runOnQueueExecutor(Executor executor, long timeoutMs, Runnable task) throws Exception {
        FutureTask<Void> queued = new FutureTask<>(task, null);
        executor.execute(queued);
        try {
            queued.get(timeoutMs, TimeUnit.MILLISECONDS);
        } finally {
            queued.cancel(false);
        }
    }

    /**
     * Waits for the condition, checks again whenever the queue changes.
     */
    static boolean await(Condition condition, long timeoutMs) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (true) {
            try {
                if (condition.ok()) return true;
            } catch (Exception ex) {
                Logger.printException(() -> "audio/video switch: queue poll failed", ex);
                return false;
            }
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) return false;
            try {
                synchronized (queueChanged) {
                    queueChanged.wait(Math.min(Math.max(1, TimeUnit.NANOSECONDS.toMillis(remaining)),
                            MAX_WAIT_FOR_QUEUE_CHANGE_MILLISECONDS));
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    /**
     * Dispatches a media key event via AudioManager. This is the same mechanism used by Bluetooth
     * headsets and does not require any special permissions. Both ACTION_DOWN and ACTION_UP are
     * sent, as some players ignore events without a matching up event.
     */
    private static boolean dispatchMediaKeyEvent(Context context) {
        if (context.getSystemService(Context.AUDIO_SERVICE) instanceof AudioManager audioManager) {
            try {
                long now = SystemClock.uptimeMillis();
                audioManager.dispatchMediaKeyEvent(
                        new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT, 0));
                audioManager.dispatchMediaKeyEvent(
                        new KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_NEXT, 0));
                return true;
            } catch (Exception ex) {
                Logger.printDebug(() -> "SmartAVSwitch dispatch exception=" + ex.getClass().getSimpleName());
            }
        }
        return false;
    }

    // Used by AutoSongVersion's existing search. Keep its normalization behavior.
    static String normalize(String value) {
        if (value == null) return "";
        return value.replaceAll("\\s*[(\\[].*?[)\\]]", " ").toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N} ]+", " ").replaceAll("\\s+", " ").trim();
    }

    static String musicVideoType(JSONObject endpoint) {
        JSONObject configs = endpoint.optJSONObject("watchEndpointMusicSupportedConfigs");
        if (configs == null) return "";
        JSONObject musicConfig = configs.optJSONObject("watchEndpointMusicConfig");
        return musicConfig == null ? "" : musicConfig.optString("musicVideoType", "");
    }

    static boolean isPlayableResponse(String videoId, JSONObject response) {
        JSONObject playability = response.optJSONObject("playabilityStatus");
        JSONObject details = response.optJSONObject("videoDetails");
        return playability != null && "OK".equals(playability.optString("status"))
                && details != null && videoId.equals(details.optString("videoId"))
                && !details.optBoolean("isLiveContent") && !details.optBoolean("isLive")
                && !details.optBoolean("isUpcoming");
    }
}
