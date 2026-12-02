/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.learning;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Calendar;
import java.util.concurrent.atomic.AtomicBoolean;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.VideoState;

/**
 * Local learning runtime. Watches how long videos are played, teaches {@link LearningEngine},
 * and keeps the profile in a private file of the app. Nothing leaves the device.
 */
@SuppressWarnings("unused")
public final class LocalLearning {

    /**
     * Changing the setting requires an app restart. When disabled, every hook returns
     * immediately and nothing is read or written.
     */
    static final boolean ENABLED = Settings.LOCAL_LEARNING.get();

    private static final String FILE_NAME = "morphe_local_learning.txt";
    private static final long SAVE_DELAY_MILLISECONDS = 5000;

    /**
     * Video time updates further apart than this are not continuous playback, such as seeking.
     */
    private static final long MAX_CONTINUOUS_STEP_MILLISECONDS = 5000;

    private static final Object LOCK = new Object();
    private static final LearningEngine engine = new LearningEngine();
    private static final AtomicBoolean saveQueued = new AtomicBoolean();
    private static boolean loaded;

    private static final class Session {
        final String videoId;
        /** Title of the previous video. A title equal to this is not yet the title of this video. */
        final String staleTitle;
        final boolean ignored;
        String title = "";
        String channel = "";
        long lengthMs;
        long watchedMs;
        long lastTime = -1;

        Session(String videoId, String staleTitle, boolean ignored) {
            this.videoId = videoId;
            this.staleTitle = staleTitle;
            this.ignored = ignored;
        }
    }

    private static Session session;

    static {
        if (ENABLED) {
            VideoState.getOnChange().addObserver(LocalLearning::videoStateChanged);
        }
    }

    /**
     * Injection point. Called repeatedly while a video plays.
     *
     * @param time Playback time in milliseconds.
     */
    public static void videoTimeChanged(long time) {
        if (!ENABLED) return;
        try {
            final String videoId = VideoInformation.getVideoId();
            if (videoId.isEmpty()) {
                return;
            }

            Session s = session;
            if (s == null || !s.videoId.equals(videoId)) {
                final String stale = s != null ? s.title : "";
                finishSession();
                // Shorts and live streams have no usable watch fraction.
                final boolean ignored = VideoInformation.lastVideoIdIsShort()
                        || VideoInformation.isLiveStream();
                s = new Session(videoId, stale, ignored);
                session = s;
            }
            if (s.ignored) {
                return;
            }

            if (s.title.isEmpty()) {
                final String title = VideoInformation.getVideoTitle();
                if (title != null && !title.isEmpty() && !title.equals(s.staleTitle)) {
                    s.title = title;
                    s.channel = VideoInformation.getChannelName();
                }
            }
            if (s.lengthMs <= 0) {
                s.lengthMs = VideoInformation.getVideoLength();
            }

            if (s.lastTime >= 0) {
                final long step = time - s.lastTime;
                if (step > 0 && step <= MAX_CONTINUOUS_STEP_MILLISECONDS) {
                    s.watchedMs += step;
                }
            }
            s.lastTime = time;
        } catch (Exception ex) {
            Logger.printException(() -> "videoTimeChanged failure", ex);
        }
    }

    private static void videoStateChanged(VideoState state) {
        try {
            if (state == VideoState.ENDED) {
                finishSession();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "videoStateChanged failure", ex);
        }
    }

    /**
     * Teaches the engine from the video that was just played, and forgets it.
     */
    private static void finishSession() {
        final Session s = session;
        session = null;
        if (s == null || s.ignored || s.title.isEmpty()) {
            return;
        }

        final double signal = LearningEngine.signalForWatch(s.watchedMs, s.lengthMs);
        if (signal == 0) {
            return;
        }

        synchronized (LOCK) {
            ensureLoaded();
            engine.learn(s.title, LearningEngine.cleanKey(s.channel), signal,
                    currentTimeBucket(), System.currentTimeMillis());
        }
        Logger.printDebug(() -> "Learned signal " + signal + " from: " + s.title);
        scheduleSave();
    }

    /**
     * @return If the feed is set to hide videos that closely match what was repeatedly skipped.
     */
    static boolean isHidingEnabled() {
        return ENABLED && Settings.LOCAL_LEARNING_HIDE_HOME.get();
    }

    /**
     * @param contextText The line below the title of a video, which shows the channel.
     */
    static boolean shouldHide(String title, String contextText) {
        synchronized (LOCK) {
            ensureLoaded();
            final double score = engine.score(title, contextText, currentTimeBucket(), System.currentTimeMillis());
            return engine.shouldHide(score, Settings.LOCAL_LEARNING_STRICTNESS.get(),
                    Settings.LOCAL_LEARNING_MIN_VIDEOS.get());
        }
    }

    private static int currentTimeBucket() {
        final Calendar calendar = Calendar.getInstance();
        final int day = calendar.get(Calendar.DAY_OF_WEEK);
        return LearningEngine.timeBucket(calendar.get(Calendar.HOUR_OF_DAY),
                day == Calendar.SATURDAY || day == Calendar.SUNDAY);
    }

    // region Persistence

    private static File getFile() {
        return new File(Utils.getContext().getFilesDir(), FILE_NAME);
    }

    /**
     * Must be called while holding {@link #LOCK}.
     */
    private static void ensureLoaded() {
        if (loaded) {
            return;
        }
        loaded = true;

        final File file = getFile();
        if (Settings.LOCAL_LEARNING_ERASE.get()) {
            engine.clear();
            if (file.exists() && !file.delete()) {
                Logger.printException(() -> "Could not delete learning data");
            }
            Settings.LOCAL_LEARNING_ERASE.save(false);
            return;
        }

        if (!file.exists()) {
            return;
        }
        try {
            final String data = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            if (!engine.deserialize(data)) {
                Logger.printException(() -> "Learning data is not valid and was reset");
            }
        } catch (IOException ex) {
            Logger.printException(() -> "Could not read learning data", ex);
        }
    }

    private static void scheduleSave() {
        if (!saveQueued.compareAndSet(false, true)) {
            return;
        }
        Utils.runOnMainThreadDelayed(() -> Utils.runOnBackgroundThread(() -> {
            saveQueued.set(false);
            final String data;
            synchronized (LOCK) {
                data = engine.serialize();
            }
            final File file = getFile();
            final File temp = new File(file.getParentFile(), FILE_NAME + ".tmp");
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(data.getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            } catch (IOException ex) {
                Logger.printException(() -> "Could not write learning data", ex);
                return;
            }
            if (!temp.renameTo(file)) {
                Logger.printException(() -> "Could not replace learning data");
            }
        }), SAVE_DELAY_MILLISECONDS);
    }

    // endregion
}
