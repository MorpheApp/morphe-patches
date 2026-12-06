/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.languagelearning;

import java.util.List;
import java.util.Map;

import app.morphe.extension.youtube.patches.voiceovertranslation.TranscriptSegment;

/**
 * One batch of translations, indexed both ways.
 *
 * <p>The text index is exact but depends on having read the same caption track the player is
 * rendering, which is a guess. The time index does not: a cue carries the video time it belongs
 * to, so a translation can be found for it whichever track it was built from. Text is tried
 * first because it cannot be off by a cue, and time covers what it misses.
 */
final class SubtitleTranslations {

    /**
     * Original cue text mapped to its translation.
     */
    final Map<String, String> byText;

    /**
     * Translated lines carrying the video times they belong to, ordered by start time.
     */
    final List<TranscriptSegment> byTime;

    /**
     * The video's own lines, ordered by start time.
     *
     * <p>Needed because the viewer may have selected the translated track rather than the
     * original, in which case the second line to show is the original, not another translation.
     */
    final List<TranscriptSegment> sourceByTime;

    SubtitleTranslations(Map<String, String> byText, List<TranscriptSegment> byTime,
                         List<TranscriptSegment> sourceByTime) {
        this.byText = byText;
        this.byTime = byTime;
        this.sourceByTime = sourceByTime;
    }
}
