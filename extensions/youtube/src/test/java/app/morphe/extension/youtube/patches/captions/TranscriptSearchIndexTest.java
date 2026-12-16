/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.youtube.patches.captions.CaptionTrackRequest.CancelToken;
import app.morphe.extension.youtube.patches.captions.TranscriptSearchIndex.Precision;
import app.morphe.extension.youtube.patches.captions.TranscriptSearchIndex.SearchHit;
import app.morphe.extension.youtube.patches.captions.TranscriptSearchIndex.SeekbarBins;
import app.morphe.extension.youtube.patches.captions.TranscriptSearchIndex.Snippet;

public class TranscriptSearchIndexTest {

    @After
    public void restoreConnectionProvider() {
        Requester.setConnectionProvider(null);
    }

    @Test
    public void wordTimedSegmentsResolveExactOffsetAndApply400MsPreroll() throws Exception {
        JSONArray events = new JSONArray("""
                [
                  {
                    "tStartMs": 10000,
                    "dDurationMs": 3200,
                    "segs": [
                      {"utf8": "Add"},
                      {"utf8": " 250g", "tOffsetMs": 620},
                      {"utf8": " unsalted", "tOffsetMs": 1150},
                      {"utf8": " butter", "tOffsetMs": 1780}
                    ]
                  },
                  {
                    "tStartMs": 200,
                    "dDurationMs": 1000,
                    "segs": [
                      {"utf8": "Early"},
                      {"utf8": " word", "tOffsetMs": 100}
                    ]
                  }
                ]
                """);

        TranscriptSearchIndex index = TranscriptSearchIndex.parseJson3Events(events);
        assertTrue(index.hasWordOffsets());

        List<SearchHit> butterHits = index.search("unsalted butter");
        assertEquals(1, butterHits.size());
        SearchHit hit = butterHits.get(0);
        assertEquals(11_150L, hit.timeMs());
        assertEquals(10_000L, hit.cueStartMs());
        assertEquals(Precision.WORD_TIME, hit.precision());
        assertEquals(10_750L, hit.seekTargetMs());

        // Leading segment of a word-timed ASR event inherits WORD_TIME at tStartMs.
        List<SearchHit> addHits = index.search("add");
        assertEquals(1, addHits.size());
        assertEquals(Precision.WORD_TIME, addHits.get(0).precision());
        assertEquals(10_000L, addHits.get(0).timeMs());
        assertEquals(9_600L, addHits.get(0).seekTargetMs());

        // Word-timed hit below 400ms clamps seek target to 0ms.
        List<SearchHit> earlyHits = index.search("word");
        assertEquals(1, earlyHits.size());
        assertEquals(300L, earlyHits.get(0).timeMs());
        assertEquals(0L, earlyHits.get(0).seekTargetMs());
    }

    @Test
    public void manualStyledMultiSegmentCuesWithoutOffsetsUseLineStartWithZeroPreroll() throws Exception {
        JSONArray events = new JSONArray("""
                [
                  {
                    "tStartMs": 45000,
                    "dDurationMs": 2800,
                    "segs": [
                      {"utf8": "Warning: ", "pPenId": 1},
                      {"utf8": "NullPointerException", "pPenId": 2},
                      {"utf8": " thrown on startup", "pPenId": 1}
                    ]
                  }
                ]
                """);

        TranscriptSearchIndex index = TranscriptSearchIndex.parseJson3Events(events);
        assertFalse(index.hasWordOffsets());

        List<SearchHit> hits = index.search("nullpointerexception");
        assertEquals(1, hits.size());
        SearchHit hit = hits.get(0);
        assertEquals(Precision.LINE_START, hit.precision());
        assertEquals(45_000L, hit.timeMs());
        assertEquals(45_000L, hit.seekTargetMs());
    }

