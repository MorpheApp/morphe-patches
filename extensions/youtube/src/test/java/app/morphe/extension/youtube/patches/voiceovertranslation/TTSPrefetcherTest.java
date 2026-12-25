/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.voiceovertranslation;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

public class TTSPrefetcherTest {
    private static int next(long position, TranscriptSegment... segments) throws Exception {
        Method find = TTSPrefetcher.class.getDeclaredMethod("findNextToFetch",
                String.class, List.class, long.class, String.class, String.class);
        find.setAccessible(true);
        Object result = find.invoke(null, "test-video", Arrays.asList(segments), position, "voice", "ru");
        Method index = result.getClass().getDeclaredMethod("index");
        index.setAccessible(true);
        return (int) index.invoke(result);
    }

    @Test
    public void prioritizeCurrentSlotOnColdStartAndSeek() throws Exception {
        TranscriptSegment current = new TranscriptSegment(0, 20000, "current", "ru");
        TranscriptSegment later = new TranscriptSegment(20000, 40000, "later", "ru");
        assertEquals(0, next(15000, current, later));
        assertEquals(1, next(20000, current, later));
    }

    @Test
    public void segmentWithoutAudioDoesNotBlockTheNextOne() throws Exception {
        TranscriptSegment silent = new TranscriptSegment(0, 1000, "...", "ru");
        TranscriptSegment later = new TranscriptSegment(1000, 2000, "later", "ru");
        TTSCache.put("test-video", 0, "voice", "ru", silent.text, new byte[0]);
        assertEquals(1, next(0, silent, later));
    }

    @Test
    public void honorAdjustedPlaybackWindow() throws Exception {
        TranscriptSegment current = new TranscriptSegment(0, 20000, "first", "ru");
        TranscriptSegment later = new TranscriptSegment(20000, 40000, "second", "ru");
        current.playbackEndMs = later.playbackStartMs = 22000;
        assertEquals(0, next(21000, current, later));
        assertEquals(1, next(22000, current, later));
    }
}
