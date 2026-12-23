/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4866
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.patches.lyrics.romanizers.ThaiCharacterCluster;
import app.morphe.extension.music.patches.lyrics.ui.WordAnimationUtils.AlignedSyllable;
import app.morphe.extension.music.patches.lyrics.ui.WordAnimationUtils.MergedRomanCluster;
import app.morphe.extension.music.patches.lyrics.ui.WordAnimationUtils.MergedRuby;
import app.morphe.extension.music.patches.lyrics.ui.WordAnimationUtils.ReconstructedWord;
import app.morphe.extension.music.patches.lyrics.ui.WordAnimationUtils.RomanizedWordCluster;
import app.morphe.extension.music.patches.lyrics.ui.WordAnimationUtils.VisualCluster;
import app.morphe.extension.music.patches.lyrics.ui.WordAnimationUtils.WipeResult;
import app.morphe.extension.music.patches.lyrics.ui.WordAnimationUtils.WordTimestamp;
import app.morphe.extension.music.settings.Settings.WordHighlightMode;

public class WordAnimationUtilsTest {

    @BeforeClass
    public static void bootstrapSettings() {
        LyricsTestEnv.bootstrap();
    }

    @Test
    public void thaiBreakFallsOnCharacterClusterBoundary() {
        // Thai has no spaces, so the wrap finder must accept a TCC boundary as a legal line break;
        // otherwise no break is inserted and the expanded romaji runs off the right edge.
        String text = "สวัสดีภาษาไทย";
        Set<Integer> ends = ThaiCharacterCluster.endPositions(text);
        Integer brk = WordAnimationUtils.findSafeBreakOffsetOrNull(text, 4, 0);
        Assert.assertNotNull(brk);
        Assert.assertTrue(brk > 0);
        Assert.assertTrue("break must land on a TCC boundary, not inside a vowel/tone cluster",
                ends.contains(brk));
    }

    @Test
    public void thaiBreakWalksBackToPreviousClusterBoundary() {
        String text = "กรุงเทพมหานคร";
        Set<Integer> ends = ThaiCharacterCluster.endPositions(text);
        Integer brk = WordAnimationUtils.findSafeBreakOffsetOrNull(text, 3, 0);
        Assert.assertNotNull(brk);
        Assert.assertTrue(brk > 0);
        Assert.assertTrue(ends.contains(brk));
    }

    @Test
    public void cjkAndSpaceBreaksAreUnchanged() {
        Integer cjk = WordAnimationUtils.findSafeBreakOffsetOrNull("你好世界", 2, 0);
        Assert.assertNotNull(cjk);
        Assert.assertEquals(Integer.valueOf(2), cjk);
        Integer spaced = WordAnimationUtils.findSafeBreakOffsetOrNull("hello world", 6, 0);
        Assert.assertNotNull(spaced);
        Assert.assertEquals(Integer.valueOf(6), spaced);
    }

    @Test
    public void shapingWordRangesKeepDifferentWordGroupsSeparate() {
        // Thai syllables are written without spaces, so a shaping pass that only looked at
        // whitespace used to merge them and erase their ICU word ids.
        List<WordTimestamp> words = List.of(
                new WordTimestamp("กำ", 0.0, 1.0, false, false, null, null, 0),
                new WordTimestamp("ลัง", 1.0, 2.0, false, false, null, null, 1),
                new WordTimestamp("รัก", 2.0, 3.0, false, false, null, null, 2));
        List<int[]> ranges = WordAnimationUtils.shapingWordRanges(words);
        Assert.assertEquals(3, ranges.size());
        for (int[] range : ranges) {
            Assert.assertEquals(range[0], range[1]);
        }
        List<WordTimestamp> shaped = WordAnimationUtils.mergeShapingWords(words, ranges);
        Assert.assertEquals(3, shaped.size());
        Assert.assertEquals(0, shaped.get(0).wordGroup());
        Assert.assertEquals(1, shaped.get(1).wordGroup());
        Assert.assertEquals(2, shaped.get(2).wordGroup());
    }

    @Test
    public void karaokeSwitchesByWordGroupForUnspacedAndCjkScripts() {
        app.morphe.extension.music.settings.Settings.LYRICS_WORD_ANIMATION_MODE.save(
                app.morphe.extension.music.settings.Settings.WORD_ANIM_KARAOKE);
        try {
            // Thai: three syllables written without spaces, each its own ICU word.
            List<AlignedSyllable> thai = List.of(
                    new AlignedSyllable(new WordTimestamp("กำ", 0.0, 0.1, false, false, null, null, 0), 0, 2),
                    new AlignedSyllable(new WordTimestamp("ลัง", 0.1, 0.2, false, false, null, null, 1), 2, 4),
                    new AlignedSyllable(new WordTimestamp("รัก", 0.2, 0.3, false, false, null, null, 2), 4, 6));
            List<ReconstructedWord> thaiWords = WordAnimationUtils.buildReconstructedWords(thai, "กำลังรัก");
            Assert.assertEquals(3, thaiWords.size());
            long[][] thaiWindows = WordAnimationUtils.wordWindowsForSyllables(thai);
            Assert.assertArrayEquals(new long[]{0, 100, 200}, thaiWindows[0]);
            Assert.assertArrayEquals(new long[]{100, 200, 300}, thaiWindows[1]);

            // CJK: one word per character, so karaoke must not merge the run.
            List<AlignedSyllable> cjk = syllableLine("你我他", new int[]{0, 1, 2});
            List<ReconstructedWord> cjkWords = WordAnimationUtils.buildReconstructedWords(cjk, "你我他");
            Assert.assertEquals(3, cjkWords.size());
            long[][] cjkWindows = WordAnimationUtils.wordWindowsForSyllables(cjk);
            Assert.assertArrayEquals(new long[]{0, 10, 20}, cjkWindows[0]);
            Assert.assertArrayEquals(new long[]{10, 20, 30}, cjkWindows[1]);
        } finally {
            app.morphe.extension.music.settings.Settings.LYRICS_WORD_ANIMATION_MODE.resetToDefault();
        }
    }

