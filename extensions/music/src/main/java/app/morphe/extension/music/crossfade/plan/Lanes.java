/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.plan;

import java.util.TreeSet;
import java.util.function.DoubleUnaryOperator;

/** the lanes of both songs while a transition is shaped, in wall time from its start */
final class Lanes {
    static final double DRUM_CUT_LEAD = 0.01;
    private static final double DRUM_CUT_SECONDS = 0.03;
    // high-pass at swap, ~600 Hz
    private static final double FILTER_AT_CUT = 0.43;
    private static final double NATURAL_TAIL_CLOSE = 0.5;
    // shortest lane fade so no click
    private static final double MIN_RAMP_SECONDS = 0.25;

    // outgoing vocals alone, null = sustain/lead decide
    DeckAutomation.Builder out = DeckAutomation.builder(), in = DeckAutomation.builder();

    static Lanes blend(double d, double stagger) {
        Lanes l = new Lanes();
        l.in.high = fadeIn(d, 0.0, 0.55);
        l.in.mid = fadeIn(d, 0.1, 0.65);
        l.in.low = fadeIn(d, 0.4, 0.7);
        l.out.low = fadeOut(d, 0.4, 0.7);
        l.out.mid = fadeOut(d, 0.35, 1.0);
        l.out.high = fadeOut(d, 0.45, 1.0);
        l.staggerDrums(stagger, 0.15 * d, 0.5 * d, 0.55 * d, 0.95 * d);
        return l;
    }

    // ramps of a bar around the swap, not the whole window: the incoming opens over the bar before (highs first), the
    // outgoing leaves over the bar after. `wide`: ramps across the whole window instead (TransitionPlanner.longBuild)
    static Lanes bassSwap(double d, double swapAt, double swapSeconds, double stagger, double bar, boolean wide) {
        Lanes l = new Lanes();
        double half = Math.max(0.01, swapSeconds / 2.0);
        double open = Math.max(0.0, swapAt - bar), close = wide ? d : Math.min(d, swapAt + bar);
        l.in.low = fade(0.0, 1.0, swapAt - half, swapAt + half, Shape.SINE);
        l.out.low = fade(1.0, 0.0, swapAt - half, swapAt + half, Shape.ONE_MINUS_COS);
        l.in.high = fade(0.0, 1.0, wide ? 0.0 : open, swapAt, Shape.SINE);
        l.in.mid = wide ? fade(0.0, 1.0, 0.15 * d, Math.min(d, swapAt + 0.15 * d), Shape.SINE)
                : fade(0.0, 1.0, open + 0.25 * (swapAt - open), swapAt, Shape.SINE);
        l.out.mid = fade(1.0, 0.0, swapAt, close, Shape.ONE_MINUS_COS);
        l.out.high = fade(1.0, 0.0, wide ? Math.max(0.0, swapAt - 0.1 * d) : swapAt, close, Shape.ONE_MINUS_COS);
        if (wide) l.staggerDrums(stagger, 0.15 * d, 0.5 * d, 0.55 * d, 0.95 * d);
        else l.staggerDrums(stagger, open, swapAt, swapAt, close);
        return l;
    }

    private void staggerDrums(double stagger, double outFrom, double outTo, double inFrom, double inTo) {
        // the builders start at Envelope.UNITY
        if (stagger <= 0.0) return;
        stagger = Math.min(1.0, stagger);
        out.transients = fade(1.0, 1.0 - stagger, outFrom, outTo, Shape.SMOOTHSTEP);
        in.transients = fade(1.0 - stagger, 1.0, inFrom, inTo, Shape.SMOOTHSTEP);
    }

    // move blend middle to pivot, stretch halves onto [0,pivot] and [pivot,d]
    void pivotOn(double d, double pivot) {
        DoubleUnaryOperator map = t -> t <= d / 2.0 ? pivot * (t / (d / 2.0))
                : pivot + (d - pivot) * ((t - d / 2.0) / (d / 2.0));
        out.map(e -> e.timeMapped(map));
        in.map(e -> e.timeMapped(map));
    }

