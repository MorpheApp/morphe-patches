/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6567
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import app.morphe.extension.shared.requests.Requester;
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

        TranscriptSearchIndex index = TranscriptSearchIndex.parse(events);

        List<SearchHit> butterHits = index.search("unsalted butter");
        assertEquals(1, butterHits.size());
        SearchHit hit = butterHits.get(0);
        assertEquals(11_150L, hit.timeMs());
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

        TranscriptSearchIndex index = TranscriptSearchIndex.parse(events);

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

        TranscriptSearchIndex index = TranscriptSearchIndex.parse(events);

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

        TranscriptSearchIndex index = TranscriptSearchIndex.parse(events);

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

        TranscriptSearchIndex index = TranscriptSearchIndex.parse(events);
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

        TranscriptSearchIndex index = TranscriptSearchIndex.parse(events);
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
        TranscriptSearchIndex index = TranscriptSearchIndex.parse(events, 24);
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

        TranscriptSearchIndex index = TranscriptSearchIndex.parse(events);
        List<SearchHit> hits = index.search("keyword");
        assertEquals(650, hits.size());

        SeekbarBins bins = SeekbarBins.create(hits, 650_000L);
        assertTrue(bins.count() > 0 && bins.count() <= TranscriptSearchIndex.MAX_SEEKBAR_BINS);
        assertEquals(-1, bins.binOfHit(-1));
        assertEquals(0, bins.binOfHit(0));
        assertEquals(bins.count() - 1, bins.binOfHit(649));
        final int activeBin = bins.binOfHit(325);
        assertTrue(bins.firstHitIndices()[activeBin] <= 325);
        assertTrue(bins.firstHitIndices()[activeBin + 1] > 325);
        assertEquals(0.5f, bins.centerRatios()[activeBin], 1f / TranscriptSearchIndex.MAX_SEEKBAR_BINS);
        assertEquals(bins.count(), bins.firstHitIndices().length);

        int totalCounted = 0;
        for (int c : bins.hitCounts()) {
            totalCounted += c;
        }
        assertEquals(650, totalCounted);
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

        TranscriptSearchIndex index = TranscriptSearchIndex.parse(events);
        List<SearchHit> lines = index.allLines();
        assertEquals(3, lines.size());

        assertTrue(lines.get(0).isBrowseLine());
        assertEquals(0, lines.get(0).occurrenceCount());
        assertEquals(7_000L, lines.get(0).seekTargetMs());
        assertEquals("First spoken line", index.lineText(lines.get(0)));

        assertTrue(lines.get(1).isBrowseLine());
        assertEquals(24_100L, lines.get(1).timeMs());
        assertEquals("Part A Part B", index.lineText(lines.get(1)));

        assertEquals(-1, TranscriptSearchIndex.indexAtTime(List.of(), 0L));
        assertEquals(0, TranscriptSearchIndex.indexAtTime(lines, 0L));
        assertEquals(0, TranscriptSearchIndex.indexAtTime(lines, 24_000L));
        assertEquals(1, TranscriptSearchIndex.indexAtTime(lines, 24_100L));
        assertEquals(1, TranscriptSearchIndex.indexAtTime(lines, 35_000L));
        assertEquals(2, TranscriptSearchIndex.indexAtTime(lines, 48_000L));
        assertEquals(2, TranscriptSearchIndex.indexAtTime(lines, 120_000L));
    }

    @Test
    public void newSearchSelectsTheNextHitAndChangedSearchTheClosest() throws Exception {
        JSONArray events = new JSONArray("""
                [
                  {"tStartMs": 10000, "segs": [{"utf8": "word"}]},
                  {"tStartMs": 20000, "segs": [{"utf8": "word"}]},
                  {"tStartMs": 30000, "segs": [{"utf8": "word"}]}
                ]
                """);
        List<SearchHit> hits = TranscriptSearchIndex.parse(events).search("word");

        assertEquals(-1, TranscriptSearchIndex.initialHitIndex(List.of(), 0L));
        assertEquals(0, TranscriptSearchIndex.initialHitIndex(hits, 0L));
        assertEquals(0, TranscriptSearchIndex.initialHitIndex(hits, 11_500L));
        assertEquals(1, TranscriptSearchIndex.initialHitIndex(hits, 11_501L));
        assertEquals(2, TranscriptSearchIndex.initialHitIndex(hits, 99_000L));

        assertEquals(-1, TranscriptSearchIndex.closestHitIndex(List.of(), 0L));
        assertEquals(0, TranscriptSearchIndex.closestHitIndex(hits, 0L));
        assertEquals(0, TranscriptSearchIndex.closestHitIndex(hits, 14_000L));
        assertEquals(1, TranscriptSearchIndex.closestHitIndex(hits, 16_000L));
        assertEquals(2, TranscriptSearchIndex.closestHitIndex(hits, 99_000L));
    }

    @Test
    public void marksOfOtherScriptsAreNotRemoved() throws Exception {
        JSONArray events = new JSONArray("""
                [
                  {"tStartMs": 1000, "segs": [{"utf8": "यह किताब है"}]},
                  {"tStartMs": 3000, "segs": [{"utf8": "Café ❤️ crème"}]}
                ]
                """);
        TranscriptSearchIndex index = TranscriptSearchIndex.parse(events);

        assertEquals(1, index.search("किताब").size());
        // Another vowel is another word.
        assertTrue(index.search("कताब").isEmpty());
        assertTrue(index.search("कोताब").isEmpty());
        // Composed and decomposed accents, with a symbol between the words.
        assertEquals(1, index.search("café creme").size());
        assertTrue(index.search("?!").isEmpty());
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

        TranscriptSearchIndex source = TranscriptSearchIndex.parse(events);
        assertEquals(Precision.WORD_TIME, source.search("spinning").get(0).precision());

        TranscriptSearchIndex translated = source.withTranslatedTexts(List.of(
                "[音楽]",
                "回転 回転",
                "私の計画に怪物が介入してきた。"
        ));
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
                CaptionTrackRequest.fetchEvents(CaptionTrackRequest.openTimedText(
                        "https://www.youtube.com/api/timedtext?v=6UF_qprQiu0&lang=en&tlang=ja"), null));
        assertEquals(1, calls.get());
    }

    @Test
    public void cjkCrossCuePhraseMatchesWithoutInsertedSpace() throws Exception {
        JSONArray events = new JSONArray("""
                [
                  {"tStartMs": 10000, "dDurationMs": 1500, "segs": [{"utf8": "設定の方"}]},
                  {"tStartMs": 11600, "dDurationMs": 1500, "segs": [{"utf8": "法を説明します"}]},
                  {"tStartMs": 13200, "dDurationMs": 400, "segs": [{"utf8": "コーヒー"}]},
                  {"tStartMs": 13650, "dDurationMs": 1000, "segs": [{"utf8": "カップを用意"}]},
                  {"tStartMs": 14800, "dDurationMs": 400, "segs": [{"utf8": "今年は2026"}]},
                  {"tStartMs": 15250, "dDurationMs": 400, "segs": [{"utf8": "年、"}]},
                  {"tStartMs": 15700, "dDurationMs": 800, "segs": [{"utf8": "第2回"}]},
                  {"tStartMs": 16600, "dDurationMs": 800, "segs": [{"utf8": "check"}]},
                  {"tStartMs": 17500, "dDurationMs": 800, "segs": [{"utf8": "項目"}]},
                  {"tStartMs": 18400, "dDurationMs": 800, "segs": [{"utf8": "next"}]},
                  {"tStartMs": 22000, "dDurationMs": 1500, "segs": [{"utf8": "してください"}]}
                ]
                """);

        TranscriptSearchIndex index = TranscriptSearchIndex.parse(events);
        assertFalse(index.isTruncated());

        List<SearchHit> methodHits = index.search("設定の方法");
        assertEquals(1, methodHits.size());
        assertEquals(10_000L, methodHits.get(0).timeMs());
        Snippet methodSnippet = index.buildSnippet(methodHits.get(0), 20);
        assertEquals("設定の方法", methodSnippet.text().substring(
                methodSnippet.highlightStarts()[0], methodSnippet.highlightEnds()[0]));

        List<SearchHit> cupHits = index.search("コーヒーカップ");
        assertEquals(1, cupHits.size());
        Snippet cupSnippet = index.buildSnippet(cupHits.get(0), 20);
        assertEquals("コーヒーカップ", cupSnippet.text().substring(
                cupSnippet.highlightStarts()[0], cupSnippet.highlightEnds()[0]));
        assertEquals("コーヒーカップを用意", index.lineText(index.allLines().get(2)));

        List<SearchHit> yearHits = index.search("2026年");
        assertEquals(1, yearHits.size());
        Snippet yearSnippet = index.buildSnippet(yearHits.get(0), 20);
        assertEquals("2026年", yearSnippet.text().substring(
                yearSnippet.highlightStarts()[0], yearSnippet.highlightEnds()[0]));
        assertEquals("年、第2回", index.lineText(index.allLines().get(4)));

        assertEquals(1, index.search("check 項目").size());
        assertTrue(index.search("check項目").isEmpty());
        assertEquals(1, index.search("項目 next").size());
        assertTrue(index.search("項目next").isEmpty());
        assertTrue(index.search("nextして").isEmpty());
    }
}
