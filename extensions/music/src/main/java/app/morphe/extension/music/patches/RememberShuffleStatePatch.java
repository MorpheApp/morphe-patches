/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/1963
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches;

import androidx.annotation.Nullable;

import java.util.concurrent.atomic.AtomicInteger;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

@SuppressWarnings("unused")
public class RememberShuffleStatePatch {

    /**
     * Implemented by the shuffle controller during patching.
     */
    public interface ShuffleController {
        /**
         * @return The number of tracks the queue has loaded.
         */
        int patch_getQueueSize();

        /**
         * Turns shuffle on and shuffles the tracks of the queue.
         */
        void patch_shuffleTracks();

        /**
         * @return The current shuffle state ordinal, or -1 if unavailable.
         */
        int patch_getShuffleOrdinal();
    }

    /** Ordinal of SHUFFLE_ALL in the app's shuffle state enum. */
    private static final int SHUFFLE_ALL_ORDINAL = 1;

    /** Shuffling fewer tracks does nothing. */
    private static final int MINIMUM_TRACKS_TO_SHUFFLE = 2;

    /** Lets the playback queue get fully established first. */
    private static final long SHUFFLE_DELAY_MILLISECONDS = 500;

    /**
     * Counts the queues the app has held: a new playback replaces or clears the contents of
     * the queue, or the app swaps in a different queue.
     */
    private static final AtomicInteger queueGeneration = new AtomicInteger();

    /**
     * The queue that was last shuffled. Adding to or removing from a shuffled queue makes the
     * app turn shuffle off and keep the current order, so that queue is not shuffled again.
     * Only used on the main thread.
     */
    private static int shuffledQueueGeneration = -1;

    @Nullable
    private static ShuffleController shuffleController;

    /**
     * Injection point.
     */
    public static void setShuffleController(@Nullable ShuffleController controller) {
        shuffleController = controller;
    }

    static int albumShuffleOrdinal() {
        ShuffleController controller = shuffleController;
        return controller == null ? -1 : controller.patch_getShuffleOrdinal();
    }

    /**
     * Injection point.
     */
    public static void saveShuffleState(Enum<?> shuffleState) {
        try {
            if (Settings.REMEMBER_SHUFFLE_STATE.get()) {
                final boolean shuffleOn = shuffleState.ordinal() == SHUFFLE_ALL_ORDINAL;
                Settings.SAVED_SHUFFLE_STATE.save(shuffleOn);
                if (shuffleOn) {
                    shuffledQueueGeneration = queueGeneration.get();
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "saveShuffleState failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onQueueReplaced() {
        if (isSavedShuffleOff()) return;

        queueGeneration.incrementAndGet();
        // The new track can start before its queue arrives.
        scheduleShuffle();
    }

    /**
     * Injection point.
     */
    public static void onQueueCleared() {
        if (isSavedShuffleOff()) return;

        // The new tracks are loaded after the queue is cleared, and the first of them to play
        // shuffles them.
        queueGeneration.incrementAndGet();
    }

    /**
     * Injection point.
     */
    public static void applySavedShuffleState(String videoId) {
        if (isSavedShuffleOff()) return;

        scheduleShuffle();
    }

    private static boolean isSavedShuffleOff() {
        return !Settings.REMEMBER_SHUFFLE_STATE.get() || !Settings.SAVED_SHUFFLE_STATE.get();
    }

    private static void scheduleShuffle() {
        Utils.runOnMainThreadDelayed(RememberShuffleStatePatch::shuffleNewQueue,
                SHUFFLE_DELAY_MILLISECONDS);
    }

    private static void shuffleNewQueue() {
        try {
            final int generation = queueGeneration.get();
            if (shuffledQueueGeneration == generation) {
                Logger.printDebug(() -> "Queue was already shuffled, keeping its order");
                return;
            }

            // Before the queue loads its tracks, the next track tries again.
            if (shuffleTracks()) {
                shuffledQueueGeneration = generation;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "shuffleNewQueue failure", ex);
        }
    }

    /**
     * @return If the tracks are shuffled. False if the queue has not loaded its tracks yet.
     */
    private static boolean shuffleTracks() {
        ShuffleController controller = shuffleController;
        if (controller == null || controller.patch_getQueueSize() < MINIMUM_TRACKS_TO_SHUFFLE) {
            return false;
        }

        controller.patch_shuffleTracks();
        return true;
    }
}
