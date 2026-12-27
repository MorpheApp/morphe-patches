/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3582
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Application;

import androidx.annotation.GuardedBy;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.requests.UrlEncoding;
import app.morphe.extension.shared.utils.ActivityLifecycleAdapter;
import app.morphe.extension.shared.utils.ActivityUtils;
import app.morphe.extension.shared.utils.JsonUtils;
import app.morphe.extension.youtube.patches.utils.LocalQueueSheet;
import app.morphe.extension.youtube.patches.utils.requests.ChannelIdRoutes;
import app.morphe.extension.youtube.patches.queue.NativePlaylistQueuePatch;
import app.morphe.extension.youtube.patches.queue.NativePlaylistQueuePatch.MediaControls;
import app.morphe.extension.youtube.patches.utils.requests.InnertubeRequests;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.ShortsPlayerState;

@SuppressWarnings("unused")
public final class LocalQueuePatch {

    public static final class Item {
        public final String videoId;
        @Nullable
        public volatile String title;
        @Nullable
        public volatile String author;

        public Item(String videoId, @Nullable String title, @Nullable String author) {
            this.videoId = videoId;
            this.title = title;
            this.author = author;
        }
    }

    private static final int MAX_ITEMS = 200;

    private static final int MAX_PLAYED_ITEMS = 50;

    /**
     * End of a video is signaled by more than one hook, only the first one may start a video.
     */
    private static final long ADVANCE_GUARD_MILLISECONDS = 5000;

    private static final long END_OF_VIDEO_TOLERANCE_MILLISECONDS = 5000;
    /**
     * How long a started queued video may take to load before it is treated as failed.
     */
    private static final long PLAYBACK_LOAD_TIMEOUT_MILLISECONDS = 45000;

    /**
     * Delay before starting a notification Next video after the activity resumes.
     */
    private static final long NOTIFICATION_PLAYBACK_DELAY_MILLISECONDS = 100;

    public static final int CONNECTION_TIMEOUT_MILLISECONDS = 5000;

    private static final Object LOCK = new Object();
    @GuardedBy("LOCK")
    private static final List<Item> items = new ArrayList<>();
    /**
     * Queued videos that played, oldest first. They stay available to go back to.
     * A video is never in both lists.
     */
    @GuardedBy("LOCK")
    private static final List<Item> played = new ArrayList<>();
    @GuardedBy("LOCK")
    private static boolean loaded;
    /**
     * Video ids with a metadata request in progress.
     */
    @GuardedBy("LOCK")
    private static final Set<String> metadataLoading = new HashSet<>();
    /**
     * Queued video that was started and has not loaded yet.
     */
    @GuardedBy("LOCK")
    @Nullable
    private static String pendingPlaybackVideoId;
    /**
     * Incremented whenever the pending playback changes, so a stale load timeout does nothing.
     */
    @GuardedBy("LOCK")
    private static long playbackAttemptGeneration;
    private static volatile long lastAdvanceTime;
    @Nullable
    private static volatile String pendingNotificationVideoId;
    /**
     * Incremented whenever the pending notification video changes, so stale callbacks do nothing.
     */
    @GuardedBy("LOCK")
    private static long notificationPlaybackGeneration;
    private static volatile boolean notificationPlaybackDispatched;
    private static volatile boolean notificationPlaybackLifecycleCallbacksRegistered;

    private static final Application.ActivityLifecycleCallbacks notificationPlaybackLifecycleCallbacks =
            new ActivityLifecycleAdapter() {
                @Override
                public void onActivityResumed(@NonNull Activity activity) {
                    schedulePendingNotificationPlayback(activity);
                }
            };

    @Nullable
    private static volatile Runnable changeListener;
    @Nullable
    private static volatile Consumer<String> metadataListener;

    public static boolean isEnabled() {
        // Playback hooks are installed by Add to queue. A retained setting must not
        // enable this queue when that patch is not included.
        return AddToQueuePatch.isPatchIncluded() && Settings.QUEUE_TYPE.get() == AddToQueuePatch.QueueType.LOCAL;
    }

    public static void setListeners(Runnable onChange, Consumer<String> onMetadata) {
        changeListener = onChange;
        metadataListener = onMetadata;
    }

