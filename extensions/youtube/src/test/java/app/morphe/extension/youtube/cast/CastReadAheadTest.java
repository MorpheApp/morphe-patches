/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7235
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.cast;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;

import app.morphe.extension.shared.TestEnvironment;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.ByteRange;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.Format;
import app.morphe.extension.youtube.cast.CastStreamServer.Source;
import app.morphe.extension.youtube.cast.CastStreams.Stream;

public class CastReadAheadTest {
    @BeforeClass
    public static void setUp() {
        TestEnvironment.bootstrap();
    }

    private record Range(long start, long count) {
    }

    private static Stream track(int itag) {
        return track(itag, 8);
    }

    private static Stream track(int itag, long indexStart) {
        return new Stream(Format.newBuilder().setItag(itag)
                .setInitRange(ByteRange.newBuilder().setStart(0).setEnd(7))
                .setIndexRange(ByteRange.newBuilder().setStart(indexStart).setEnd(indexStart + 7))
                .build());
    }

    private static class Upstream implements Source {
        final List<Range> requests = new CopyOnWriteArrayList<>();

        @Override
        public long length() {
            return 1000;
        }

        @Override
        public String contentType() {
            return "video/mp4";
        }

        @Override
        public void write(OutputStream output, long start, long count) throws IOException {
            requests.add(new Range(start, count));
            transfer(output, start, count);
        }

        void transfer(OutputStream output, long start, long count) throws IOException {
            output.write(bytes(start, count));
        }
    }

    private static byte[] bytes(long start, long count) {
        byte[] bytes = new byte[(int) count];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) (start + i);
        }
        return bytes;
    }

    private static void checkRead(Source source, long start, long count) throws IOException {
        var output = new ByteArrayOutputStream();
        source.write(output, start, count);
        assertArrayEquals(bytes(start, count), output.toByteArray());
    }

    @Test(timeout = 5000)
    public void headerProbesAreLazyAndDoNotEvictMedia() throws Exception {
        try (var buffer = new CastReadAhead(true)) {
            var upstream = new Upstream();
            Source stream = buffer.wrap(upstream, track(137), 100);
            assertTrue(upstream.requests.isEmpty());
            checkRead(stream, 8, 8);
            checkRead(stream, 16, 10);
            checkRead(stream, 0, 8);
            checkRead(stream, 26, 30);
            // Straddle the end of the first 20-second window.
            checkRead(stream, 210, 12);
            assertEquals(List.of(new Range(0, 16), new Range(16, 200), new Range(216, 200)), upstream.requests);
        }
    }

    @Test(timeout = 5000)
    public void separateIndexProbeDoesNotPrefetchOrEvictMedia() throws Exception {
        try (var buffer = new CastReadAhead(true)) {
            var upstream = new Upstream();
            Source stream = buffer.wrap(upstream, track(137, 900), 100);
            checkRead(stream, 100, 10);
            checkRead(stream, 900, 8);
            checkRead(stream, 110, 10);
            assertEquals(List.of(new Range(100, 200), new Range(900, 8)), upstream.requests);
        }
    }

    @Test(timeout = 5000)
    public void seeksAndQualityChangesReplaceTheWindowAndClipAtEof() throws Exception {
        try (var buffer = new CastReadAhead(true)) {
            var low = new Upstream();
            var high = new Upstream();
            Source a = buffer.wrap(low, track(136), 100);
            Source b = buffer.wrap(high, track(137), 100);
            checkRead(a, 980, 20);
            checkRead(a, 200, 10);
            checkRead(b, 210, 10);
            checkRead(a, 220, 10);
            assertEquals(List.of(new Range(980, 20), new Range(200, 200), new Range(220, 200)), low.requests);
            assertEquals(List.of(new Range(210, 200)), high.requests);
        }
    }

    @Test(timeout = 5000)
    public void capsReadAheadForBothTracks() throws Exception {
        for (boolean video : new boolean[]{true, false}) {
            try (var buffer = new CastReadAhead(video)) {
                var upstream = new Upstream() {
                    @Override
                    public long length() {
                        return 32L * 1024 * 1024;
                    }
                };
                checkRead(buffer.wrap(upstream, track(video ? 137 : 140), 60), 100, 8);
                assertEquals(List.of(new Range(100, video ? 4 * 1024 * 1024 : 512 * 1024)), upstream.requests);
            }
        }
    }

    @Test(timeout = 5000)
    public void failedFillRetriesOnlyTheUndeliveredSuffix() throws Exception {
        try (var buffer = new CastReadAhead(true)) {
            var upstream = new Upstream() {
                @Override
                void transfer(OutputStream output, long start, long count) throws IOException {
                    if (requests.size() == 1) {
                        output.write(bytes(start, 3));
                        throw new IOException("Partial transfer");
                    }
                    super.transfer(output, start, count);
                }
            };
            checkRead(buffer.wrap(upstream, track(137), 100), 100, 10);
            assertEquals(List.of(new Range(100, 200), new Range(103, 7)), upstream.requests);
        }
    }

    @Test(timeout = 5000)
    public void aStalledFillDoesNotDelayASeek() throws Exception {
        var stalled = new CountDownLatch(1);
        var release = new Semaphore(0);
        var upstream = new Upstream() {
            @Override
            void transfer(OutputStream output, long start, long count) throws IOException {
                if (start == 100) {
                    stalled.countDown();
                    // A blocked network read does not end when the thread is interrupted.
                    release.acquireUninterruptibly();
                }
                super.transfer(output, start, count);
            }
        };
        try (var buffer = new CastReadAhead(true)) {
            Source stream = buffer.wrap(upstream, track(137), 100);
            var reader = new FutureTask<Void>(() -> {
                checkRead(stream, 100, 10);
                return null;
            });
            var thread = new Thread(reader);
            thread.setDaemon(true);
            thread.start();
            assertTrue(stalled.await(2, SECONDS));
            checkRead(stream, 500, 10);
        } finally {
            // The fill, and the request that waited for it and then asked for the range itself.
            release.release(2);
        }
    }

    @Test(timeout = 10000)
    public void deliversPrefixWhileFillingAndCloseUnblocksTheWaitingReader() throws Exception {
        var filling = new CountDownLatch(1);
        var blocked = new CountDownLatch(1);
        var cancelled = new CountDownLatch(1);
        var upstream = new Upstream() {
            @Override
            void transfer(OutputStream output, long start, long count) throws IOException {
                output.write(bytes(start, 8));
                filling.countDown();
                try {
                    if (!blocked.await(8, SECONDS)) {
                        throw new IOException("Loader was not cancelled");
                    }
                } catch (InterruptedException ex) {
                    cancelled.countDown();
                    throw new InterruptedIOException();
                }
            }
        };
        var buffer = new CastReadAhead(true);
        try {
            Source stream = buffer.wrap(upstream, track(137), 100);
            var reader = new FutureTask<Void>(() -> {
                checkRead(stream, 100, 16);
                return null;
            });
            var thread = new Thread(reader);
            thread.setDaemon(true);
            thread.start();
            assertTrue(filling.await(2, SECONDS));
            checkRead(stream, 102, 6);
            buffer.close();
            var failure = assertThrows(ExecutionException.class, () -> reader.get(2, SECONDS));
            assertTrue(failure.getCause() instanceof IOException);
            assertTrue(cancelled.await(2, SECONDS));
            assertThrows(IOException.class, () -> checkRead(stream, 0, 4));
            assertEquals(List.of(new Range(100, 200)), upstream.requests);
        } finally {
            blocked.countDown();
            buffer.close();
        }
    }
}
