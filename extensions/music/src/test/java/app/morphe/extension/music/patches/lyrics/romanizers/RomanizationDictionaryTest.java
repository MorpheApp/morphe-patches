/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7173
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.atomic.AtomicInteger;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.shared.requests.FakeHttpConnection;
import app.morphe.extension.shared.requests.Requester;

public class RomanizationDictionaryTest {

    private static final RomanizationDictionary.Listener NOOP =
            new RomanizationDictionary.Listener() {
                @Override public void onDownload(String fileName, int percent) { }
                @Override public void onBuilding(int percent) { }
                @Override public void onReady(int entries) { }
                @Override public void onFailed() { }
            };

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
    }

    @After
    public void tearDown() {
        Requester.setConnectionProvider(null);
    }

    @Test
    public void busyAnswerIsRetriedUpToTheLimit() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        Deque<FakeHttpConnection> answers = new ArrayDeque<>();
        answers.add(new FakeHttpConnection(
                new URL("https://example.com/x.dict.yaml"), 503, "{}"));
        answers.add(new FakeHttpConnection(
                new URL("https://example.com/x.dict.yaml"), 503, "{}"));
        answers.add(new FakeHttpConnection(
                new URL("https://example.com/x.dict.yaml"), 200, "hello"));
        Requester.setConnectionProvider(url -> {
            attempts.incrementAndGet();
            return answers.remove();
        });

        File target = Files.createTempFile("download-test", ".yaml").toFile();
        target.delete();
        RomanizationDictionary.download("https://example.com/x.dict.yaml", target,
                "x.dict.yaml", NOOP);

        assertEquals(3, attempts.get());
        assertEquals("hello", Files.readString(target.toPath()));
    }

    @Test
    public void missingFileIsNotRetried() {
        AtomicInteger attempts = new AtomicInteger();
        Requester.setConnectionProvider(url -> {
            attempts.incrementAndGet();
            return new FakeHttpConnection(url, 404, "");
        });

        File target = new File("build/download-test-missing.yaml");
        assertThrows(FileNotFoundException.class, () ->
                RomanizationDictionary.download("https://example.com/x.dict.yaml", target,
                        "x.dict.yaml", NOOP));
        assertEquals(1, attempts.get());
    }

    @Test
    public void refusedOrUnwantedFileIsNotRetried() {
        AtomicInteger attempts = new AtomicInteger();
        AtomicInteger status = new AtomicInteger(403);
        Requester.setConnectionProvider(url -> {
            attempts.incrementAndGet();
            return new FakeHttpConnection(url, status.get(), "");
        });

        File target = new File("build/download-test-refused.yaml");
        assertThrows(IOException.class, () ->
                RomanizationDictionary.download("https://example.com/x.dict.yaml", target,
                        "x.dict.yaml", NOOP));
        assertEquals(1, attempts.get());

        // The user took the list away.
        status.set(503);
        assertThrows(IOException.class, () ->
                RomanizationDictionary.download("https://example.com/x.dict.yaml", target,
                        "x.dict.yaml", NOOP, 1 << 20, () -> false));
        assertEquals(2, attempts.get());
    }

    @Test
    public void connectionFailureIsRetriedOnceMore() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        Requester.setConnectionProvider(url -> {
            if (attempts.incrementAndGet() == 1) {
                throw new IOException("connection reset");
            }
            return new FakeHttpConnection(url, 200, "hello");
        });

        File target = Files.createTempFile("download-io-test", ".yaml").toFile();
        target.delete();
        RomanizationDictionary.download("https://example.com/x.dict.yaml", target,
                "x.dict.yaml", NOOP);

        assertEquals(2, attempts.get());
        assertEquals("hello", Files.readString(target.toPath()));
    }

    @Test
    public void transparentlyDecompressedResponseIsAccepted() throws Exception {
        // A proxy may decompress gzip while still reporting the compressed Content-Length.
        Requester.setConnectionProvider(url -> new FakeHttpConnection(url, 200, "hello world") {
            @Override
            public int getContentLength() {
                return 5;
            }
        });

        File target = Files.createTempFile("download-decompressed-test", ".yaml").toFile();
        target.delete();
        RomanizationDictionary.download("https://example.com/x.dict.yaml", target,
                "x.dict.yaml", NOOP);

        assertEquals("hello world", Files.readString(target.toPath()));
    }

    @Test
    public void truncatedResponseStillFails() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        Requester.setConnectionProvider(url -> {
            attempts.incrementAndGet();
            return new FakeHttpConnection(url, 200, "hi") {
                @Override
                public int getContentLength() {
                    return 20;
                }
            };
        });

        File target = Files.createTempFile("download-truncated-test", ".yaml").toFile();
        target.delete();
        assertThrows(IOException.class, () ->
                RomanizationDictionary.download("https://example.com/x.dict.yaml", target,
                        "x.dict.yaml", NOOP));
        assertEquals(3, attempts.get());
    }

    @Test
    public void httpDowngradeIsRefused() throws Exception {
        Requester.setConnectionProvider(url -> new FakeHttpConnection(
                new URL("http://example.com/x.dict.yaml"), 200, "hello"));
        assertThrows(RomanizationDictionary.LastingFailure.class, () ->
                RomanizationDictionary.openConnection(
                        "https://example.com/x.dict.yaml", "x.dict.yaml"));
    }
}
