/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5978
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.musiclinks;

import app.morphe.extension.music.shared.QueueAddEndpoints;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Adds playlists and videos to the queue of the app, with the command of the long press 'Add to queue'
 * and 'Play next' menu items.
 */
@SuppressWarnings("unused")
public final class MusicLinksQueue {

    /**
     * Added to the command resolver of the app by the patch.
     */
    public interface CommandResolver {
        /**
         * Resolves a command holding the queue add endpoint.
         *
         * @param queueAddEndpoint Serialized QueueAddEndpoint.
         */
        void patch_addToQueue(byte[] queueAddEndpoint);
    }

    /** The resolver is set once the app resolves its first command, such as opening the queue. */
    private static final long MAX_MILLISECONDS_TO_WAIT_FOR_RESOLVER = 10_000;
    private static final long WAIT_STEP_MILLISECONDS = 200;

    private static volatile CommandResolver commandResolver;

    /** Number of the last queue opened, so the songs of a queue are not added to a later one. */
    private static volatile int currentQueue;

    private MusicLinksQueue() {
    }

    /**
     * Injection point. Called with every command the app resolves.
     */
    public static void setCommandResolver(CommandResolver resolver) {
        commandResolver = resolver;
    }

    /**
     * Forgets the command resolver until the app resolves a command again, which happens once the
     * queue that is about to be opened replaces the current one. Called on the main thread.
     *
     * @return Number of the queue, to add songs to it.
     */
    static int openQueue() {
        commandResolver = null;
        return ++currentQueue;
    }

    /**
     * Adds the videos of a playlist at the end of the queue. Called on a background thread.
     *
     * @param queue Number of the queue the videos are for.
     * @return False if another queue was opened since, or if the app resolves no command.
     */
    static boolean addPlaylist(String playlistId, int queue) throws InterruptedException {
        return add(QueueAddEndpoints.playlistAtEnd(playlistId), "playlist " + playlistId, queue);
    }

    /**
     * Adds a video at the end of the queue. Called on a background thread.
     *
     * @param queue Number of the queue the video is for.
     * @return False if another queue was opened since, or if the app resolves no command.
     */
    static boolean addVideoAtEnd(String videoId, int queue) throws InterruptedException {
        return add(QueueAddEndpoints.videoAtEnd(videoId), "video " + videoId, queue);
    }

    /**
     * Adds a video that plays after the current one. Called on a background thread.
     *
     * @param queue Number of the queue the video is for.
     * @return False if another queue was opened since, or if the app resolves no command.
     */
    static boolean addVideoNext(String videoId, int queue) throws InterruptedException {
        return add(QueueAddEndpoints.videoNext(videoId), "video " + videoId, queue);
    }

    private static boolean add(byte[] queueAddEndpoint, String item, int queue) throws InterruptedException {
        for (long waited = 0; commandResolver == null; waited += WAIT_STEP_MILLISECONDS) {
            if (waited >= MAX_MILLISECONDS_TO_WAIT_FOR_RESOLVER) {
                Logger.printInfo(() -> "No command resolver to add " + item);
                return false;
            }
            Thread.sleep(WAIT_STEP_MILLISECONDS);
        }
        if (queue != currentQueue) return false;

        CommandResolver resolver = commandResolver;
        Utils.runOnMainThread(() -> {
            // The queue can be replaced while the main thread is busy.
            if (queue != currentQueue) return;
            try {
                resolver.patch_addToQueue(queueAddEndpoint);
            } catch (Exception ex) {
                Logger.printException(() -> "Could not add to queue: " + item, ex);
            }
        });
        return true;
    }
}
