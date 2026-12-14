/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3582
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;

import androidx.annotation.GuardedBy;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.youtube.patches.utils.LocalQueueSheet;
import app.morphe.extension.youtube.patches.utils.requests.ChannelIdRoutes;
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

    public static final int CONNECTION_TIMEOUT_MILLISECONDS = 5000;

    private static final Object LOCK = new Object();
    @GuardedBy("LOCK")
    private static final List<Item> items = new ArrayList<>();
    /**
     * Queued videos that played, oldest first. They stay available to go back to.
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
    private static volatile long lastAdvanceTime;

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
            if (playNow) {
                if (!startPlayback(videoId)) {
                    Utils.showSnackbarShort(str("morphe_local_queue_play_failed"));
                }
                return;
            }

            synchronized (LOCK) {
                load();
                final int existing = indexOf(videoId);
                final Item item;
                if (existing >= 0) {
                    item = items.remove(existing);
                } else {
                    if (items.size() >= MAX_ITEMS) {
                        Utils.showSnackbarShort(str("morphe_local_queue_full"));
                        return;
                    }
                    item = new Item(videoId, null, null);
                }
                items.add(playNext ? 0 : items.size(), item);
                save();
                fetchMetadataIfNeeded(item);
            }

            Utils.showSnackbarShort(str("morphe_queue_added"));
            notifyChanged();
        } catch (Exception ex) {
            Logger.printException(() -> "add failure", ex);
        }
    }

    public static void remove(String videoId) {
        synchronized (LOCK) {
            load();
            if (!items.removeIf(item -> item.videoId.equals(videoId))) return;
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
            final int from = indexOf(videoId);
            final int to = indexOf(targetVideoId);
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
            save();
        }
        notifyChanged();
    }

    /**
     * Plays a queued video now. It moves to the played videos once it is playing, see onVideoChanged().
     */
    public static void play(String videoId) {
        if (startPlayback(videoId)) {
            lastAdvanceTime = System.currentTimeMillis();
        } else {
            Utils.showSnackbarShort(str("morphe_local_queue_play_failed"));
        }
    }

    /**
     * Goes back to a video that played. It and the videos played after it are queued again
     * in their order, so the queue continues from it.
     */
    public static void playPlayed(String videoId) {
        synchronized (LOCK) {
            load();
            if (indexOfPlayed(videoId) < 0) return;
        }

        if (!startPlayback(videoId)) {
            Utils.showSnackbarShort(str("morphe_local_queue_play_failed"));
            return;
        }
        lastAdvanceTime = System.currentTimeMillis();

        synchronized (LOCK) {
            load();
            final int index = indexOfPlayed(videoId);
            if (index >= 0) {
                List<Item> requeued = new ArrayList<>(played.subList(index, played.size()));
                played.subList(index, played.size()).clear();

                Set<String> requeuedIds = new HashSet<>();
                for (Item item : requeued) {
                    requeuedIds.add(item.videoId);
                }
                items.removeIf(item -> requeuedIds.contains(item.videoId));
                items.addAll(0, requeued);
                while (items.size() > MAX_ITEMS) {
                    items.remove(items.size() - 1);
                }
                save();
            }
        }
        notifyChanged();
    }

    public static void removePlayed(String videoId) {
        synchronized (LOCK) {
            load();
            if (!played.removeIf(item -> item.videoId.equals(videoId))) return;
            save();
        }
        notifyChanged();
    }

    /**
     * Injection point.
     *
     * @return If the navigation to another video was handled and must be canceled.
     */
    public static boolean shouldCancelNavigation(Enum<?> navigationIntent) {
        try {
            if (!isEnabled()) {
                return false;
            }

            final String name = navigationIntent.name();
            Logger.printDebug(() -> "Navigation intent: " + name);
            final boolean next = "NEXT".equals(name);
            if (!next && !"AUTOPLAY".equals(name) && !"AUTONAV".equals(name)) {
                return false;
            }

            if (!next && isAdvanceGuardActive()) {
                return true;
            }

            return advance();
        } catch (Exception ex) {
            Logger.printException(() -> "shouldCancelNavigation failure", ex);
            return false;
        }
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

            if (isAdvanceGuardActive()) {
                return true;
            }

            return advance();
        } catch (Exception ex) {
            Logger.printException(() -> "shouldCancelEndOfVideo failure", ex);
            return false;
        }
    }

    private static boolean isAdvanceGuardActive() {
        return System.currentTimeMillis() - lastAdvanceTime < ADVANCE_GUARD_MILLISECONDS;
    }

    private static boolean advance() {
        final Item next;
        synchronized (LOCK) {
            load();
            if (items.isEmpty()) {
                return false;
            }

            if (!canStartPlayback()) {
                return false;
            }

            // The video stays in the queue until it is playing, see onVideoChanged().
            // In the background the video may not start, and the queue must not be consumed then.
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
        final boolean started = startPlayback(next.videoId);
        if (!started) {
            lastAdvanceTime = 0;
        }
        return started;
    }

    /**
     * The video is started by the running activity. In the background, it starts once the app is shown again.
     */
    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean canStartPlayback() {
        Activity activity = Utils.getActivity();
        return activity != null && !activity.isFinishing() && !activity.isDestroyed();
    }

    private static boolean startPlayback(String videoId) {
        if (!canStartPlayback()) {
            Logger.printDebug(() -> "Cannot start queued video, no running activity");
            return false;
        }

        Logger.printDebug(() -> "Starting queued video: " + videoId);
        return LoadVideoPatch.openUrl("https://www.youtube.com/watch?v=" + videoId, false);
    }

    private static int indexOf(String videoId) {
        return indexOf(items, videoId);
    }

    private static int indexOfPlayed(String videoId) {
        return indexOf(played, videoId);
    }

    private static int indexOf(List<Item> list, String videoId) {
        for (int i = 0, size = list.size(); i < size; i++) {
            if (list.get(i).videoId.equals(videoId)) {
                return i;
            }
        }
        return -1;
    }

    @GuardedBy("LOCK")
    private static void addToPlayed(Item item) {
        played.removeIf(playedItem -> playedItem.videoId.equals(item.videoId));
        played.add(item);
        while (played.size() > MAX_PLAYED_ITEMS) {
            played.remove(0);
        }
    }

    /**
     * Injection point.
     * A queued video that starts playing is no longer queued, and is kept with the played videos.
     */
    public static void onVideoChanged(String videoId) {
        if (!isEnabled()) return;

        try {
            synchronized (LOCK) {
                load();
                final int index = indexOf(videoId);
                if (index >= 0) {
                    addToPlayed(items.remove(index));
                    save();
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onVideoChanged failure", ex);
        }
        notifyChanged();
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

    private static String toJson(List<Item> list) throws Exception {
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
        //noinspection CharsetObjectCanBeUsed
        String watchUrl = URLEncoder.encode("https://www.youtube.com/watch?v=" + videoId, "UTF-8");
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
        byte[] requestBody = ChannelIdRoutes.createBody(videoId);
        HttpURLConnection connection = ChannelIdRoutes.getConnection(ChannelIdRoutes.GET_TITLE);
        connection.setFixedLengthStreamingMode(requestBody.length);
        try (OutputStream output = connection.getOutputStream()) {
            output.write(requestBody);
        }
        if (connection.getResponseCode() != Requester.HTTP_STATUS_CODE_SUCCESS) {
            Logger.printDebug(() -> "Player request failed for: " + videoId);
            connection.disconnect();
            return null;
        }
        JSONObject videoDetails = Requester.parseJSONObjectAndDisconnect(connection).optJSONObject("videoDetails");
        if (videoDetails == null) {
            Logger.printDebug(() -> "Player response has no video details for: " + videoId);
        }
        return videoDetails;
    }
}
