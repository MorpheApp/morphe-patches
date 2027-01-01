/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import android.content.Context;
import android.media.MediaExtractor;
import android.media.MediaFormat;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;

import app.morphe.extension.shared.Utils;

/** audio packets of a song's stream, from what the tap has */
abstract class StreamPackets {
    static final int END = WebmReader.END;
    static final int MISSING = WebmReader.MISSING;
    private static final long LAST_PACKET_US = 60_000;

    static final class NotDownloaded extends IllegalStateException {
        NotDownloaded(String message) {
            super(message);
        }
    }

    final MediaFormat format;
    MediaTap.Stream source;

    private StreamPackets(MediaFormat format) {
        this.format = format;
    }

    abstract void seekTo(long timeUs);

    abstract int next(ByteBuffer target);

    abstract long timeUs();

    boolean endIsFinal(long lastUs) {
        return true;
    }

    boolean audioEndsAt(long lastUs) {
        return lastUs >= 0 && format.containsKey(MediaFormat.KEY_DURATION)
                && lastUs >= format.getLong(MediaFormat.KEY_DURATION) - LAST_PACKET_US;
    }

    void release() {
    }

    static StreamPackets open(String videoId) throws Exception {
        return open(videoId, Collections.emptyList());
    }

    static StreamPackets open(String videoId, Collection<MediaTap.Stream> skip) throws Exception {
        List<MediaTap.Stream> tapped = MediaTap.all(videoId);
        tapped.removeAll(skip);
        if (tapped.isEmpty()) throw new NotDownloaded(skip.isEmpty() ? "nothing of it came" : "no other copy of it came");
        Exception failed = null;
        for (MediaTap.Stream s : tapped) {
            StreamPackets p;
            WebmReader r = WebmReader.open(withHeader(s));
            // player read it from where it played, never its header
            if (r == null) r = WebmReader.openHeaderless(s::readAt, s.present());
            if (r != null) {
                p = new Webm(r);
            } else {
                long have = s.contiguous();
                if (have == 0) continue;
                byte[] data = new byte[(int) have];
                s.copy(0, data, 0, (int) have);
                try {
                    p = Extracted.of(data);
                } catch (Exception e) {
                    if (failed == null) failed = e;
                    continue;
                }
            }
            p.source = s;
            return p;
        }
        if (failed != null) throw failed;
        throw new NotDownloaded("none of its clusters downloaded");
    }

    static long length(MediaTap.Stream s) {
        return WebmReader.streamLength(withHeader(s));
    }

    private static WebmReader.Bytes withHeader(MediaTap.Stream s) {
        byte[] header = Headers.get(s);
        if (header == null) {
            Headers.keep(s);
            return s::readAt;
        }
        return (position, target, offset, count) -> {
            if (position < header.length) {
                int n = (int) Math.min(count, header.length - position);
                System.arraycopy(header, (int) position, target, offset, n);
                return n;
            }
            return s.readAt(position, target, offset, count);
        };
    }

    private static final class Webm extends StreamPackets {
        private final WebmReader reader;

        Webm(WebmReader reader) {
            super(formatOf(reader));
            this.reader = reader;
        }

        private static MediaFormat formatOf(WebmReader r) {
            MediaFormat f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, r.sampleRate, r.channels);
            f.setByteBuffer("csd-0", ByteBuffer.wrap(r.codecPrivate));
            f.setByteBuffer("csd-1", nanos(r.codecDelayNs));
            f.setByteBuffer("csd-2", nanos(r.seekPreRollNs));
            if (r.durationUs > 0) f.setLong(MediaFormat.KEY_DURATION, r.durationUs);
            return f;
        }

        private static ByteBuffer nanos(long ns) {
            ByteBuffer b = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
            b.putLong(0, ns);
            return b;
        }

        @Override
        void seekTo(long timeUs) {
            reader.seekTo(timeUs);
        }

        @Override
        int next(ByteBuffer target) {
            return reader.next(target);
        }

        @Override
        long timeUs() {
            return reader.timeUs();
        }

