/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.plan;

import java.util.function.UnaryOperator;

/** everything one deck does in a transition, keyed on its own media time in s */
public final class DeckAutomation {

    public static final DeckAutomation IDENTITY = new Builder().build();

    public final Envelope master;
    public final Envelope low;
    public final Envelope mid;
    public final Envelope high;
    public final Envelope transients;
    public final Envelope sustain;
    // gain on the sustained mid channel ((L+R)/2) of mid and high bands where the lead sits
    // 0 means centered voice gone, wide parts keep their side (about half power), bass untouched
    public final Envelope lead;
    public final Envelope vocals;
    // high pass over the whole output, 1 open (20 Hz) to 0 closed (8 kHz), linear in log freq
    public final Envelope highPass;
    public final Envelope speed;
    public final double splitFrom;
    public final double splitUntil;

    private DeckAutomation(Builder b) {
        master = b.master;
        low = b.low;
        mid = b.mid;
        high = b.high;
        transients = b.transients;
        sustain = b.sustain;
        lead = b.lead;
        vocals = b.vocals;
        highPass = b.highPass;
        speed = b.speed;
        double from = Double.POSITIVE_INFINITY, until = Double.NEGATIVE_INFINITY;
        for (Envelope e : new Envelope[]{low, mid, high, transients, sustain, lead, vocals, highPass}) {
            if (e == null || e.isUnity()) continue;
            // a lane not starting or ending at 1.0 keeps the split on past its points
            from = Math.min(from, e.valueAtPoint(0) != 1.0 ? Double.NEGATIVE_INFINITY : e.startTime());
            until = Math.max(until, e.valueAtPoint(e.pointCount() - 1) != 1.0 ? Double.POSITIVE_INFINITY : e.endTime());
        }
        splitFrom = from;
        splitUntil = until;
    }

    public boolean usesSplit() {
        return splitFrom <= splitUntil;
    }

    public DeckAutomation shifted(double seconds) {
        if (seconds == 0.0) return this;
        return builder().master(master.shifted(seconds)).low(low.shifted(seconds)).mid(mid.shifted(seconds))
                .high(high.shifted(seconds)).transients(transients.shifted(seconds)).sustain(sustain.shifted(seconds))
                .lead(lead.shifted(seconds)).vocals(vocals == null ? null : vocals.shifted(seconds))
                .highPass(highPass.shifted(seconds)).speed(speed.shifted(seconds)).build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        Envelope master = Envelope.UNITY;
        Envelope low = Envelope.UNITY;
        Envelope mid = Envelope.UNITY;
        Envelope high = Envelope.UNITY;
        Envelope transients = Envelope.UNITY;
        Envelope sustain = Envelope.UNITY;
        Envelope lead = Envelope.UNITY;
        Envelope vocals;
        Envelope highPass = Envelope.UNITY;
        Envelope speed = Envelope.UNITY;

        public Builder master(Envelope e) { master = e; return this; }
        public Builder low(Envelope e) { low = e; return this; }
        public Builder mid(Envelope e) { mid = e; return this; }
        public Builder high(Envelope e) { high = e; return this; }
        public Builder transients(Envelope e) { transients = e; return this; }
        public Builder sustain(Envelope e) { sustain = e; return this; }
        public Builder lead(Envelope e) { lead = e; return this; }
        public Builder vocals(Envelope e) { vocals = e; return this; }
        public Builder highPass(Envelope e) { highPass = e; return this; }
        public Builder speed(Envelope e) { speed = e; return this; }

        Builder map(UnaryOperator<Envelope> f) {
            master = f.apply(master);
            low = f.apply(low);
            mid = f.apply(mid);
            high = f.apply(high);
            transients = f.apply(transients);
            sustain = f.apply(sustain);
            lead = f.apply(lead);
            if (vocals != null) vocals = f.apply(vocals);
            highPass = f.apply(highPass);
            return this;
        }

        public DeckAutomation build() {
            return new DeckAutomation(this);
        }
    }
}
