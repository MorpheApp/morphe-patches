/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5782
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.smartdownloads;

import android.media.MediaMetadata;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import app.morphe.extension.music.patches.DownloadsPatch;
import app.morphe.extension.music.patches.downloads.InAppDownloadState;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Injection points of Smart downloads, and the app code that saves and removes the songs.
 */
@SuppressWarnings("unused")
public final class SmartDownloadsPatch {

    /**
     * Interface added to the command resolver of the app during patching.
     */
    public interface CommandResolver {
        void patch_resolveCommand(byte[] command);
    }

    /**
     * Interface added to the download controller of songs and videos during patching.
     */
    public interface TrackRemover {
        /**
         * Removes a song or video from a saved playlist, without asking first.
         * The app deletes the download when no saved playlist has the song anymore.
         */
        void patch_removeTrack(String videoId, String playlistId);
    }

    /**
     * Saved playlist of the songs and videos that are saved on their own,
     * which the offline video endpoint saves to.
     */
    private static final String SAVED_VIDEOS_PLAYLIST_ID = "PPSV";

    private static final List<WeakReference<CommandResolver>> commandResolvers =
            new CopyOnWriteArrayList<>();

    /**
     * The app creates a download controller for each user of it,
     * and all of them remove from the same downloads.
     */
    @Nullable
    private static volatile TrackRemover trackRemover;

    private SmartDownloadsPatch() {
    }

    /**
     * Injection point.
     * Called when the app resolves a command.
     */
    public static void setCommandResolver(CommandResolver resolver) {
        if (resolver == null) return;
        for (WeakReference<CommandResolver> ref : commandResolvers) {
            CommandResolver existing = ref.get();
            if (existing == null) {
                commandResolvers.remove(ref);
            } else if (existing == resolver) {
                return;
            }
        }
        commandResolvers.add(new WeakReference<>(resolver));
        Logger.printDebug(() -> "Captured CommandResolver: " + resolver.getClass().getName()
                + "@" + Integer.toHexString(System.identityHashCode(resolver))
                + " (total=" + commandResolvers.size() + ")");
    }

    /**
     * Injection point.
     * Called when a download controller is created, which can be before Smart downloads is turned on.
     */
    public static void setTrackRemover(TrackRemover remover) {
        trackRemover = remover;
    }

    /**
     * Injection point.
     */
    public static void onVideoTimeUpdate(long currentPlaybackTimeMs) {
        if (!Settings.SMART_DOWNLOADS.get()) return;
        try {
            SmartDownloadsManager.getInstance().onPlaybackTick(currentPlaybackTimeMs);
        } catch (Exception ex) {
            Logger.printException(() -> "onVideoTimeUpdate failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onSetMetadata(@Nullable MediaMetadata metadata) {
        if (!Settings.SMART_DOWNLOADS.get() || metadata == null) return;
        try {
            SmartDownloadsManager.getInstance().onMetadataUpdated(metadata);
        } catch (Exception ex) {
            Logger.printException(() -> "onSetMetadata failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onLikeClicked(@Nullable String serviceName, @Nullable String videoId) {
        if (!Settings.SMART_DOWNLOADS.get()) return;
        try {
            SmartDownloadsManager.getInstance().onLikeClicked(serviceName, videoId);
        } catch (Exception ex) {
            Logger.printException(() -> "onLikeClicked failure", ex);
        }
    }

    /**
     * Saves a song with the offline video endpoint of the app.
     *
     * @return If the save was started.
     */
    static boolean saveTrack(String videoId) {
        InAppDownloadState.EndpointResolver endpointResolver = InAppDownloadState.getEndpointResolver();
        List<CommandResolver> resolvers = new ArrayList<>();
        if (endpointResolver == null) {
            for (WeakReference<CommandResolver> ref : commandResolvers) {
                CommandResolver r = ref.get();
                if (r != null) {
                    resolvers.add(r);
                }
            }
            if (resolvers.isEmpty()) {
                Logger.printDebug(() -> "saveTrack: no resolvers for " + videoId);
                return false;
            }
        }

        byte[] command = DownloadsPatch.saveVideoCommand(videoId);
        Utils.runOnMainThreadNowOrLater(() -> {
            try {
                InAppDownloadState.EndpointResolver currentEndpoint = InAppDownloadState.getEndpointResolver();
                if (currentEndpoint != null) {
                    Logger.printDebug(() -> "saveTrack via EndpointResolver: " + videoId);
                    currentEndpoint.patch_resolveCommand(command);
                    return;
                }
                for (CommandResolver resolver : resolvers) {
                    Logger.printDebug(() -> "saveTrack trying CommandResolver "
                            + Integer.toHexString(System.identityHashCode(resolver)) + " for " + videoId);
                    resolver.patch_resolveCommand(command);
                    if (InAppDownloadState.getEndpointResolver() != null) {
                        Logger.printDebug(() -> "CommandResolver initialized EndpointResolver for " + videoId);
                        break;
                    }
                }
                if (InAppDownloadState.getEndpointResolver() == null) {
                    Logger.printDebug(() -> "saveTrack: CommandResolver finished without creating EndpointResolver for " + videoId);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "saveTrack failure: " + videoId, ex);
            }
        });
        return true;
    }

    /**
     * @return If the app created a download controller, which removes the songs.
     */
    static boolean canRemoveTracks() {
        return trackRemover != null;
    }

    /**
     * Removes a song that Smart downloads saved. Check {@link #canRemoveTracks()} first.
     */
    static void removeTrack(String videoId) {
        TrackRemover remover = trackRemover;
        if (remover == null) {
            Logger.printException(() -> "No download controller to remove: " + videoId);
            return;
        }

        Utils.runOnMainThreadNowOrLater(() -> {
            try {
                remover.patch_removeTrack(videoId, SAVED_VIDEOS_PLAYLIST_ID);
            } catch (Exception ex) {
                Logger.printException(() -> "removeTrack failure: " + videoId, ex);
            }
        });
    }
}
