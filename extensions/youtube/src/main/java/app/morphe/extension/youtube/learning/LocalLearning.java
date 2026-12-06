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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    /**
     * What was watched is handed to the engine after this much more playback, so that closing the app
     * loses at most this much. The engine counts a video once however often it is told.
     */
    private static final long CHECKPOINT_WATCHED_MILLISECONDS = 20_000;

    private static final Object LOCK = new Object();
    private static final Object WRITE_LOCK = new Object();
    private static final LearningEngine engine = new LearningEngine();
    private static final AtomicBoolean saveQueued = new AtomicBoolean();
    private static boolean loaded;

    private static final class Session {
        final String videoId;
        /** Title of the previous video. A title equal to this is not yet the title of this video. */
        final String staleTitle;
        final boolean ignored;
        /** Identifies this sitting for the engine, which joins the sittings of one video. */
        final long sittingId = System.currentTimeMillis();
        /** Part of the week when the video was opened, not when it was left. */
        final int bucket = currentTimeBucket();
        String title = "";
        String channel = "";
        long lengthMs;
        long watchedMs;
        /** Playback time already given to the engine, or -1 if nothing was given yet. */
        long settledMs = -1;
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
            Logger.printDebug(() -> "Local learning enabled: hiding=" + Settings.LOCAL_LEARNING_HIDE_HOME.get()
                    + " strictness=" + Settings.LOCAL_LEARNING_STRICTNESS.get()
                    + " minVideos=" + Settings.LOCAL_LEARNING_MIN_VIDEOS.get());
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

            if (s.watchedMs - Math.max(0, s.settledMs) >= CHECKPOINT_WATCHED_MILLISECONDS) {
                settle(s);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "videoTimeChanged failure", ex);
        }
    }

    private static void videoStateChanged(VideoState state) {
        try {
            if (state == VideoState.ENDED) {
                finishSession();
            } else if (state == VideoState.PAUSED) {
                // The app can be closed while paused, and then nothing else runs.
                final Session s = session;
                if (s != null && settle(s)) {
                    saveNow();
                }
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
        if (s != null) {
            settle(s);
        }
    }

    /**
     * Gives the engine what was watched so far. Can be repeated while the video plays: the engine adds
     * only what the new playback changes, and a video watched in several sittings is one lesson.
     *
     * @return If the engine was given something new.
     */
    private static boolean settle(Session s) {
        if (s.ignored || s.title.isEmpty() || s.lengthMs <= 0 || s.watchedMs == s.settledMs) {
            return false;
        }
        s.settledMs = s.watchedMs;

        synchronized (LOCK) {
            ensureLoaded();
            engine.learnFromWatch(s.videoId, s.title, LearningEngine.cleanKey(s.channel), s.bucket,
                    s.sittingId, s.watchedMs, s.lengthMs, System.currentTimeMillis());
            decisions.clear();
        }
        Logger.printDebug(() -> "Learned watch " + s.watchedMs + "/" + s.lengthMs
                + " ms channel=[" + s.channel + "] from: " + s.title);
        scheduleSave();
        return true;
    }

    /**
     * @return If the feed is set to hide videos that closely match what was repeatedly skipped.
     */
    static boolean isHidingEnabled() {
        return ENABLED && Settings.LOCAL_LEARNING_HIDE_HOME.get();
    }

    /**
     * YouTube builds a card from nested layout items and asks about the same card once for each level, and
     * again when it scrolls back into view. The answer for a card is kept for this long, so each card is
     * scored once. It is short so that a changed setting or a new lesson is not ignored for long.
     */
    private static final long DECISION_TTL_MILLISECONDS = 30_000;
    private static final int MAX_DECISIONS = 256;
    private static final int DECISIONS_INITIAL_CAPACITY = 64;
    private static final float DECISIONS_LOAD_FACTOR = 0.75f;
    /** Counted words are saved after this many new cards, not on every card, so scrolling does not write the file. */
    private static final int SAVE_EVERY_OBSERVATIONS = 25;
    private static int unsavedObservations;

    /** Debug-only counters so "ran, found nothing" is distinguishable from "never ran". */
    private static int evaluations;
    private static int hides;
    private static final int EVALUATION_LOG_EVERY = 100;

    /**
     * Hard caps so a wrong model can never blank the Home feed. The filter streams cards and has no
     * page boundary, so the caps apply over a rolling window of the last cards that were scored:
     * hide at most 40% of the window, always keep at least 6 shown, and pause hiding until the app
     * restarts if more than half the window was hidden. All three apply; the strictest wins.
     */
    private static final int HIDE_WINDOW_SIZE = 100;
    private static final double HIDE_WINDOW_MAX_HIDDEN_FRACTION = 0.40;
    private static final int HIDE_WINDOW_MIN_VISIBLE = 6;
    private static final double HIDE_WINDOW_PAUSE_FRACTION = 0.50;
    private static final boolean[] hideWindow = new boolean[HIDE_WINDOW_SIZE];
    private static int hideWindowIndex;
    private static int hideWindowCount;
    private static int hideWindowHidden;
    private static boolean hidingPaused;

    /** Guarded by {@link #LOCK}. */
    private static boolean applyHideCaps(boolean wanted) {
        if (hidingPaused) {
            return false;
        }
        boolean hide = wanted;
        if (hide) {
            final int count = Math.min(HIDE_WINDOW_SIZE, hideWindowCount + 1);
            final int hidden = hideWindowHidden + 1;
            final int visible = count - hidden;
            final int maxHidden = (int) Math.floor(HIDE_WINDOW_MAX_HIDDEN_FRACTION * count);
            if (hidden > maxHidden || visible < HIDE_WINDOW_MIN_VISIBLE) {
                hide = false;
            }
        }
        recordHideWindow(hide);
        return hide;
    }

    /** Guarded by {@link #LOCK}. */
    private static void recordHideWindow(boolean hidden) {
        if (hideWindowCount == HIDE_WINDOW_SIZE && hideWindow[hideWindowIndex]) {
            hideWindowHidden--; // Evict the oldest decision before overwriting it.
        }
        hideWindow[hideWindowIndex] = hidden;
        if (hidden) {
            hideWindowHidden++;
        }
        hideWindowIndex = (hideWindowIndex + 1) % HIDE_WINDOW_SIZE;
        if (hideWindowCount < HIDE_WINDOW_SIZE) {
            hideWindowCount++;
        }
        if (hideWindowCount == HIDE_WINDOW_SIZE
                && hideWindowHidden > HIDE_WINDOW_PAUSE_FRACTION * hideWindowCount) {
            hidingPaused = true;
            Logger.printException(() -> "Local learning paused after hiding "
                    + hideWindowHidden + " of the last " + hideWindowCount + " cards");
        }
    }

    private static final class Decision {
        final boolean hide;
        final long expires;

        Decision(boolean hide, long expires) {
            this.hide = hide;
            this.expires = expires;
        }
    }

    /** Guarded by {@link #LOCK}. Least recently used cards are dropped first. */
    private static final LinkedHashMap<String, Decision> decisions =
            new LinkedHashMap<String, Decision>(DECISIONS_INITIAL_CAPACITY, DECISIONS_LOAD_FACTOR, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Decision> eldest) {
                    return size() > MAX_DECISIONS;
                }
            };

    /**
     * @param contextText The line below the title of a video, which shows the channel.
     */
    static boolean shouldHide(String title, String contextText) {
        try {
            final long now = System.currentTimeMillis();
            final String key = title + '\u0000' + contextText;
            synchronized (LOCK) {
                ensureLoaded();
                final Decision cached = decisions.get(key);
                if (cached != null && cached.expires > now) {
                    return cached.hide;
                }

                // First time this card is seen. Count its words so that words found in every title,
                // in any language, stop counting as interests.
                engine.observe(title);
                final double score = engine.score(title, contextText, currentTimeBucket(), now);
                // A blocked channel is hidden right away, with no minimum of watched videos.
                final boolean wanted = engine.isBlocked(contextText)
                        || engine.shouldHide(score, Settings.LOCAL_LEARNING_STRICTNESS.get(),
                        Settings.LOCAL_LEARNING_MIN_VIDEOS.get());
                // Hard caps so a wrong model can never blank the Home feed.
                final boolean hide = applyHideCaps(wanted);
                decisions.put(key, new Decision(hide, now + DECISION_TTL_MILLISECONDS));

                evaluations++;
                if (hide) {
                    hides++;
                    Logger.printDebug(() -> "Hid video, score: " + score + " title: " + title);
                }
                // Heartbeat so a working filter with nothing to hide is not mistaken for one that
                // never ran. The per-card line stays on hides only; this is every EVALUATION_LOG_EVERY cards.
                if (evaluations % EVALUATION_LOG_EVERY == 0) {
                    Logger.printDebug(() -> "Local learning evaluated " + evaluations + " cards, hid " + hides);
                }

                if (++unsavedObservations >= SAVE_EVERY_OBSERVATIONS) {
                    unsavedObservations = 0;
                    scheduleSave();
                }
                return hide;
            }
        } catch (Exception ex) {
            // Fail open: a scoring failure must show the card, never hide it.
            Logger.printException(() -> "shouldHide failure", ex);
            return false;
        }
    }

    // region Managing what was learned

    private static final int MAX_IMPORT_CHARACTERS = 4_000_000;

    /**
     * @param skipped True for what was skipped, false for what was liked.
     */
    public static List<LearningEngine.Learned> getLearned(boolean skipped, int count) {
        synchronized (LOCK) {
            ensureLoaded();
            return engine.topLearned(skipped, count, System.currentTimeMillis());
        }
    }

    /**
     * @param key {@link LearningEngine.Learned#key}.
     */
    public static void forget(String key) {
        synchronized (LOCK) {
            ensureLoaded();
            engine.forget(key);
            decisions.clear();
        }
        scheduleSave();
    }

    /** Deletes the learned profile now, without waiting for a restart. */
    public static void eraseNow() {
        if (!ENABLED) return;
        synchronized (LOCK) {
            engine.clear();
            decisions.clear();
            loaded = true; // Nothing left to load; do not read the old file again.
        }
        Utils.runOnBackgroundThread(() -> {
            synchronized (WRITE_LOCK) {
                final File file = getFile();
                if (file.exists() && !file.delete()) {
                    Logger.printException(() -> "Could not delete learning data");
                }
            }
        });
        Logger.printDebug(() -> "Local learning data erased");
    }

    public static void blockChannel(String channelName) {
        synchronized (LOCK) {
            ensureLoaded();
            engine.blockChannel(channelName);
            decisions.clear();
        }
        scheduleSave();
    }

    public static void unblockChannel(String channelName) {
        synchronized (LOCK) {
            ensureLoaded();
            engine.unblockChannel(channelName);
            decisions.clear();
        }
        scheduleSave();
    }

    public static List<String> getBlockedChannels() {
        synchronized (LOCK) {
            ensureLoaded();
            return engine.getBlockedChannels();
        }
    }

    /**
     * @return Numbers about how the user watches, for the taste screen.
     */
    public static TasteProfile.Snapshot getTaste() {
        synchronized (LOCK) {
            ensureLoaded();
            return engine.taste(currentTimeBucket(), System.currentTimeMillis());
        }
    }

    /**
     * @return The whole profile as text. It holds the words and channels of what was watched.
     */
    public static String exportProfile() {
        synchronized (LOCK) {
            ensureLoaded();
            return engine.serialize();
        }
    }

    /**
     * Replaces the profile. Nothing changes if the text is not a profile.
     *
     * @return If the text was a profile.
     */
    public static boolean importProfile(String data) {
        if (data == null || data.length() > MAX_IMPORT_CHARACTERS) {
            return false;
        }
        // Text pasted from Windows or a chat app can have other line endings.
        final String text = data.replace("\r\n", "\n").replace('\r', '\n').trim() + "\n";
        if (!new LearningEngine().deserialize(text)) {
            return false;
        }
        synchronized (LOCK) {
            ensureLoaded();
            engine.deserialize(text);
            decisions.clear();
        }
        scheduleSave();
        return true;
    }

    // endregion

    private static int currentTimeBucket() {
        final Calendar calendar = Calendar.getInstance();
        final int day = calendar.get(Calendar.DAY_OF_WEEK);
        return LearningEngine.timeBucket(calendar.get(Calendar.HOUR_OF_DAY),
                day == Calendar.SATURDAY || day == Calendar.SUNDAY);
    }

    // region Persistence

    private static File getFile() {
        // noBackupFilesDir keeps the profile out of Auto Backup and device transfer.
        return new File(Utils.getContext().getNoBackupFilesDir(), FILE_NAME);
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
            } else {
                Logger.printDebug(() -> "Learning data loaded: entries=" + engine.getEntryCount()
                        + " events=" + engine.getEventCount());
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
            writeFile();
        }), SAVE_DELAY_MILLISECONDS);
    }

    /** Saves without the delay of {@link #scheduleSave()}, for when the app may be closed next. */
    private static void saveNow() {
        Utils.runOnBackgroundThread(LocalLearning::writeFile);
    }

    private static void writeFile() {
        final String data;
        synchronized (LOCK) {
            data = engine.serialize();
        }
        // A delayed save and a save on pause can run at the same time, and share one temp file.
        synchronized (WRITE_LOCK) {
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
        }
    }

    // endregion
}