    // tonal parts and leads pass over at the handoff `at`, `closed` is how far they may overlap. `clear`: the outgoing
    // is gone by the handoff. `release`: seconds it rings out for after it, NaN if it doesn't
    void handOver(double at, double leadAt, double closed, boolean blend, double tonalSwap, double leadSwap,
                  double d, boolean outLead, boolean inLead, boolean outBeatless, boolean inBeatless,
                  boolean clear, double release, boolean naturalTail) {
        boolean ringsOut = !Double.isNaN(release);
        if (closed < 1.0) {
            // cleared outgoing / far-under tail hardly clashes with incoming at full: incoming chords come with downbeat so no gap
            in.sustain = clear || ringsOut
                    ? Envelope.startingAt(at, closed).to(at + DRUM_CUT_SECONDS, 1.0, Shape.LINEAR).build()
                    : Envelope.startingAt(Math.max(0.0, Math.min(at - 0.25 * tonalSwap, d)), closed)
                    .to(at + 0.75 * tonalSwap, 1.0, Shape.SINE).build();
            if (clear) {
                out.sustain = Envelope.startingAt(at - 0.5 * leadSwap, 1.0).to(at, closed, Shape.ONE_MINUS_COS).build();
            } else if (naturalTail) {
                // the tail fades on its own: held, closed only as it dies
                out.sustain = Envelope.startingAt(at + Math.max(0.0, release - NATURAL_TAIL_CLOSE), 1.0)
                        .to(at + release, closed, Shape.ONE_MINUS_COS).build();
            } else {
                out.sustain = ringsOut ? fade(1.0, closed, at, at + release, Shape.INVERSE_SQUARE)
                        : fade(1.0, closed, at, at + tonalSwap, Shape.ONE_MINUS_COS);
            }
            if (outBeatless) out.transients = multiplied(out.transients, out.sustain);
            if (inBeatless) in.transients = multiplied(in.transients, in.sustain);
            double open = at + 0.5 * tonalSwap;
            in.mid = completedBy(in.mid, open, closed);
            in.high = completedBy(in.high, open, closed);
            if (blend) {
                double half = 0.5 * tonalSwap;
                in.low = squeezed(in.low, at, half, closed);
                out.low = squeezed(out.low, at, half, closed);
            }
        }
        if (outLead && !ringsOut) {
            double end = clear ? Math.min(leadAt, at) : leadAt + leadSwap;
            out.lead = Envelope.startingAt(end - (clear ? 0.5 : 1.0) * leadSwap, 1.0).to(end, 0.0, Shape.ONE_MINUS_COS).build();
        }
        if (inLead) in.lead = Envelope.startingAt(leadAt, 0.0).to(leadAt + leadSwap, 1.0, Shape.SINE).build();
    }

    void openIncoming() {
        in = DeckAutomation.builder();
    }

    // swap drums on downbeat `at`: outgoing gone just before (no kick there), incoming full from it
    void cutDrums(double at, boolean cutOut, boolean cutIn) {
        if (cutOut) out.transients = multiplied(out.transients, goneBy(at));
        if (cutIn) {
            in.transients = fullBy(0.0, at);
            openBands(at);
        }
    }

    // like cutDrums but incoming drums keep playing before (kick held by bass lane), full on downbeat
    void swapDrums(double at) {
        out.transients = multiplied(out.transients, goneBy(at));
        in.transients = until(in.transients, at - DRUM_CUT_LEAD - DRUM_CUT_SECONDS)
                .to(at - DRUM_CUT_LEAD, 1.0, Shape.LINEAR).build();
    }

    // swap everything on `at` like cutDrums. `release` = only outgoing bass goes, mids/highs left to the release
    void cutAll(double at, boolean release) {
        Envelope gone = goneBy(at);
        out.low = multiplied(out.low, gone);
        if (!release) {
            out.mid = multiplied(out.mid, gone);
            out.high = multiplied(out.high, gone);
        }
        openBands(at);
        in.transients = fullFrom(in.transients, at);
        in.sustain = fullFrom(in.sustain, at);
        in.lead = fullFrom(in.lead, at);
    }

    private void openBands(double at) {
        in.low = fullFrom(in.low, at);
        in.mid = fullFrom(in.mid, at);
        in.high = fullFrom(in.high, at);
    }

    // layered swap build before cut at `at`: incoming drums rise over first half via mids+highs only (kick low end would double). bass/tonal/lead stay till cut
    void layerDrums(double at, double closed) {
        Envelope rise = Envelope.startingAt(0.0, 0.0).to(0.5 * at, 1.0, Shape.SINE).build();
        in.transients = rise;
        in.mid = rise;
        in.high = rise;
        in.low = fullBy(0.0, at);
        in.sustain = fullBy(closed, at);
        in.lead = fullBy(0.0, at);
    }

