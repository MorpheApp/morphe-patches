/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original implementation. The idea of an on-device, privacy-first recommendation profile
 * is inspired by Flow (https://github.com/Flow-Tube/Flow), no Flow code is used.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.learning;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import androidx.annotation.Nullable;

/**
 * On-device taste profile. Learns from how long videos are watched and scores feed items from
 * their title and channel. Has no Android dependencies so it can be unit tested.
 * <p>
 * The profile only learns what the user rejects by skipping, and what the user finishes. A feed
 * item is only ever hidden when it closely resembles content the user repeatedly skipped.
 * <p>
 * Not thread safe. The caller synchronizes.
 */
public final class LearningEngine {

    /** Weight of an affinity is halved after this many days without new evidence. */
    static final double HALF_LIFE_DAYS = 45.0;
    static final long MILLISECONDS_PER_DAY = 24L * 60 * 60 * 1000;

    static final double MAX_ABS_WEIGHT = 3.0;
    static final double LEARNING_RATE = 0.25;
    /** Channels are a stronger signal than any single word of a title. */
    static final double CHANNEL_MULTIPLIER = 1.6;
    /** Share of the score that comes from the time-of-week profile. */
    static final double TIME_BUCKET_SHARE = 0.35;

    static final int TIME_BUCKETS = 8;
    static final int MAX_ENTRIES = 6000;
    static final int MAX_BLOCKED_CHANNELS = 500;
    /** Weights weaker than this are noise, and are not shown as something that was learned. */
    static final double MIN_SHOWN_WEIGHT = 0.15;
    static final int MIN_CHANNEL_NAME_LENGTH = 3;
    /** Videos shorter than this carry no useful watch-fraction signal. */
    static final long MIN_VIDEO_LENGTH_MS = 60_000;
    /** Watching less than this fraction of a video counts as a skip. */
    static final double SKIP_FRACTION = 0.10;
    static final long SKIP_MAX_WATCHED_MS = 30_000;
    /** A skip is weaker evidence than a finished video: people also bail out of videos they open by mistake. */
    static final double SKIP_SIGNAL = -0.5;
    static final double FINISHED_SIGNAL = 1.0;

    /** A video that was not finished is remembered this many days, so that watching on later still counts as the same video. */
    static final int LEDGER_DAYS = 14;
    static final int MAX_LEDGER_ENTRIES = 200;

    /**
     * Titles that must be seen before the document frequency is trusted. Until then every word counts fully.
     */
    static final int FREQUENCY_MIN_TITLES = 60;
    /** Share of titles a word can appear in before it starts to count less. */
    static final double COMMON_SHARE_START = 0.06;
    /** Share of titles at which a word counts the least. Function words of any language reach this. */
    static final double COMMON_SHARE_FLOOR = 0.20;
    static final double COMMON_MIN_WEIGHT = 0.15;
    static final int MAX_FREQUENCY_ENTRIES = 5000;
    /** Counts are halved when this many titles were seen, so the profile follows what the feed is now. */
    static final int FREQUENCY_WINDOW_TITLES = 20_000;

    private static final String CHANNEL_PREFIX = "c:";
    private static final String TOKEN_PREFIX = "t:";
    private static final String BUCKET_PREFIX = "b";

    private static final class Entry {
        double weight;
        long updatedDay;

        Entry(double weight, long updatedDay) {
            this.weight = weight;
            this.updatedDay = updatedDay;
        }
    }

    private final Map<String, Entry> entries = new HashMap<>();
    private int eventCount;
    /** In how many seen titles each word appeared. Words that appear everywhere say little about a video. */
    private final Map<String, Integer> titleFrequency = new HashMap<>();
    private int titlesSeen;
    /** How videos were watched, for each of the {@link #TIME_BUCKETS} parts of the week. */
    private final WatchTally[] tallies = newTallies();
    /** Channels the user never wants to see in the feed, as clean lowercase names. */
    private final Set<String> blockedChannels = new LinkedHashSet<>();
    /** Unfinished videos and how much of each was watched. */
    private final WatchLedger ledger = new WatchLedger();
    /** Learned channel names. Null if the entries changed since it was built. */
    private List<String> channelNamesCache;

    /**
     * Time of week, as an index 0-7: weekday or weekend, times four parts of the day.
     */
    public static int timeBucket(int hourOfDay, boolean weekend) {
        final int part;
        if (hourOfDay >= 6 && hourOfDay < 12) part = 0;
        else if (hourOfDay >= 12 && hourOfDay < 18) part = 1;
        else if (hourOfDay >= 18) part = 2;
        else part = 3;
        return (weekend ? 4 : 0) + part;
    }

    public int getEventCount() {
        return eventCount;
    }

    public int getEntryCount() {
        return entries.size();
    }

    public void clear() {
        channelNamesCache = null;
        entries.clear();
        titleFrequency.clear();
        blockedChannels.clear();
        for (WatchTally tally : tallies) tally.reset();
        ledger.clear();
        titlesSeen = 0;
        eventCount = 0;
    }

    /**
     * Converts how much of a video was watched into a learning signal in the range -1 to 1.
     *
     * @return Zero if the video gives no usable signal.
     */
    public static double signalForWatch(long watchedMs, long videoLengthMs) {
        if (videoLengthMs < MIN_VIDEO_LENGTH_MS || watchedMs < 0) {
            return 0;
        }
        final double fraction = Math.min(1.0, (double) watchedMs / videoLengthMs);
        if (fraction < SKIP_FRACTION && watchedMs < SKIP_MAX_WATCHED_MS) return SKIP_SIGNAL;
        if (fraction < 0.30) return -0.15;
        if (fraction < 0.60) return 0.30;
        if (fraction < 0.90) return 0.80;
        return FINISHED_SIGNAL;
    }

    /**
     * Records a watch. A zero signal does nothing.
     *
     * @param channelKey Channel name. May be empty.
     */
    public void learn(String title, String channelKey, double signal, int bucket, long nowMs) {
        if (signal == 0) {
            return;
        }
        applySignal(title, channelKey, signal, bucket, nowMs);
        eventCount++;
    }

    /**
     * Teaches from a video that may be watched in several sittings, and may be reported many times while
     * it plays. The video is one lesson however it is split: later calls only add what the extra watching
     * changes. Watching a skipped video to the end turns the skip into a like, and finishing a half watched
     * video later is not counted twice.
     * <p>
     * A new sitting that again ends in a skip counts as another skip, because the video was offered
     * again and rejected again. A finished video that is watched again is a new lesson.
     *
     * @param sittingId  Identifies one sitting, the time from opening the video until leaving it.
     *                   Calls with the same id update that sitting, other ids start a new one.
     * @param sittingWatchedMs Playback time of the whole sitting so far, not only since the last call.
     * @param bucket     Part of the week of the first sitting. Ignored for later sittings.
     */
    public void learnFromWatch(String videoId, String title, String channelKey, int bucket, long sittingId,
                               long sittingWatchedMs, long lengthMs, long nowMs) {
        if (lengthMs < MIN_VIDEO_LENGTH_MS || sittingWatchedMs < 0 || bucket < 0 || bucket >= TIME_BUCKETS
                || !WatchLedger.isValidId(videoId)) {
            return;
        }
        final long day = nowMs / MILLISECONDS_PER_DAY;
        ledger.expire(day);

        WatchLedger.Entry entry = ledger.get(videoId);
        boolean newSitting = false;
        if (entry != null && entry.lengthMs != lengthMs) {
            // Not the same video, such as a recycled id. Start over.
            ledger.remove(videoId);
            entry = null;
        }
        if (entry != null && entry.sittingId != sittingId) {
            if (signalForWatch(entry.watchedMs(), lengthMs) >= FINISHED_SIGNAL) {
                // It was finished, so this is watching it again.
                ledger.remove(videoId);
                entry = null;
            } else {
                entry.startSitting(sittingId);
                newSitting = true;
            }
        }

        final boolean isNew = entry == null;
        if (isNew) {
            entry = new WatchLedger.Entry(bucket, lengthMs, sittingId, day);
        }
        final long oldWatched = entry.watchedMs();
        entry.sittingWatchedMs = Math.max(entry.sittingWatchedMs, sittingWatchedMs);
        final long newWatched = entry.watchedMs();

        final double target = signalForWatch(newWatched, lengthMs);
        final double previous = signalForWatch(oldWatched, lengthMs);
        final double delta;
        if (isNew) {
            delta = target;
        } else if (target > previous) {
            // Watched into a better band. Replace what was taught for the earlier part.
            delta = target - entry.applied;
        } else if (newSitting && target == SKIP_SIGNAL && previous == SKIP_SIGNAL) {
            delta = SKIP_SIGNAL;
        } else {
            delta = 0;
        }

        if (delta != 0) {
            applySignal(title, channelKey, delta, entry.bucket, nowMs);
            entry.applied += delta;
        }
        final WatchTally tally = tallies[entry.bucket];
        if (isNew) {
            eventCount++;
            tally.record(newWatched, lengthMs);
        } else if (newWatched != oldWatched) {
            tally.unrecord(oldWatched, lengthMs);
            tally.record(newWatched, lengthMs);
        }
        entry.day = day;
        ledger.put(videoId, entry);
    }

    int getLedgerSize() {
        return ledger.size();
    }

    private void applySignal(String title, String channelKey, double signal, int bucket, long nowMs) {
        final long day = nowMs / MILLISECONDS_PER_DAY;
        final double delta = LEARNING_RATE * signal;

        // Weights are stored plain. The channel multiplier and the title length
        // normalization are applied only when scoring.
        for (String token : tokenize(title)) {
            final String key = TOKEN_PREFIX + token;
            final double tokenDelta = delta * commonnessWeight(token);
            adjust(key, tokenDelta, day);
            adjust(BUCKET_PREFIX + bucket + key, tokenDelta, day);
        }
        if (!channelKey.isEmpty()) {
            final String key = CHANNEL_PREFIX + channelKey;
            adjust(key, delta, day);
            adjust(BUCKET_PREFIX + bucket + key, delta, day);
        }

        if (entries.size() > MAX_ENTRIES) {
            prune(day);
        }
    }

    /**
     * @param contextText Text that shows the channel, such as the line below the title in a feed.
     *                    A learned channel name that appears in it counts as the channel. May be empty.
     * @return A score from -1 (strongly resembles rejected content) to +1 (resembles liked content).
     */
    public double score(String title, String contextText, int bucket, long nowMs) {
        final long day = nowMs / MILLISECONDS_PER_DAY;
        final List<String> tokens = tokenize(title);
        double global = 0;
        double bucketed = 0;
        if (!tokens.isEmpty()) {
            final double perToken = 1.0 / Math.sqrt(tokens.size());
            for (String token : tokens) {
                final String key = TOKEN_PREFIX + token;
                final double weight = perToken * commonnessWeight(token);
                global += read(key, day) * weight;
                bucketed += read(BUCKET_PREFIX + bucket + key, day) * weight;
            }
        }
        final String channel = findChannel(contextText, day);
        if (channel != null) {
            final String key = CHANNEL_PREFIX + channel;
            global += read(key, day) * CHANNEL_MULTIPLIER;
            bucketed += read(BUCKET_PREFIX + bucket + key, day) * CHANNEL_MULTIPLIER;
        }
        return Math.tanh(global + TIME_BUCKET_SHARE * bucketed);
    }

    /**
     * @return The learned channel name that appears in the text with the largest weight, or null.
     */
    @Nullable
    private String findChannel(String contextText, long day) {
        if (contextText == null || contextText.isEmpty()) {
            return null;
        }
        final String text = contextText.toLowerCase(Locale.ROOT);
        String best = null;
        double bestWeight = 0;
        for (String name : channelNames()) {
            if (name.length() < MIN_CHANNEL_NAME_LENGTH || !containsWord(text, name)) {
                continue;
            }
            final double weight = Math.abs(read(CHANNEL_PREFIX + name, day));
            if (best == null || weight > bestWeight) {
                best = name;
                bestWeight = weight;
            }
        }
        return best;
    }

    private static boolean containsWord(String text, String name) {
        int from = 0;
        while (true) {
            final int index = text.indexOf(name, from);
            if (index < 0) return false;
            final int end = index + name.length();
            final boolean startOk = index == 0 || !Character.isLetterOrDigit(text.charAt(index - 1));
            final boolean endOk = end == text.length() || !Character.isLetterOrDigit(text.charAt(end));
            if (startOk && endOk) return true;
            from = index + 1;
        }
    }

    private List<String> channelNames() {
        List<String> names = channelNamesCache;
        if (names == null) {
            names = new ArrayList<>();
            for (String key : entries.keySet()) {
                if (key.startsWith(CHANNEL_PREFIX)) {
                    names.add(key.substring(CHANNEL_PREFIX.length()));
                }
            }
            channelNamesCache = names;
        }
        return names;
    }

    /**
     * @param strictness 1 (hides only very clear matches) to 5 (hides more).
     * @param minimumEvents Nothing is hidden until this many watches were learned.
     */
    public boolean shouldHide(double score, int strictness, int minimumEvents) {
        if (eventCount < minimumEvents) {
            return false;
        }
        final int s = Math.max(1, Math.min(5, strictness));
        final double threshold = -0.80 + (s - 1) * 0.10; // -0.80 ... -0.40
        return score <= threshold;
    }



    private static WatchTally[] newTallies() {
        final WatchTally[] all = new WatchTally[TIME_BUCKETS];
        for (int i = 0; i < all.length; i++) all[i] = new WatchTally();
        return all;
    }

    /**
     * Records how a video was watched, for the numbers of {@link #taste}. Call together with {@link #learn}.
     */
    public void recordWatch(int bucket, long watchedMs, long videoLengthMs) {
        if (bucket >= 0 && bucket < TIME_BUCKETS) {
            tallies[bucket].record(watchedMs, videoLengthMs);
        }
    }

    /**
     * @param bucket The part of the week to read word weights from, or -1 for all of it.
     * @return The positive weights of words, which are the topics that were liked.
     */
    private List<Double> positiveWordWeights(int bucket, long day) {
        final String prefix = bucket < 0 ? TOKEN_PREFIX : BUCKET_PREFIX + bucket + TOKEN_PREFIX;
        final List<Double> weights = new ArrayList<>();
        for (Map.Entry<String, Entry> e : entries.entrySet()) {
            if (e.getKey().startsWith(prefix)) {
                final double w = decayed(e.getValue(), day);
                if (w >= MIN_SHOWN_WEIGHT) weights.add(w);
            }
        }
        return weights;
    }

    /**
     * @param currentBucket The part of the week it is now, see {@link #timeBucket}.
     */
    public TasteProfile.Snapshot taste(int currentBucket, long nowMs) {
        final long day = nowMs / MILLISECONDS_PER_DAY;
        final WatchTally total = new WatchTally();
        for (WatchTally tally : tallies) total.add(tally);

        final TasteProfile.Snapshot snap = new TasteProfile.Snapshot();
        snap.videos = (int) Math.min(Integer.MAX_VALUE, total.videos);
        snap.maturity = Math.min(1.0, (double) total.videos / TasteProfile.MATURE_VIDEOS);
        snap.profileAxes = TasteProfile.axes(total, positiveWordWeights(-1, day));
        snap.persona = TasteProfile.persona(snap.videos, snap.profileAxes);
        snap.lengthShare = TasteProfile.lengthShare(total);
        snap.currentBucket = currentBucket;
        for (int i = 0; i < TIME_BUCKETS; i++) snap.videosByBucket[i] = tallies[i].videos;
        if (total.videos > 0) {
            snap.averageWatched = total.fractionMilli / 1000.0 / total.videos;
            snap.finishedRate = (double) total.finished / total.videos;
            snap.skippedRate = (double) total.skipped / total.videos;
        }
        snap.watchedMs = total.watchedMs;

        if (currentBucket >= 0 && currentBucket < TIME_BUCKETS
                && tallies[currentBucket].videos >= TasteProfile.NOW_MIN_VIDEOS) {
            snap.nowAxes = TasteProfile.axes(tallies[currentBucket], positiveWordWeights(currentBucket, day));
            snap.lengthShareNow = TasteProfile.lengthShare(tallies[currentBucket]);
        }

        for (String key : entries.keySet()) {
            if (key.startsWith(TOKEN_PREFIX)) snap.words++;
            else if (key.startsWith(CHANNEL_PREFIX)) snap.channels++;
        }
        snap.titlesSeen = titlesSeen;
        snap.blockedChannels = blockedChannels.size();
        return snap;
    }

    /** One thing that was learned, for showing the user and letting them take it back. */
    public static final class Learned {
        /** Pass to {@link #forget(String)}. */
        public final String key;
        /** The word or channel name. */
        public final String label;
        public final boolean isChannel;
        /** Negative for skipped, positive for liked. */
        public final double weight;

        Learned(String key, double weight) {
            this.key = key;
            this.isChannel = key.startsWith(CHANNEL_PREFIX);
            this.label = key.substring(CHANNEL_PREFIX.length());
            this.weight = weight;
        }
    }

    /**
     * @param skipped True for what was skipped, false for what was liked.
     * @return The strongest words and channels in that direction, strongest first.
     */
    public List<Learned> topLearned(boolean skipped, int count, long nowMs) {
        final long day = nowMs / MILLISECONDS_PER_DAY;
        final List<Learned> all = new ArrayList<>();
        for (Map.Entry<String, Entry> e : entries.entrySet()) {
            final String key = e.getKey();
            if (!key.startsWith(TOKEN_PREFIX) && !key.startsWith(CHANNEL_PREFIX)) {
                continue; // Time of week copies are not shown.
            }
            final double weight = decayed(e.getValue(), day);
            if (skipped ? weight <= -MIN_SHOWN_WEIGHT : weight >= MIN_SHOWN_WEIGHT) {
                all.add(new Learned(key, weight));
            }
        }
        Collections.sort(all, (a, b) -> skipped
                ? Double.compare(a.weight, b.weight)
                : Double.compare(b.weight, a.weight));
        return all.size() > count ? new ArrayList<>(all.subList(0, count)) : all;
    }

    /**
     * Takes back something that was learned, including its time of week copies.
     *
     * @param key {@link Learned#key}.
     */
    public void forget(String key) {
        entries.remove(key);
        for (int bucket = 0; bucket < 8; bucket++) {
            entries.remove(BUCKET_PREFIX + bucket + key);
        }
        channelNamesCache = null;
    }

    /**
     * Hides every feed video of a channel, whatever was learned.
     */
    public void blockChannel(String channelName) {
        final String name = cleanKey(channelName);
        if (name.length() >= MIN_CHANNEL_NAME_LENGTH && blockedChannels.size() < MAX_BLOCKED_CHANNELS) {
            blockedChannels.add(name);
        }
    }

    public void unblockChannel(String channelName) {
        blockedChannels.remove(cleanKey(channelName));
    }

    public List<String> getBlockedChannels() {
        final List<String> names = new ArrayList<>(blockedChannels);
        Collections.sort(names);
        return names;
    }

    /**
     * @param contextText Text that shows the channel, such as the line below the title in a feed.
     */
    public boolean isBlocked(String contextText) {
        if (blockedChannels.isEmpty() || contextText == null || contextText.isEmpty()) {
            return false;
        }
        final String text = contextText.toLowerCase(Locale.ROOT);
        for (String name : blockedChannels) {
            if (containsWord(text, name)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Counts the words of a title that was shown in the feed. Call once for each different title.
     */
    public void observe(String title) {
        final Set<String> words = new HashSet<>(tokenize(title));
        if (words.isEmpty()) {
            return;
        }
        titlesSeen++;
        for (String word : words) {
            final Integer count = titleFrequency.get(word);
            titleFrequency.put(word, count == null ? 1 : count + 1);
        }
        if (titlesSeen >= FREQUENCY_WINDOW_TITLES) {
            halveFrequencies();
        } else if (titleFrequency.size() > MAX_FREQUENCY_ENTRIES) {
            dropRareFrequencies();
        }
    }

    /**
     * @return 1 for a word that is not common, down to {@link #COMMON_MIN_WEIGHT} for one that appears in
     * a fifth of all titles, which is what the function words of every language do.
     */
    double commonnessWeight(String word) {
        if (titlesSeen < FREQUENCY_MIN_TITLES) {
            return 1;
        }
        final Integer count = titleFrequency.get(word);
        if (count == null) {
            return 1;
        }
        final double share = (double) count / titlesSeen;
        if (share <= COMMON_SHARE_START) {
            return 1;
        }
        final double t = Math.min(1, (share - COMMON_SHARE_START) / (COMMON_SHARE_FLOOR - COMMON_SHARE_START));
        return 1 - t * (1 - COMMON_MIN_WEIGHT);
    }

    private void halveFrequencies() {
        titlesSeen /= 2;
        final Iterator<Map.Entry<String, Integer>> it = titleFrequency.entrySet().iterator();
        while (it.hasNext()) {
            final Map.Entry<String, Integer> e = it.next();
            final int half = e.getValue() / 2;
            if (half == 0) it.remove(); else e.setValue(half);
        }
    }

    private void dropRareFrequencies() {
        int threshold = 1;
        while (titleFrequency.size() > MAX_FREQUENCY_ENTRIES * 3 / 4) {
            final int limit = threshold++;
            titleFrequency.values().removeIf(count -> count <= limit);
        }
    }

    private void adjust(String key, double delta, long day) {
        Entry entry = entries.get(key);
        if (entry == null) {
            entries.put(key, new Entry(clamp(delta), day));
            channelNamesCache = null;
            return;
        }
        entry.weight = clamp(decayed(entry, day) + delta);
        entry.updatedDay = day;
    }

    private double read(String key, long day) {
        Entry entry = entries.get(key);
        return entry == null ? 0 : decayed(entry, day);
    }

    private static double decayed(Entry entry, long day) {
        final long age = Math.max(0, day - entry.updatedDay);
        return age == 0 ? entry.weight : entry.weight * Math.pow(0.5, age / HALF_LIFE_DAYS);
    }

    private static double clamp(double weight) {
        return Math.max(-MAX_ABS_WEIGHT, Math.min(MAX_ABS_WEIGHT, weight));
    }

    /** Drops the weakest entries so the profile stays bounded. */
    private void prune(long day) {
        final List<Map.Entry<String, Entry>> all = new ArrayList<>(entries.entrySet());
        Collections.sort(all, (a, b) -> Double.compare(
                Math.abs(decayed(a.getValue(), day)), Math.abs(decayed(b.getValue(), day))));
        final int remove = entries.size() - (MAX_ENTRIES * 3 / 4);
        for (int i = 0; i < remove && i < all.size(); i++) {
            entries.remove(all.get(i).getKey());
        }
        channelNamesCache = null;
    }

    /**
     * The words of a title in any language, without stop words. See {@link Tokenizer}.
     */
    public static List<String> tokenize(String text) {
        return Tokenizer.tokenize(text);
    }

    // Persistence. Line based text, no external parser.

    private static final String HEADER = "morphe-learning-v3";
    private static final String HEADER_V2 = "morphe-learning-v2";
    private static final String HEADER_V1 = "morphe-learning-v1";
    private static final String FREQUENCY_LINE = "d";
    private static final String TITLES_LINE = "n";
    private static final String BLOCKED_LINE = "x";
    private static final String LEDGER_LINE = "v";
    private static final String TALLY_LINE = "s";

    /**
     * Upper bound on the persisted event count. The profile is untrusted input (import, restore,
     * a tampered file), so a crafted count cannot bypass the minimum-videos gate.
     */
    private static final int MAX_EVENTS = 1_000_000;

    public String serialize() {
        final StringBuilder sb = new StringBuilder(entries.size() * 24);
        sb.append(HEADER).append('\n').append(eventCount).append('\n');
        for (Map.Entry<String, Entry> e : entries.entrySet()) {
            // Keys never contain tabs or newlines: tokenize() only keeps letters and digits,
            // and channel keys are sanitized by cleanKey().
            sb.append(e.getKey()).append('\t')
                    .append(String.format(Locale.ROOT, "%.4f", e.getValue().weight)).append('\t')
                    .append(e.getValue().updatedDay).append('\n');
        }
        sb.append(TITLES_LINE).append('\t').append(titlesSeen).append('\t').append(0).append('\n');
        for (int i = 0; i < TIME_BUCKETS; i++) {
            if (!tallies[i].isEmpty()) {
                sb.append(TALLY_LINE).append('\t').append(i).append('\t').append(tallies[i].serialize()).append('\n');
            }
        }
        for (Map.Entry<String, WatchLedger.Entry> e : ledger.all()) {
            sb.append(LEDGER_LINE).append('\t').append(e.getKey()).append('\t')
                    .append(e.getValue().serialize()).append('\n');
        }
        for (String name : blockedChannels) {
            sb.append(BLOCKED_LINE).append('\t').append(name).append('\t').append(0).append('\n');
        }
        for (Map.Entry<String, Integer> e : titleFrequency.entrySet()) {
            sb.append(FREQUENCY_LINE).append('\t').append(e.getKey()).append('\t').append(e.getValue()).append('\n');
        }
        return sb.toString();
    }

    /**
     * @return False if the data is not a valid profile. The engine is cleared in that case.
     */
    public boolean deserialize(String data) {
        clear();
        if (data == null) {
            return false;
        }
        final String[] lines = data.split("\n");
        if (lines.length < 2 || !(lines[0].equals(HEADER) || lines[0].equals(HEADER_V2) || lines[0].equals(HEADER_V1))) {
            return false;
        }
        try {
            eventCount = Integer.parseInt(lines[1]);
            if (eventCount < 0 || eventCount > MAX_EVENTS) {
                throw new NumberFormatException("bad event count");
            }
            for (int i = 2; i < lines.length; i++) {
                final String[] parts = lines[i].split("\t");
                if (parts.length != 3) continue;
                if (parts[0].equals(TITLES_LINE)) {
                    titlesSeen = Integer.parseInt(parts[1]);
                    continue;
                }
                if (parts[0].equals(TALLY_LINE)) {
                    final int bucket = Integer.parseInt(parts[1]);
                    if (bucket < 0 || bucket >= TIME_BUCKETS || !tallies[bucket].deserialize(parts[2])) {
                        throw new NumberFormatException("bad tally");
                    }
                    continue;
                }
                if (parts[0].equals(LEDGER_LINE)) {
                    if (!WatchLedger.isValidId(parts[1])) throw new NumberFormatException("bad video id");
                    ledger.put(parts[1], WatchLedger.parse(parts[2]));
                    continue;
                }
                if (parts[0].equals(BLOCKED_LINE)) {
                    blockChannel(parts[1]);
                    continue;
                }
                if (parts[0].equals(FREQUENCY_LINE)) {
                    titleFrequency.put(parts[1], Integer.parseInt(parts[2]));
                    continue;
                }
                // The on-disk profile is untrusted: an imported or restored file must not carry
                // out-of-range weights or unbounded state into the live model.
                final double weight = Double.parseDouble(parts[1]);
                if (Double.isNaN(weight) || Double.isInfinite(weight)) {
                    throw new NumberFormatException("bad weight");
                }
                if (entries.size() >= MAX_ENTRIES) {
                    throw new NumberFormatException("too many entries");
                }
                entries.put(parts[0], new Entry(
                        Math.max(-MAX_ABS_WEIGHT, Math.min(MAX_ABS_WEIGHT, weight)),
                        Long.parseLong(parts[2])));
            }
            channelNamesCache = null;
            return true;
        } catch (NumberFormatException ex) {
            clear();
            return false;
        }
    }

    /** Makes a channel id or name safe for {@link #serialize()}. */
    public static String cleanKey(String key) {
        if (key == null) return "";
        return key.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim().toLowerCase(Locale.ROOT);
    }

    /** The strongest learned likes and dislikes, for showing the user what was learned. */
    public List<String> describeTop(int count, long nowMs) {
        final long day = nowMs / MILLISECONDS_PER_DAY;
        final List<Map.Entry<String, Entry>> all = new ArrayList<>();
        for (Map.Entry<String, Entry> e : entries.entrySet()) {
            if (!e.getKey().startsWith(BUCKET_PREFIX)) all.add(e);
        }
        Collections.sort(all, (a, b) -> Double.compare(
                Math.abs(decayed(b.getValue(), day)), Math.abs(decayed(a.getValue(), day))));
        final List<String> out = new ArrayList<>();
        for (int i = 0; i < count && i < all.size(); i++) {
            final double w = decayed(all.get(i).getValue(), day);
            out.add(String.format(Locale.ROOT, "%s %+.2f", all.get(i).getKey().substring(2), w));
        }
        return out;
    }
}