    /**
     * Clears the listeners if they were not replaced by a newer queue sheet.
     */
    public static void clearListeners(Runnable onChange, Consumer<String> onMetadata) {
        if (changeListener == onChange) {
            changeListener = null;
        }
        if (metadataListener == onMetadata) {
            metadataListener = null;
        }
    }

    public static List<Item> getItems() {
        synchronized (LOCK) {
            load();
            return new ArrayList<>(items);
        }
    }

    /**
     * @return The queued videos that played, oldest first.
     */
    public static List<Item> getPlayed() {
        synchronized (LOCK) {
            load();
            return new ArrayList<>(played);
        }
    }

    public static int size() {
        synchronized (LOCK) {
            load();
            return items.size();
        }
    }

    /**
     * @return If the queue is used and has a video to play next.
     */
    public static boolean hasQueuedVideos() {
        return isEnabled() && size() > 0;
    }

    /** Whether the Local Queue has an item in the requested direction from the current video. */
    public static boolean canNavigate(boolean next) {
        if (!isEnabled() || ShortsPlayerState.isOpen()
                || PlayerType.getCurrent() == PlayerType.INLINE_MINIMAL) return false;

        synchronized (LOCK) {
            load();
            if (next) {
                if (pendingNotificationVideoId != null) return false;
                // A just-started head is the current video, not a Next target.
                final int firstTarget = !items.isEmpty()
                        && items.get(0).videoId.equals(VideoInformation.getVideoId()) ? 1 : 0;
                return items.size() > firstTarget;
            }

            return previousPlayedIndex(VideoInformation.getVideoId()) >= 0;
        }
    }

    /** Whether a notification Next target is still being dispatched. */
    public static boolean hasPendingNotificationNext() {
        synchronized (LOCK) {
            return pendingNotificationVideoId != null;
        }
    }

    /**
     * Handles the main player's Previous/Next controls while Local Queue is active.
     * A direction without an adjacent queue item falls through to YouTube's handling.
     */
    public static boolean onPlayerControlPressed(boolean next) {
        if (!isEnabled() || ShortsPlayerState.isOpen()
                || PlayerType.getCurrent() == PlayerType.INLINE_MINIMAL) return false;

        // Only consume the press when the Local Queue has a target in this direction:
        // a queued video for Next, or a played predecessor for Previous. Without a
        // target, fall through to YouTube's own handling. Consuming anyway made both
        // buttons dead on every video outside the queue (and at its boundaries), and
        // Previous on an outside video returned to the last video the queue played,
        // however long ago, instead of the video watched just before it.
        if (!canNavigate(next)) {
            // A pending notification Next already owns Next while its video loads.
            // Consuming the press keeps the player from racing it to a stock video.
            return next && hasPendingNotificationNext();
        }

        if (isAdvanceGuardActive()) return true;

        // Fall through to YouTube when starting the target fails, instead of
        // leaving the press dead. A failure right after a start was dispatched
        // still counts as handled via the advance guard.
        return (next ? advance() : navigatePrevious()) || isAdvanceGuardActive();
    }

