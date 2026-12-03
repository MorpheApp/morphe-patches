/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.learning;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Remembers how much of each unfinished video was watched, so that a video watched in several sittings
 * teaches once, from the sum of all of them. Holds only video ids and numbers, no titles.
 * Has no Android dependencies so it can be unit tested.
 * <p>
 * Not thread safe. The caller synchronizes.
 */
final class WatchLedger {

    private static final int FIELDS = 7;

    /** What was watched of one video. */
    static final class Entry {
        /** Part of the week the video was first watched in. Everything learned about it is filed under it. */
        final int bucket;
        final long lengthMs;
        /** Playback time of earlier sittings. */
        long baseWatchedMs;
        /** Identifies the sitting that is still adding to {@link #sittingWatchedMs}. */
        long sittingId;
        /** Playback time of the latest sitting so far. */
        long sittingWatchedMs;
        /** Sum of the learning signals already taught for this video. */
        double applied;
        /** Day of the last change, to forget old progress. */
        long day;

        Entry(int bucket, long lengthMs, long sittingId, long day) {
            this.bucket = bucket;
            this.lengthMs = lengthMs;
            this.sittingId = sittingId;
            this.day = day;
        }

        /** @return All playback time so far, never more than the video is long. */
        long watchedMs() {
            return Math.min(lengthMs, baseWatchedMs + sittingWatchedMs);
        }

        /** Folds the latest sitting into the earlier ones and starts a new sitting. */
        void startSitting(long newSittingId) {
            baseWatchedMs = watchedMs();
            sittingWatchedMs = 0;
            sittingId = newSittingId;
        }

        String serialize() {
            return baseWatchedMs + "," + sittingId + ',' + sittingWatchedMs + ',' + lengthMs + ','
                    + String.format(Locale.ROOT, "%.4f", applied) + ',' + bucket + ',' + day;
        }
    }

    /** Oldest change first. */
    private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>();

    /** Video ids are written to a tab separated file, so an id that could break it is not remembered. */
    static boolean isValidId(String videoId) {
        if (videoId == null || videoId.isEmpty()) {
            return false;
        }
        for (int i = 0; i < videoId.length(); i++) {
            final char c = videoId.charAt(i);
            if (c == '\t' || c == '\n' || c == '\r') return false;
        }
        return true;
    }

    int size() {
        return entries.size();
    }

    Entry get(String videoId) {
        return entries.get(videoId);
    }

    void remove(String videoId) {
        entries.remove(videoId);
    }

    /**
     * Stores the entry as the most recently changed, and forgets the oldest ones above the limit.
     */
    void put(String videoId, Entry entry) {
        entries.remove(videoId);
        entries.put(videoId, entry);
        final Iterator<String> oldest = entries.keySet().iterator();
        while (entries.size() > LearningEngine.MAX_LEDGER_ENTRIES && oldest.hasNext()) {
            oldest.next();
            oldest.remove();
        }
    }

    /** Forgets videos that were last watched more than {@link LearningEngine#LEDGER_DAYS} days before the day. */
    void expire(long day) {
        final Iterator<Entry> it = entries.values().iterator();
        while (it.hasNext()) {
            if (day - it.next().day > LearningEngine.LEDGER_DAYS) {
                it.remove();
            }
        }
    }

    void clear() {
        entries.clear();
    }

    Iterable<Map.Entry<String, Entry>> all() {
        return entries.entrySet();
    }

    /**
     * @throws NumberFormatException If the text is not an entry.
     */
    static Entry parse(String text) {
        final String[] parts = text.split(",");
        if (parts.length != FIELDS) {
            throw new NumberFormatException("bad ledger entry");
        }
        final long base = Long.parseLong(parts[0]);
        final long sittingId = Long.parseLong(parts[1]);
        final long sitting = Long.parseLong(parts[2]);
        final long length = Long.parseLong(parts[3]);
        final double applied = Double.parseDouble(parts[4]);
        final int bucket = Integer.parseInt(parts[5]);
        final long day = Long.parseLong(parts[6]);
        if (base < 0 || sitting < 0 || day < 0 || length < LearningEngine.MIN_VIDEO_LENGTH_MS
                || bucket < 0 || bucket >= LearningEngine.TIME_BUCKETS
                || Double.isNaN(applied) || Double.isInfinite(applied)) {
            throw new NumberFormatException("bad ledger entry");
        }
        final Entry entry = new Entry(bucket, length, sittingId, day);
        entry.baseWatchedMs = base;
        entry.sittingWatchedMs = sitting;
        entry.applied = applied;
        return entry;
    }
}
