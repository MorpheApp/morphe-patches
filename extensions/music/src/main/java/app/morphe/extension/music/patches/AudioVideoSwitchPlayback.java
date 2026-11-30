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
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Utils;

/** State published by the app's local MediaSession. No platform listener or polling service. */
public final class AudioVideoSwitchPlayback {
    private static final long SYNC_TIMEOUT_MS = 2_500;
    private static final long END_MARGIN_MS = 500;

    private record Media(WeakReference<MediaSession> session, String id, long duration) {}
    @Nullable private static volatile Media media;
    private record Publication(WeakReference<MediaSession> session, String id, @Nullable PlaybackState state) {}
    @Nullable private static volatile Publication publication;
    private static final AtomicLong transportRevision = new AtomicLong();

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
        PlaybackState state = controller.getPlaybackState();
        if (!ready(state) || transportRevision.get() != transport) return null;
        long elapsed = state.getState() == PlaybackState.STATE_PLAYING
                ? Math.max(0, SystemClock.elapsedRealtime() - state.getLastPositionUpdateTime()) : 0;
        long position = state.getPosition() + (long) (elapsed * state.getPlaybackSpeed());
        long duration = value.id().isEmpty() ? VideoInformation.getVideoLength() : value.duration();
        if (duration > 0) position = Math.min(position, duration);
        return new Transition(controller, value.session(), target, Math.max(0, position), offsetMs,
                state.getState(), state.getActiveQueueItemId(), publication, SystemClock.elapsedRealtime(), operation, transport);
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
                      @Nullable Publication baseline, long requestedAt, long operation, long transport) {
        void dispatch() {
            controller.getTransportControls().skipToNext();
        }

        void synchronize(EnableAudioVideoSwitchPatch.Condition stillTarget) {
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(SYNC_TIMEOUT_MS);
            if (!EnableAudioVideoSwitchPatch.await(() -> transportRevision.get() != transport
                    || !stillTarget.ok() || readyPublication() != null, SYNC_TIMEOUT_MS)
                    || !stillTarget.ok() || transportRevision.get() != transport) return;
            Publication expected = readyPublication();
            if (expected == null) return;
            Utils.runOnMainThread(() -> {
                if (System.nanoTime() > deadline || transportRevision.get() != transport
                        || !stillTarget.ok() || expected != readyPublication()) return;
                PlaybackState state = expected.state();
                Media value = media;
                if (state == null || value == null || !value.id().isEmpty() && !target.equals(value.id())) return;
                // A move away from the new track's initial position means a newer seek won.
                if (state.getPosition() > 1_500) return;
                long duration = value.id().isEmpty() ? VideoInformation.getVideoLength() : value.duration();
                long targetTime = targetPosition(position, offset, duration);
                MediaController.TransportControls controls = controller.getTransportControls();
                boolean seek = targetTime >= 0 && (state.getActions() & PlaybackState.ACTION_SEEK_TO) != 0;
                if (seek) controls.seekTo(targetTime);
                int correction = playbackCorrection(originalState, state.getState());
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
            if (state.getLastPositionUpdateTime() > 0 && state.getLastPositionUpdateTime() < requestedAt) return null;
            long activeId = state.getActiveQueueItemId();
            return activeId == -1 || originalItemId == -1 || activeId != originalItemId ? observed : null;
        }
    }
}