    /**
     * Puts a video at the start of the queue so it plays next, or at the end of the queue.
     * A video already in the queue is moved. If nothing is playing and the queue is empty,
     * the video starts playing.
     */
    public static void add(String videoId, boolean playNext) {
        try {
            if (videoId.isEmpty()) {
                return;
            }

            final boolean playNow = PlayerType.getCurrent().isNoneOrHidden() && size() == 0;
            synchronized (LOCK) {
                load();
                Item item = take(items, videoId);
                if (item == null) {
                    if (items.size() >= MAX_ITEMS) {
                        Utils.showSnackbarShort(str("morphe_local_queue_full"));
                        return;
                    }
                    item = take(played, videoId);
                    if (item == null) {
                        item = new Item(videoId, null, null);
                    }
                }
                items.add(playNext ? 0 : items.size(), item);
                save();
                fetchMetadataIfNeeded(item);
            }

            Utils.showSnackbarShort(str("morphe_queue_added"));
            notifyChanged();
            // Queue the item before starting it so onVideoChanged can retain it in history.
            if (playNow) {
                if (startPlayback(videoId, true)) {
                    lastAdvanceTime = System.currentTimeMillis();
                } else {
                    Utils.showSnackbarShort(str("morphe_local_queue_play_failed"));
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "add failure", ex);
        }
    }

    /**
     * Removes a queued or played video.
     */
    public static void remove(String videoId) {
        synchronized (LOCK) {
            load();
            if (take(items, videoId) == null && take(played, videoId) == null) return;
            if (videoId.equals(pendingNotificationVideoId)) {
                clearPendingNotification();
            }
            if (videoId.equals(pendingPlaybackVideoId)) {
                clearPendingPlayback();
            }
            save();
        }
        notifyChanged();
    }

    /**
     * Moves a video to the position of another video.
     * The change is saved but listeners are not notified, the caller already shows it.
     */
    public static void moveTo(String videoId, String targetVideoId) {
        synchronized (LOCK) {
            load();
            final int from = indexOf(items, videoId);
            final int to = indexOf(items, targetVideoId);
            if (from < 0 || to < 0 || from == to) return;
            items.add(to, items.remove(from));
            save();
        }
    }

    public static void clear() {
        synchronized (LOCK) {
            load();
            if (items.isEmpty() && played.isEmpty()) return;
            items.clear();
            played.clear();
            clearPendingPlayback();
            clearPendingNotification();
            save();
        }
        NativePlaylistQueuePatch.clearLocalQueuePlayback();
        notifyChanged();
    }

    /**
     * Plays a queued or played video now. A queued video moves to the played videos.
     * When going back to a played video, the videos played after it are queued again in their order,
     * so the queue continues from it.
     */
    public static void play(String videoId) {
        synchronized (LOCK) {
            clearPendingNotification();
        }
        notifyChanged();
        if (!startPlayback(videoId)) {
            Utils.showSnackbarShort(str("morphe_local_queue_play_failed"));
            return;
        }
        lastAdvanceTime = System.currentTimeMillis();

        synchronized (LOCK) {
            load();
            final int index = indexOf(played, videoId);
            if (index < 0) return;

            // Going back keeps all later videos in order so the queue can continue from this point.
            List<Item> playedAfter = played.subList(index + 1, played.size());
            if (playedAfter.isEmpty()) return;
            items.addAll(0, playedAfter);
            playedAfter.clear();
            save();
        }
        notifyChanged();
    }

    /** Replays a played item and puts it and later played items back at the queue head. */
    public static boolean playPlayed(String videoId) {
        List<Item> requeued;
        synchronized (LOCK) {
            load();
            int index = indexOfPlayed(videoId);
            if (index < 0) return false;
            clearPendingNotification();

            requeued = new ArrayList<>(played.subList(index, played.size()));
            played.subList(index, played.size()).clear();
            Set<String> requeuedIds = new HashSet<>();
            for (Item item : requeued) requeuedIds.add(item.videoId);
            items.removeIf(item -> requeuedIds.contains(item.videoId));
            items.addAll(0, requeued);
            save();
        }

        if (!startPlayback(videoId)) {
            synchronized (LOCK) {
                Set<String> requeuedIds = new HashSet<>();
                for (Item item : requeued) requeuedIds.add(item.videoId);
                items.removeIf(item -> requeuedIds.contains(item.videoId));
                played.addAll(requeued);
                while (played.size() > MAX_PLAYED_ITEMS) played.remove(0);
                save();
            }
            notifyChanged();
            Utils.showSnackbarShort(str("morphe_local_queue_play_failed"));
            return false;
        }

        lastAdvanceTime = System.currentTimeMillis();
        notifyChanged();
        return true;
    }

    /**
     * Injection point.
     *
     * @return If the navigation to another video was handled and must be canceled.
     */
    public static boolean shouldCancelNavigation(Enum<?> navigationIntent) {
        try {
            // Navigation started by the Local Queue itself must not be canceled.
            if (!isEnabled() || NativePlaylistQueuePatch.isLocalQueueNavigation() || ShortsPlayerState.isOpen()
                    || PlayerType.getCurrent() == PlayerType.INLINE_MINIMAL) {
                return false;
            }

            String name = navigationIntent.name();
            Logger.printDebug(() -> "Navigation intent: " + name);
            if ("PREVIOUS".equals(name)) {
                // Mirror NEXT: cancel duplicates while a start is in flight. One press
                // can reach this hook twice (player button handler, then the navigation
                // method it calls), and the second pass must not let stock navigation
                // race the start the first pass dispatched.
                return isAdvanceGuardActive() || navigatePrevious();
            }
            if (!"NEXT".equals(name) && !"AUTOPLAY".equals(name) && !"AUTONAV".equals(name)) {
                return false;
            }

            if (size() == 0) {
                return false;
            }
            // advance() also reports a pending notification Next as handled.
            return isAdvanceGuardActive() || advance();
        } catch (Exception ex) {
            Logger.printException(() -> "shouldCancelNavigation failure", ex);
            return isEnabled();
        }
    }

    /**
     * Routes notification Next to the head of the Local Queue before YouTube's native queue
     * handler can consume the action. The queued item remains until that video actually loads.
     */
    public static boolean onNotificationNext(MediaControls controls) {
        try {
            if (!isEnabled() || ShortsPlayerState.isOpen()) {
                return false;
            }

            String videoId;
            final long generation;
            synchronized (LOCK) {
                load();
                if (pendingNotificationVideoId != null) {
                    return true;
                }
                // A just-started head is already playing, so it is not the Next target.
                if (!items.isEmpty() && items.get(0).videoId.equals(VideoInformation.getVideoId())) {
                    moveToPlayed(items.get(0).videoId);
                }
                if (items.isEmpty()) {
                    // Nothing queued, so YouTube's own Next handles the press.
                    return false;
                }
                videoId = items.get(0).videoId;
                pendingNotificationVideoId = videoId;
                notificationPlaybackDispatched = false;
                generation = ++notificationPlaybackGeneration;
            }
            notifyChanged();

            // Start it now if the app is shown, otherwise once an activity resumes.
            registerNotificationPlaybackLifecycleCallbacks();
            Activity activity = Utils.getActivity();
            if (isActivityVisible(activity)) {
                schedulePendingNotificationPlayback(activity);
            } else {
                // Dispatch through the playback service so the video starts in
                // the background; fall back to dispatching once shown again.
                // Marking the advance guard keeps a racing end-of-video from
                // starting the same queued video a second time.
                lastAdvanceTime = System.currentTimeMillis();
                Utils.runOnMainThreadNowOrLater(() -> dispatchNotificationPlaybackInBackground(videoId, generation));
            }
            // Do not let YouTube advance its unrelated native/mix queue while the target waits.
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "onNotificationNext failure", ex);
            synchronized (LOCK) {
                clearPendingNotification();
            }
            notifyChanged();
            return false;
        }
    }

