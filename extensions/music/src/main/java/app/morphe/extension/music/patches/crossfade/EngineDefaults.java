/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import app.morphe.extension.music.crossfade.plan.TransitionSettings;

/** engine versions and default settings, generated, dont edit */
public final class EngineDefaults {
    // features stored under a lower number are used and replaced once the song's audio is there
    public static final int MEASURES = 1;
    // all stored songs are deleted when this changes, emergency only
    public static final String STORED_VERSION = "0.1";
    public static final String FEATURES = "6eb0bc694e57";
    public static final String ANALYSIS = "a400992355a5";
    // audio at any other rate is resampled to it
    public static final int ANALYSIS_RATE = 44100;
    // secs of incoming planned with, 0 for all
    public static final double INCOMING_LOOKAHEAD_SECONDS = 60.0;

    private EngineDefaults() {
    }

    public static TransitionSettings settings() {
        TransitionSettings s = new TransitionSettings();
        s.curve = TransitionSettings.FadeCurve.EQUAL_POWER;
        s.customCurveX1 = 0.39;
        s.customCurveY1 = 0.575;
        s.customCurveX2 = 0.565;
        s.customCurveY2 = 1.0;
        s.simpleDurationMs = 3000;
        s.skipDurationMs = 2500;
        s.beatMatch = true;
        s.separation = TransitionSettings.Separation.STEMS;
        return s;
    }
}
