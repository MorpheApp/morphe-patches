/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

public class CaptionInputReplayTest {
    @org.junit.BeforeClass
    public static void captionsActive() {
        CaptionsActive.overrideForTest(true, true);
    }


    @Test
    public void noProgressBulkReadDoesNotSpinOrLoseTheNextByte() throws Exception {
        byte[] bytes = {0, 1, 2, 3};
        var input = new ByteArrayInputStream(bytes) {
            boolean stalled;
            @Override public int read(byte[] b, int off, int len) {
                if (stalled) throw new AssertionError("bulk read retried without progress");
                stalled = true;
                return 0;
            }
            @Override public int read() {
                stalled = false;
                return super.read();
            }
        };
        var copy = CaptionInputReplay.copy(input, bytes.length);
        assertTrue(copy.complete);
        assertArrayEquals(bytes, copy.bytes);
    }

    @Test
    public void shortReadsAndCapacityTransitionsReplayTheEntireStream() throws Exception {
        var random = new java.util.Random(6147);
        for (int limit : new int[]{0, 1, 8191, 8192, 8193, 16384, 65535}) {
            for (int delta = -2; delta <= 3; delta++) {
                byte[] bytes = new byte[Math.max(0, limit + delta)];
                random.nextBytes(bytes);
                var input = new ByteArrayInputStream(bytes) {
                    @Override public int read(byte[] b, int off, int len) {
                        return super.read(b, off, Math.min(len, random.nextInt(127) + 1));
                    }
                };
                var copy = CaptionInputReplay.copy(input, limit);
                assertEquals(bytes.length <= limit, copy.complete);
                assertEquals(Math.min(limit + 1, bytes.length), copy.bytes.length);
                assertArrayEquals(bytes, read(copy.input));
            }
        }
    }

    @Test
    public void preservesEveryInputByteIncludingNewlines() throws Exception {
        byte[] bytes = "<p>A\n\nB\n</p>".getBytes(StandardCharsets.UTF_8);
        CaptionInputReplay.Copy copy =
                CaptionInputReplay.copy(new ByteArrayInputStream(bytes), 1024);
        assertTrue(copy.complete);
        assertArrayEquals(bytes, copy.bytes);
        assertArrayEquals(bytes, read(copy.input));
    }

    @Test
    public void oversizedInputStillReachesParserUnchanged() throws Exception {
        byte[] bytes = new byte[8192];
        for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) i;
        CaptionInputReplay.Copy copy = CaptionInputReplay.copy(new ByteArrayInputStream(bytes), 31);
        assertFalse(copy.complete);
        assertTrue(copy.bytes.length <= 32);
        assertArrayEquals(bytes, read(copy.input));
    }

    @Test
    public void preservesEmptyAndExactLimitInput() throws Exception {
        assertTrue(CaptionInputReplay.copy(new ByteArrayInputStream(new byte[0]), 10).complete);
        byte[] bytes = new byte[10];
        CaptionInputReplay.Copy copy = CaptionInputReplay.copy(new ByteArrayInputStream(bytes), 10);
        assertTrue(copy.complete);
        assertArrayEquals(bytes, read(copy.input));
    }

    @Test(expected = IOException.class)
    public void preservesReadFailures() throws Exception {
        CaptionInputReplay.copy(
                new InputStream() {
                    @Override
                    public int read() throws IOException {
                        throw new IOException("test failure");
                    }
                },
                1024);
    }

    @Test
    public void sharedTrackRoutingRepairsInputAndRetainsParserOwnedClose() throws Exception {
        byte[] source =
                """
                        <timedtext format='3'><head><ws id='1' mh='2'/></head>\
                        <body><w t='0' id='1' ws='1'/>\
                        <p t='0' d='2000' w='1'>one</p>\
                        <p t='1000' d='1000' w='1' a='1'>
                        </p>\
                        <p t='1500' d='2000' w='1' a='1'>
                        </p>\
                        <p t='2000' d='4000' w='1'>two</p></body></timedtext>"""
                        .getBytes(StandardCharsets.UTF_8);
        boolean[] closed = {false};
        InputStream original =
                new ByteArrayInputStream(source) {
                    @Override
                    public void close() {
                        closed[0] = true;
                    }
                };
        Track track = new Track();
        TranslatedCaptionPensPatch.setParsedRequest(
                (TranslatedCaptionPensPatch.CaptionRequestInterface) () -> track);
        assertEquals(1, track.vssReads);
        InputStream repaired = TranslatedCaptionPensPatch.repairPublisherInput(original);
        assertEquals(2, CaptionXml.read(read(repaired)).getElementsByTagName("p").getLength());
        assertFalse(closed[0]);
        repaired.close();
        assertTrue(closed[0]);
        // A non-caption request must clear the previous translated decoder state.
        TranslatedCaptionPensPatch.setParsedRequest(null);
        InputStream next = new ByteArrayInputStream(source);
        assertSame(next, TranslatedCaptionPensPatch.repairPublisherInput(next));
    }

    @Test
    public void failedSourceGetterClearsRepairAndPreservesTranslatedStyle() throws Exception {
        Track track = new Track();
        TranslatedCaptionPensPatch.CaptionRequestInterface request = () -> track;
        try {
            TranslatedCaptionPensPatch.setParsedRequest(request);
            track.urlUnavailable = true;
            TranslatedCaptionPensPatch.setParsedRequest(request);
            assertEquals(Integer.MIN_VALUE, TranslatedCaptionPensPatch.getPenId(7));
            InputStream input = new ByteArrayInputStream(new byte[] {1});
            assertSame(input, TranslatedCaptionPensPatch.repairPublisherInput(input));
        } finally {
            TranslatedCaptionPensPatch.setParsedRequest(null);
        }
    }

    private static final class Track implements AutoTranslateCaptionsPatch.CaptionTrackInterface {
        int vssReads;
        boolean urlUnavailable;
        @Override
        public String patch_getLanguageCode() {
            return "de";
        }

        @Override
        public String patch_getVssId() {
            vssReads++;
            return "ta.en.de";
        }

        @Override
        public String patch_getUrl() {
            if (urlUnavailable) throw new NoSuchMethodError("URL getter unavailable");
            return "https://www.youtube.com/api/timedtext?kind=asr&lang=en&tlang=de";
        }

        @Override
        public AutoTranslateCaptionsPatch.CaptionTrackInterface patch_copyTranslation(
                String languageCode, String url, String vssId, CharSequence label) {
            throw new UnsupportedOperationException();
        }
    }

    private static byte[] read(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[113];
        int n;
        while ((n = input.read(buffer)) != -1) output.write(buffer, 0, n);
        return output.toByteArray();
    }
}
