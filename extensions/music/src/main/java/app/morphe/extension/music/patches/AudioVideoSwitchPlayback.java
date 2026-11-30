/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.concurrent.atomic.AtomicLong;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Utils;

/** State published by the app's local MediaSession. No platform listener or polling service. */
public final class AudioVideoSwitchPlayback {
    private static final long END_MARGIN_MS = 500;

    private record Media(WeakReference<MediaSession> session, String id, long duration) {}
    @Nullable private static volatile Media media;
    private record Publication(WeakReference<MediaSession> session, String id, @Nullable PlaybackState state) {}
    @Nullable private static volatile Publication publication;
    private static final AtomicLong transportRevision = new AtomicLong();
    private static final AtomicLong playStateRevision = new AtomicLong();
    private static final AtomicReference<PendingLoad> pending = new AtomicReference<>();
    private static final AtomicBoolean checkPosted = new AtomicBoolean();

    private record PendingLoad(Transition transition, EnableAudioVideoSwitchPatch.Condition current,
                               EnableAudioVideoSwitchPatch.Condition selected,
                               Consumer<Boolean> complete, long deadline) {}

    enum LoadDecision { WAIT, READY, CANCEL }

    static LoadDecision loadDecision(boolean current, boolean expired, boolean selected, boolean ready) {
        if (!current || expired) return LoadDecision.CANCEL;
        return selected && ready ? LoadDecision.READY : LoadDecision.WAIT;
    }

    static boolean protectsTarget(String id) {
        PendingLoad load = pending.get();
        return load != null && load.transition().target().equals(id);
    }

    static void onPlaybackChanged() {
        if (pending.get() != null && checkPosted.compareAndSet(false, true)) {
            Utils.runOnMainThread(() -> {
                checkPosted.set(false);
                PendingLoad load = pending.get();
                if (load != null) checkLoad(load);
            });
        }
    }

    private static void checkLoad(PendingLoad load) {
        if (pending.get() != load) return;
        boolean current = load.current().ok();
        boolean expired = SystemClock.elapsedRealtime() >= load.deadline();
        boolean selected = current && !expired && load.selected().ok();
        LoadDecision decision = loadDecision(current, expired, selected, selected && load.transition().readyPublication() != null);
        if (decision != LoadDecision.WAIT && pending.compareAndSet(load, null)) {
            if (decision == LoadDecision.CANCEL) {
                EnableAudioVideoSwitchPatch.debug(load.transition().operation(),
                        () -> expired ? "PLAYBACK_READY_DEADLINE" : "PLAYBACK_CONTEXT_CHANGED");
            }
            load.complete().accept(decision == LoadDecision.READY);
        }
    }

    private AudioVideoSwitchPlayback() {}