    @Test
    public void testHighlightFractionAcrossAllFourModes() {
        long start = 1000L, end = 2000L;
        Assert.assertEquals(0f, WordAnimationUtils.highlightFraction(start, end, 990L, WordHighlightMode.SMOOTH), 0f);
        Assert.assertEquals(0.5f, WordAnimationUtils.highlightFraction(start, end, 1500L, WordHighlightMode.SMOOTH), 0f);
        Assert.assertEquals(0.5f, WordAnimationUtils.highlightFraction(start, end, 1500L, WordHighlightMode.SHARP), 0f);
        Assert.assertEquals(1f, WordAnimationUtils.highlightFraction(start, end, 1500L, WordHighlightMode.CHARACTER), 0f);
        Assert.assertEquals(1f, WordAnimationUtils.highlightFraction(start, end, 1500L, WordHighlightMode.KARAOKE), 0f);
        Assert.assertEquals(1f, WordAnimationUtils.highlightFraction(start, end, 2000L, WordHighlightMode.SHARP), 0f);
    }

    @Test
    public void testBidiStrippingAndScriptDetection() {
        String dirty = "\u200BHello\u200F \u202AWorld\uFEFF";
        Assert.assertEquals("Hello World", LyricsTextUtils.stripBidiControls(dirty));
        Assert.assertTrue(WordAnimationUtils.isNeedSplitOnly("東京"));
        Assert.assertTrue(WordAnimationUtils.isNeedSplitOnly("사랑해!"));
        Assert.assertFalse(WordAnimationUtils.isNeedSplitOnly("Hello"));
        Assert.assertFalse(WordAnimationUtils.isNeedSplitOnly("Tokyo東京"));
        Assert.assertTrue(LyricsSpanBuilder.isRtlText("مرحبا"));
        Assert.assertTrue(LyricsTextUtils.containsJoiningScript("مرحبا"));
        Assert.assertFalse(LyricsSpanBuilder.isRtlText("Hello"));
    }

    @Test
    public void testSafeBreakOffsetAvoidsProhibitedStart() {
        String text = "君のことが好きだ。本当に";
        int rawBreak = text.indexOf('。');
        Integer safe = WordAnimationUtils.findSafeBreakOffsetOrNull(text, rawBreak, 0);
        Assert.assertNotNull(safe);
        Assert.assertNotEquals("Should not break right before prohibited start '。'", rawBreak, (int) safe);
    }

    @Test
    public void testSyllableAlignmentAndReconstructedWords() {
        List<WordTimestamp> words = List.of(
                new WordTimestamp("for", 1.0, 1.4, false, false, null),
                new WordTimestamp("ev", 1.4, 1.8, false, false, null),
                new WordTimestamp("er", 1.8, 2.5, true, false, null),
                new WordTimestamp("more", 2.5, 3.8, false, false, null)
        );
        String mainText = "forever more";
        List<AlignedSyllable> aligned = WordAnimationUtils.alignSyllablesForFormatting(words, mainText);
        Assert.assertEquals(4, aligned.size());
        Assert.assertEquals(0, aligned.get(0).startOffset());
        Assert.assertEquals(3, aligned.get(0).endOffset());
        Assert.assertEquals(3, aligned.get(1).startOffset());
        Assert.assertEquals(5, aligned.get(1).endOffset());
        Assert.assertEquals(5, aligned.get(2).startOffset());
        Assert.assertEquals(7, aligned.get(2).endOffset());
        Assert.assertEquals(8, aligned.get(3).startOffset());
        Assert.assertEquals(12, aligned.get(3).endOffset());

        List<ReconstructedWord> rec = WordAnimationUtils.buildReconstructedWords(aligned, mainText);
        Assert.assertEquals(2, rec.size());
        Assert.assertEquals(3, rec.get(0).syllables().size());
        Assert.assertEquals(1000L, rec.get(0).wordStartTimeMs());
        Assert.assertEquals(2500L, rec.get(0).wordEndTimeMs());
        Assert.assertEquals(1, rec.get(1).syllables().size());
    }

    @Test
    public void testReconstructedWordsFollowWordGroups() {
        List<WordTimestamp> words = List.of(
                new WordTimestamp("燦", 1.0, 1.2, false, false, null, null, 0),
                new WordTimestamp("然", 1.2, 1.4, false, false, null, null, 0),
                new WordTimestamp("と", 1.4, 1.5, false, false, null, null, 1),
                new WordTimestamp("輝", 1.5, 1.7, false, false, null, null, 2),
                new WordTimestamp("く", 1.7, 1.9, false, false, null, null, 2),
                new WordTimestamp("街", 1.9, 2.1, false, false, null, null, 3));
        String mainText = "燦然と輝く街";
        List<AlignedSyllable> aligned = WordAnimationUtils.alignSyllablesForFormatting(words, mainText);

        List<ReconstructedWord> rec = WordAnimationUtils.buildReconstructedWords(aligned, mainText);
        Assert.assertEquals(4, rec.size());
        Assert.assertEquals(2, rec.get(0).syllables().size());
        Assert.assertEquals(1000L, rec.get(0).wordStartTimeMs());
        Assert.assertEquals(1400L, rec.get(0).wordEndTimeMs());
        Assert.assertEquals(1, rec.get(1).syllables().size());
        Assert.assertEquals(1500L, rec.get(2).wordStartTimeMs());
        Assert.assertEquals(1900L, rec.get(2).wordEndTimeMs());
    }

