/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7062
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.media.AudioTrack;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import app.morphe.extension.music.settings.Settings;

/**
 * Collects the audio of the player for the spectrogram.
 */
@SuppressWarnings("unused")
public final class SpectrogramPatch {

    /** Tracks of the player, from oldest to newest. Added by the thread that writes the audio. */
    private static final List<SpectrogramTrack> tracks = new CopyOnWriteArrayList<>();

    /** Samples to analyze for each column, or 0 while no picture is shown. */
    private static volatile int windowSize;

    /**
     * The media session of the app. A media key goes to the app that played audio last,
     * which can be another one.
     */
    private static volatile WeakReference<MediaSession> sessionRef = new WeakReference<>(null);

    private SpectrogramPatch() {
    }

    /**
     * Injection point.
     */
    public static void onSetMetadata(MediaSession session, MediaMetadata metadata) {
        if (sessionRef.get() != session) {
            sessionRef = new WeakReference<>(session);
        }
    }

    /**
     * @return Controls of the player, or null if nothing was played yet.
     */
    @Nullable
    static MediaController getMediaController() {
        MediaSession session = sessionRef.get();
        return session == null ? null : session.getController();
    }

    public static boolean isEnabled() {
        return Settings.SPECTROGRAM.get();
    }

    /**
     * Called on the playback thread after audio was written to a track, if {@link #isEnabled()}.
     *
     * @param audio The written audio, from the position to the limit of the buffer.
     */
    public static void onAudioWritten(AudioTrack audioTrack, ByteBuffer audio) {
        final int encoding = audioTrack.getAudioFormat();
        if (!SoundFxProcessor.isSupportedEncoding(encoding)) return;

        getTrack(audioTrack).onAudioWritten(
                audio.order(ByteOrder.LITTLE_ENDIAN), encoding, audioTrack.getChannelCount(), windowSize);
    }

    private static SpectrogramTrack getTrack(AudioTrack audioTrack) {
        for (SpectrogramTrack track : tracks) {
            if (track.audioTrack == audioTrack) return track;
        }

        tracks.removeIf(SpectrogramTrack::isReleased);
        SpectrogramTrack track = new SpectrogramTrack(audioTrack, audioTrack.getSampleRate());
        tracks.add(track);
        return track;
    }

    static List<SpectrogramTrack> getTracks() {
        return tracks;
    }

    static void startAnalysis(SpectrogramQuality quality) {
        windowSize = quality.windowSize;
    }

    static void stopAnalysis() {
        windowSize = 0;
        for (SpectrogramTrack track : tracks) {
            track.columns.clear();
        }
    }
}