    static Envelope fade(double from, double to, double start, double end, Shape shape) {
        if (end <= start) end = start + 1e-3;
        return Envelope.startingAt(start, from).to(end, to, shape).build();
    }

    private static Envelope fadeOut(double d, double u0, double u1) {
        return fade(1.0, 0.0, u0 * d, u1 * d, Shape.ONE_MINUS_COS);
    }

    private static Envelope fadeIn(double d, double u0, double u1) {
        return fade(0.0, 1.0, u0 * d, u1 * d, Shape.SINE);
    }

    // silent just before a cut at `at`
    static Envelope goneBy(double at) {
        return fade(1.0, 0.0, at - DRUM_CUT_LEAD - DRUM_CUT_SECONDS, at - DRUM_CUT_LEAD, Shape.LINEAR);
    }

    private static Envelope fullBy(double before, double at) {
        return fade(before, 1.0, at - DRUM_CUT_LEAD - DRUM_CUT_SECONDS, at - DRUM_CUT_LEAD, Shape.LINEAR);
    }

    // high-pass closing from `from` to FILTER_AT_CUT at `to`, even in pitch, held for `hold` s, then fully over `close` s
    static Envelope filterSweep(double from, double to, double hold, double close) {
        if (to <= from) from = to - 1e-3;
        return Envelope.startingAt(from, 1.0).to(to, FILTER_AT_CUT, Shape.LINEAR).hold(to + hold)
                .to(to + hold + close, 0.0, Shape.SINE).build();
    }

    static Envelope multiplied(Envelope a, Envelope b) {
        TreeSet<Double> times = new TreeSet<>();
        for (Envelope e : new Envelope[]{a, b}) {
            for (int i = 0; i < e.pointCount(); i++) {
                times.add(e.timeAt(i));
                if (i + 1 < e.pointCount() && e.valueAtPoint(i) != e.valueAtPoint(i + 1)) {
                    for (double t = e.timeAt(i) + 0.02; t < e.timeAt(i + 1); t += 0.02) times.add(t);
                }
            }
        }
        Envelope.Builder product = null;
        for (double t : times) {
            double v = a.valueAt(t) * b.valueAt(t);
            product = product == null ? Envelope.startingAt(t, v) : product.to(t, v, Shape.LINEAR);
        }
        return product.build();
    }

    private static Envelope completedBy(Envelope lane, double time, double closed) {
        double end = lane.endTime(), start = lane.startTime();
        if (end <= time) return lane;
        double newEnd = closed * end + (1.0 - closed) * time;
        // never a jump, start earlier instead
        double newStart = Math.min(start, newEnd - MIN_RAMP_SECONDS);
        double scale = (newEnd - newStart) / Math.max(1e-6, end - start);
        return lane.timeMapped(t -> newStart + (t - start) * scale);
    }

    // lane pulled toward `at`, plays out within `half` s either side, scaled by closed overlap
    private static Envelope squeezed(Envelope lane, double at, double half, double closed) {
        double before = Math.max(1e-6, at - lane.startTime()), after = Math.max(1e-6, lane.endTime() - at);
        double pre = closed + (1.0 - closed) * Math.min(1.0, half / before);
        double post = closed + (1.0 - closed) * Math.min(1.0, half / after);
        return lane.timeMapped(t -> t < at ? at - (at - t) * pre : at + (t - at) * post);
    }

    // the lane as it is up to `at`
    private static Envelope.Builder until(Envelope lane, double at) {
        Envelope.Builder b = Envelope.startingAt(lane.startTime(), lane.valueAtPoint(0));
        for (int i = 1; i < lane.pointCount() && lane.timeAt(i) < at; i++) {
            b.to(lane.timeAt(i), lane.valueAtPoint(i), lane.shapeAt(i - 1));
        }
        return at > lane.startTime() ? b.to(at, lane.valueAt(at), Shape.LINEAR) : b;
    }

    static Envelope heldFrom(Envelope lane, double at) {
        return until(lane, at).build();
    }

    private static Envelope fullFrom(Envelope lane, double at) {
        double from = at - DRUM_CUT_LEAD - DRUM_CUT_SECONDS;
        Envelope.Builder b = from < lane.startTime() ? Envelope.startingAt(from, lane.valueAtPoint(0)) : until(lane, from);
        return b.to(at - DRUM_CUT_LEAD, 1.0, Shape.LINEAR).build();
    }
}