    @Test
    public void testReconstructedWordDoesNotJoinUngroupedNeighbour() {
        List<WordTimestamp> words = List.of(
                new WordTimestamp("a", 1.0, 1.2, false, false, null, null, 0),
                new WordTimestamp("b", 1.2, 1.4, false, false, null, null, -1));
        List<AlignedSyllable> aligned = WordAnimationUtils.alignSyllablesForFormatting(words, "ab");
        List<ReconstructedWord> rec = WordAnimationUtils.buildReconstructedWords(aligned, "ab");
        Assert.assertEquals(2, rec.size());
    }

    @Test
    public void testComputeWipeLeadingEdgeGrowAndCrossSyllable() {
        VisualCluster vc0 = new VisualCluster(
                0, 4, 0, 0f, 0f, 50f,
                false, false, false, false,
                0L, 0L, 0f, 0f, -1f, null,
                1f, 0f, 0f, 0L, 0);
        WipeResult wipe = new WipeResult();
        // Leading edge grow ramp when localX < halfGradientWidth (gradientWidth = 20f, half = 10f, localX = 5f -> growWidth = 10.0f)
        WordAnimationUtils.computeWipe(
                vc0, false, 0f, 200f, 0f, 50f,
                0, 0, 5f, false, 0.25f, 20f, 0L, 0L, 0L, false, wipe);
        Assert.assertEquals(WordAnimationUtils.WIPE_BAND, wipe.mode);
        Assert.assertEquals(0f, wipe.bandStart, 0.001f);
        Assert.assertEquals(10.0f, wipe.bandEnd, 0.001f);
    }

    @Test
    public void testEmphasisTableAndGlowCurve() {
        float[] table = WordSweepAnimator.buildEmphasisTable(1500L, 600L);
        Assert.assertEquals(WordSweepAnimator.EMPHASIS_TABLE_FRAMES * 2, table.length);

        WordSweepAnimator.EmphasisSample sample = new WordSweepAnimator.EmphasisSample();
        WordSweepAnimator.sampleEmphasisCached(table, 0f, sample);
        Assert.assertEquals(0f, sample.lift, 0.0001f);
        Assert.assertEquals(0f, sample.pulse, 0.0001f);

        WordSweepAnimator.sampleEmphasisCached(table, 1f, sample);
        Assert.assertEquals(1f, sample.lift, 0.0001f);
        Assert.assertEquals(0f, sample.pulse, 0.0001f);

        Assert.assertEquals(0f, WordSweepAnimator.emphasisGlowOpacity(0f), 0.001f);
        Assert.assertEquals(0.8f, WordSweepAnimator.emphasisGlowOpacity(0.15f), 0.001f);
        Assert.assertEquals(1.0f, WordSweepAnimator.emphasisGlowOpacity(0.30f), 0.001f);
        Assert.assertEquals(0.3f, WordSweepAnimator.emphasisGlowOpacity(0.60f), 0.001f);
        Assert.assertEquals(0f, WordSweepAnimator.emphasisGlowOpacity(1.0f), 0.001f);
    }

    @Test
    public void testMapFormattedToMainOffsetsSpaceAndDirectInsert() {
        String mainKo = "평범한 건 지루해";
        String fmtKo = "평범한 건\n지루해";
        int[] mapKo = WordAnimationUtils.mapFormattedToMainOffsets(fmtKo, mainKo);
        Assert.assertEquals(mainKo.indexOf("평"), mapKo[fmtKo.indexOf("평")]);
        Assert.assertEquals(mainKo.indexOf("건"), mapKo[fmtKo.indexOf("건")]);
        Assert.assertEquals(mainKo.indexOf("지"), mapKo[fmtKo.indexOf("지")]);
        Assert.assertEquals(mainKo.indexOf("해"), mapKo[fmtKo.indexOf("해")]);

        String mainJa = "こんにちは世界";
        String fmtJa = "こんにちは\n世界";
        int[] mapJa = WordAnimationUtils.mapFormattedToMainOffsets(fmtJa, mainJa);
        Assert.assertEquals(mainJa.indexOf("は"), mapJa[fmtJa.indexOf("は")]);
        Assert.assertEquals(mainJa.indexOf("世"), mapJa[fmtJa.indexOf("世")]);
        Assert.assertEquals(mainJa.indexOf("界"), mapJa[fmtJa.indexOf("界")]);
    }

    @Test
    public void testHasAnyRomanizedAndRubySyllables() {
        List<WordTimestamp> words = List.of(
                new WordTimestamp("평", 0.0, 0.5, false, false, null, "pyeong"),
                new WordTimestamp("범", 0.5, 1.0, false, false, null, null)
        );
        String mainText = "평범";
        List<AlignedSyllable> aligned = WordAnimationUtils.alignSyllablesForFormatting(words, mainText);
        Assert.assertTrue(WordAnimationUtils.hasAnyRomanizedSyllables(
                aligned, null, "pyeong beom", mainText));
        Assert.assertFalse(WordAnimationUtils.hasAnyRomanizedSyllables(
                aligned, null, mainText, mainText));
        Assert.assertTrue(WordAnimationUtils.hasAnyRubySyllables(true, aligned, mainText));
        Assert.assertFalse(WordAnimationUtils.hasAnyRubySyllables(false, aligned, mainText));
    }