    /** Injection point. Retains scalar metadata only. */
    public static void metadata(MediaSession session, @Nullable MediaMetadata metadata) {
        if (!Settings.ENABLE_AUDIO_VIDEO_SWITCH.get()) return;
        String id = metadata == null ? null : metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID);
        if (!VideoInformation.isVideoId(id)) id = "";
        long duration = metadata == null ? 0 : metadata.getLong(MediaMetadata.METADATA_KEY_DURATION);
        Media previous = media;
        media = new Media(previous != null && previous.session().get() == session
                ? previous.session() : new WeakReference<>(session),
                id, duration);
        if (previous == null || previous.session().get() != session || !previous.id().equals(id)) {
            EnableAudioVideoSwitchPatch.notifyQueueChanged();
        } else if (previous.duration() != duration) {
            EnableAudioVideoSwitchPatch.signalPlaybackChange();
        }
    }

    /** Injection point for explicit platform media commands, distinct from playback publications. */
    public static void transportChanged() {
        if (Settings.ENABLE_AUDIO_VIDEO_SWITCH.get()) transportRevision.incrementAndGet();
    }

    /** Injection point. Automatic seeks (startup, Crossfade) do not supersede a user switch. */
    public static void nativeSeek(Object source) {
        if (source instanceof Enum<?> kind && isUserSeek(kind.name())) transportChanged();
    }

    static boolean isUserSeek(String name) {
        return name.contains("SCRUBBER") || name.contains("DOUBLE_TAP") || name.contains("TIMESTAMP_IN_")
                || name.contains("KEYBOARD_SEEK") || name.endsWith("_REWIND_BUTTON")
                || name.endsWith("_FORWARD_BUTTON") || name.endsWith("_REWIND_PLAY_BACK_CONTROL")
                || name.endsWith("_FAST_FORWARD_PLAY_BACK_CONTROL");
    }

    /** An explicit pause or play takes precedence over the saved playback state. */
    public static void playStateChanged() {
        if (Settings.ENABLE_AUDIO_VIDEO_SWITCH.get()) playStateRevision.incrementAndGet();
    }

    /** Injection point for the local player's playback state. */
    public static void playback(MediaSession session, @Nullable PlaybackState state) {
        if (!Settings.ENABLE_AUDIO_VIDEO_SWITCH.get()) return;
        Media published = media;
        if (published == null || published.session().get() != session) {
            published = new Media(new WeakReference<>(session), "", 0);
            media = published;
        }
        String nativeId = VideoInformation.getVideoId();
        if (!published.id().isEmpty() && !published.id().equals(nativeId)) return;
        publication = new Publication(published.session(), nativeId, state);
        EnableAudioVideoSwitchPatch.signalPlaybackChange();
    }

    static boolean readyForSource(String id) {
        Publication value = publication;
        Media details = media;
        return value != null && details != null && value.session() == details.session()
                && value.session().get() != null && id.equals(value.id())
                && ready(value.state()) && id.equals(VideoInformation.getVideoId());
    }

    @Nullable
    static Transition capture(String source, String target, @Nullable Long offsetMs, long operation) {
        Media value = media;
        Publication observed = publication;
        if (value == null || observed == null || value.session() != observed.session()
                || !source.equals(observed.id())
                || !source.equals(VideoInformation.getVideoId())
                || !value.id().isEmpty() && !source.equals(value.id())) return null;
        MediaSession session = value.session().get();
        if (session == null) return null;
        MediaController controller = session.getController();
        long transport = transportRevision.get();
        long playState = playStateRevision.get();
        PlaybackState state = controller.getPlaybackState();
        if (!ready(state) || transportRevision.get() != transport || playStateRevision.get() != playState) return null;
        long elapsed = state.getState() == PlaybackState.STATE_PLAYING
                ? Math.max(0, SystemClock.elapsedRealtime() - state.getLastPositionUpdateTime()) : 0;
        long position = state.getPosition() + (long) (elapsed * state.getPlaybackSpeed());
        long duration = value.id().isEmpty() ? VideoInformation.getVideoLength() : value.duration();
        if (duration > 0) position = Math.min(position, duration);
        return new Transition(controller, value.session(), target, Math.max(0, position), offsetMs,
                state.getState(), state.getActiveQueueItemId(), publication, SystemClock.elapsedRealtime(),
                operation, transport, playState);
    }

    private static boolean ready(@Nullable PlaybackState state) {
        return state != null && state.getPosition() >= 0
                && (state.getState() == PlaybackState.STATE_PLAYING || state.getState() == PlaybackState.STATE_PAUSED);
    }

    static long targetPosition(long position, @Nullable Long offset, long duration) {
        if (duration <= 0 || position < 0) return -1;
        long adjustment = offset == null ? 0 : Math.max(-duration, Math.min(offset, duration));
        return Math.max(0, Math.min(position + adjustment, Math.max(0, duration - END_MARGIN_MS)));
    }

    static int playbackCorrection(int sourceState, int targetState) {
        return sourceState == targetState ? PlaybackState.STATE_NONE : sourceState;
    }

    record Transition(MediaController controller, WeakReference<MediaSession> session, String target,
                      long position, @Nullable Long offset, int originalState, long originalItemId,
                      @Nullable Publication baseline, long requestedAt, long operation, long transport,
                      long playState) {
        void dispatch() {
            controller.getTransportControls().skipToNext();
        }

        void awaitReady(EnableAudioVideoSwitchPatch.Condition current, EnableAudioVideoSwitchPatch.Condition selected,
                        Consumer<Boolean> complete, long waitMs) {
            PendingLoad load = new PendingLoad(this, current, selected, complete, SystemClock.elapsedRealtime() + waitMs);
            PendingLoad previous = pending.getAndSet(load);
            if (previous != null) previous.complete().accept(false);
            onPlaybackChanged();
            Utils.runOnMainThreadDelayed(() -> {
                if (pending.compareAndSet(load, null)) {
                    EnableAudioVideoSwitchPatch.debug(operation, () -> "PLAYBACK_READY_DEADLINE");
                    load.complete().accept(false);
                }
            }, waitMs);
        }

        void synchronize(EnableAudioVideoSwitchPatch.Condition stillTarget) {
            Utils.runOnMainThread(() -> {
                if (transportRevision.get() != transport || !stillTarget.ok()) return;
                Publication expected = readyPublication();
                Media value = media;
                if (expected == null || value == null) return;
                PlaybackState state = expected.state();
                // A move away from the initial position can also indicate a seek outside MediaSession.
                if (state == null || state.getPosition() > 1_500) return;
                long duration = value.id().isEmpty() ? VideoInformation.getVideoLength() : value.duration();
                long targetTime = targetPosition(position, offset, duration);
                MediaController.TransportControls controls = controller.getTransportControls();
                boolean seek = targetTime >= 0 && (state.getActions() & PlaybackState.ACTION_SEEK_TO) != 0;
                if (transportRevision.get() != transport || !stillTarget.ok()) return;
                if (seek) controls.seekTo(targetTime);
                int correction = playStateRevision.get() == playState
                        ? playbackCorrection(originalState, state.getState()) : PlaybackState.STATE_NONE;
                if (correction == PlaybackState.STATE_PAUSED
                        && (state.getActions() & PlaybackState.ACTION_PAUSE) != 0) controls.pause();
                if (correction == PlaybackState.STATE_PLAYING
                        && (state.getActions() & PlaybackState.ACTION_PLAY) != 0) controls.play();
                EnableAudioVideoSwitchPatch.debug(operation, () -> "local session synchronized target="
                        + target + " seek=" + seek + " positionMs=" + targetTime + " verifiedOffset=" + (offset != null));
            });
        }

        @Nullable
        private Publication readyPublication() {
            Media value = media;
            MediaSession nativeSession = session.get();
            Publication observed = publication;
            if (nativeSession == null || value == null || nativeSession != value.session().get()
                    || !value.id().isEmpty() && !target.equals(value.id())
                    || !target.equals(VideoInformation.getVideoId())
                    || observed == null || observed == baseline || observed.session() != value.session()
                    || !target.equals(observed.id())
                    || !ready(observed.state())) return null;
            PlaybackState state = observed.state();
            long duration = value.id().isEmpty() ? VideoInformation.getVideoLength() : value.duration();
            if (duration <= 0 || (state.getActions() & PlaybackState.ACTION_SEEK_TO) == 0) return null;
            if (state.getLastPositionUpdateTime() > 0 && state.getLastPositionUpdateTime() < requestedAt) return null;
            long activeId = state.getActiveQueueItemId();
            return activeId == -1 || originalItemId == -1 || activeId != originalItemId ? observed : null;
        }
    }
}
