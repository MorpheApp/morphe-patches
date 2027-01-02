/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.WeakHashMap;

/** audio the app's own player downloads, kept in memory as it passes */
public final class MediaTap {
    private static final int MAX_STREAMS = 3;
    private static final long MAX_STREAM_BYTES = 32L * 1024 * 1024;
    private static final int BLOCK = 64 * 1024;
    // opus in webm and aac in mp4
    private static final int[] AUDIO_ITAGS = {139, 140, 141, 171, 172, 249, 250, 251, 256, 258, 325, 327, 328,
            338, 380, 599, 600, 773, 774};

    /** one song's audio stream, whatever went past, in blocks by position */
    public static final class Stream {
        public final String videoId;
        public final int itag;
        public final long lastModified;
        private final TreeMap<Long, byte[]> blocks = new TreeMap<>();
        private final TreeMap<Long, Long> ranges = new TreeMap<>();
        private long bytes;
        private long writes, reads;
        private long firstAt, lastAt;
        private volatile long grewAt = -1;
        private volatile String key;
        private boolean cacheRead;

        Stream(String videoId, int itag, long lastModified) {
            this.videoId = videoId;
            this.itag = itag;
            this.lastModified = lastModified;
            firstAt = System.currentTimeMillis();
        }

        synchronized void put(long position, byte[] data, int offset, int length, boolean read) {
            if (read) reads += length;
            else writes += length;
            lastAt = System.currentTimeMillis();
            if (position + length > MAX_STREAM_BYTES) return;
            Map.Entry<Long, Long> had = ranges.floorEntry(position);
            if (had == null || had.getValue() < position + length) grewAt = SystemClock.uptimeMillis();
            long p = position;
            int done = 0;
            while (done < length) {
                long index = p / BLOCK;
                int within = (int) (p % BLOCK);
                int count = Math.min(length - done, BLOCK - within);
                byte[] block = blocks.get(index);
                if (block == null) {
                    block = new byte[BLOCK];
                    blocks.put(index, block);
                    bytes += BLOCK;
                }
                System.arraycopy(data, offset + done, block, within, count);
                done += count;
                p += count;
            }
            addRange(position, position + length);
        }

        private void addRange(long start, long end) {
            Map.Entry<Long, Long> before = ranges.floorEntry(start);
            if (before != null && before.getValue() >= start) {
                start = before.getKey();
                end = Math.max(end, before.getValue());
            }
            for (Iterator<Map.Entry<Long, Long>> it = ranges.tailMap(start, true).entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<Long, Long> e = it.next();
                if (e.getKey() > end) break;
                end = Math.max(end, e.getValue());
                it.remove();
            }
            ranges.put(start, end);
        }

        synchronized boolean claimCacheRead() {
            if (cacheRead || writes > 0) return false;
            cacheRead = true;
            return true;
        }

        public synchronized long contiguous() {
            Map.Entry<Long, Long> first = ranges.firstEntry();
            return first == null || first.getKey() != 0 ? 0 : first.getValue();
        }

        public synchronized long end() {
            Map.Entry<Long, Long> last = ranges.lastEntry();
            return last == null ? 0 : last.getValue();
        }

        public synchronized int readAt(long position, byte[] target, int offset, int size) {
            Map.Entry<Long, Long> r = ranges.floorEntry(position);
            if (r == null || r.getValue() <= position) return -1;
            int n = (int) Math.min(size, r.getValue() - position);
            copy(position, target, offset, n);
            return n;
        }

        public synchronized List<long[]> present() {
            List<long[]> out = new ArrayList<>();
            for (Map.Entry<Long, Long> e : ranges.entrySet()) out.add(new long[]{e.getKey(), e.getValue()});
            return out;
        }

        public synchronized List<long[]> missing(long length) {
            List<long[]> gaps = new ArrayList<>();
            long at = 0;
            for (Map.Entry<Long, Long> e : ranges.entrySet()) {
                if (e.getKey() >= length) break;
                if (e.getKey() > at) gaps.add(new long[]{at, e.getKey()});
                at = Math.max(at, e.getValue());
            }
            if (at < length) gaps.add(new long[]{at, length});
            return gaps;
        }

        public synchronized void copy(long start, byte[] target, int targetOffset, int length) {
            long p = start;
            int done = 0;
            while (done < length) {
                byte[] block = blocks.get(p / BLOCK);
                int within = (int) (p % BLOCK);
                int count = Math.min(length - done, BLOCK - within);
                if (block == null) throw new IllegalStateException("not tapped at " + p);
                System.arraycopy(block, within, target, targetOffset + done, count);
                done += count;
                p += count;
            }
        }

        public synchronized String describe() {
            StringBuilder b = new StringBuilder();
            for (Map.Entry<Long, Long> e : ranges.entrySet()) {
                if (b.length() > 0) b.append(' ');
                b.append(e.getKey() / 1024).append('-').append(e.getValue() / 1024);
            }
            return String.format(Locale.US, "%s itag %d: %d KB downloaded, %d KB from the cache, ranges [%s] KB, over %.0f s",
                    videoId, itag, writes / 1024, reads / 1024, b, (lastAt - firstAt) / 1000.0);
        }
    }

    private static final class Cursor {
        final Stream stream;
        final boolean read;
        long position;

        Cursor(Stream stream, boolean read, long position) {
            this.stream = stream;
            this.read = read;
            this.position = position;
        }
    }