    @Test
    public void testFormatMainTextWithResultPreservesUnchangedText() {
        List<WordTimestamp> words = List.of(
                new WordTimestamp("hel", 0.0, 0.5, false, false, null, null),
                new WordTimestamp("lo", 0.5, 1.0, false, false, null, null)
        );
        WordAnimationUtils.FormattedMainText disabled = WordAnimationUtils.formatMainTextWithResult(
                "hello", words, null, null, false, false, new android.text.TextPaint(), 500);
        Assert.assertEquals("hello", disabled.text);
        Assert.assertNull(disabled.alignedIfUnchanged);

        WordAnimationUtils.FormattedMainText enabled = WordAnimationUtils.formatMainTextWithResult(
                "hello", words, null, null, true, false, new android.text.TextPaint(), 500);
        Assert.assertEquals("hello", enabled.text);
        Assert.assertNotNull(enabled.alignedIfUnchanged);
        Assert.assertEquals(2, enabled.alignedIfUnchanged.size());
    }

    @Test
    public void testJapaneseClusterJoinMergesOkuriganaAndRespectsWordSpaces() {
        // Kanji stem + okurigana merge when unspaced ("限"+"りの", "黒"+"い", "越"+"えて", "愛"+"し"+"て")
        Assert.assertTrue(WordAnimationUtils.canJoinUnspacedJapaneseSyllables(
                "限", "りの", 1, 1, false, "kagi"));
        Assert.assertTrue(WordAnimationUtils.canJoinUnspacedJapaneseSyllables(
                "黒", "い", 1, 1, false, "kuro"));
        Assert.assertTrue(WordAnimationUtils.canJoinUnspacedJapaneseSyllables(
                "愛", "し", 1, 1, false, "ai"));

        // Particle/word boundaries with trailing space or explicit gap stop cluster merging
        Assert.assertFalse(WordAnimationUtils.canJoinUnspacedJapaneseSyllables(
                "りの", "無い", 3, 3, true, "ri no "));
        Assert.assertFalse(WordAnimationUtils.canJoinUnspacedJapaneseSyllables(
                "りの", "無い", 3, 3, false, "ri no "));
        Assert.assertFalse(WordAnimationUtils.canJoinUnspacedJapaneseSyllables(
                "すべて", "愛", 3, 4, false, "subete"));

        // Latin syllables remain separate unless explicitly continuous in Latin logic
        Assert.assertFalse(WordAnimationUtils.canJoinUnspacedJapaneseSyllables(
                "for", "ev", 3, 3, false, "for"));
    }

    @Test
    public void testRomajiClusterKeepsOneToOneSyllableReadings() {
        Assert.assertFalse(WordAnimationUtils.canMergeRomanSyllable(
                "限", "り", 1, 1, false, "kagi", "ri", 1, false, false));
        Assert.assertFalse(WordAnimationUtils.canMergeRomanSyllable(
                "黒", "い", 1, 1, false, "kuro", "i", 1, false, false));
        Assert.assertFalse(WordAnimationUtils.canMergeRomanSyllable(
                "爱", "し", 1, 1, false, "ai", "shi", 1, false, false));

        Assert.assertTrue(WordAnimationUtils.canMergeRomanSyllable(
                "限", "りの", 1, 1, false, "kagi", null, 1, false, false));

        Assert.assertFalse(WordAnimationUtils.canMergeRomanSyllable(
                "限", "り", 1, 1, true, "kagi ", null, 1, false, false));
        Assert.assertFalse(WordAnimationUtils.canMergeRomanSyllable(
                "限", "り", 1, 1, false, "kagi", null, 3, false, false));
    }

    @Test
    public void testRomajiClusterMergesOnlyWithinOneWord() {
        Assert.assertTrue(WordAnimationUtils.canMergeRomanSyllable(
                "一", "个", 1, 1, false, "yí", "gè", 1, true, true));
        Assert.assertTrue(WordAnimationUtils.canMergeRomanSyllable(
                "限", "り", 1, 1, false, "kagi", "ri", 1, true, true));

        Assert.assertFalse(WordAnimationUtils.canMergeRomanSyllable(
                "个", "人", 1, 1, false, "gè", "rén", 1, false, true));

        // Same word ignores the cap.
        Assert.assertTrue(WordAnimationUtils.canMergeRomanSyllable(
                "一", "个", 1, 1, false, "yí", "gè", 3, true, true));
    }

    @Test
    public void testSameWordMergesEvenWithAnEmptyReading() {
        Assert.assertTrue(WordAnimationUtils.canMergeRomanSyllable(
                "一", "个", 1, 1, false, "yí", null, 3, true, true));
        Assert.assertFalse(WordAnimationUtils.canMergeRomanSyllable(
                "个", "人", 1, 1, false, "gè", null, 1, false, true));
    }

    @Test
    public void testRepeatedSyllablesKeepTheirOwnOffsets() {
        List<WordTimestamp> words = List.of(
                new WordTimestamp("人", 0, 0.1, false, false, "rén"),
                new WordTimestamp("人", 0.1, 0.2, false, false, "rén"),
                new WordTimestamp("人", 0.2, 0.3, false, false, "rén"));
        List<AlignedSyllable> aligned = WordAnimationUtils.alignSyllablesForFormatting(
                words, "人 人 人");
        Assert.assertEquals(0, aligned.get(0).startOffset());
        Assert.assertEquals(2, aligned.get(1).startOffset());
        Assert.assertEquals(4, aligned.get(2).startOffset());
    }

    @Test
    public void testMergedClusterKeepsEverySyllableReading() {
        String mainText = "一个人";
        List<AlignedSyllable> aligned = syllableLine(mainText, new int[]{0, 0, 0});
        MergedRomanCluster merged = WordAnimationUtils.mergeRomanCluster(aligned,
                new String[]{"yí", "gè", "rén"}, new long[]{0, 100, 200},
                new long[]{100, 200, 300}, mainText, new int[]{0, 0, 0}, 0, true);
        Assert.assertEquals("yígèrén", merged.text());
        Assert.assertEquals(3, merged.endOffset());
        Assert.assertEquals(300L, merged.endMs());
        Assert.assertEquals(2, merged.lastIndex());
        Assert.assertEquals(3, merged.segments().size());
        Assert.assertEquals(200L, merged.segments().get(2).startMs());
    }