        @Override
        boolean audioEndsAt(long lastUs) {
            // short gap at the very end the player may never download is fine for the analysis
            return super.audioEndsAt(lastUs) || reader.missingOnlyAtEnd(TrackLibrary.TRAILER_BYTES);
        }
    }

    /** through MediaExtractor which seeks slowly, for aac or anything not webm */
    private static final class Extracted extends StreamPackets {
        private final MediaExtractor extractor;
        private long time = -1;

        private Extracted(MediaExtractor extractor, MediaFormat format) {
            super(format);
            this.extractor = extractor;
        }

        static Extracted of(byte[] data) throws Exception {
            MediaExtractor extractor = new MediaExtractor();
            try {
                extractor.setDataSource(new TrackLibrary.MemorySource(data));
                int track = TrackLibrary.audioTrack(extractor);
                if (track < 0) throw new IllegalStateException("no audio track");
                extractor.selectTrack(track);
                return new Extracted(extractor, extractor.getTrackFormat(track));
            } catch (Exception e) {
                extractor.release();
                throw e;
            }
        }

        @Override
        void seekTo(long timeUs) {
            extractor.seekTo(timeUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        }

        @Override
        int next(ByteBuffer target) {
            int size = extractor.readSampleData(target, 0);
            if (size < 0) return END;
            time = extractor.getSampleTime();
            extractor.advance();
            return size;
        }

        @Override
        long timeUs() {
            return time;
        }

        @Override
        boolean endIsFinal(long lastUs) {
            // a stream still downloading ends where the bytes do, unless thats the song end
            return format.containsKey(MediaFormat.KEY_DURATION)
                    && lastUs >= format.getLong(MediaFormat.KEY_DURATION) - 1_000_000;
        }

        @Override
        void release() {
            extractor.release();
        }
    }

    static final class Headers {
        private static final int MAX_FILES = 2000;
        private static final Map<String, byte[]> memory = new LinkedHashMap<>(16, 0.75f, true);
        private static final ExecutorService writer = Threads.single("crossfade-headers");
        private static int writes;

        private Headers() {
        }

        private static String key(MediaTap.Stream s) {
            return s.videoId + "." + s.itag + "." + s.lastModified;
        }

        static void keepLater(MediaTap.Stream s) {
            writer.execute(() -> keep(s));
        }

        static void keep(MediaTap.Stream s) {
            String key = key(s);
            synchronized (memory) {
                if (memory.containsKey(key)) return;
            }
            long length = WebmReader.headerLength(s::readAt);
            if (length <= 0) return;
            byte[] header = new byte[(int) length];
            try {
                s.copy(0, header, 0, header.length);
            } catch (IllegalStateException e) {
                CrossfadeLog.warn("stream header not copied", e);
                return;
            }
            put(key, header);
            writer.execute(() -> save(key, header));
        }

        @Nullable
        static byte[] get(MediaTap.Stream s) {
            String key = key(s);
            synchronized (memory) {
                byte[] h = memory.get(key);
                if (h != null) return h;
            }
            File dir = dir();
            if (dir == null) return null;
            File file = new File(dir, key);
            if (!file.isFile()) return null;
            try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
                byte[] h = new byte[(int) in.length()];
                in.readFully(h);
                file.setLastModified(System.currentTimeMillis());
                put(key, h);
                return h;
            } catch (Exception e) {
                CrossfadeLog.warn("stream header not read", e);
                return null;
            }
        }

        private static void put(String key, byte[] header) {
            synchronized (memory) {
                memory.put(key, header);
                while (memory.size() > 32) {
                    memory.remove(memory.keySet().iterator().next());
                }
            }
        }

        private static void save(String key, byte[] header) {
            File dir = dir();
            if (dir == null) return;
            File file = new File(dir, key);
            if (file.isFile()) return;
            File part = new File(dir, key + ".part");
            try (FileOutputStream out = new FileOutputStream(part)) {
                out.write(header);
            } catch (Exception e) {
                CrossfadeLog.warn("stream header not saved", e);
                part.delete();
                return;
            }
            if (!part.renameTo(file)) {
                CrossfadeLog.info(() -> "stream header " + key + " not saved, rename failed");
                part.delete();
            }
            if (++writes % 100 == 1) trim(dir);
        }

        private static void trim(File dir) {
            File[] files = dir.listFiles();
            if (files == null || files.length <= MAX_FILES) return;
            Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            for (int i = MAX_FILES; i < files.length; i++) files[i].delete();
        }

        @Nullable
        private static File dir() {
            Context context = Utils.getContext();
            if (context == null) return null;
            File dir = new File(context.getFilesDir(), "crossfade-headers");
            if (!dir.isDirectory() && !dir.mkdirs()) return null;
            return dir;
        }
    }
}
