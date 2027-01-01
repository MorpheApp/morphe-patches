/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;

/** current song decoded a few secs past what is heard, for SkipBridge */
final class SkipLookahead {
    private static final double AHEAD_SECONDS = 5.0;
    // decoded in one go on top so the decoder rests in between
    // experimental, not tested on a slow connection or android 13 and up
    private static final double BATCH_SECONDS = 10.0;
    // kept behind what is heard for where the player's output stops
    private static final double BEHIND_SECONDS = 1.0;
    private static final double CAPACITY_SECONDS = AHEAD_SECONDS + BATCH_SECONDS + BEHIND_SECONDS + 2.0;
    private static final double PREROLL_SECONDS = 0.2;
    private static final long POLL_MS = 250;
    private static final long BEHIND_POLL_MS = 10;
    private static final long RETRY_MS = 2_000;
    private static final long STARVED_RETRY_MS = 500;
    private static final long IDLE_MS = 5_000;

    private static Thread thread;
    private static volatile Session session;
    private static final Object wakeLock = new Object();
    private static boolean woken;

    private SkipLookahead() {
    }

    static void ensureStarted() {
        if (thread != null) return;
        thread = new Thread(SkipLookahead::loop, "crossfade-lookahead");
        thread.setDaemon(true);
        // right after a seek a skip needs this more than anything
        thread.setPriority(Thread.NORM_PRIORITY);
        thread.start();
    }

    static void wake() {
        synchronized (wakeLock) {
            woken = true;
            wakeLock.notifyAll();
        }
    }

    @Nullable
    static float[] since(String id, AudioTap.Deck deck, double from, double[] startOut) {
        Session s = session;
        if (s == null || !s.id.equals(id) || s.deck != deck || s.epoch != deck.epoch() || s.streams != deck.streamCount()) return null;
        synchronized (s) {
            if (Double.isNaN(s.start) || s.frames == 0) return null;
            int at = (int) Math.max(0, Math.round((from - s.start) * s.rate));
            if (at >= s.frames) return null;
            startOut[0] = s.start + (double) at / s.rate;
            int end = Math.min(s.frames, at + (int) Math.round((BEHIND_SECONDS + AHEAD_SECONDS) * s.rate));
            return Arrays.copyOfRange(s.pcm, at * s.channels, end * s.channels);
        }
    }

    private static void loop() {
        long idleSince = SystemClock.uptimeMillis();
        long retryAt = 0;
        long wait = POLL_MS;
        while (true) {
            try {
                synchronized (wakeLock) {
                    if (!woken) wakeLock.wait(wait);
                    woken = false;
                }
            } catch (InterruptedException e) {
                CrossfadeLog.warn("skip lookahead interrupted", e);
                return;
            }
            wait = POLL_MS;
            long now = SystemClock.uptimeMillis();
            try {
                AudioTap.Deck deck = AudioTap.latestDeck();
                String id = VideoInformation.getVideoId();
                double heard = deck == null ? Double.NaN : deck.heardByOutput();
                // no output timestamp yet right after a seek or new track, up to a sec
                if (Double.isNaN(heard) && deck != null) heard = deck.heardByHead();
                boolean wanted = Engine.ENABLED && Settings.CROSSFADE_ON_SKIP.get()
                        && id != null && !Double.isNaN(heard)
                        && deck.sampleRate() > 0 && deck.channels() > 0 && deck.channels() <= 2;
                if (!wanted) {
                    if (now - idleSince > IDLE_MS) close();
                    continue;
                }
                idleSince = now;
                Session s = session;
                boolean same = s != null && s.id.equals(id) && s.deck == deck && s.epoch == deck.epoch()
                        && s.streams == deck.streamCount() && s.rate == deck.sampleRate() && s.channels == deck.channels();
                if (same && (s.failed || !s.covers(heard))) same = false;
                if (!same) {
                    if (now < retryAt && s != null && s.id.equals(id) && s.failed) continue;
                    // seek in the same song keeps decoding from there with the same decoder
                    if (s == null || !s.continues(id, deck) || !s.restartAt(heard)) {
                        close();
                        s = new Session(id, deck);
                        session = s;
                        if (!s.open(heard)) {
                            retryAt = now + RETRY_MS;
                            continue;
                        }
                    }
                }
                boolean enough = s.end() >= heard + AHEAD_SECONDS;
                // more of a stream still downloading only gets looked for once a skip needs it
                if (enough && (!s.filling || s.starved)) continue;
                s.trim(heard - BEHIND_SECONDS);
                if (s.starved) {
                    // bytes hadnt come, reopen the stream as it is now and decode on from where it stopped
                    if (now < retryAt) continue;
                    if (!s.reopenAtEnd()) {
                        retryAt = now + RETRY_MS;
                        continue;
                    }
                    retryAt = now + STARVED_RETRY_MS;
                }
                s.filling = !s.decodeUntil(heard + AHEAD_SECONDS + BATCH_SECONDS);
                if (s.filling) wait = BEHIND_POLL_MS;
            } catch (Throwable t) {
                CrossfadeLog.warn("skip lookahead stopped", t);
                // kept as failed, without it the retry would not wait
                Session s = session;
                if (s != null) {
                    s.failed = true;
                    s.release();
                }
                retryAt = now + RETRY_MS;
            }
        }
    }