    @Test
    public void testRubyRunSharesTheWordBoundary() {
        List<AlignedSyllable> aligned = List.of(
                new AlignedSyllable(new WordTimestamp("限", 0, 0.1, false, false, null, "かぎ", 0), 0, 1),
                new AlignedSyllable(new WordTimestamp("り", 0.1, 0.2, false, false, null, "り", 0), 1, 2),
                new AlignedSyllable(new WordTimestamp("時", 0.2, 0.3, false, false, null, "とき", 1), 2, 3));
        MergedRuby run = WordAnimationUtils.mergeRubyRun(aligned, 0);
        Assert.assertEquals("かぎり", run.text());
        Assert.assertEquals(1, run.endIndex());
        MergedRuby single = WordAnimationUtils.mergeRubyRun(aligned, 2);
        Assert.assertEquals("とき", single.text());
        Assert.assertEquals(2, single.endIndex());
    }

    @Test
    public void testMergedClusterStopsAtAWordBoundary() {
        String mainText = "一个人";
        List<AlignedSyllable> aligned = syllableLine(mainText, new int[]{0, 0, 1});
        MergedRomanCluster merged = WordAnimationUtils.mergeRomanCluster(aligned,
                new String[]{"yí", "gè", "rén"}, new long[]{0, 100, 200},
                new long[]{100, 200, 300}, mainText, new int[]{0, 0, 0}, 0, true);
        Assert.assertEquals("yígè", merged.text());
        Assert.assertEquals(2, merged.endOffset());
        Assert.assertEquals(1, merged.lastIndex());
        Assert.assertEquals(2, merged.segments().size());
    }

    @Test
    public void testMergedClusterFillsAnEmptyReadingWithoutLosingTheNext() {
        String mainText = "一个人";
        List<AlignedSyllable> aligned = syllableLine(mainText, new int[]{0, 0, 0});
        MergedRomanCluster merged = WordAnimationUtils.mergeRomanCluster(aligned,
                new String[]{"yí", "", "rén"}, new long[]{0, 100, 200},
                new long[]{100, 200, 300}, mainText, new int[]{0, 0, 0}, 0, true);
        Assert.assertEquals("yírén", merged.text());
        Assert.assertEquals(2, merged.segments().size());
        Assert.assertEquals(200L, merged.segments().get(0).endMs());
        Assert.assertEquals(200L, merged.segments().get(1).startMs());
    }

    private static List<AlignedSyllable> syllableLine(String text, int[] groups) {
        List<AlignedSyllable> out = new ArrayList<>(groups.length);
        for (int i = 0; i < groups.length; i++) {
            WordTimestamp syllable = new WordTimestamp(
                    text.substring(i, i + 1), i / 100.0, (i + 1) / 100.0,
                    false, false, "yí", null, groups[i]);
            out.add(new AlignedSyllable(syllable, i, i + 1));
        }
        return out;
    }

    @Test
    public void testWordGroupSurvivesSpanConversion() {
        List<WordTiming> timings = List.of(
                new WordTiming(0, 1, 0, 100, "yí", false, null, false, 4),
                new WordTiming(1, 2, 100, 200, "gè", false, null, false, 4),
                new WordTiming(2, 3, 200, 300, "rén", false, null, false, 5));

        List<WordTimestamp> words = WordTimestamp.fromSpanTimings("一个人", timings, false);
        Assert.assertEquals(3, words.size());
        Assert.assertEquals(4, words.get(0).wordGroup());
        Assert.assertEquals(4, words.get(1).wordGroup());
        Assert.assertEquals(5, words.get(2).wordGroup());
    }

    @Test
    public void testIndependentRomanWipeFollowsRomajiSegmentTimings() {
        // Simulates merged cluster "kagiri no" [0..40px="kagi" 100..300ms, 40..90px="ri no" 300..700ms]
        // followed by a gap/space [90..110px], then "nai" [110..150px 800..1200ms]
        float[] segStartX = {0f, 40f, 110f};
        float[] segEndX = {40f, 90f, 150f};
        long[] segStartMs = {100L, 300L, 800L};
        long[] segEndMs = {300L, 700L, 1200L};
        float lastRomEnd = 150f;
        float subGrad = 20f;
        float[] out = new float[2];

        // Before first segment -> unlit
        WordAnimationUtils.computeIndependentRomanWipe(
                segStartX, segEndX, segStartMs, segEndMs, lastRomEnd, 50L, subGrad, false, out);
        Assert.assertTrue(out[0] < 0f);
        Assert.assertEquals(0f, out[1], 0.01f);

        // Midpoint of first sub-segment "kagi" (200ms -> halfway across [0..40px])
        WordAnimationUtils.computeIndependentRomanWipe(
                segStartX, segEndX, segStartMs, segEndMs, lastRomEnd, 200L, subGrad, false, out);
        Assert.assertEquals(20f, out[0], 0.05f);

        // Midpoint of second sub-segment "ri no" (500ms -> halfway across [40..90px])
        WordAnimationUtils.computeIndependentRomanWipe(
                segStartX, segEndX, segStartMs, segEndMs, lastRomEnd, 500L, subGrad, false, out);
        Assert.assertEquals(65f, out[0], 0.05f);

        // Inside pause between words (750ms -> halfway across space [90..110px])
        WordAnimationUtils.computeIndependentRomanWipe(
                segStartX, segEndX, segStartMs, segEndMs, lastRomEnd, 750L, subGrad, false, out);
        Assert.assertEquals(100f, out[0], 0.05f);

        // Midpoint of final word "nai" (1000ms -> halfway across [110..150px] + half feather shift)
        WordAnimationUtils.computeIndependentRomanWipe(
                segStartX, segEndX, segStartMs, segEndMs, lastRomEnd, 1000L, subGrad, false, out);
        Assert.assertEquals(130f, out[0], 0.05f);
        Assert.assertEquals(5f, out[1], 0.05f);

        // Past end of line -> full pastColor
        WordAnimationUtils.computeIndependentRomanWipe(
                segStartX, segEndX, segStartMs, segEndMs, lastRomEnd, 1250L, subGrad, false, out);
        Assert.assertEquals(Float.MAX_VALUE, out[0], 0.01f);

        // Forced past (even before endMs) -> full pastColor
        WordAnimationUtils.computeIndependentRomanWipe(
                segStartX, segEndX, segStartMs, segEndMs, lastRomEnd, 500L, subGrad, true, out);
        Assert.assertEquals(Float.MAX_VALUE, out[0], 0.01f);
    }

