/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6158
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import app.morphe.extension.assistant.LyricsEmbeddingBridge.Category;
import app.morphe.extension.assistant.LyricsEmbeddingBridge.Seed;
import app.morphe.extension.music.patches.lyrics.LyricsFixtures;
import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;

/**
 * Tests for the on-device similarity filter. The bridge itself is exercised with a real model,
 * so here we check that settings are registered with the right defaults, that disabling the
 * filter is a no-op, and that user settings are mined into conservative literal seeds.
 */
public class LyricsEmbeddingFilterTest {

    private boolean previousEnabled;
    private float previousThreshold;
    private float previousMargin;

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
        previousEnabled = LyricsFilterDefaults.LYRICS_EMBEDDING_FILTER.get();
        previousThreshold = LyricsFilterDefaults.LYRICS_EMBEDDING_REMOVE_THRESHOLD.get();
        previousMargin = LyricsFilterDefaults.LYRICS_EMBEDDING_MARGIN.get();
        LyricsFilterDefaults.LYRICS_EMBEDDING_FILTER.save(false);
    }

    @After
    public void tearDown() {
        LyricsFilterDefaults.LYRICS_EMBEDDING_FILTER.save(previousEnabled);
        LyricsFilterDefaults.LYRICS_EMBEDDING_REMOVE_THRESHOLD.save(previousThreshold);
        LyricsFilterDefaults.LYRICS_EMBEDDING_MARGIN.save(previousMargin);
    }

    @Test
    public void settingsAreRegisteredWithDefaults() {
        assertNotNull(LyricsFilterDefaults.LYRICS_EMBEDDING_FILTER);
        assertNotNull(LyricsFilterDefaults.LYRICS_EMBEDDING_REMOVE_THRESHOLD);
        assertNotNull(LyricsFilterDefaults.LYRICS_EMBEDDING_MARGIN);
        assertNotNull(LyricsFilterDefaults.LYRICS_EMBEDDING_MAX_REMOVE_RATIO);
        assertNotNull(LyricsFilterDefaults.LYRICS_EMBEDDING_CREDIT_THRESHOLD);
        assertNotNull(LyricsFilterDefaults.LYRICS_EMBEDDING_DECORATION_THRESHOLD);
        assertNotNull(LyricsFilterDefaults.LYRICS_EMBEDDING_EXCLUDE_THRESHOLD);
        assertNotNull(LyricsFilterDefaults.LYRICS_EMBEDDING_DRY_RUN);
        assertNotNull(LyricsFilterDefaults.LYRICS_EMBEDDING_BASELINE_SIGMAS);
        assertNotNull(LyricsFilterDefaults.LYRICS_EMBEDDING_BASELINE_MIN_SAMPLES);
        assertNotNull(LyricsFilterDefaults.LYRICS_EMBEDDING_MIN_LEXICAL_OVERLAP);
        assertNotNull(LyricsFilterDefaults.LYRICS_EMBEDDING_MIDDLE_LEXICAL_BONUS);
        assertFalse(LyricsFilterDefaults.LYRICS_EMBEDDING_FILTER.get());
        assertFalse(LyricsFilterDefaults.LYRICS_EMBEDDING_DRY_RUN.get());
        assertEquals(0.35f, LyricsFilterDefaults.LYRICS_EMBEDDING_MAX_REMOVE_RATIO.get(), 0f);
    }

    @Test
    public void disabledFilterReturnsOriginal() {
        Lyrics lyrics = LyricsFixtures.synced(
                new LyricsLine(0, "版权所有，未经许可请勿使用"),
                new LyricsLine(1000, "a real lyric line"));
        assertSame(lyrics, LyricsFilter.filterLyricsEmbedding(lyrics));
    }

    @Test
    public void nullAndNotFoundReturnUnchanged() {
        assertSame(Lyrics.NOT_FOUND, LyricsFilter.filterLyricsEmbedding(Lyrics.NOT_FOUND));
        assertNull(LyricsFilter.filterLyricsEmbedding(null));
    }

    @Test
    public void hiddenThresholdsAreMutable() {
        LyricsFilterDefaults.LYRICS_EMBEDDING_REMOVE_THRESHOLD.save(0.9f);
        LyricsFilterDefaults.LYRICS_EMBEDDING_MARGIN.save(0.1f);
        assertEquals(0.9f, LyricsFilterDefaults.LYRICS_EMBEDDING_REMOVE_THRESHOLD.get(), 0f);
        assertEquals(0.1f, LyricsFilterDefaults.LYRICS_EMBEDDING_MARGIN.get(), 0f);
    }

    @Test
    public void localSettingIsUsedVerbatim() {
        assertEquals("a,b,c", MetadataCleaner.resolveSettingForUse("a,b,c"));
        assertEquals("", MetadataCleaner.resolveSettingForUse(null));
        assertEquals("", MetadataCleaner.resolveSettingForUse("   "));
    }

    @Test
    public void literalExtractionKeepsContentAndSkipsClasses() {
        List<String> literals = LyricsEmbeddingSeeds.extractLiterals(
                ".*?(?:未经.*?(?:不得|禁止)|纯音乐，请欣赏).*");
        assertTrue(literals.contains("未经"));
        assertTrue(literals.contains("禁止"));
        assertTrue(literals.contains("纯音乐，请欣赏"));
        assertFalse(literals.contains(".*?"));
    }

    @Test
    public void literalExtractionReadsTitleDecorations() {
        List<String> literals = LyricsEmbeddingSeeds.extractLiterals(
                "(?i)\\s*[（(\\[【][^）)\\]】]*?(?:official\\s+)?"
                        + "(?:video|audio|music\\s+video)[^）)\\]】]*[）)\\]】]");
        assertTrue(literals.contains("official"));
        assertTrue(literals.contains("video"));
        assertTrue(literals.contains("audio"));
        assertTrue(literals.contains("music"));
        assertFalse(literals.contains("["));
        assertFalse(literals.contains("（"));
    }

    @Test
    public void literalExtractionDropsShortLatinNoise() {
        assertTrue(LyricsEmbeddingSeeds.extractLiterals("(?:ed)?").isEmpty());
    }

    @Test
    public void userSettingsProduceSeeds() {
        List<Seed> seeds = LyricsEmbeddingSeeds.all();
        assertTrue(seeds.stream().anyMatch(seed -> seed.category() == Category.LYRIC_JUNK
                && seed.text().equals("未经")));
        assertTrue(seeds.stream().anyMatch(seed -> seed.category() == Category.CREDIT
                && seed.text().equals("A&R")));
        assertTrue(seeds.stream().anyMatch(seed -> seed.category() == Category.STOPWORD
                && seed.text().equals("the")));
    }

    @Test
    public void adaptiveThresholdRaisesAbsoluteForTightDistribution() {
        List<Float> scores = Arrays.asList(
                0.7889f, 0.8013f, 0.8197f, 0.8271f, 0.8304f,
                0.8377f, 0.8395f, 0.8504f, 0.8821f);
        float threshold = LyricsFilter.adaptiveThreshold(scores, 0.86f, 3f, 8);
        assertTrue(threshold > 0.86f);
        assertTrue(threshold < 0.95f);
    }

    @Test
    public void adaptiveThresholdFallsBackWhenTooFewSamples() {
        List<Float> scores = Arrays.asList(0.7f, 0.95f);
        assertEquals(0.86f,
                LyricsFilter.adaptiveThreshold(scores, 0.86f, 3f, 8), 0f);
    }

    @Test
    public void lexicalOverlapRequiresSharedFragments() {
        assertEquals(0f,
                LyricsFilter.lexicalOverlap("我會讓", Arrays.asList("未经", "版权所有")), 0f);
        assertTrue(LyricsFilter.lexicalOverlap("我會讓你", Arrays.asList("我會讓")) > 0.5f);
    }

    @Test
    public void lexicalOverlapDiagnosticReportsMatchAtStart() {
        LyricsFilter.OverlapMatch match = LyricsFilter.lexicalOverlapMatch(
                "一个人看风景一个人拉小提琴", Arrays.asList("小提琴"));

        assertEquals(1f, match.overlap(), 0f);
        assertEquals("小提琴", match.seed());
        assertEquals(10, match.matchStart());
        assertEquals(13, match.matchEnd());
        assertFalse(match.matchAtStart());
    }

    @Test
    public void lyricJunkRequiresContiguousSeedMatch() {
        LyricsFilter.OverlapMatch scattered = LyricsFilter.lexicalOverlapMatch(
                "所有版权都归你", Arrays.asList("版权所有"));
        assertEquals(-1, scattered.matchStart());
        assertEquals("SEED_NOT_CONTIGUOUS", LyricsFilter.lyricJunkReason(
                0.9f, 0.86f, 0.8f, 0.04f, scattered.overlap(), 0.35f,
                scattered.matchStart() >= 0));

        LyricsFilter.OverlapMatch contiguous = LyricsFilter.lexicalOverlapMatch(
                "版权所有 未经许可", Arrays.asList("版权所有"));
        assertTrue(contiguous.matchStart() >= 0);
        assertEquals("ACCEPTED", LyricsFilter.lyricJunkReason(
                0.9f, 0.86f, 0.8f, 0.04f, contiguous.overlap(), 0.35f,
                contiguous.matchStart() >= 0));
    }

    @Test
    public void titleDecorationSeedMustBeContiguous() {
        LyricsFilter.OverlapMatch scattered = LyricsFilter.lexicalOverlapMatch(
                "Remix", Arrays.asList("remaster"));
        assertEquals(-1, scattered.matchStart());
        assertTrue(scattered.overlap() >= 0.35f);
    }

    @Test
    public void creditEmbeddingRequiresLineStartMatch() {
        LyricsFilter.OverlapMatch insideLyric = LyricsFilter.lexicalOverlapMatch(
                "一个人看风景一个人拉小提琴", Arrays.asList("小提"));
        assertFalse(LyricsFilter.shouldMarkCreditEmbedding(
                0.884268f, 0.853049f, insideLyric.overlap(), 0.35f, insideLyric.matchAtStart()));

        LyricsFilter.OverlapMatch atLineStart = LyricsFilter.lexicalOverlapMatch(
                "小提琴：测试人员", Arrays.asList("小提琴"));
        assertTrue(atLineStart.matchAtStart());
        assertTrue(LyricsFilter.shouldMarkCreditEmbedding(
                0.884268f, 0.853049f, atLineStart.overlap(), 0.35f, atLineStart.matchAtStart()));
        assertFalse(LyricsFilter.shouldMarkCreditEmbedding(
                0.8f, 0.853049f, atLineStart.overlap(), 0.35f, atLineStart.matchAtStart()));
        assertFalse(LyricsFilter.shouldMarkCreditEmbedding(
                Float.NaN, 0.853049f, atLineStart.overlap(), 0.35f, atLineStart.matchAtStart()));
    }
}