    private static void close() {
        Session s = session;
        session = null;
        if (s != null) s.release();
    }

    private static final class Session {
        final String id;
        final AudioTap.Deck deck;
        final int streams, rate, channels;
        volatile int epoch;
        float[] pcm;
        double start = Double.NaN;
        int frames;

        StreamPackets packets;
        MediaCodec codec;
        boolean inputDone, outputDone, starved, failed;
        boolean filling;
        // gave output, flushing keeps its setup
        boolean decoding;
        double acceptFrom;
        long lastUs = -1;
        // packet read before the decoder had room, size or -1 for end or 0 for none
        final ByteBuffer held = ByteBuffer.allocate(64 * 1024);
        int heldSize;
        long heldUs;
        int encoding = AudioFormat.ENCODING_PCM_16BIT, outRate, outChannels;
        float[] samples = new float[0];
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        final List<MediaTap.Stream> otherFormat = new ArrayList<>();

        Session(String id, AudioTap.Deck deck) {
            this.id = id;
            this.deck = deck;
            this.epoch = deck.epoch();
            this.streams = deck.streamCount();
            this.rate = deck.sampleRate();
            this.channels = deck.channels();
            pcm = new float[(int) Math.ceil(CAPACITY_SECONDS * rate) * channels];
        }

        boolean covers(double heard) {
            synchronized (this) {
                if (Double.isNaN(start)) return heard >= acceptFrom - 0.5 && heard < acceptFrom + 2.0;
                return heard >= start - 0.5 && heard < start + (double) frames / rate + 1.0;
            }
        }

        boolean open(double from) {
            acceptFrom = from;
            return openAt(from);
        }

        private boolean openAt(double from) {
            releaseCodec();
            try {
                packets = StreamPackets.open(id, otherFormat);
                MediaFormat input = packets.format;
                packets.seekTo(Math.max(0, Math.round((from - PREROLL_SECONDS) * 1e6)));
                outRate = input.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                outChannels = input.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                codec = MediaCodec.createDecoderByType(input.getString(MediaFormat.KEY_MIME));
                codec.configure(input, null, null, 0);
                codec.start();
                inputDone = outputDone = starved = failed = decoding = false;
                lastUs = -1;
                heldSize = 0;
                return true;
            } catch (Exception e) {
                CrossfadeLog.progress("look-ahead open", 5_000, () -> "look-ahead: no decoder for " + id + ", " + e);
                failed = true;
                releaseCodec();
                return false;
            }
        }

        boolean continues(String id, AudioTap.Deck deck) {
            return !failed && decoding && codec != null && this.id.equals(id) && this.deck == deck
                    && streams == deck.streamCount() && rate == deck.sampleRate() && channels == deck.channels();
        }

        boolean restartAt(double from) {
            synchronized (this) {
                start = Double.NaN;
                frames = 0;
            }
            epoch = deck.epoch();
            acceptFrom = from;
            return reopen(from);
        }

        private boolean reopen(double from) {
            if (codec == null || !decoding) return false;
            StreamPackets fresh;
            try {
                fresh = StreamPackets.open(id, otherFormat);
            } catch (Exception e) {
                CrossfadeLog.progress("look-ahead reopen", 5_000, () -> "look-ahead: " + id + " not opened again, " + e);
                return false;
            }
            String mime = fresh.format.getString(MediaFormat.KEY_MIME);
            if (packets == null || mime == null || !mime.equals(packets.format.getString(MediaFormat.KEY_MIME))) {
                fresh.release();
                return false;
            }
            try {
                codec.flush();
            } catch (Exception e) {
                CrossfadeLog.warn("look-ahead decoder not flushed", e);
                fresh.release();
                return false;
            }
            packets.release();
            packets = fresh;
            packets.seekTo(Math.max(0, Math.round((from - PREROLL_SECONDS) * 1e6)));
            inputDone = outputDone = starved = false;
            lastUs = -1;
            heldSize = 0;
            return true;
        }