    private static final Map<Object, Cursor> cursors = Collections.synchronizedMap(new WeakHashMap<>());
    // by cache key without its xtags, least recently opened first
    private static final LinkedHashMap<String, Stream> streams = new LinkedHashMap<>(8, 0.75f, true);
    private static volatile boolean enabled;
    private static final java.util.Set<String> skippedKeys = Collections.synchronizedSet(new java.util.HashSet<>());

    private MediaTap() {
    }

    public static void enable() {
        enabled = true;
    }

    /** Injection point. */
    public static void onWriteOpen(Object sink, @Nullable String key, long position) {
        open(sink, key, position, false);
    }

    /** Injection point. */
    public static void onReadOpen(Object cipher, @Nullable String key, long position) {
        open(cipher, key, position, true);
    }

    /** Injection point. */
    public static void onData(Object owner, byte[] data, int offset, int length) {
        if (!enabled || length <= 0) return;
        Cursor c = cursors.get(owner);
        if (c == null) return;
        try {
            c.stream.put(c.position, data, offset, length, c.read);
        } catch (Throwable t) {
            cursors.remove(owner);
            CrossfadeLog.warn("media tap failed", t);
            return;
        }
        c.position += length;
    }

    private static void open(Object owner, @Nullable String key, long position, boolean read) {
        if (!enabled || AppCache.untapped()) return;
        try {
            Stream s = key == null ? null : streamOf(key, true);
            if (s == null) {
                cursors.remove(owner);
                if (CrossfadeLog.enabled() && skippedKeys.size() < 200 && skippedKeys.add(String.valueOf(key))) {
                    CrossfadeLog.info("media tap: not audio, key " + key + (read ? " (cache read)" : " (download)"));
                }
            } else {
                cursors.put(owner, new Cursor(s, read, position));
                s.key = key;
                if (read && s.claimCacheRead()) readFromCache(s, key, position);
                if (CrossfadeLog.enabled()) {
                    CrossfadeLog.info(String.format(Locale.US, "media tap: %s %s itag %d at %d KB, %d KB so far",
                            read ? "cache read" : "download", s.videoId, s.itag, position / 1024, s.contiguous() / 1024));
                }
            }
        } catch (Throwable t) {
            CrossfadeLog.warn("media tap open failed for " + key, t);
        }
    }

    static void fillStart(String videoId) {
        Stream s = get(videoId);
        if (s == null || s.key == null) return;
        long have = s.contiguous();
        if (have < s.end()) AppCache.read(s.key, have);
    }

    private static void readFromCache(Stream s, String key, long position) {
        AppCache.readLater(() -> {
            if (AppCache.read(key, 0) < 0) return;
            // gap before where the player reads, get the rest from there
            if (s.contiguous() < position) AppCache.read(key, position);
        });
    }

    @Nullable
    private static Stream streamOf(String key, boolean create) {
        int first = key.indexOf('.'), last = key.lastIndexOf('.');
        if (first <= 0 || last <= first) return null;
        String videoId = key.substring(0, first);
        String format = key.substring(first + 1, last);
        int colon = format.indexOf(':');
        int itag;
        long lastModified;
        try {
            itag = Integer.parseInt(colon < 0 ? format : format.substring(0, colon));
            lastModified = Long.parseLong(key.substring(last + 1));
        } catch (NumberFormatException e) {
            return null;
        }
        if (!isAudio(itag)) return null;
        String id = videoId + "." + itag + "." + lastModified;
        synchronized (streams) {
            Stream s = streams.get(id);
            if (s != null || !create) return s;
            s = new Stream(videoId, itag, lastModified);
            streams.put(id, s);
            while (streams.size() > MAX_STREAMS) {
                Iterator<Stream> it = streams.values().iterator();
                Stream eldest = it.next();
                it.remove();
                StreamPackets.Headers.keepLater(eldest);
                CrossfadeLog.info(() -> "media tap let go of " + eldest.describe());
            }
            return s;
        }
    }

    static boolean isAudio(int itag) {
        for (int a : AUDIO_ITAGS) if (a == itag) return true;
        return false;
    }

    @Nullable
    public static Stream get(String videoId) {
        synchronized (streams) {
            Stream best = null;
            for (Stream s : streams.values()) {
                if (s.videoId.equals(videoId) && (best == null || s.contiguous() > best.contiguous())) best = s;
            }
            return best;
        }
    }

    static long grewAt(String videoId) {
        long at = -1;
        synchronized (streams) {
            for (Stream s : streams.values()) {
                if (s.videoId.equals(videoId)) at = Math.max(at, s.grewAt);
            }
        }
        return at;
    }

    static List<Stream> all(String videoId) {
        List<Stream> out = new ArrayList<>();
        synchronized (streams) {
            for (Stream s : streams.values()) {
                if (s.videoId.equals(videoId)) out.add(0, s);
            }
        }
        return out;
    }

    @Nullable
    public static Stream get(String videoId, int itag, long lastModified) {
        synchronized (streams) {
            for (Stream s : streams.values()) {
                if (s.videoId.equals(videoId) && s.itag == itag && (lastModified <= 0 || s.lastModified == lastModified)) {
                    return s;
                }
            }
            return null;
        }
    }

    public static String describe(String videoId) {
        Stream s = get(videoId);
        return s == null ? videoId + ": nothing tapped" : s.describe();
    }
}
