/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches.captions;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.List;

import app.morphe.extension.reddit.patches.captions.LiveCaptionsBurnedInRules.Line;

public class LiveCaptionsBurnedInRulesTest {

    @Test
    public void changingTextMatchingSpeechIsFound() {
        LiveCaptionsBurnedInRules rules = new LiveCaptionsBurnedInRules();
        rules.onSpoken("hello world today", 1000L);
        assertEquals(
                LiveCaptionsBurnedInRules.FOUND_NONE,
                rules.onSample(List.of(new Line("hello world today", 0.5f, 0.8f, 0.05f)), 1100L)
        );
        rules.onSpoken("this is amazing", 1700L);
        assertEquals(
                LiveCaptionsBurnedInRules.FOUND_SPOKEN,
                rules.onSample(List.of(new Line("this is amazing", 0.5f, 0.8f, 0.05f)), 1800L)
        );
    }

    @Test
    public void fixedWatermarkIsNotFound() {
        LiveCaptionsBurnedInRules rules = new LiveCaptionsBurnedInRules();
        Line watermark = new Line("my channel logo", 0.5f, 0.8f, 0.05f);
        long t = 1000L;
        for (int i = 0; i < 12; i++) {
            assertEquals(LiveCaptionsBurnedInRules.FOUND_NONE, rules.onSample(List.of(watermark), t));
            t += 700L;
        }
        for (int i = 0; i < 4; i++) {
            assertEquals(LiveCaptionsBurnedInRules.FOUND_NONE, rules.onSample(List.of(), t));
            t += 700L;
        }
    }

    @Test
    public void noTextIsNotFound() {
        LiveCaptionsBurnedInRules rules = new LiveCaptionsBurnedInRules();
        for (int i = 0; i < 10; i++) {
            assertEquals(LiveCaptionsBurnedInRules.FOUND_NONE, rules.onSample(List.of(), i * 700L));
        }
        assertEquals(LiveCaptionsBurnedInRules.FOUND_NONE, rules.onSample(null, 8000L));
    }

    @Test
    public void resetClearsFoundReason() {
        LiveCaptionsBurnedInRules rules = new LiveCaptionsBurnedInRules();
        rules.onSpoken("hello world today", 1000L);
        rules.onSample(List.of(new Line("hello world today", 0.5f, 0.8f, 0.05f)), 1100L);
        rules.onSpoken("this is amazing", 1700L);
        assertEquals(
                LiveCaptionsBurnedInRules.FOUND_SPOKEN,
                rules.onSample(List.of(new Line("this is amazing", 0.5f, 0.8f, 0.05f)), 1800L)
        );

        rules.reset();
        assertEquals(LiveCaptionsBurnedInRules.FOUND_NONE, rules.getFoundReason());
    }
}