        double end() {
            synchronized (this) {
                return Double.isNaN(start) ? acceptFrom : start + (double) frames / rate;
            }
        }

        boolean reopenAtEnd() {
            double end = end();
            acceptFrom = end;
            return reopen(end) || openAt(end);
        }

        void trim(double from) {
            synchronized (this) {
                if (Double.isNaN(start)) return;
                int drop = (int) Math.min(frames, Math.floor((from - start) * rate));
                if (drop < rate / 2) return;
                System.arraycopy(pcm, drop * channels, pcm, 0, (frames - drop) * channels);
                frames -= drop;
                start += (double) drop / rate;
            }
        }

        boolean decodeUntil(double until) {
            if (codec == null || outputDone) return true;
            long deadline = SystemClock.uptimeMillis() + POLL_MS;
            while (SystemClock.uptimeMillis() < deadline) {
                synchronized (this) {
                    if (!Double.isNaN(start) && start + (double) frames / rate >= until) return true;
                    if (frames * channels >= pcm.length) return true;
                }
                if (!inputDone) {
                    if (heldSize == 0) {
                        int size = packets.next(held);
                        // bytes not there yet, same packet again once they are
                        if (size == StreamPackets.MISSING) {
                            starved = true;
                            return true;
                        }
                        heldSize = size;
                        heldUs = packets.timeUs();
                    }
                    int index = codec.dequeueInputBuffer(5_000);
                    ByteBuffer buffer = index >= 0 ? codec.getInputBuffer(index) : null;
                    if (buffer != null) {
                        if (heldSize < 0) {
                            codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                            // end of what came of a stream still downloading, or the song's own end
                            starved = !packets.endIsFinal(lastUs);
                        } else {
                            buffer.clear();
                            buffer.put(held);
                            lastUs = heldUs;
                            codec.queueInputBuffer(index, 0, heldSize, lastUs, 0);
                        }
                        heldSize = 0;
                    }
                }
                int index = codec.dequeueOutputBuffer(info, 5_000);
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    decoding = true;
                    MediaFormat output = codec.getOutputFormat();
                    outRate = output.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    outChannels = output.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    encoding = TailRender.pcmEncoding(output);
                    continue;
                }
                if (index < 0) continue;
                if (info.size > 0) {
                    if (outRate != rate || (outChannels != channels && outChannels != 1)) {
                        codec.releaseOutputBuffer(index, false);
                        String why = String.format(Locale.US, "decodes to %d Hz x%d, the sink plays %d Hz x%d",
                                outRate, outChannels, rate, channels);
                        MediaTap.Stream wrong = packets.source;
                        if (wrong == null) throw new IllegalStateException(why);
                        otherFormat.add(wrong);
                        if (!openAt(acceptFrom)) throw new IllegalStateException(why);
                        CrossfadeLog.info(() -> "look-ahead: " + id + " on from another copy, its itag " + wrong.itag + " " + why);
                        return false;
                    }
                    decoding = true;
                    ByteBuffer buffer = codec.getOutputBuffer(index);
                    if (buffer != null) take(buffer);
                }
                codec.releaseOutputBuffer(index, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    outputDone = true;
                    return true;
                }
            }
            return false;
        }

        private void take(ByteBuffer buffer) {
            samples = TailRender.toFloats(buffer, info, encoding, samples);
            int n = TailRender.sampleCount(info, encoding) / outChannels;
            double t0 = info.presentationTimeUs / 1e6;
            synchronized (this) {
                for (int f = 0; f < n; f++) {
                    double t = t0 + (double) f / rate;
                    if (t < acceptFrom) continue;
                    if (Double.isNaN(start)) start = t;
                    long o = Math.round((t - start) * rate);
                    // placed by timestamp, whats there already stays
                    if (o < frames) continue;
                    if ((o + 1) * channels > pcm.length) return;
                    for (long gap = frames; gap < o; gap++) {
                        for (int c = 0; c < channels; c++) pcm[(int) gap * channels + c] = 0f;
                    }
                    for (int c = 0; c < channels; c++) {
                        pcm[(int) o * channels + c] = samples[f * outChannels + (outChannels == 1 ? 0 : c)];
                    }
                    frames = (int) o + 1;
                }
            }
        }

        private void releaseCodec() {
            TailRender.release(codec);
            codec = null;
            if (packets != null) {
                try {
                    packets.release();
                } catch (Exception e) {
                    CrossfadeLog.warn("lookahead: stream not released", e);
                }
                packets = null;
            }
        }

        void release() {
            releaseCodec();
            synchronized (this) {
                frames = 0;
            }
        }
    }
}
