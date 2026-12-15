/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4891
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.casting;

import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.view.View;

import androidx.annotation.Nullable;

import java.nio.ByteBuffer;

import app.morphe.extension.music.patches.SoundFxEngine;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;

@SuppressWarnings("unused")
public final class CastingPatch {

    /**
     * Set while the Google Cast entry of the speaker sheet clicks the Cast button.
     */
    private static boolean openingCastDialog;

    private CastingPatch() {
    }

    /**
     * Injection point.
     *
     * @param isAvailable If Cast devices are available.
     * @return If the Cast buttons are shown.
     */
    public static boolean isCastButtonAvailable(boolean isAvailable) {
        return isAvailable || Settings.CASTING.get();
    }

    /**
     * Injection point.
     *
     * @return If the click was handled and the Cast dialog of the app must not open.
     */
    public static boolean onCastButtonClick(View castButton) {
        try {
            if (!showsSpeakerSheetOnClick()) {
                return false;
            }

            SpeakerBottomSheet.show(castButton);
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "onCastButtonClick failure", ex);
            return false;
        }
    }

    /**
     * If a Cast button click now shows the speaker sheet instead of the Cast dialog.
     */
    public static boolean showsSpeakerSheetOnClick() {
        return Settings.CASTING.get() && !openingCastDialog;
    }

    /**
     * If the current Cast button click comes from the Google Cast entry of the speaker sheet.
     * Crossfade shows its casting disclaimer in between, and must click through the same way.
     */
    public static boolean isOpeningCastDialog() {
        return openingCastDialog;
    }

    /**
     * If the phone audio is streamed to a speaker. The phone is muted then, and only one
     * player's audio is streamed, so Crossfade turns itself off like when casting.
     */
    public static boolean isStreamingToSpeaker() {
        return Settings.CASTING.get() && SpeakerManager.isConnected();
    }

    /**
     * Opens the Cast dialog of the app.
     */
    public static void openCastDialog(View castButton) {
        openingCastDialog = true;
        try {
            castButton.performClick();
        } finally {
            openingCastDialog = false;
        }
    }

    /**
     * Injection point. Replaces the AudioTrack write of the ExoPlayer audio sink.
     * Chains SoundFxEngine DSP when enabled, both locally and when streaming to speakers.
     */
    public static int writeAudio(AudioTrack track, ByteBuffer buffer, int sizeInBytes, int writeMode) {
        SoundFxEngine.Profile fx = SoundFxEngine.getProfile();
        if (!SpeakerManager.isConnected()) {
            return SoundFxEngine.writeAudio(track, buffer, sizeInBytes, writeMode);
        }

        final int position = buffer.position();
        ByteBuffer playBuf = (fx.enabled && sizeInBytes > 0)
                ? SoundFxEngine.processToScratch(track, buffer, sizeInBytes, fx)
                : buffer;
        final int written = track.write(playBuf, sizeInBytes, writeMode);
        if (written > 0) {
            if (playBuf != buffer) {
                buffer.position(position + written);
            }
            try {
                int startPos = (playBuf == buffer) ? position : 0;
                ByteBuffer audio = playBuf.duplicate();
                audio.position(startPos);
                audio.limit(startPos + written);
                SpeakerManager.onAudioWritten(track, audio);
            } catch (Exception ex) {
                Logger.printException(() -> "writeAudio failure", ex);
            }
        }
        return written;
    }

    /**
     * Injection point. Replaces the AudioTrack volume change of the ExoPlayer audio sink.
     */
    public static int setVolume(AudioTrack track, float volume) {
        if (!Settings.CASTING.get()) {
            return track.setVolume(volume);
        }

        return track.setVolume(SpeakerManager.onPlayerVolume(track, volume));
    }

    /**
     * Injection point.
     */
    public static boolean deferAudioFocusChange(AudioManager.OnAudioFocusChangeListener listener, int focusChange) {
        return SpeakerManager.deferAudioFocusChange(listener, focusChange);
    }

    /**
     * Injection point.
     */
    public static void onSetMetadata(MediaSession session, @Nullable MediaMetadata metadata) {
        if (!Settings.CASTING.get()) {
            return;
        }

        try {
            SpeakerManager.onMetadata(session, metadata);
        } catch (Exception ex) {
            Logger.printException(() -> "onSetMetadata failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onSetPlaybackState(PlaybackState state) {
        if (!Settings.CASTING.get()) {
            return;
        }

        try {
            SpeakerManager.onPlaybackState(state);
        } catch (Exception ex) {
            Logger.printException(() -> "onSetPlaybackState failure", ex);
        }
    }
}
