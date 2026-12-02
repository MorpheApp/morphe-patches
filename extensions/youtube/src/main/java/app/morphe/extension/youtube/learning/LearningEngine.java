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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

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

    static final int MAX_ENTRIES = 6000;
    static final int MIN_TOKEN_LENGTH = 3;
    static final int MIN_CHANNEL_NAME_LENGTH = 3;
    /** Videos shorter than this carry no useful watch-fraction signal. */
    static final long MIN_VIDEO_LENGTH_MS = 60_000;
    /** Watching less than this fraction of a video counts as a skip. */
    static final double SKIP_FRACTION = 0.10;
    static final long SKIP_MAX_WATCHED_MS = 30_000;
    /** A skip is weaker evidence than a finished video: people also bail out of videos they open by mistake. */
    static final double SKIP_SIGNAL = -0.5;

    private static final String CHANNEL_PREFIX = "c:";
    private static final String TOKEN_PREFIX = "t:";
    private static final String BUCKET_PREFIX = "b";

    private static final Set<String> STOP_WORDS = new HashSet<>(java.util.Arrays.asList(
            "the", "and", "for", "with", "this", "that", "from", "you", "your", "are", "was", "how",
            "what", "why", "who", "when", "where", "not", "but", "all", "can", "will", "has", "have",
            "had", "its", "our", "out", "now", "new", "official", "video", "videos", "full", "episode",
            "part", "best", "top", "more", "most", "just", "into", "than", "then", "them", "they"));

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
        return 1.0;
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
        final long day = nowMs / MILLISECONDS_PER_DAY;
        final double delta = LEARNING_RATE * signal;

        // Weights are stored plain. The channel multiplier and the title length
        // normalization are applied only when scoring.
        for (String token : tokenize(title)) {
            final String key = TOKEN_PREFIX + token;
            adjust(key, delta, day);
            adjust(BUCKET_PREFIX + bucket + key, delta, day);
        }
        if (!channelKey.isEmpty()) {
            final String key = CHANNEL_PREFIX + channelKey;
            adjust(key, delta, day);
            adjust(BUCKET_PREFIX + bucket + key, delta, day);
        }

        eventCount++;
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
                global += read(key, day) * perToken;
                bucketed += read(BUCKET_PREFIX + bucket + key, day) * perToken;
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
     * Lowercase words, no stop words, with a light plural/suffix stem.
     * Text without spaces (Chinese, Japanese) is split into overlapping pairs of characters.
     */
    public static List<String> tokenize(String text) {
        final List<String> result = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return result;
        }
        final String lower = text.toLowerCase(Locale.ROOT);
        final StringBuilder word = new StringBuilder();
        final int length = lower.length();
        for (int i = 0; i <= length; i++) {
            final int cp = i < length ? lower.codePointAt(i) : ' ';
            if (i < length && Character.charCount(cp) == 2) {
                i++;
            }
            if (Character.isLetterOrDigit(cp)) {
                word.appendCodePoint(cp);
            } else if (word.length() > 0) {
                addWord(word.toString(), result);
                word.setLength(0);
            }
        }
        return result;
    }

    private static void addWord(String word, List<String> out) {
        if (hasNoSpaceScript(word)) {
            final int[] cps = word.codePoints().toArray();
            if (cps.length == 1) {
                out.add(word);
            }
            for (int i = 0; i + 1 < cps.length; i++) {
                out.add(new String(cps, i, 2));
            }
            return;
        }
        final String stem = stem(word);
        if (stem.length() >= MIN_TOKEN_LENGTH && !STOP_WORDS.contains(stem) && !isNumber(stem)) {
            out.add(stem);
        }
    }

    private static boolean hasNoSpaceScript(String word) {
        for (int i = 0; i < word.length(); ) {
            final int cp = word.codePointAt(i);
            final Character.UnicodeScript script = Character.UnicodeScript.of(cp);
            if (script == Character.UnicodeScript.HAN || script == Character.UnicodeScript.HIRAGANA
                    || script == Character.UnicodeScript.KATAKANA || script == Character.UnicodeScript.THAI) {
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }

    private static boolean isNumber(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) return false;
        }
        return true;
    }

    private static String stem(String w) {
        if (w.length() > 5 && w.endsWith("ing")) return w.substring(0, w.length() - 3);
        if (w.length() > 4 && w.endsWith("ies")) return w.substring(0, w.length() - 3) + "y";
        if (w.length() > 4 && (w.endsWith("ches") || w.endsWith("shes") || w.endsWith("sses")
                || w.endsWith("xes") || w.endsWith("zes"))) {
            return w.substring(0, w.length() - 2);
        }
        if (w.length() > 3 && w.endsWith("s") && !w.endsWith("ss")) return w.substring(0, w.length() - 1);
        if (w.length() > 4 && w.endsWith("ed")) return w.substring(0, w.length() - 2);
        return w;
    }

    // Persistence. Line based text, no external parser.

    private static final String HEADER = "morphe-learning-v1";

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
        if (lines.length < 2 || !lines[0].equals(HEADER)) {
            return false;
        }
        try {
            eventCount = Integer.parseInt(lines[1]);
            for (int i = 2; i < lines.length; i++) {
                final String[] parts = lines[i].split("\t");
                if (parts.length != 3) continue;
                entries.put(parts[0], new Entry(Double.parseDouble(parts[1]), Long.parseLong(parts[2])));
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