    private static void registerNotificationPlaybackLifecycleCallbacks() {
        android.content.Context context = Utils.getContext();
        if (context == null || notificationPlaybackLifecycleCallbacksRegistered) return;

        Application application = (Application) context.getApplicationContext();
        synchronized (LOCK) {
            if (notificationPlaybackLifecycleCallbacksRegistered) return;
            application.registerActivityLifecycleCallbacks(notificationPlaybackLifecycleCallbacks);
            notificationPlaybackLifecycleCallbacksRegistered = true;
        }
    }

    private static boolean isActivityVisible(@Nullable Activity activity) {
        return ActivityUtils.isActive(activity)
                && activity.getWindow() != null && activity.getWindow().getDecorView().isShown();
    }

    private static void schedulePendingNotificationPlayback(Activity activity) {
        if (!isActivityVisible(activity)) return;

        String videoId;
        final long generation;
        synchronized (LOCK) {
            if (pendingNotificationVideoId == null || notificationPlaybackDispatched) return;
            videoId = pendingNotificationVideoId;
            generation = notificationPlaybackGeneration;
            notificationPlaybackDispatched = true;
        }

        Utils.runOnMainThreadDelayed(() -> {
            boolean stillPending;
            synchronized (LOCK) {
                stillPending = isNotificationPending(videoId, generation);
            }
            if (!stillPending) {
                return;
            }
            if (isActivityVisible(activity)) {
                startNotificationPlayback(videoId, generation);
            } else {
                synchronized (LOCK) {
                    if (isNotificationPending(videoId, generation)) {
                        notificationPlaybackDispatched = false;
                    }
                }
            }
        }, NOTIFICATION_PLAYBACK_DELAY_MILLISECONDS);
    }

