/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3471
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.SystemClock;
import android.text.Layout;
import android.view.KeyEvent;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.patches.jam.QueueCommand;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.AudioVideoModeAccess;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;

@SuppressWarnings("unused")
public final class EnableAudioVideoSwitchPatch {

    public interface QueueAccess {
        void patch_atvEnqueue(byte[] command);
        Executor patch_atvExecutor();
        int patch_atvCurrentIndex();
        Object[] patch_atvItems();
        String patch_atvVideoId(Object item);
        void patch_atvRemove(Object item);
        void patch_atvMove(int from, int to);
        Object patch_atvPrimaryLane();
        void patch_atvAddListener(Object lane, Object listener);
        @SuppressWarnings("BooleanMethodIsAlwaysInverted")
        boolean patch_atvLocal();
    }

    /**
     * Added during patching to the audio/video switch dispatcher.
     */
    public interface SwitchAccess {
        /**
         * If the user may switch (YouTube Music Premium). Otherwise, the app shows a paywall.
         */
        boolean patch_canSwitchNatively();
    }

    interface Condition {
        boolean ok();
    }

    /**
     * A track of the up next panel or of search results.
     *
     * @param counterparts Other versions the app links to the track.
     */
    private record Track(String videoId, String type, String title, String artist, List<Track> counterparts) {
    }

    /**
     * A track searched in the background.
     *
     * @param type    Music video type of the track.
     * @param otherId The other version, or null if none was found.
     */
    private record SearchedTrack(String type, @Nullable String otherId) {
    }

    static final String INNERTUBE_URL = "https://music.youtube.com/youtubei/v1/";
    /**
     * Public InnerTube API key of the YouTube Music Android app (ANDROID_MUSIC client).
     * It is not a secret and is the same for every user.
     */
    static final String INNERTUBE_KEY_QUERY = "?key=AIzaSyAOghZGza2MQSZkY_zfZ370N-PUdXEo8AI";
    static final String SEARCH_URL = INNERTUBE_URL + "search" + INNERTUBE_KEY_QUERY;
    private static final String NEXT_URL = INNERTUBE_URL + "next" + INNERTUBE_KEY_QUERY;

    private static final String ANDROID_CLIENT_NAME = "ANDROID_MUSIC";
    private static final String ANDROID_CLIENT_VERSION = "7.27.52";
    /** The up next panel links the versions of a track for this client. */
    private static final String WEB_CLIENT_NAME = "WEB_REMIX";
    private static final String WEB_CLIENT_VERSION = "1.20260914.01.00";
    private static final String USER_AGENT =
            "com.google.android.apps.youtube.music/" + ANDROID_CLIENT_VERSION + " (Linux; U; Android 14)";

    static final String AUDIO_TYPE = "MUSIC_VIDEO_TYPE_ATV";
    static final String VIDEO_TYPE = "MUSIC_VIDEO_TYPE_OMV";

    /** Title score of a title that contains the other title. */
    private static final double FULL_MATCH_SCORE = 1.0d;
    /** Lower scores are usually a different song, so no switch is made. */
    private static final double MIN_MATCH_SCORE = FULL_MATCH_SCORE;

    /** Words of other recordings of a song, such as a live version. Both titles must have the same ones. */
    private static final Set<String> VERSION_WORDS = Set.of(
            "acoustic", "cover", "demo", "extended", "instrumental", "karaoke", "live",
            "nightcore", "remix", "slowed", "sped"
    );

    /** Positions closer to the start are not restored. */
    private static final long MIN_POSITION_TO_RESTORE_MILLISECONDS = 3_000;
    private static final long SEEK_RETRY_MILLISECONDS = 500;
    private static final long MAX_WAIT_FOR_SEEK_MILLISECONDS = 5_000;
    private static final long MAX_WAIT_FOR_OTHER_VERSION_MILLISECONDS = 3_000;

    private static volatile boolean busy;

    private static volatile WeakReference<QueueAccess> queue = new WeakReference<>(null);

    static final int SONG_VERSIONS_TO_REMEMBER = 300;

