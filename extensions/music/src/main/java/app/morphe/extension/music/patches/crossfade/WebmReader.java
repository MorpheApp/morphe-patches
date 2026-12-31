/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import androidx.annotation.Nullable;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** opus packets of a webm stream with one track, read in process */
final class WebmReader {
    interface Bytes {
        int readAt(long position, byte[] target, int offset, int count);
    }

    static final int END = -1;
    static final int MISSING = -2;

    private static final int EBML = 0x1A45DFA3, SEGMENT = 0x18538067, INFO = 0x1549A966,
            TIMECODE_SCALE = 0x2AD7B1, DURATION = 0x4489, TRACKS = 0x1654AE6B, TRACK_ENTRY = 0xAE,
            TRACK_NUMBER = 0xD7, TRACK_TYPE = 0x83, CODEC_ID = 0x86, CODEC_PRIVATE = 0x63A2,
            CODEC_DELAY = 0x56AA, SEEK_PRE_ROLL = 0x56BB, AUDIO = 0xE1, SAMPLING_FREQUENCY = 0xB5,
            CHANNELS = 0x9F, CUES = 0x1C53BB6B, CUE_POINT = 0xBB, CUE_TIME = 0xB3,
            CUE_TRACK_POSITIONS = 0xB7, CUE_CLUSTER_POSITION = 0xF1, CLUSTER = 0x1F43B675,
            TIMECODE = 0xE7, SIMPLE_BLOCK = 0xA3, BLOCK_GROUP = 0xA0, BLOCK = 0xA1;
    private static final long UNKNOWN = Long.MAX_VALUE / 2;
    private static final int MAX_HEADER = 1 << 20;

    private static final class Missing extends RuntimeException {
        Missing() {
            super(null, null, false, false);
        }
    }

    private final Bytes bytes;
    byte[] codecPrivate;
    // what youtube streams say, for one whose header never came
    // libopus 312 samples encoder delay, settled 80 ms after a seek
    long codecDelayNs = 6_500_000, seekPreRollNs = 80_000_000;
    int sampleRate = 48_000, channels;
    long durationUs = -1, headerLength;
    private long segmentEnd = Long.MAX_VALUE, timecodeScale = 1_000_000, trackNumber = -1;
    private final TreeMap<Long, Long> clusters = new TreeMap<>();
    private long missingAt = -1, position, clusterTimecode, lastTimeUs = -1;
    // packets before this get passed over, a seek target until the first at or past it
    private long seekTimeUs;

    private int id;
    private long data, size;
    private final byte[] head = new byte[12];

    private WebmReader(Bytes bytes) {
        this.bytes = bytes;
    }

    @Nullable
    static WebmReader open(Bytes bytes) {
        WebmReader r = new WebmReader(bytes);
        try {
            return r.readHeader() ? r : null;
        } catch (Missing e) {
            // not all of the header came
            return null;
        } catch (RuntimeException e) {
            CrossfadeLog.warn("webm header not read", e);
            return null;
        }
    }

    static long headerLength(Bytes bytes) {
        WebmReader r = open(bytes);
        return r == null ? -1 : r.headerLength;
    }

    static long streamLength(Bytes bytes) {
        WebmReader r = new WebmReader(bytes);
        try {
            r.enterSegment();
        } catch (Missing e) {
            // its start did not come, any length fits
            return Long.MAX_VALUE;
        }
        return r.segmentEnd;
    }