    @Test
    public void normalizationHandlesFullwidthKatakanaDakutenAccentsTurkishAndCodeSymbols() throws Exception {
        JSONArray events = new JSONArray("""
                [
                  {"tStartMs": 1000, "dDurationMs": 1500, "segs": [{"utf8": "材料は２５０ｇのｶﾞﾗｽ容器とカラスの絵"}]},
                  {"tStartMs": 3000, "dDurationMs": 1500, "segs": [{"utf8": "Café Straße İstanbul kapısı tiếng Việt"}]},
                  {"tStartMs": 5000, "dDurationMs": 1500, "segs": [{"utf8": "Learn C++ and C# vs C language"}]}
                ]
                """);

        TranscriptSearchIndex index = TranscriptSearchIndex.parseJson3Events(events);

        // Fullwidth digits/ASCII match halfwidth query.
        assertEquals(1, index.search("250g").size());
        assertEquals(1, index.search("２５０Ｇ").size());

        // Halfwidth katakana + voiced sound mark ('ｶﾞﾗｽ') matches 'ガラス' and NEVER collides with unvoiced 'カラス'.
        List<SearchHit> garasu = index.search("ガラス");
        assertEquals(1, garasu.size());
        Snippet garasuSnippet = index.buildSnippet(garasu.get(0), 20);
        assertEquals("ｶﾞﾗｽ", garasuSnippet.text().substring(garasuSnippet.highlightStarts()[0], garasuSnippet.highlightEnds()[0]));

        List<SearchHit> karasu = index.search("カラス");
        assertEquals(1, karasu.size());
        Snippet karasuSnippet = index.buildSnippet(karasu.get(0), 20);
        assertEquals("カラス", karasuSnippet.text().substring(karasuSnippet.highlightStarts()[0], karasuSnippet.highlightEnds()[0]));

        // Diacritics, German sharp s, Turkish dotted/dotless I, and stacked Vietnamese combining marks.
        assertEquals(1, index.search("cafe").size());
        assertEquals(1, index.search("strasse").size());
        assertEquals(1, index.search("istanbul kapisi").size());
        assertEquals(1, index.search("tieng viet").size());

        // Technical symbols '+' and '#' remain distinct so C++ / C# do not collapse to plain 'c'.
        assertEquals(1, index.search("C++").size());
        assertEquals(1, index.search("c#").size());
    }

    @Test
    public void crossCuePhraseMatchesAcrossContinuousSpeechButNotAcrossLongSilence() throws Exception {
        JSONArray events = new JSONArray("""
                [
                  {
                    "tStartMs": 10000,
                    "dDurationMs": 2000,
                    "segs": [
                      {"utf8": "first check"},
                      {"utf8": " the network", "tOffsetMs": 1100}
                    ]
                  },
                  {
                    "tStartMs": 12400,
                    "dDurationMs": 1800,
                    "segs": [
                      {"utf8": "adapter settings"}
                    ]
                  },
                  {
                    "tStartMs": 20000,
                    "dDurationMs": 1800,
                    "segs": [
                      {"utf8": "after reboot"}
                    ]
                  }
                ]
                """);

        TranscriptSearchIndex index = TranscriptSearchIndex.parseJson3Events(events);

        // Gap between cue 0 end (12000) and cue 1 start (12400) is 400ms (<= 2500ms) -> matches!
        List<SearchHit> acrossShortGap = index.search("network adapter");
        assertEquals(1, acrossShortGap.size());
        SearchHit crossHit = acrossShortGap.get(0);
        assertEquals(0, crossHit.cueIndex());
        assertEquals(1, crossHit.endCueIndex());
        assertEquals(11_100L, crossHit.timeMs());

        Snippet crossSnippet = index.buildSnippet(crossHit, 30);
        assertEquals("network adapter",
                crossSnippet.text().substring(crossSnippet.highlightStarts()[0], crossSnippet.highlightEnds()[0]));

        // Gap between cue 1 end (14200) and cue 2 start (20000) is 5800ms (> 2500ms) -> blocked!
        assertTrue(index.search("settings after").isEmpty());
    }