    @Test
    public void testResolvedRomanSyllableTextsKeepOneToOneMapping() {
        String mainText = "限りの";
        List<WordTimestamp> words = List.of(
                new WordTimestamp("限", 0.0, 0.4, false, false, null, null),
                new WordTimestamp("り", 0.4, 0.7, false, false, null, null),
                new WordTimestamp("の", 0.7, 1.0, false, false, null, null));
        List<AlignedSyllable> aligned = WordAnimationUtils.alignSyllablesForFormatting(words, mainText);

        // Per-word readings.
        List<WordTimestamp> romanized = List.of(
                new WordTimestamp("kagi", 0.0, 0.4, false, false, "kagi", null),
                new WordTimestamp("ri", 0.4, 0.7, false, false, "ri", null),
                new WordTimestamp("no", 0.7, 1.0, false, false, "no", null));
        String[] fromWords = WordAnimationUtils.resolvedRomanSyllableTexts(
                aligned, romanized, null, mainText);
        Assert.assertNotNull(fromWords);
        Assert.assertEquals(3, fromWords.length);
        Assert.assertEquals("kagi", fromWords[0].trim());
        Assert.assertEquals("ri", fromWords[1].trim());
        Assert.assertEquals("no", fromWords[2].trim());

        // Whole-line reading split into the same number of slots.
        String[] fromLine = WordAnimationUtils.resolvedRomanSyllableTexts(
                aligned, null, "kagi ri no", mainText);
        Assert.assertNotNull(fromLine);
        Assert.assertEquals(3, fromLine.length);
        Assert.assertEquals("kagi", fromLine[0].trim());
        Assert.assertEquals("ri", fromLine[1].trim());
        Assert.assertEquals("no", fromLine[2].trim());
    }

    @Test
    public void testShouldForceRomanPastWaitsForActiveFinishingSweep() {
        // Deactivating while still finishing the final word sweep must NOT force romaji past.
        Assert.assertFalse(WordSweepAnimator.shouldForceRomanPast(false, false, true, true, true, WordHighlightMode.SMOOTH));
        // Once finishing completes while deactivating fade is still running, allow forcing past.
        Assert.assertTrue(WordSweepAnimator.shouldForceRomanPast(false, false, true, false, true, WordHighlightMode.SMOOTH));
        // Explicit allSung always forces past.
        Assert.assertTrue(WordSweepAnimator.shouldForceRomanPast(true, true, true, true, false, WordHighlightMode.SMOOTH));
        // Active line never forces past unless allSung.
        Assert.assertFalse(WordSweepAnimator.shouldForceRomanPast(false, true, true, false, true, WordHighlightMode.SMOOTH));
    }

    @Test
    public void testWordWindowsUseOneWindowPerWordGroup() {
        List<AlignedSyllable> syllables = syllableLine("abc", new int[]{0, 0, 1});
        long[][] windows = WordAnimationUtils.wordWindowsForSyllables(syllables);
        // The first two syllables share word 0, so both layers see [0..20ms].
        Assert.assertEquals(0L, windows[0][0]);
        Assert.assertEquals(0L, windows[0][1]);
        Assert.assertEquals(20L, windows[1][0]);
        Assert.assertEquals(20L, windows[1][1]);
        Assert.assertEquals(20L, windows[0][2]);
        Assert.assertEquals(30L, windows[1][2]);
    }

    @Test
    public void testKaraokeDoesNotForceRomanizationPastWhileLineEnds() {
        WordHighlightMode karaoke = WordHighlightMode.KARAOKE;
        Assert.assertFalse(WordSweepAnimator.shouldForceRomanPast(false, false, true, false, true, karaoke));
        Assert.assertFalse(WordSweepAnimator.shouldForceRomanPast(true, false, true, false, true, karaoke));
        Assert.assertTrue(WordSweepAnimator.shouldForceRomanPast(true, true, true, true, false, karaoke));
    }

    @Test
    public void testEmphasisRampsSmoothlyFromOneSecondThreshold() {
        Assert.assertEquals(0f, WordSweepAnimator.emphasisAmplitude(1.0), 0.0001f);
        Assert.assertEquals(0f, WordSweepAnimator.emphasisGlowMax(1.0), 0.0001f);
        Assert.assertEquals(0.25f, WordSweepAnimator.emphasisAmplitude(1.25), 0.0001f);
        Assert.assertEquals(0.225f, WordSweepAnimator.emphasisGlowMax(1.25), 0.0001f);
        Assert.assertEquals(1.0f, WordSweepAnimator.emphasisAmplitude(2.5), 0.0001f);
        Assert.assertEquals(0.45f, WordSweepAnimator.emphasisGlowMax(2.5), 0.0001f);
    }