    private static void startNotificationPlayback(String videoId, long generation) {
        try {
            if (LoadVideoPatch.openUrl("https://www.youtube.com/watch?v=" + videoId, false)) {
                synchronized (LOCK) {
                    if (isNotificationPending(videoId, generation)) {
                        notificationPlaybackDispatched = true;
                    }
                }
                Utils.runOnMainThreadDelayed(() -> clearTimedOutNotificationPlayback(videoId, generation),
                        PLAYBACK_LOAD_TIMEOUT_MILLISECONDS);
                return;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "Local Queue notification Next failure", ex);
        }

        synchronized (LOCK) {
            if (isNotificationPending(videoId, generation)) {
                clearPendingNotification();
            }
        }
        notifyChanged();
    }

    private static void dispatchNotificationPlaybackInBackground(String videoId, long generation) {
        synchronized (LOCK) {
            if (!isNotificationPending(videoId, generation) || notificationPlaybackDispatched) return;
            notificationPlaybackDispatched = true;
        }

        if (startPlaybackInBackground(videoId)) {
            // Same as a foreground start, a video that never loads must not block notification Next.
            Utils.runOnMainThreadDelayed(() -> clearTimedOutNotificationPlayback(videoId, generation),
                    PLAYBACK_LOAD_TIMEOUT_MILLISECONDS);
            return;
        }

        // Start it once an activity is shown instead.
        synchronized (LOCK) {
            if (!isNotificationPending(videoId, generation)) return;
            notificationPlaybackDispatched = false;
        }
        Activity activity = Utils.getActivity();
        if (activity != null) {
            // The activity may have resumed while this dispatch was in progress.
            schedulePendingNotificationPlayback(activity);
        }
    }

    private static void clearTimedOutNotificationPlayback(String videoId, long generation) {
        boolean cleared = false;
        synchronized (LOCK) {
            if (isNotificationPending(videoId, generation)) {
                clearPendingNotification();
                cleared = true;
            }
        }
        if (cleared) notifyChanged();
    }