    @Nullable
    static WebmReader openHeaderless(Bytes bytes, List<long[]> ranges) {
        WebmReader r = new WebmReader(bytes);
        for (long[] range : ranges) r.findClusters(range[0], range[1]);
        if (r.clusters.isEmpty() || r.trackNumber < 0) return null;
        r.codecPrivate = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN).put("OpusHead".getBytes()).put((byte) 1)
                .put((byte) r.channels).putShort((short) 312).putInt(r.sampleRate).array();
        r.position = r.headerLength = r.clusters.firstEntry().getValue();
        return r;
    }

    private boolean enterSegment() {
        if (!element(0) || id != EBML || !element(data + size) || id != SEGMENT) return false;
        if (size != UNKNOWN) segmentEnd = data + size;
        return true;
    }

    private boolean readHeader() {
        if (!enterSegment()) return false;
        long segment = data, cueTime = 0, cuesEnd = Long.MAX_VALUE;
        double duration = -1;
        boolean opus = false;
        for (long p = segment; ; ) {
            if (p - segment > MAX_HEADER) return false;
            headerLength = position = p;
            if (p >= cuesEnd && !clusters.isEmpty() && bytes.readAt(p, head, 0, 1) <= 0) break;
            if (!element(p) || id != CLUSTER && size == UNKNOWN) return false;
            if (id == CLUSTER) break;
            p = data;
            switch (id) {
                case INFO, TRACKS, AUDIO, CUE_POINT, CUE_TRACK_POSITIONS -> {
                    continue;
                }
                case CUES -> {
                    cuesEnd = p + size;
                    continue;
                }
                case TRACK_ENTRY -> {
                    if (trackNumber >= 0) return false;
                    continue;
                }
                case TIMECODE_SCALE -> timecodeScale = uint();
                case DURATION -> duration = floating();
                case TRACK_NUMBER -> trackNumber = uint();
                case TRACK_TYPE -> opus = uint() == 2;
                case CODEC_ID -> opus &= new String(read(data, (int) size)).trim().equals("A_OPUS");
                case CODEC_PRIVATE -> codecPrivate = read(data, (int) size);
                case CODEC_DELAY -> codecDelayNs = uint();
                case SEEK_PRE_ROLL -> seekPreRollNs = uint();
                case SAMPLING_FREQUENCY -> sampleRate = (int) Math.round(floating());
                case CHANNELS -> channels = (int) uint();
                case CUE_TIME -> cueTime = uint();
                case CUE_CLUSTER_POSITION -> clusters.put(cueTime * timecodeScale / 1000, segment + uint());
            }
            p += size;
        }
        if (duration >= 0) durationUs = Math.round(duration * timecodeScale / 1000.0);
        clusters.putIfAbsent(Long.MIN_VALUE, headerLength);
        return opus && codecPrivate != null && channels > 0;
    }

    private void findClusters(long from, long to) {
        try {
            long p = from, limit = Math.min(to, from + MAX_HEADER);
            byte[] all = read(from, (int) (limit - from));
            ByteBuffer b = ByteBuffer.wrap(all);
            for (int i = 0; ; i++) {
                if (i + 4 > all.length) return;
                if (b.getInt(i) == CLUSTER && element(from + i) && size != UNKNOWN && element(data) && id == TIMECODE) {
                    p = from + i;
                    break;
                }
            }
            while (p < to && element(p) && id == CLUSTER && size != UNKNOWN) {
                long end = data + size;
                if (!element(data) || id != TIMECODE) return;
                long us = uint() * timecodeScale / 1000;
                if (!clusters.isEmpty() && us <= clusters.lastKey()) return;
                clusters.put(us, p);
                p = end;
                if (trackNumber < 0 && element(data + size) && id == SIMPLE_BLOCK) {
                    byte[] block = read(data, 5);
                    trackNumber = block[0] & 0x7f;
                    channels = (block[4] & 0x04) != 0 ? 2 : 1;
                }
            }
        } catch (Missing e) {
            // the range ends here, the clusters before it are enough
        }
    }

    void seekTo(long timeUs) {
        Map.Entry<Long, Long> cluster = clusters.floorEntry(timeUs);
        // before any cluster that came means missing, not the first one's
        position = cluster == null ? -1 : cluster.getValue();
        seekTimeUs = Math.max(0, timeUs);
        lastTimeUs = -1;
    }

    long timeUs() {
        return lastTimeUs;
    }

    int next(ByteBuffer target) {
        try {
            while (element(position)) {
                if (id == CLUSTER || id == BLOCK_GROUP) {
                    position = data;
                    continue;
                }
                if (size == UNKNOWN) return END;
                if (id == TIMECODE) {
                    clusterTimecode = uint();
                } else if (id == SIMPLE_BLOCK || id == BLOCK) {
                    // track in one byte, time in two, then flags, youtube laces no frames
                    ByteBuffer block = ByteBuffer.wrap(read(data, (int) size));
                    long t = (clusterTimecode + block.getShort(1)) * timecodeScale / 1000;
                    if (t >= seekTimeUs) {
                        position = data + size;
                        seekTimeUs = 0;
                        lastTimeUs = t;
                        target.clear();
                        block.position(4);
                        target.put(block);
                        target.flip();
                        return target.limit();
                    }
                }
                position = data + size;
            }
            return END;
        } catch (Missing e) {
            return MISSING;
        }
    }

    boolean missingOnlyAtEnd(long within) {
        if (missingAt < 0 || segmentEnd == Long.MAX_VALUE || segmentEnd - missingAt > within) return false;
        for (long at = missingAt; at < segmentEnd; at++) if (bytes.readAt(at, head, 0, 1) > 0) return false;
        return true;
    }

    private boolean element(long at) {
        if (at >= segmentEnd) return false;
        int n = 0;
        for (int got; n < 12 && (got = bytes.readAt(at + n, head, n, 12 - n)) > 0; ) n += got;
        int idLength = n == 0 ? 1 : Integer.numberOfLeadingZeros(head[0] & 0xff) - 23;
        if (idLength > 4) return false;
        int sizeLength = n <= idLength ? 1 : Integer.numberOfLeadingZeros(head[idLength] & 0xff) - 23;
        if (sizeLength > 8) return false;
        data = at + idLength + sizeLength;
        if (at + n < data) {
            missingAt = at + n;
            throw new Missing();
        }
        id = (int) number(head, 0, idLength);
        long ones = (1L << 7 * sizeLength) - 1;
        size = number(head, idLength, sizeLength) & ones;
        if (size == ones) size = UNKNOWN;
        return true;
    }

    private static long number(byte[] b, int at, int length) {
        long v = 0;
        for (int i = 0; i < length; i++) v = v << 8 | b[at + i] & 0xff;
        return v;
    }

    private long uint() {
        return number(read(data, (int) size), 0, (int) size);
    }

    private double floating() {
        return size == 4 ? Float.intBitsToFloat((int) uint()) : Double.longBitsToDouble(uint());
    }

    private byte[] read(long at, int count) {
        byte[] out = new byte[count];
        for (int n = 0, got; n < count; n += got) {
            got = bytes.readAt(at + n, out, n, count - n);
            if (got <= 0) {
                missingAt = at + n;
                throw new Missing();
            }
        }
        return out;
    }
}