    @Test
    public void testComputeWipeDoesNotShiftBeforeFinalSyllable() {
        WordAnimationUtils.VisualCluster midCluster = new WordAnimationUtils.VisualCluster(
                0, 4, 0, 100f, 0f, 40f,
                false, false, false, false,
                0L, 400L, 0f, 0f, 0f,
                null, 1f, 0f, 0f, 0L, 1, 1);
        WordAnimationUtils.WipeResult out = new WordAnimationUtils.WipeResult();

        // Mid-line active syllable (not last of line): gradient band stays centered on curGX (no lineProg advance).
        WordAnimationUtils.computeWipe(
                midCluster, false, 0f, 200f, 100f, 140f,
                1, 0, 120f, false, 0.5f, 40f, 0L, 0L, 0L, false, out);
        Assert.assertEquals(WordAnimationUtils.WIPE_BAND, out.mode);
        Assert.assertEquals(0f, out.bandStart, 0.01f);
        Assert.assertEquals(40f, out.bandEnd, 0.01f);

        // Final syllable on line advances by activeSylProgress * halfGradientWidth (0.5 * 20 = 10px).
        WordAnimationUtils.computeWipe(
                midCluster, false, 0f, 200f, 100f, 140f,
                1, 0, 120f, true, 0.5f, 40f, 0L, 0L, 0L, false, out);
        Assert.assertEquals(WordAnimationUtils.WIPE_BAND, out.mode);
        Assert.assertEquals(10f, out.bandStart, 0.01f);
        Assert.assertEquals(50f, out.bandEnd, 0.01f);
    }

    @Test
    public void testIndicJoiningDetectionAndGraphemeRanges() {
        Assert.assertTrue(LyricsTextUtils.containsJoiningScript("रंग"));
        Assert.assertTrue(LyricsTextUtils.containsJoiningScript("चाँद"));
        Assert.assertFalse(LyricsTextUtils.containsJoiningScript("तरह"));

        // Combining marks and matras stay grouped with their base character instead of splitting.
        List<int[]> rang = WordAnimationUtils.graphemeRanges("रंग");
        Assert.assertEquals(2, rang.size());
        Assert.assertEquals("रं", "रंग".substring(rang.get(0)[0], rang.get(0)[1]));
        Assert.assertEquals("ग", "रंग".substring(rang.get(1)[0], rang.get(1)[1]));

        List<int[]> chaand = WordAnimationUtils.graphemeRanges("चाँद\nसा");
        Assert.assertEquals(3, chaand.size());
        Assert.assertEquals("चाँ", "चाँद\nसा".substring(chaand.get(0)[0], chaand.get(0)[1]));
        Assert.assertEquals("द", "चाँद\nसा".substring(chaand.get(1)[0], chaand.get(1)[1]));
        Assert.assertEquals("सा", "चाँद\nसा".substring(chaand.get(2)[0], chaand.get(2)[1]));
    }

    @Test
    public void testRubyElevationTracksHeavyMainClusterTopDelta() {
        float[] baseY = new float[]{100f, 100f, 100f};
        float[] drawY = new float[]{95f, 92f, 80f};
        float[] scaleX = new float[]{1.0f, 1.1f, 1.2f};
        float[] pivotY = new float[]{60f, 60f, 60f};

        // Regular syllable: no scaling, top moves purely with drawY - baseY (-5px).
        Assert.assertEquals(-5f, WordSweepAnimator.clusterTopDelta(drawY[0], baseY[0], scaleX[0], pivotY[0]), 0.001f);

        // Heavy glowing cluster at idx 1: -8px translation - (0.1 * 60) = -14px upward top expansion.
        Assert.assertEquals(-14f, WordSweepAnimator.clusterTopDelta(drawY[1], baseY[1], scaleX[1], pivotY[1]), 0.001f);

        // Ruby overlapping [0, 1] lifts cleanly above the heavy kanji even if rubyElev itself is only -2.5f.
        // Cluster 2 does not overlap [0, 1] and must be ignored.
        float resolved = WordSweepAnimator.resolveRubyClusterElevY(
                -2.5f, new int[]{0, 1}, drawY, baseY, scaleX, pivotY);
        Assert.assertEquals(-14f, resolved, 0.001f);

        // Unrelated ruby falling back to its own ElevTracks value when no main cluster moved higher.
        float solo = WordSweepAnimator.resolveRubyClusterElevY(
                -2.5f, new int[0], drawY, baseY, scaleX, pivotY);
        Assert.assertEquals(-2.5f, solo, 0.001f);

        // Reveal/collapse shift: drawY matches restY when shiftProgress < 1f even though restY < static baseY.
        float[] restYDuringShift = new float[]{70f, 70f, 70f};
        float[] drawYDuringShift = new float[]{65f, 70f, 70f};
        float duringShift = WordSweepAnimator.resolveRubyClusterElevY(
                -5f, new int[]{0}, drawYDuringShift, restYDuringShift, new float[]{1f, 1f, 1f}, pivotY);
        Assert.assertEquals(-5f, duringShift, 0.001f);
    }

    @Test
    public void testDifferentJapaneseWordGroupsDoNotMergeEvenWithoutSpaces() {
        Assert.assertFalse(WordAnimationUtils.canMergeRomanSyllable(
                "キミの", "前では", 3, 3, false, "kimi no", "mae dewa", 1, false, true));
        Assert.assertTrue(WordAnimationUtils.canMergeRomanSyllable(
                "キミ", "の", 2, 2, false, "kimi", "no", 1, true, true));
    }

