/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2618
 * https://github.com/MorpheApp/morphe-patches/pull/7017
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.spoof.MicroGStreamSpoofingPatch;

/**
 * A song keeps the token it starts with, and stops after a minute if there was none yet.
 * This loads such a song again as soon as there is a token.
 */
@SuppressWarnings("unused")
public final class ReloadSongWithoutTokenPatch {

    /**
     * Interface added to the player of a song.
     */
    public interface SongPlayer {
        void patch_reloadSong();
    }

    /**
     * The app saves a new token shortly after {@link #onTokenReceived(byte[])}.
     */
    private static final long RELOAD_DELAY_MILLISECONDS = 500;

    /**
     * Open songs that started without a token, with the oldest first.
     */
    private static final List<SongPlayer> songsWithoutToken = new ArrayList<>();

    /**
     * Each token can reload one song. Otherwise a song would be loaded again and again if the token is not used.
     */
    private static boolean canReload;

    /**
     * Where to continue after the reload, or zero. Only used on the main thread, same as the fields below.
     */
    private static long resumeTimeMs;
    private static String resumeVideoId = "";
    private static boolean isReloadedSongStarted;

    /**
     * Injection point.
     * Called on the main thread.
     */
    public static void onSongStarted(SongPlayer song, @Nullable byte[] token) {
        try {
            if (MicroGStreamSpoofingPatch.isToken(token)) {
                isReloadedSongStarted = true;
                return;
            }
            if (!MicroGStreamSpoofingPatch.useMicroGSpoofing()) {
                return;
            }
            synchronized (songsWithoutToken) {
                songsWithoutToken.add(song);
            }
            reloadSongIfNeeded();
        } catch (Exception ex) {
            Logger.printException(() -> "onSongStarted failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onSongClosed(SongPlayer song) {
        synchronized (songsWithoutToken) {
            songsWithoutToken.remove(song);
        }
    }

    /**
     * Injection point.
     * Called off the main thread.
     */
    public static void onTokenReceived(@Nullable byte[] token) {
        try {
            if (MicroGStreamSpoofingPatch.isToken(token)) {
                synchronized (songsWithoutToken) {
                    canReload = true;
                }
                reloadSongIfNeeded();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onTokenReceived failure", ex);
        }
    }

    /**
     * Injection point.
     * Called on the main thread about once a second with the playback position.
     */
    public static void onVideoTimeChanged(long timeMs) {
        try {
            if (resumeTimeMs <= 0 || !isReloadedSongStarted || timeMs < 0) return;

            // Do nothing if another song plays now.
            if (timeMs < resumeTimeMs && resumeVideoId.equals(VideoInformation.getVideoId())) {
                if (!VideoInformation.seekTo(resumeTimeMs)) return;
                Logger.printDebug(() -> "Continuing the reloaded song at: " + resumeTimeMs + "ms");
            }
            resumeTimeMs = 0;
        } catch (Exception ex) {
            Logger.printException(() -> "onVideoTimeChanged failure", ex);
        }
    }

    private static void reloadSongIfNeeded() {
        Utils.runOnMainThreadDelayed(() -> {
            SongPlayer song;
            synchronized (songsWithoutToken) {
                if (!canReload || songsWithoutToken.isEmpty()) {
                    return;
                }
                canReload = false;
                // The oldest one is the current song. The others are preloaded and have not started to play.
                song = songsWithoutToken.get(0);
                songsWithoutToken.clear();
            }
            Logger.printDebug(() -> "Reloading the song that started without a token");

            resumeTimeMs = VideoInformation.getVideoTime();
            resumeVideoId = VideoInformation.getVideoId();
            isReloadedSongStarted = false;
            song.patch_reloadSong();
        }, RELOAD_DELAY_MILLISECONDS);
    }
}