    @Test
    public void sameSecondOccurrencesCoalesceIntoSingleHitWithAllMatchesHighlighted() throws Exception {
        JSONArray events = new JSONArray("""
                [
                  {
                    "tStartMs": 4000,
                    "dDurationMs": 3200,
                    "segs": [
                      {"utf8": "ぴ、ぴ、ぴがあります、ぴ、ぴがあります、ぴがあります、ぴぴぴ"}
                    ]
                  },
                  {
                    "tStartMs": 30000,
                    "dDurationMs": 2800,
                    "segs": [
                      {"utf8": "で、はっぴーもぴーすも、何人もちがって"}
                    ]
                  },
                  {
                    "tStartMs": 37100,
                    "dDurationMs": 400,
                    "segs": [
                      {"utf8": "きゃぴっても"}
                    ]
                  },
                  {
                    "tStartMs": 37650,
                    "dDurationMs": 1200,
                    "segs": [
                      {"utf8": "ぴよっても自分らしくいきる"}
                    ]
                  }
                ]
                """);

        TranscriptSearchIndex index = TranscriptSearchIndex.parseJson3Events(events);
        List<SearchHit> hits = index.search("ぴ");
        assertEquals(3, hits.size());

        // 0:04 line has 9 'ぴ' occurrences -> coalesced into 1 row with all 9 highlighted.
        SearchHit first = hits.get(0);
        assertEquals(4_000L, first.timeMs());
        assertEquals(9, first.occurrenceCount());
        Snippet firstSnippet = index.buildSnippet(first, 52);
        assertEquals(9, firstSnippet.spanCount());
        for (int i = 0; i < firstSnippet.spanCount(); i++) {
            assertEquals("ぴ", firstSnippet.text().substring(
                    firstSnippet.highlightStarts()[i], firstSnippet.highlightEnds()[i]));
        }

        // 0:30 line has 2 'ぴ' occurrences -> coalesced into 1 row with both highlighted.
        SearchHit second = hits.get(1);
        assertEquals(30_000L, second.timeMs());
        assertEquals(2, second.occurrenceCount());
        Snippet secondSnippet = index.buildSnippet(second, 52);
        assertEquals(2, secondSnippet.spanCount());
        for (int i = 0; i < secondSnippet.spanCount(); i++) {
            assertEquals("ぴ", secondSnippet.text().substring(
                    secondSnippet.highlightStarts()[i], secondSnippet.highlightEnds()[i]));
        }

        // Two consecutive short cues within the same displayed second (37.1s & 37.65s -> 0:37) also coalesce.
        SearchHit third = hits.get(2);
        assertEquals(37_100L, third.timeMs());
        assertEquals(2, third.occurrenceCount());
        Snippet thirdSnippet = index.buildSnippet(third, 52);
        assertEquals(2, thirdSnippet.spanCount());
        for (int i = 0; i < thirdSnippet.spanCount(); i++) {
            assertEquals("ぴ", thirdSnippet.text().substring(
                    thirdSnippet.highlightStarts()[i], thirdSnippet.highlightEnds()[i]));
        }
    }

    @Test
    public void wordTimedOccurrencesMergeWithinSameSecondButStaySeparateAcrossDifferentSeconds() throws Exception {
        JSONArray events = new JSONArray("""
                [
                  {
                    "tStartMs": 5000,
                    "dDurationMs": 3500,
                    "segs": [
                      {"utf8": "test"},
                      {"utf8": " again", "tOffsetMs": 400},
                      {"utf8": " test", "tOffsetMs": 900},
                      {"utf8": " next", "tOffsetMs": 1200},
                      {"utf8": " test", "tOffsetMs": 1400},
                      {"utf8": " final", "tOffsetMs": 2200},
                      {"utf8": " test", "tOffsetMs": 2800}
                    ]
                  }
                ]
                """);

        TranscriptSearchIndex index = TranscriptSearchIndex.parseJson3Events(events);
        List<SearchHit> hits = index.search("test");
        // 5.0s + 5.9s -> 0:05 (merged x2); 6.4s -> 0:06 (x1); 7.8s -> 0:07 (x1).
        assertEquals(3, hits.size());
        assertEquals(5_000L, hits.get(0).timeMs());
        assertEquals(2, hits.get(0).occurrenceCount());
        assertEquals(6_400L, hits.get(1).timeMs());
        assertEquals(1, hits.get(1).occurrenceCount());
        assertEquals(7_800L, hits.get(2).timeMs());
        assertEquals(1, hits.get(2).occurrenceCount());
    }

    @Test
    public void characterCapTruncatesCleanlyAndComputesMinutesFromCutoffEventStart() throws Exception {
        JSONArray events = new JSONArray()
                .put(new JSONObject().put("tStartMs", 60_000L).put("dDurationMs", 2_000L)
                        .put("segs", new JSONArray().put(new JSONObject().put("utf8", "alpha beta gamma"))))
                .put(new JSONObject().put("tStartMs", 75 * 60_000L + 15_000L).put("dDurationMs", 2_000L)
                        .put("segs", new JSONArray().put(new JSONObject().put("utf8", "delta epsilon zeta"))))
                .put(new JSONObject().put("tStartMs", 90 * 60_000L).put("dDurationMs", 2_000L)
                        .put("segs", new JSONArray().put(new JSONObject().put("utf8", "eta theta"))));

        // Cap of 24 chars keeps cue 0 (16 chars) and truncates at cue 1 (75m 15s -> 75 min).
        TranscriptSearchIndex index = TranscriptSearchIndex.parseJson3Events(events, 24);
        assertTrue(index.isTruncated());
        assertEquals(75, index.truncatedMinutes());
        assertEquals(1, index.cues().size());
        assertEquals(1, index.search("gamma").size());
        assertTrue(index.search("delta").isEmpty());
    }