    @Test
    public void testPopulateLtrRomanLinePreservesMinClusterGap() {
        float gap = WordAnimationUtils.minRomanClusterGap(70f);
        float rubyGap = WordAnimationUtils.minRubyClusterGap(70f);
        Assert.assertTrue("cluster gap should scale noticeably with font size", gap >= 9.5f);
        Assert.assertTrue("ruby gap should remain narrower than full-word romaji gap", rubyGap < gap);

        // Two unspaced-romaji clusters ("maibyou", "mai") where centering the first cluster
        // under a wider main span must still leave at least minClusterGap before the next cluster.
        List<RomanizedWordCluster> clusters = List.of(
                new RomanizedWordCluster(0, 0, 2, "maibyou", 0, 0L, 500L, 0f, null, 80f, List.of()),
                new RomanizedWordCluster(1, 3, 5, "mai", 0, 500L, 1000L, 0f, null, 45f, List.of())
        );
        float[] charXMap = new float[]{0f, 60f, 120f, 120f, 160f, 200f};
        float[] romanStartShift = new float[]{0f, 0f};
        float[] drawX = new float[2];
        float[] mainStart = new float[2];
        float[] mainEnd = new float[2];
        float[] romWidth = new float[2];

        WordAnimationUtils.populateLtrRomanLine(
                clusters, charXMap, romanStartShift, 0f, 0f, 200f, gap,
                drawX, mainStart, mainEnd, romWidth);

        float actualGap = drawX[1] - (drawX[0] + romWidth[0]);
        Assert.assertTrue("expected gap >= " + gap + " but got " + actualGap, actualGap >= gap - 0.01f);
    }

    @Test
    public void testPopulateLtrRomanLineSeparatesCollapsedTrailingSpaceClusters() {
        float gap = WordAnimationUtils.minRomanClusterGap(70f);
        // Simulate a preceding cluster whose base X overlaps the following cluster.
        List<RomanizedWordCluster> clusters = List.of(
                new RomanizedWordCluster(0, 0, 2, "hansei", 0, 0L, 500L, 0f, null, 110f, List.of()),
                new RomanizedWordCluster(1, 3, 4, "ten", 0, 500L, 1000L, 0f, null, 45f, List.of())
        );
        float[] charXMap = new float[]{0f, 50f, 100f, 100f, 140f};
        float[] romanStartShift = new float[]{0f, 0f};
        float[] drawX = new float[2];
        float[] mainStart = new float[2];
        float[] mainEnd = new float[2];
        float[] romWidth = new float[2];

        WordAnimationUtils.populateLtrRomanLine(
                clusters, charXMap, romanStartShift, 0f, 0f, 140f, gap,
                drawX, mainStart, mainEnd, romWidth);

        float actualGap = drawX[1] - (drawX[0] + romWidth[0]);
        Assert.assertEquals(gap, actualGap, 0.01f);
    }

    @Test
    public void testClusterGapLooksPastUnromanizedSyllables() {
        List<RomanizedWordCluster> clusters = List.of(
                new RomanizedWordCluster(0, 0, 1, "a", 0, 0L, 500L, 0f, null, 10f, List.of()),
                new RomanizedWordCluster(2, 2, 3, "b", 0, 1000L, 1500L, 0f, null, 10f, List.of()));

        // The next cluster starts at syllable 2, but a syllable-1-only check would miss it and
        // reserve no gap, letting the second cluster overlap the first.
        Assert.assertTrue(WordAnimationUtils.hasFollowingClusterOnLine(1, clusters, 0));
        Assert.assertFalse(WordAnimationUtils.hasFollowingClusterOnLine(1, clusters, 1));

        List<AlignedSyllable> aligned = List.of(
                new AlignedSyllable(new WordTimestamp("a", 0.0, 0.5, false, false, null, "a"), 0, 1),
                new AlignedSyllable(new WordTimestamp("b", 0.5, 1.0, false, false, null, null), 1, 2),
                new AlignedSyllable(new WordTimestamp("c", 1.0, 1.5, false, false, null, "c"), 2, 3));
        RomanizedWordCluster merged = new RomanizedWordCluster(
                0, 0, 3, "abc", 0, 0L, 1500L, 0f, null, 30f, List.of());
        Assert.assertEquals(0, WordAnimationUtils.lastCoveredSyllableIndex(aligned, clusters.get(0)));
        Assert.assertEquals(2, WordAnimationUtils.lastCoveredSyllableIndex(aligned, merged));
    }

    @Test
    public void testSlotWidthOnlyAddsReadingWiderThanAllCoveredSyllables() {
        List<AlignedSyllable> aligned = List.of(
                new AlignedSyllable(new WordTimestamp("a", 0.0, 0.5, false, false, null, "a"), 0, 1),
                new AlignedSyllable(new WordTimestamp("b", 0.5, 1.0, false, false, null, null), 1, 2),
                new AlignedSyllable(new WordTimestamp("c", 1.0, 1.5, false, false, null, "c"), 2, 3));
        RomanizedWordCluster last = new RomanizedWordCluster(
                2, 2, 3, "c", 0, 1000L, 1500L, 0f, null, 10f, List.of());
        WordAnimationUtils.SpanWidth width = (start, end) -> 20f * (end - start);

        // Narrower than the two syllables it covers, even with the gap after it.
        RomanizedWordCluster narrow = new RomanizedWordCluster(
                0, 0, 2, "ab", 0, 0L, 1000L, 0f, null, 25f, List.of());
        Assert.assertArrayEquals(new float[]{20f, 20f, 20f}, WordAnimationUtils.syllableSlotWidths(
                aligned, List.of(narrow, last), List.of(), 10f, width), 0.01f);

        // Wider than them, and followed by another reading on the line.
        RomanizedWordCluster wide = new RomanizedWordCluster(
                0, 0, 2, "ab", 0, 0L, 1000L, 0f, null, 60f, List.of());
        float[] slots = WordAnimationUtils.syllableSlotWidths(
                aligned, List.of(wide, last), List.of(), 10f, width);
        Assert.assertTrue("expected the gap to be included but got " + slots[0], slots[0] > 40f);
        Assert.assertEquals(20f, slots[1], 0.01f);
        Assert.assertEquals(20f, slots[2], 0.01f);
    }
}
