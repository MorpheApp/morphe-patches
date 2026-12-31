/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.plan;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class TransitionPlan {

    public enum Kind { SIMPLE, BLEND, BASS_SWAP, SKIP }

    public static final class Candidate {
        public final double outStart;
        public final double duration;
        public final double inStart;
        public final double handoff;
        public final double score;
        public final String breakdown;

        public Candidate(double outStart, double duration, double inStart, double handoff,
                         double score, String breakdown) {
            this.outStart = outStart;
            this.duration = duration;
            this.inStart = inStart;
            this.handoff = handoff;
            this.score = score;
            this.breakdown = breakdown;
        }
    }

    public final Kind kind;
    public final double outStart;
    // wall secs of overlap, outgoing silent and released after
    public final double duration;
    public final double inStart;
    public final double tempoRatio;
    public final boolean beatMatched;
    public final double bassSwapAt;
    public final double handoffAt;
    // how far tonal parts may overlap around the handoff, 0 quick swap (clash) to 1 whole overlap
    public final double tonalOverlap;
    public final DeckAutomation outgoing;
    public final DeckAutomation incoming;
    public final List<String> notes;
    public final List<Candidate> candidates;

    public TransitionPlan(Kind kind, double outStart, double duration, double inStart, double tempoRatio,
                          boolean beatMatched, double bassSwapAt, double handoffAt,
                          double tonalOverlap, DeckAutomation outgoing,
                          DeckAutomation incoming, List<String> notes, List<Candidate> candidates) {
        this.kind = kind;
        this.outStart = outStart;
        this.duration = duration;
        this.inStart = inStart;
        this.tempoRatio = tempoRatio;
        this.beatMatched = beatMatched;
        this.bassSwapAt = bassSwapAt;
        this.handoffAt = handoffAt;
        this.tonalOverlap = tonalOverlap;
        this.outgoing = outgoing;
        this.incoming = incoming;
        this.notes = Collections.unmodifiableList(notes);
        this.candidates = Collections.unmodifiableList(candidates);
    }

    public static TransitionPlan plain(double outStart, double duration, double inStart, DeckAutomation outgoing,
                                       DeckAutomation incoming, List<String> notes) {
        return new TransitionPlan(Kind.SIMPLE, outStart, duration, inStart, 1.0, false, Double.NaN,
                Double.NaN, 1.0, outgoing, incoming, notes, new ArrayList<>());
    }

    // plan made for parts of the songs, moved onto the whole songs, outgoing part begins at outFrom and the incoming's at inFrom
    public TransitionPlan shifted(double outFrom, double inFrom) {
        if (outFrom == 0.0 && inFrom == 0.0) return this;
        List<Candidate> moved = new ArrayList<>(candidates.size());
        for (Candidate c : candidates) {
            moved.add(new Candidate(c.outStart + outFrom, c.duration, c.inStart + inFrom, c.handoff,
                    c.score, c.breakdown));
        }
        return new TransitionPlan(kind, outStart + outFrom, duration, inStart + inFrom, tempoRatio, beatMatched,
                bassSwapAt, handoffAt, tonalOverlap, outgoing.shifted(outFrom),
                incoming.shifted(inFrom), notes, moved);
    }

    public double outEnd() {
        return outStart + duration;
    }
}