    @Test
    public void seekbarBinsCoalesceDenseMatchesWithin200BinsAndTrackActiveBin() throws Exception {
        JSONArray events = new JSONArray();
        for (int i = 0; i < 650; i++) {
            events.put(new JSONObject()
                    .put("tStartMs", i * 1_000L)
                    .put("dDurationMs", 800L)
                    .put("segs", new JSONArray().put(new JSONObject().put("utf8", "keyword item " + i))));
        }

        TranscriptSearchIndex index = TranscriptSearchIndex.parseJson3Events(events);
        List<SearchHit> hits = index.search("keyword");
        assertEquals(650, hits.size());

        SeekbarBins bins = TranscriptSearchIndex.buildSeekbarBins(hits, 650_000L, 325);
        assertTrue(bins.count() > 0 && bins.count() <= TranscriptSearchIndex.MAX_SEEKBAR_BINS);
        assertTrue(bins.activeBin() >= 0 && bins.activeBin() < bins.count());
        assertEquals(bins.count(), bins.primaryHitIndices().length);
        for (int primaryIdx : bins.primaryHitIndices()) {
            assertTrue(primaryIdx >= 0 && primaryIdx < hits.size());
        }

        int totalCounted = 0;
        for (int c : bins.hitCounts()) {
            totalCounted += c;
        }
        assertEquals(650, totalCounted);
    }

    @Test
    public void cancelTokenAbortsPreCancelledAndInFlightPlayerAndTimedTextRequests() throws Exception {
        AtomicInteger openedConnections = new AtomicInteger();
        Requester.setConnectionProvider(url -> {
            openedConnections.incrementAndGet();
            throw new IOException("Should not open when token is already cancelled");
        });

        CancelToken preCancelled = new CancelToken();
        preCancelled.cancel();
        assertTrue(preCancelled.isCancelled());

        assertThrows(IOException.class, () ->
                CaptionTrackRequest.fetchCaptionsUnchecked("UF8uR6Z6KLc", preCancelled));
        assertThrows(IOException.class, () ->
                CaptionTrackRequest.fetchTimedTextEventsUnchecked(
                        "https://www.youtube.com/api/timedtext?v=UF8uR6Z6KLc", preCancelled));
        assertEquals(0, openedConnections.get());

        // Mid-stream cancellation disconnects the active HttpURLConnection and aborts readJson.
        for (boolean testPlayerEndpoint : new boolean[]{true, false}) {
            CancelToken liveToken = new CancelToken();
            AtomicBoolean disconnected = new AtomicBoolean();
            final HttpURLConnection[] createdConn = new HttpURLConnection[1];

            Requester.setConnectionProvider(url -> {
                HttpURLConnection conn = new HttpURLConnection(url) {
                    @Override
                    public void connect() {
                    }

                    @Override
                    public void disconnect() {
                        disconnected.set(true);
                    }

                    @Override
                    public boolean usingProxy() {
                        return false;
                    }

                    @Override
                    public OutputStream getOutputStream() {
                        return new ByteArrayOutputStream();
                    }

                    @Override
                    public int getResponseCode() {
                        return HTTP_OK;
                    }

                    @Override
                    public InputStream getInputStream() {
                        byte[] payload = "{\"events\":[{\"tStartMs\":0,\"segs\":[{\"utf8\":\"hello\"}]}]}"
                                .getBytes(StandardCharsets.UTF_8);
                        return new ByteArrayInputStream(payload) {
                            @Override
                            public int read(byte[] b, int off, int len) {
                                // Simulate user dismissing search or switching video mid-download.
                                HttpURLConnection attached = liveToken.cancel();
                                if (attached != null) {
                                    attached.disconnect();
                                }
                                return super.read(b, off, Math.min(len, 8));
                            }
                        };
                    }
                };
                createdConn[0] = conn;
                return conn;
            });

            if (testPlayerEndpoint) {
                assertThrows(IOException.class, () ->
                        CaptionTrackRequest.fetchCaptionsUnchecked("UF8uR6Z6KLc", liveToken));
            } else {
                assertThrows(IOException.class, () ->
                        CaptionTrackRequest.fetchTimedTextEventsUnchecked(
                                "https://www.youtube.com/api/timedtext?v=UF8uR6Z6KLc", liveToken));
            }
            assertNotNull(createdConn[0]);
            assertTrue(disconnected.get());
            // Subsequent cancel() returns null because the connection was already detached.
            assertSame(null, liveToken.cancel());
        }
    }