    /** Both versions of each track switched, so the toggle returns to the very same entry. */
    private static final Map<String, String> switchedVersions = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(SONG_VERSIONS_TO_REMEMBER));

    /** Only matters if a queue change doesn't get reported. */
    private static final long MAX_WAIT_FOR_QUEUE_CHANGE_MILLISECONDS = 100;

    private static final Object queueChanged = new Object();

    /** Tracks are searched once they played this long, so skipped tracks are not searched. */
    private static final long BACKGROUND_SEARCH_DELAY_MILLISECONDS = 6_000;

    /** Tracks searched in the background. */
    private static final Map<String, SearchedTrack> searchedTracks = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(SONG_VERSIONS_TO_REMEMBER));

    static {
        if (isBackgroundSearchEnabled()) {
            VideoInformation.addVideoIdListener(EnableAudioVideoSwitchPatch::searchInBackground);
        }
    }

    private EnableAudioVideoSwitchPatch() {
    }

    public static void capture(QueueAccess access) {
        queue = new WeakReference<>(access);
        Logger.printDebug(() -> "audio/video switch: captured queue " + access.hashCode());
    }

    /**
     * Injection point. The user tapped the song/video switch.
     *
     * @return If the switch is handled here, instead of the app showing its paywall.
     */
    public static boolean onSwitchClicked(Object dispatcher) {
        try {
            if (!Settings.ENABLE_AUDIO_VIDEO_SWITCH.get()) return false;
            // A version switched to here can have no link to the original in the app,
            // so the app would only change the mode instead of returning to the original.
            if (((SwitchAccess) dispatcher).patch_canSwitchNatively()
                    && !switchedVersions.containsKey(VideoInformation.getVideoId())) {
                return false;
            }
            return switchVersion((AudioVideoModeAccess) dispatcher);
        } catch (Exception ex) {
            Logger.printException(() -> "onSwitchClicked failure", ex);
            return false;
        }
    }

    /**
     * Injection point. The user tapped the song/video switch of a track the app has no other version for.
     *
     * @return If the switch is handled here, instead of the app showing that there is no other version.
     */
    public static boolean onSwitchUnavailable(Object dispatcher) {
        try {
            if (!Settings.ENABLE_AUDIO_VIDEO_SWITCH.get()) return false;
            return switchVersion((AudioVideoModeAccess) dispatcher);
        } catch (Exception ex) {
            Logger.printException(() -> "onSwitchUnavailable failure", ex);
            return false;
        }
    }

    private static boolean switchVersion(AudioVideoModeAccess mode) {
        // Crossfade plays songs only, and its own switch hook tells why video is not available.
        if (Settings.CROSSFADE_ENABLED.isAvailable() && CrossfadePatch.isCrossfadeActive()) {
            return false;
        }
        if (busy) return true;
        busy = true;

        final boolean toVideo = mode.patch_isAudioMode();
        final long position = VideoInformation.getVideoTime();
        final Context context = Utils.getContext();
        final WeakReference<AudioVideoModeAccess> modeRef = new WeakReference<>(mode);

        Utils.runOnBackgroundThread(() -> {
            try {
                QueueAccess access = queue.get();
                String currentId = currentQueueVideoId(access);
                if (!VideoInformation.isVideoId(currentId)) {
                    Logger.printDebug(() -> "audio/video switch: no current video");
                    return;
                }

                SearchedTrack searched = searchedTracks.get(currentId);
                Track current = searched == null ? loadTrack(currentId) : null;
                String type = searched != null ? searched.type : current == null ? "" : current.type;
                Logger.printDebug(() -> "audio/video switch: " + currentId + " toVideo: " + toVideo
                        + " position: " + position + " type: " + type + (searched != null
                        ? " searched in the background" : current == null ? " not in up next"
                        : " linked versions: " + current.counterparts.size()));
                if (!type.isEmpty() && isAudio(type) != toVideo) {
                    // Already the wanted version, such as a music video played as a song.
                    Logger.printDebug(() -> "audio/video switch: changing the mode of " + currentId);
                    Utils.runOnMainThread(() -> setMode(modeRef, toVideo));
                    return;
                }

                String known = switchedVersions.get(currentId);
                String targetId = known != null ? known
                        : searched != null ? searched.otherId : findOtherVersion(current, toVideo);
                if (!VideoInformation.isVideoId(targetId) || targetId.equals(currentId)) {
                    Logger.printDebug(() -> "audio/video switch: no other version of " + currentId);
                    Utils.runOnMainThread(() -> Utils.showToastShort(str(toVideo
                            ? "morphe_music_audio_video_switch_no_video"
                            : "morphe_music_audio_video_switch_no_audio")));
                    return;
                }

                rememberSwitch(currentId, targetId);
                AutoSongVersionPatch.keepChosenVersion(targetId, currentId);
                if (!switchInQueue(context, access, currentId, targetId)) {
                    openWatch(context, targetId);
                    return;
                }

                if (await(() -> targetId.equals(VideoInformation.getVideoId()),
                        MAX_WAIT_FOR_OTHER_VERSION_MILLISECONDS)) {
                    final long switchTime = SystemClock.uptimeMillis();
                    Utils.runOnMainThread(() -> {
                        setMode(modeRef, toVideo);
                        restorePosition(targetId, position, switchTime);
                    });
                }
            } catch (Exception ex) {
                Logger.printException(() -> "switchVersion failure", ex);
            } finally {
                busy = false;
            }
        });
        return true;
    }

    private static boolean isAudio(String type) {
        return AUDIO_TYPE.equals(type);
    }

    private static void setMode(WeakReference<AudioVideoModeAccess> modeRef, boolean video) {
        AudioVideoModeAccess mode = modeRef.get();
        if (mode == null || mode.patch_isAudioMode() != video) return;
        if (video) {
            mode.patch_restoreVideoMode();
        } else {
            mode.patch_setAudioMode();
        }
    }

    /**
     * The other version starts at the beginning, so it seeks once its playback time is known.
     */
    private static void restorePosition(String videoId, long position, long switchTime) {
        if (position < MIN_POSITION_TO_RESTORE_MILLISECONDS
                || !videoId.equals(VideoInformation.getVideoId())
                || SystemClock.uptimeMillis() - switchTime > MAX_WAIT_FOR_SEEK_MILLISECONDS) {
            return;
        }
        // Until the new time is reported, the time is still the one of the previous version.
        if (VideoInformation.getVideoTime() < position && VideoInformation.seekTo(position)) {
            return;
        }
        Utils.runOnMainThreadDelayed(() -> restorePosition(videoId, position, switchTime),
                SEEK_RETRY_MILLISECONDS);
    }

    @Nullable
    static QueueAccess capturedQueue() {
        return queue.get();
    }

    static void notifyQueueChanged() {
        synchronized (queueChanged) {
            queueChanged.notifyAll();
        }
    }

    static void rememberSwitch(String firstId, String secondId) {
        switchedVersions.put(firstId, secondId);
        switchedVersions.put(secondId, firstId);
    }

    /**
     * The queue's own current item is authoritative for switching; the watch-page videoId may lag
     * behind after an in-queue track change. Falls back to the watch page when no queue exists.
     */
    private static String currentQueueVideoId(QueueAccess access) {
        if (access != null) {
            try {
                String id = videoAt(access, access.patch_atvCurrentIndex());
                if (id != null) return id;
            } catch (Exception ex) {
                Logger.printException(() -> "currentQueueVideoId failure", ex);
            }
        }
        return VideoInformation.getVideoId();
    }

    /**
     * Returns false before playback advanced, so the caller can fall back to a watch deep link.
     */
    static boolean switchInQueue(
            Context context,
            @Nullable QueueAccess access,
            String currentId,
            String targetId
    ) {
        if (access == null) return false;
        try {
            if (!access.patch_atvLocal()) {
                Logger.printDebug(() -> "audio/video switch: queue is not local");
                return false;
            }
            Executor executor = access.patch_atvExecutor();
            if (executor == null) return false;

            byte[] command = QueueCommand.encode(targetId, true);
            int[] queuedIndex = new int[] {-1};
            runOnQueueExecutor(executor, () -> {
                Object[] items = access.patch_atvItems();
                int index = access.patch_atvCurrentIndex();
                if (items == null || index < 0 || index >= items.length) return;
                if (!currentId.equals(access.patch_atvVideoId(items[index]))) {
                    Logger.printDebug(
                            () -> "audio/video switch: current queue item is not " + currentId);
                    return;
                }
                access.patch_atvEnqueue(command);
                queuedIndex[0] = index;
            });
            final int index = queuedIndex[0];
            if (index < 0) return false;

            if (!await(() -> targetId.equals(videoAt(access, index + 1)), 2_000)) {
                Logger.printDebug(() -> "audio/video switch: counterpart was not queued next");
                return false;
            }

            dispatchMediaKeyEvent(context);
            if (!await(
                    () -> access.patch_atvCurrentIndex() == index + 1
                            && targetId.equals(videoAt(access, index + 1)),
                    3_000
            )) {
                Logger.printDebug(
                        () -> "audio/video switch: playback did not advance to " + targetId);
                return false;
            }

            removePrevious(access, currentId);
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "switchInQueue failure", ex);
            return false;
        }
    }

    private static void removePrevious(QueueAccess access, String currentId) {
        try {
            Executor executor = access.patch_atvExecutor();
            if (executor == null) return;
            runOnQueueExecutor(executor, () -> {
                Object[] items = access.patch_atvItems();
                int index = access.patch_atvCurrentIndex();
                Object previous = null;
                if (items != null) {
                    if (index - 1 >= 0 && index - 1 < items.length
                            && currentId.equals(access.patch_atvVideoId(items[index - 1]))) {
                        previous = items[index - 1];
                    } else {
                        for (Object item : items) {
                            if (currentId.equals(access.patch_atvVideoId(item))) {
                                previous = item;
                                break;
                            }
                        }
                    }
                }
                if (previous != null) {
                    access.patch_atvRemove(previous);
                } else {
                    Logger.printDebug(
                            () -> "audio/video switch: previous queue item not found");
                }
            });
        } catch (Exception ex) {
            Logger.printException(() -> "removePrevious failure", ex);
        }
    }

    static String videoAt(QueueAccess access, int index) {
        Object[] items = access.patch_atvItems();
        if (items == null || index < 0 || index >= items.length) return null;
        return access.patch_atvVideoId(items[index]);
    }

    /** Native queue mutations only ever run on YouTube Music's own queue executor. */
    static void runOnQueueExecutor(Executor executor, Runnable task)
            throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        executor.execute(() -> {
            try {
                task.run();
            } catch (Exception ex) {
                Logger.printException(() -> "audio/video switch: queue task failed", ex);
            } finally {
                latch.countDown();
            }
        });
        if (!latch.await(5, TimeUnit.SECONDS)) {
            Logger.printDebug(() -> "audio/video switch: queue task timed out");
        }
    }

    /**
     * Waits for the condition, checks again whenever the queue changes.
     */
    static boolean await(Condition condition, long timeoutMs) {
        long deadline = SystemClock.uptimeMillis() + timeoutMs;
        while (true) {
            try {
                if (condition.ok()) return true;
            } catch (Exception ex) {
                Logger.printException(() -> "audio/video switch: queue poll failed", ex);
                return false;
            }
            long remaining = deadline - SystemClock.uptimeMillis();
            if (remaining <= 0) return false;
            try {
                synchronized (queueChanged) {
                    queueChanged.wait(Math.min(remaining, MAX_WAIT_FOR_QUEUE_CHANGE_MILLISECONDS));
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    /**
     * Dispatches a media key event via AudioManager. This is the same mechanism used by Bluetooth
     * headsets and does not require any special permissions. Both ACTION_DOWN and ACTION_UP are
     * sent, as some players ignore events without a matching up event.
     */
    private static void dispatchMediaKeyEvent(Context context) {
        if (context.getSystemService(Context.AUDIO_SERVICE) instanceof AudioManager audioManager) {
            try {
                long now = SystemClock.uptimeMillis();
                audioManager.dispatchMediaKeyEvent(
                        new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT, 0));
                audioManager.dispatchMediaKeyEvent(
                        new KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_NEXT, 0));
            } catch (Exception ex) {
                Logger.printException(() -> "dispatchMediaKeyEvent failure", ex);
            }
        }
    }

    private static void openWatch(Context context, String videoId) {
        Utils.runOnMainThread(() -> {
            try {
                Intent intent = new Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://music.youtube.com/watch?v=" + videoId)
                );
                intent.setPackage(context.getPackageName());
                if (!(context instanceof Activity)) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                }
                context.startActivity(intent);
                Logger.printDebug(() -> "audio/video switch: opened " + videoId);
            } catch (Exception ex) {
                Logger.printException(() -> "openWatch failure", ex);
            }
        });
    }

    // region Background search

    private static boolean isBackgroundSearchEnabled() {
        return Settings.ENABLE_AUDIO_VIDEO_SWITCH.get() && Settings.AUDIO_VIDEO_BACKGROUND_SEARCH.get();
    }

    /**
     * Searches the other version of the track, so the switch needs no search and shows if a music video exists.
     */
    private static void searchInBackground(String videoId) {
        Utils.runOnMainThread(FoundVideoDot::update);
        Utils.runOnMainThreadDelayed(() -> {
            // A switched track returns to the version it was switched from.
            if (!videoId.equals(VideoInformation.getVideoId()) || searchedTracks.containsKey(videoId)
                    || switchedVersions.containsKey(videoId)) {
                return;
            }
            if (Settings.AUDIO_VIDEO_BACKGROUND_SEARCH_WIFI_ONLY.get()
                    && Utils.getNetworkType() != Utils.NetworkType.OTHER) {
                Logger.printDebug(() -> "audio/video switch: not searching " + videoId + " on mobile data");
                return;
            }

            Utils.runOnBackgroundThread(() -> {
                try {
                    Track track = loadTrack(videoId);
                    if (track == null || track.type.isEmpty()) {
                        Logger.printDebug(() -> "audio/video switch: " + videoId + " not in up next");
                        return;
                    }
                    String otherId = findOtherVersion(track, isAudio(track.type));
                    Logger.printDebug(() -> "audio/video switch: searched " + videoId + " -> " + otherId);
                    searchedTracks.put(videoId, new SearchedTrack(track.type, otherId));
                    Utils.runOnMainThread(FoundVideoDot::update);
                } catch (IOException ex) {
                    Logger.printInfo(() -> "audio/video switch: background search failed", ex);
                } catch (Exception ex) {
                    Logger.printException(() -> "searchInBackground failure", ex);
                }
            });
        }, BACKGROUND_SEARCH_DELAY_MILLISECONDS);
    }

    /**
     * Injection point.
     */
    public static void onSwitchViewInflated(View switchView) {
        if (!isBackgroundSearchEnabled()) return;
        try {
            FoundVideoDot.add(switchView);
        } catch (Exception ex) {
            Logger.printException(() -> "onSwitchViewInflated failure", ex);
        }
    }

    /**
     * Dot on the video side of the switch, if a music video of the song was found.
     */
    private static final class FoundVideoDot extends Drawable {
        private static final int DOT_COLOR = 0xFF43A047;
        private static final float DOT_RADIUS_DIP = 2.5f;

        private static final int VIDEO_ICON_ID = ResourceUtils.getIdIdentifier("video_icon");
        private static final int VIDEO_TEXT_ID = ResourceUtils.getIdIdentifier("video_text");

        /** Main thread only. */
        private static final Set<View> views = Collections.newSetFromMap(new WeakHashMap<>());

        /** Main thread only. */
        private static boolean visible;

        private final View view;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private FoundVideoDot(View view) {
            this.view = view;
            paint.setColor(DOT_COLOR);
        }

        static void add(View switchView) {
            // The icon or the label is shown, depending on the app version and a server flag.
            for (int id : new int[]{VIDEO_ICON_ID, VIDEO_TEXT_ID}) {
                View view = switchView.findViewById(id);
                if (view == null) continue;
                view.getOverlay().add(new FoundVideoDot(view));
                views.add(view);
            }
        }

        static void update() {
            SearchedTrack searched = searchedTracks.get(VideoInformation.getVideoId());
            boolean show = searched != null && isAudio(searched.type) && searched.otherId != null;
            if (visible == show) return;
            visible = show;
            for (View view : views) {
                view.invalidate();
            }
        }

        /**
         * The icon or the text, in the coordinates of the view.
         */
        private RectF contentBounds() {
            RectF bounds = new RectF(0, 0, view.getWidth(), view.getHeight());
            if (view instanceof ImageView image && image.getDrawable() != null) {
                bounds.set(image.getDrawable().getBounds());
                image.getImageMatrix().mapRect(bounds);
                bounds.offset(image.getPaddingLeft(), image.getPaddingTop());
            } else if (view instanceof TextView text && text.getLayout() != null) {
                Layout layout = text.getLayout();
                bounds.set(layout.getLineLeft(0), layout.getLineTop(0),
                        layout.getLineRight(0), layout.getLineBottom(0));
                bounds.offset(text.getTotalPaddingLeft(), text.getTotalPaddingTop());
            }
            return bounds;
        }

        @Override
        public void draw(Canvas canvas) {
            if (!visible) return;
            RectF bounds = contentBounds();
            float radius = DOT_RADIUS_DIP * view.getResources().getDisplayMetrics().density;
            float x = view.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? bounds.left : bounds.right;
            canvas.drawCircle(x, bounds.top, radius, paint);
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    // endregion

    // region Finding the other version

    /**
     * The track as shown in the up next panel, with the other versions the app links to it.
     */
    @Nullable
    private static Track loadTrack(String videoId) throws Exception {
        JSONObject response = requestJson(NEXT_URL, WEB_CLIENT_NAME, WEB_CLIENT_VERSION,
                new JSONObject().put("videoId", videoId).put("isAudioOnly", true));

        List<JSONObject> wrappers = new ArrayList<>();
        collect(response, "playlistPanelVideoWrapperRenderer", wrappers);
        for (JSONObject wrapper : wrappers) {
            List<JSONObject> versions = new ArrayList<>();
            versions.add(child(wrapper, "primaryRenderer", "playlistPanelVideoRenderer"));
            JSONArray counterparts = wrapper.optJSONArray("counterpart");
            for (int i = 0; counterparts != null && i < counterparts.length(); i++) {
                versions.add(child(counterparts.optJSONObject(i), "counterpartRenderer", "playlistPanelVideoRenderer"));
            }

            Track track = null;
            List<Track> others = new ArrayList<>();
            for (JSONObject row : versions) {
                if (row == null) continue;
                Track version = panelTrack(row, List.of());
                if (videoId.equals(version.videoId)) track = version;
                else others.add(version);
            }
            if (track != null) return panelTrack(rowOf(versions, videoId), others);
        }

        List<JSONObject> rows = new ArrayList<>();
        collect(response, "playlistPanelVideoRenderer", rows);
        JSONObject row = rowOf(rows, videoId);
        return row == null ? null : panelTrack(row, List.of());
    }

    @Nullable
    private static JSONObject rowOf(List<JSONObject> rows, String videoId) {
        for (JSONObject row : rows) {
            if (row != null && videoId.equals(row.optString("videoId"))) return row;
        }
        return null;
    }

    private static Track panelTrack(JSONObject row, List<Track> counterparts) {
        JSONObject endpoint = child(row, "navigationEndpoint", "watchEndpoint");
        JSONObject byline = row.optJSONObject("longBylineText");
        JSONArray runs = byline == null ? null : byline.optJSONArray("runs");
        JSONObject firstRun = runs == null ? null : runs.optJSONObject(0);
        return new Track(
                row.optString("videoId"),
                endpoint == null ? "" : musicVideoType(endpoint),
                flatten(row.opt("title"), 0),
                firstRun == null ? "" : firstRun.optString("text"),
                counterparts
        );
    }

    /**
     * The version the app links to the track, otherwise a search result with the same title.
     */
    @Nullable
    private static String findOtherVersion(@Nullable Track current, boolean toVideo) throws Exception {
        if (current == null || current.title.trim().isEmpty()) return null;

        for (Track version : current.counterparts) {
            if (VideoInformation.isVideoId(version.videoId) && !version.type.isEmpty()
                    && isAudio(version.type) != toVideo) {
                Logger.printDebug(() -> "audio/video switch: linked version " + version.videoId);
                return version.videoId;
            }
        }

        JSONObject response = requestJson(SEARCH_URL, ANDROID_CLIENT_NAME, ANDROID_CLIENT_VERSION,
                new JSONObject().put("query", buildQuery(current.title, current.artist)));
        Map<String, Track> items = new LinkedHashMap<>();
        collectItems(response, "", items);

        Track best = null;
        double bestScore = -1.0d;
        for (Track item : items.values()) {
            if (current.videoId.equals(item.videoId) || item.type.isEmpty()
                    || isAudio(item.type) == toVideo || !sameVersion(current.title, item.title)) {
                continue;
            }
            double itemScore = score(current.title, item.title);
            if (itemScore > bestScore) {
                bestScore = itemScore;
                best = item;
            }
        }
        String resolved = best == null || bestScore < MIN_MATCH_SCORE ? null : best.videoId;
        final double resolvedScore = bestScore;
        Logger.printDebug(() -> "audio/video switch: " + current.videoId + " -> " + resolved
                + " score: " + resolvedScore);
        return resolved;
    }

    private static String buildQuery(String title, String artist) {
        StringBuilder query = new StringBuilder(stripDecorations(title).trim());
        String channel = stripDecorations(artist)
                .replaceFirst("(?i)\\s*-\\s*Topic\\s*$", "")
                .replaceFirst("(?i)\\s*VEVO\\s*$", "")
                .trim();
        if (!channel.isEmpty() && !channel.equalsIgnoreCase(query.toString())) {
            if (Utils.isNotEmpty(query)) query.append(' ');
            query.append(channel);
        }
        return query.toString().replaceAll("\\s+", " ").trim();
    }

    private static String stripDecorations(String value) {
        if (value == null) return "";
        return value.replaceAll("\\s*[(\\[].*?[)\\]]", " ");
    }

    /**
     * A live, remix or other version is a different recording than the original.
     */
    private static boolean sameVersion(String expected, String actual) {
        return versionWords(expected).equals(versionWords(actual));
    }

    private static Set<String> versionWords(String title) {
        Set<String> words = new LinkedHashSet<>();
        for (String word : title.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (VERSION_WORDS.contains(word)) words.add(word);
        }
        return words;
    }

    private static double score(String expected, String actual) {
        String left = normalize(expected);
        String right = normalize(actual);
        if (left.isEmpty() || right.isEmpty()) return 0.0d;
        if (left.contains(right) || right.contains(left)) return FULL_MATCH_SCORE;
        Set<String> a = new LinkedHashSet<>(Arrays.asList(left.split(" ")));
        Set<String> b = new LinkedHashSet<>(Arrays.asList(right.split(" ")));
        int common = 0;
        for (String token : a) {
            if (b.contains(token)) common++;
        }
        return (double) common / Math.min(a.size(), b.size());
    }

    static String normalize(String value) {
        String text = stripDecorations(value).toLowerCase(Locale.ROOT);
        // Keep letters of every script.
        text = text.replaceAll("[^\\p{L}\\p{N} ]+", " ");
        return text.replaceAll("\\s+", " ").trim();
    }

    @Nullable
    private static JSONObject child(@Nullable JSONObject object, String... names) {
        for (String name : names) {
            if (object == null) return null;
            object = object.optJSONObject(name);
        }
        return object;
    }

    private static void collect(Object node, String key, List<JSONObject> out) {
        if (node instanceof JSONObject object) {
            JSONObject match = object.optJSONObject(key);
            if (match != null) {
                out.add(match);
                return;
            }
            Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                collect(object.opt(keys.next()), key, out);
            }
        } else if (node instanceof JSONArray array) {
            for (int i = 0; i < array.length(); i++) {
                collect(array.opt(i), key, out);
            }
        }
    }

    private static void collectItems(Object node, String nearestTitle, Map<String, Track> out) {
        if (node instanceof JSONObject object) {
            String ownTitle = directTitle(object);
            if (!ownTitle.isEmpty()) nearestTitle = ownTitle;

            Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Object value = object.opt(key);
                if ("watchEndpoint".equals(key) && value instanceof JSONObject endpoint) {
                    addEndpoint(endpoint, nearestTitle, out);
                } else {
                    collectItems(value, nearestTitle, out);
                }
            }
        } else if (node instanceof JSONArray array) {
            for (int i = 0; i < array.length(); i++) {
                collectItems(array.opt(i), nearestTitle, out);
            }
        }
    }

    private static void addEndpoint(JSONObject endpoint, String nearestTitle, Map<String, Track> out) {
        String videoId = endpoint.optString("videoId", "");
        if (!VideoInformation.isVideoId(videoId)) return;
        String type = musicVideoType(endpoint);

        Track existing = out.get(videoId);
        if (existing == null) {
            out.put(videoId, new Track(videoId, type, nearestTitle, "", List.of()));
        } else if (existing.type.isEmpty() || existing.title.isEmpty()) {
            out.put(videoId, new Track(videoId,
                    existing.type.isEmpty() ? type : existing.type,
                    existing.title.isEmpty() ? nearestTitle : existing.title,
                    "", List.of()));
        }
    }

    static String musicVideoType(JSONObject endpoint) {
        JSONObject configs = endpoint.optJSONObject("watchEndpointMusicSupportedConfigs");
        if (configs == null) return "";
        JSONObject musicConfig = configs.optJSONObject("watchEndpointMusicConfig");
        return musicConfig == null ? "" : musicConfig.optString("musicVideoType", "");
    }

    private static String directTitle(JSONObject object) {
        String[] keys = {"title", "flexColumns", "primaryText", "secondaryText"};
        for (String key : keys) {
            if (!object.has(key)) continue;
            String text = flatten(object.opt(key), 0);
            if (!text.isEmpty()) return text;
        }
        return "";
    }

    private static String flatten(Object value, int depth) {
        if (depth > 8) return "";
        if (value instanceof String string) return string;
        if (value instanceof JSONObject object) {
            if (object.has("simpleText")) return object.optString("simpleText", "");
            for (String key : new String[]{"runs", "flexColumns", "text"}) {
                if (!object.has(key)) continue;
                String text = flatten(object.opt(key), depth + 1);
                if (!text.isEmpty()) return text;
            }
            return "";
        }
        if (value instanceof JSONArray array) {
            StringBuilder builder = new StringBuilder();
            for (int i = 0, length = array.length(); i < length; i++) {
                String text = flatten(array.opt(i), depth + 1);
                if (text.isEmpty()) continue;
                if (Utils.isNotEmpty(builder)) builder.append(' ');
                builder.append(text);
            }
            return builder.toString();
        }
        return "";
    }

    private static JSONObject requestJson(String url, String clientName, String clientVersion,
                                          JSONObject payload) throws Exception {
        HttpURLConnection connection = Requester.openConnection(url);
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(15_000);
        connection.setRequestProperty("User-Agent", USER_AGENT);

        JSONObject client = new JSONObject()
                .put("clientName", clientName)
                .put("clientVersion", clientVersion)
                .put("hl", "en")
                .put("gl", "US");
        if (ANDROID_CLIENT_NAME.equals(clientName)) client.put("androidSdkVersion", 34);
        byte[] body = payload.put("context", new JSONObject().put("client", client))
                .toString()
                .getBytes(StandardCharsets.UTF_8);
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        try (OutputStream output = connection.getOutputStream()) {
            output.write(body);
        }

        final int status = connection.getResponseCode();
        if (status < 400) {
            return Requester.parseJSONObject(connection);
        }
        return new JSONObject(Requester.parseErrorString(connection));
    }

    // endregion
}
