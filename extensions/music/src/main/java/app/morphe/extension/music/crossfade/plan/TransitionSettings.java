/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.plan;

// every tunable of a transition
public final class TransitionSettings implements Cloneable {

    // how a deck is split for per-part fades
    public enum Separation {
        // 3 bands, drums by attacks, lead by center
        BANDS,
        // 4 stems (vocals, drums, bass, other), lanes act on their stem. ~140 ms delay on each deck, same on both
        STEMS
    }

    // curves of the simple crossfade as Morphe ships them
    public enum FadeCurve {
        EQUAL_POWER(Shape.ONE_MINUS_COS, Shape.SINE),
        EASE_OUT_CUBIC(Shape.CUBE, Shape.SINE),
        EASE_OUT_QUAD(Shape.INVERSE_SQUARE, Shape.SINE),
        SMOOTHSTEP(Shape.SMOOTHSTEP, Shape.SMOOTHSTEP),
        // constant gain, ~6 dB dip in the middle
        LINEAR(Shape.LINEAR, Shape.LINEAR),
        // outgoing holds, next rises late
        LATE_HANDOFF(Shape.CUBE, Shape.ONE_MINUS_COS),
        // both low mid-fade, short breath between clashing songs
        DIP(Shape.INVERSE_SQUARE, Shape.ONE_MINUS_COS),
        // listener's own fade in (customCurve), fade out = power complement
        CUSTOM(Shape.ONE_MINUS_COS, Shape.SINE);

        // outgoing 1 -> 0
        public final Shape out;
        // incoming 0 -> 1
        public final Shape in;

        FadeCurve(Shape out, Shape in) {
            this.out = out;
            this.in = in;
        }
    }

    // Simple mode, unchanged from the current crossfade
    public FadeCurve curve = FadeCurve.EQUAL_POWER;
    // CUSTOM fade in handles, default ~equal power
    public double customCurveX1 = 0.39;
    public double customCurveY1 = 0.575;
    public double customCurveX2 = 0.565;
    public double customCurveY2 = 1.0;
    public int simpleDurationMs = 3000;

    public final int targetDurationMs = 8000;
    public final int minDurationMs = 3000;
    public final int maxDurationMs = 16000;
    // fade length on mid-track skip (nothing planned)
    public int skipDurationMs = 2500;

    public boolean beatMatch = true;
    // max speed change for beat matching, pitch kept
    public final double maxTempoAdjustPercent = 6.0;
    // both songs play at their own speed: beats that would be matched meet on a cut instead, the outgoing's bar ending
    // where the incoming's downbeat begins
    public boolean keepSpeed = false;
    // below this beat conf = no usable grid
    public final double minBeatConfidence = 0.2;
    // bars for matched incoming to return to own tempo
    public final int tempoReturnBars = 8;

    // how far into incoming an AUTO entry may be, from its start, leading silence included: the phone enters no later
    public final int maxEntrySkipSeconds = 20;
    // > 0: an AUTO entry no later than this after the incoming's music begins (its leading silence and a skipped start
    // not counted), so a song is heard from near its beginning
    public int entryWindowSeconds = 0;

    public Separation separation = Separation.STEMS;
    public final int lowCrossoverHz = 180;
    public final int highCrossoverHz = 3200;
    // beats for bass handoff, 0.5 = hard cut on downbeat
    public final double bassSwapBeats = 1.0;
    // 0-1 drums separated in time: outgoing leaves early, incoming arrives late, so unaligned beats don't clash
    public final double drumStagger = 0.6;
    public final double transientSensitivity = 1.5;
    // dip of both decks mid overlap so sum isn't louder
    public final double overlapHeadroomDb = 1.5;

    // segments of a custom fade
    private static final int CUSTOM_SEGMENTS = 48;

    public CubicBezier customCurve() {
        return new CubicBezier(customCurveX1, customCurveY1, customCurveX2, customCurveY2);
    }

    public void setCustomCurve(CubicBezier c) {
        customCurveX1 = c.x1;
        customCurveY1 = c.y1;
        customCurveX2 = c.x2;
        customCurveY2 = c.y2;
    }

    // incoming level at fraction t of plain fade
    public double fadeInLevel(double t) {
        return curve == FadeCurve.CUSTOM ? customCurve().valueAt(t) : curve.in.progress(t);
    }

    // outgoing level at fraction t
    public double fadeOutLevel(double t) {
        if (curve != FadeCurve.CUSTOM) return 1.0 - curve.out.progress(t);
        return powerComplement(customCurve().valueAt(t));
    }

    // plain fade out over seconds (Simple, skip, fallback)
    public Envelope fadeOut(double seconds) {
        if (curve != FadeCurve.CUSTOM) return Envelope.startingAt(0, 1.0).to(seconds, 0.0, curve.out).build();
        return customFade(seconds, true);
    }

    // plain fade in over seconds
    public Envelope fadeIn(double seconds) {
        if (curve != FadeCurve.CUSTOM) return Envelope.startingAt(0, 0.0).to(seconds, 1.0, curve.in).build();
        return customFade(seconds, false);
    }

    private Envelope customFade(double seconds, boolean out) {
        CubicBezier c = customCurve();
        Envelope.Builder b = Envelope.startingAt(0, out ? 1.0 : 0.0);
        for (int i = 1; i <= CUSTOM_SEGMENTS; i++) {
            double t = i / (double) CUSTOM_SEGMENTS;
            double in = c.valueAt(t);
            b.to(seconds * t, out ? powerComplement(in) : in, Shape.LINEAR);
        }
        return b.build();
    }

    private static double powerComplement(double level) {
        return Math.sqrt(Math.max(0.0, 1.0 - level * level));
    }

    public TransitionSettings copy() {
        try {
            return (TransitionSettings) clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