    @Test
    public void allLinesCoalescesSameSecondCuesAndFindsActiveLineForPlaybackTime() throws Exception {
        JSONArray events = new JSONArray("""
                [
                  {"tStartMs": 7000, "dDurationMs": 3000, "segs": [{"utf8": "First spoken line"}]},
                  {"tStartMs": 24100, "dDurationMs": 400, "segs": [{"utf8": "Part A"}]},
                  {"tStartMs": 24750, "dDurationMs": 1200, "segs": [{"utf8": "Part B"}]},
                  {"tStartMs": 48000, "dDurationMs": 2500, "segs": [{"utf8": "Third spoken line"}]}
                ]
                """);

        TranscriptSearchIndex index = TranscriptSearchIndex.parseJson3Events(events);
        List<SearchHit> lines = index.allLines();
        assertEquals(3, lines.size());

        assertTrue(lines.get(0).isBrowseLine());
        assertEquals(0, lines.get(0).occurrenceCount());
        assertEquals(7_000L, lines.get(0).seekTargetMs());
        assertEquals("First spoken line", index.lineText(lines.get(0)));

        assertTrue(lines.get(1).isBrowseLine());
        assertEquals(24_100L, lines.get(1).timeMs());
        assertEquals("Part A Part B", index.lineText(lines.get(1)));

        assertEquals(0, TranscriptSearchIndex.activeLineIndexAtTime(lines, 0L));
        assertEquals(0, TranscriptSearchIndex.activeLineIndexAtTime(lines, 15_000L));
        assertEquals(1, TranscriptSearchIndex.activeLineIndexAtTime(lines, 24_000L));
        assertEquals(1, TranscriptSearchIndex.activeLineIndexAtTime(lines, 35_000L));
        assertEquals(2, TranscriptSearchIndex.activeLineIndexAtTime(lines, 48_000L));
        assertEquals(2, TranscriptSearchIndex.activeLineIndexAtTime(lines, 120_000L));
    }

    @Test
    public void withTranslatedTextsPreservesCueTimestampsAndSearchesTranslatedLines() throws Exception {
        JSONArray events = new JSONArray("""
                [
                  {"tStartMs": 52400, "dDurationMs": 2020, "segs": [{"utf8": "[music]"}]},
                  {"tStartMs": 60600, "dDurationMs": 3100, "segs": [{"utf8": "Spinning"}, {"utf8": " spinning", "tOffsetMs": 800}]},
                  {"tStartMs": 64200, "dDurationMs": 4000, "segs": [{"utf8": "Here's a monster calling in my plan."}]}
                ]
                """);

        TranscriptSearchIndex source = TranscriptSearchIndex.parseJson3Events(events);
        assertTrue(source.hasWordOffsets());

        TranscriptSearchIndex translated = source.withTranslatedTexts(List.of(
                "[音楽]",
                "回転 回転",
                "私の計画に怪物が介入してきた。"
        ));
        assertEquals(false, translated.hasWordOffsets());
        assertEquals(3, translated.cues().size());

        List<SearchHit> hits = translated.search("怪物");
        assertEquals(1, hits.size());
        assertEquals(64_200L, hits.get(0).timeMs());
        assertEquals(Precision.LINE_START, hits.get(0).precision());
        assertEquals(64_200L, hits.get(0).seekTargetMs());

        List<SearchHit> repeated = translated.search("回転");
        assertEquals(1, repeated.size());
        assertEquals(2, repeated.get(0).occurrenceCount());
        assertEquals(60_600L, repeated.get(0).timeMs());
    }

    @Test
    public void timedTextFailsFastOn429WithoutRetry() {
        AtomicInteger calls = new AtomicInteger();
        Requester.setConnectionProvider(url -> new HttpURLConnection(url) {
            {
                calls.incrementAndGet();
            }

            @Override
            public void connect() {
            }

            @Override
            public void disconnect() {
            }

            @Override
            public boolean usingProxy() {
                return false;
            }

            @Override
            public int getResponseCode() {
                return 429;
            }

            @Override
            public InputStream getErrorStream() {
                return new ByteArrayInputStream(new byte[0]);
            }
        });

        assertThrows(IOException.class, () ->
                CaptionTrackRequest.fetchTimedTextEventsUnchecked(
                        "https://www.youtube.com/api/timedtext?v=6UF_qprQiu0&lang=en&tlang=ja", null));
        assertEquals(1, calls.get());
    }
}