    /**
     * Injection point.
     *
     * @return If the end of the video was handled by starting the next queued video.
     */
    public static boolean shouldCancelEndOfVideo(Enum<?> playerStatus) {
        try {
            if (!isEnabled() || playerStatus == null || !"ENDED".equals(playerStatus.name())) {
                return false;
            }

            if (Settings.LOOP_VIDEO.get() || LoopVideoPatch.isSleepTimerEndingVideo()
                    || ShortsPlayerState.isOpen()) {
                return false;
            }

            // Ads and Shorts also report the ended state, only the end of the video itself counts.
            final long videoLength = VideoInformation.getVideoLength();
            if (videoLength > 0 && VideoInformation.getVideoTime() + END_OF_VIDEO_TOLERANCE_MILLISECONDS < videoLength) {
                return false;
            }

            // Let YouTube show its normal Replay action when there is nothing left to play:
            // the queue is empty, or its only item is the video that just ended.
            // A pending notification Next still owns the next start.
            if (size() == 0 || !canNavigate(true) && !hasPendingNotificationNext()) {
                return false;
            }

            if (isAdvanceGuardActive()) {
                return true;
            }

            advance();
            // Stop YouTube from starting a suggested or mix video after the Local Queue ends.
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "shouldCancelEndOfVideo failure", ex);
            return isEnabled();
        }
    }

    @GuardedBy("LOCK")
    private static void clearPendingPlayback() {
        pendingPlaybackVideoId = null;
        playbackAttemptGeneration++;
    }

    @GuardedBy("LOCK")
    private static void clearPendingNotification() {
        pendingNotificationVideoId = null;
        notificationPlaybackDispatched = false;
        notificationPlaybackGeneration++;
    }

    @GuardedBy("LOCK")
    private static boolean isNotificationPending(String videoId, long generation) {
        return generation == notificationPlaybackGeneration && videoId.equals(pendingNotificationVideoId);
    }

    private static boolean isAdvanceGuardActive() {
        return System.currentTimeMillis() - lastAdvanceTime < ADVANCE_GUARD_MILLISECONDS;
    }

    private static boolean advance() {
        Item next;
        synchronized (LOCK) {
            load();
            // Notification Next already owns the queue head. Do not let an ENDED or
            // navigation callback launch the same video while its dispatch is pending.
            if (pendingNotificationVideoId != null) {
                return true;
            }
            // A just-started head is the current video, not the next one.
            if (!items.isEmpty() && items.get(0).videoId.equals(VideoInformation.getVideoId())) {
                moveToPlayed(items.get(0).videoId);
            }
            if (items.isEmpty()) {
                return false;
            }

            if (!canStartPlayback()) {
                return false;
            }

            // The video is removed from the queue once it starts, see startPlayback().
            next = items.get(0);
        }

        lastAdvanceTime = System.currentTimeMillis();
        if (Utils.isCurrentlyOnMainThread()) {
            return startNext(next);
        }

        // The result is not known yet.
        Utils.runOnMainThread(() -> startNext(next));
        return true;
    }

    private static boolean startNext(Item next) {
        if (!startPlayback(next.videoId, true)) {
            lastAdvanceTime = 0;
            if (!canStartPlayback()) return false;
            synchronized (LOCK) {
                final int index = indexOf(items, next.videoId);
                if (index >= 0) {
                    items.remove(index);
                    save();
                }
            }
            notifyChanged();
            // Try the next queued video, if any.
            return advance();
        }
        return true;
    }

    /**
     * The video is started by the running activity. In the background, it starts once the app is shown again.
     */
    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean canStartPlayback() {
        Activity activity = Utils.getActivity();
        return ActivityUtils.isActive(activity);
    }

    private static boolean startPlayback(String videoId) {
        return startPlayback(videoId, false);
    }

    private static boolean startPlayback(String videoId, boolean advanceOnLoadTimeout) {
        if (!canStartPlayback()) {
            Logger.printDebug(() -> "Cannot start queued video, no running activity");
            return false;
        }

        synchronized (LOCK) {
            clearPendingPlayback();
        }

        Logger.printDebug(() -> "Starting queued video: " + videoId);
        // Activity commands only run once the app is shown again, which would
        // leave playback stopped in the background until then.
        final boolean startedInBackground = !LoadVideoPatch.isAppShown() && startPlaybackInBackground(videoId);
        if (!startedInBackground
                && !LoadVideoPatch.openUrl("https://www.youtube.com/watch?v=" + videoId, false)) {
            return false;
        }

        // A deferred activity command is not tracked, it only loads once the app is shown again.
        if (LoadVideoPatch.isAppShown() || startedInBackground) {
            if (videoId.equals(VideoInformation.getVideoId())) {
                synchronized (LOCK) {
                    clearPendingPlayback();
                    moveToPlayed(videoId);
                }
                notifyChanged();
            } else if (advanceOnLoadTimeout) {
                final long attempt;
                synchronized (LOCK) {
                    pendingPlaybackVideoId = videoId;
                    attempt = ++playbackAttemptGeneration;
                }
                Utils.runOnMainThreadDelayed(
                        () -> handlePlaybackLoadTimeout(videoId, attempt), PLAYBACK_LOAD_TIMEOUT_MILLISECONDS);
            }
        }
        return true;
    }

    /**
     * Starts the head queued video through the playback service while the watch
     * screen is hidden, so playback continues in the background.
     */
    private static boolean startPlaybackInBackground(String videoId) {
        List<String> videoIds;
        synchronized (LOCK) {
            load();
            if (items.isEmpty() || !items.get(0).videoId.equals(videoId)) {
                return false;
            }
            videoIds = new ArrayList<>(items.size());
            for (Item item : items) {
                videoIds.add(item.videoId);
            }
        }
        return NativePlaylistQueuePatch.startLocalQueueVideo(videoIds);
    }

    private static void handlePlaybackLoadTimeout(String videoId, long attempt) {
        boolean advanceAfterFailure = false;
        boolean changed = false;
        synchronized (LOCK) {
            if (attempt != playbackAttemptGeneration || !videoId.equals(pendingPlaybackVideoId)) return;
            clearPendingPlayback();
            // An inline feed preview is playing, so the load result is unknown.
            if (PlayerType.getCurrent() == PlayerType.INLINE_MINIMAL) return;

            if (videoId.equals(VideoInformation.getVideoId())) {
                moveToPlayed(videoId);
                changed = true;
            } else if (!Utils.isNetworkConnected()) {
                // No video can load, so the video is kept for when the network is back.
                return;
            } else if (!items.isEmpty() && items.get(0).videoId.equals(videoId)) {
                items.remove(0);
                save();
                changed = true;
                advanceAfterFailure = !items.isEmpty();
            }
        }

        if (changed) notifyChanged();
        if (advanceAfterFailure) advance();
    }

    private static int previousPlayedIndex(String currentVideoId) {
        if (played.isEmpty()) return -1;
        int currentIndex = indexOfPlayed(currentVideoId);
        if (currentIndex >= 0) return currentIndex - 1;

        // A queued head that just started stays in items until the video change moves
        // it to played, so its previous video is the last played one. Every other
        // current video is outside the queue and has no played predecessor.
        return !items.isEmpty() && items.get(0).videoId.equals(currentVideoId)
                ? played.size() - 1 : -1;
    }

    private static int indexOfPlayed(String videoId) {
        return indexOf(played, videoId);
    }

    private static boolean navigatePrevious() {
        String videoId;
        synchronized (LOCK) {
            load();
            int previousIndex = previousPlayedIndex(VideoInformation.getVideoId());
            if (previousIndex < 0) return false;
            videoId = played.get(previousIndex).videoId;
        }
        return playPlayed(videoId);
    }

    private static int indexOf(List<Item> list, String videoId) {
        for (int i = 0, size = list.size(); i < size; i++) {
            if (list.get(i).videoId.equals(videoId)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Removes a video from a list.
     *
     * @return The removed video, or null if the list does not have it.
     */
    @Nullable
    private static Item take(List<Item> list, String videoId) {
        final int index = indexOf(list, videoId);
        return index < 0 ? null : list.remove(index);
    }

    private static void moveToPlayed(String videoId) {
        synchronized (LOCK) {
            load();
            Item item = take(items, videoId);
            if (item == null) return;

            played.removeIf(playedItem -> playedItem.videoId.equals(item.videoId));
            played.add(item);
            while (played.size() > MAX_PLAYED_ITEMS) {
                played.remove(0);
            }
            save();
        }
    }

    public static void onVideoChanged(String videoId) {
        try {
            if (videoId == null || PlayerType.getCurrent() == PlayerType.INLINE_MINIMAL) {
                return;
            }

            synchronized (LOCK) {
                clearPendingPlayback();
                if (isEnabled()
                        && (pendingNotificationVideoId == null || videoId.equals(pendingNotificationVideoId))) {
                    moveToPlayed(videoId);
                }
                // A different video becoming active means the notification target was
                // abandoned. Clear it so future notification Next presses are not blocked.
                if (pendingNotificationVideoId != null) {
                    clearPendingNotification();
                }
            }
            lastAdvanceTime = 0;
            notifyChanged();
        } catch (Exception ex) {
            Logger.printException(() -> "onVideoChanged failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onUserLeaveHint() {
        try {
            LocalQueueSheet.dismissImmediately();
        } catch (Exception ex) {
            Logger.printException(() -> "onUserLeaveHint failure", ex);
        }
    }

    private static void notifyChanged() {
        Runnable listener = changeListener;
        if (listener != null) {
            Utils.runOnMainThread(listener);
        }
        if (isEnabled()) {
            NativePlaylistQueuePatch.refreshLocalQueueNavigation();
        }
    }

    private static void load() {
        if (loaded) return;
        loaded = true;

        loadInto(Settings.LOCAL_QUEUE_ITEMS.get(), items);
        loadInto(Settings.LOCAL_QUEUE_PLAYED_ITEMS.get(), played);
    }

    private static void loadInto(String saved, List<Item> destination) {
        try {
            if (saved.isEmpty()) return;

            JSONArray array = new JSONArray(saved);
            for (int i = 0, length = array.length(); i < length; i++) {
                JSONObject object = array.getJSONObject(i);
                String videoId = object.optString("id");
                if (videoId.isEmpty()) continue;

                String title = object.optString("title");
                String author = object.optString("author");
                destination.add(new Item(videoId, title.isEmpty() ? null : title, author.isEmpty() ? null : author));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "load failure", ex);
            destination.clear();
        }
    }

    private static void save() {
        try {
            Settings.LOCAL_QUEUE_ITEMS.save(toJson(items));
            Settings.LOCAL_QUEUE_PLAYED_ITEMS.save(toJson(played));
        } catch (Exception ex) {
            Logger.printException(() -> "save failure", ex);
        }
    }

    private static String toJson(List<Item> list) throws JSONException {
        JSONArray array = new JSONArray();
        for (Item item : list) {
            JSONObject object = new JSONObject();
            object.put("id", item.videoId);
            String title = item.title;
            if (title != null) {
                object.put("title", title);
            }
            String author = item.author;
            if (author != null) {
                object.put("author", author);
            }
            array.put(object);
        }
        return array.toString();
    }

    /**
     * Fetches the title and channel name of a video, if they are not known and not already being fetched.
     */
    public static void fetchMetadataIfNeeded(Item item) {
        if (item.title != null && item.author != null) return;

        synchronized (LOCK) {
            if (!metadataLoading.add(item.videoId)) return;
        }

        Utils.runOnBackgroundThread(() -> {
            try {
                VideoDetails details = fetchVideoDetails(item.videoId);
                if (details == null) return;

                if (!details.title().isEmpty()) item.title = details.title();
                if (!details.author().isEmpty()) item.author = details.author();
                synchronized (LOCK) {
                    save();
                }

                Consumer<String> listener = metadataListener;
                if (listener != null) {
                    Utils.runOnMainThread(() -> listener.accept(item.videoId));
                }
            } catch (IOException ex) {
                Logger.printInfo(() -> "Could not fetch metadata of: " + item.videoId, ex);
            } catch (Exception ex) {
                Logger.printException(() -> "fetchMetadataIfNeeded failure", ex);
            } finally {
                synchronized (LOCK) {
                    metadataLoading.remove(item.videoId);
                }
            }
        });
    }

    /**
     * Title and channel name of a video. One of them can be empty.
     */
    public record VideoDetails(String title, String author) {
    }

    /**
     * Fetches the title and channel name of a video, without the account.
     *
     * @return The details, or null if the video has neither.
     */
    @Nullable
    public static VideoDetails fetchVideoDetails(String videoId) throws IOException, JSONException {
        JSONObject details = fetchOEmbed(videoId);
        String title;
        String author;
        if (details != null) {
            title = details.optString("title");
            author = details.optString("author_name");
        } else {
            // oEmbed has no title for videos whose uploader disabled embedding.
            details = fetchPlayerDetails(videoId);
            if (details == null) return null;
            title = details.optString("title");
            author = details.optString("author");
        }
        if (title.isEmpty() && author.isEmpty()) return null;
        return new VideoDetails(title, author);
    }

    @Nullable
    private static JSONObject fetchOEmbed(String videoId) throws IOException, JSONException {
        String watchUrl = UrlEncoding.encode("https://www.youtube.com/watch?v=" + videoId);
        HttpURLConnection connection = Requester.openConnection(
                "https://www.youtube.com/oembed?format=json&url=" + watchUrl);
        connection.setConnectTimeout(CONNECTION_TIMEOUT_MILLISECONDS);
        connection.setReadTimeout(CONNECTION_TIMEOUT_MILLISECONDS);
        if (connection.getResponseCode() != Requester.HTTP_STATUS_CODE_SUCCESS) {
            Logger.printDebug(() -> "oEmbed request failed for: " + videoId);
            connection.disconnect();
            return null;
        }
        return Requester.parseJSONObjectAndDisconnect(connection);
    }

    @Nullable
    private static JSONObject fetchPlayerDetails(String videoId) throws IOException, JSONException {
        JSONObject videoDetails = JsonUtils.findObject(InnertubeRequests.send(
                ChannelIdRoutes.getConnection(ChannelIdRoutes.GET_TITLE),
                ChannelIdRoutes.createBody(videoId), "Player request of " + videoId), "videoDetails");
        if (videoDetails == null) {
            Logger.printDebug(() -> "Player response has no video details for: " + videoId);
        }
        return videoDetails;
    }
}
