/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.plan;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.music.crossfade.analysis.Harmony;
import app.morphe.extension.music.crossfade.analysis.TrackAnalysis;

// two analyses -> TransitionPlan. smart: search start/overlap/entry, score each, shape winner per band
public final class TransitionPlanner {
    // the breakdown of a plan at both songs' own speed, where the matched mix would swap
    private static final String KEPT_SPEED = "own speeds, the cut where the matched mix swaps";

    // earliest start, s before musical end
    private static final double MAX_CUT_SECONDS = 40.0;
    public static final double OUTGOING_KEEP_SECONDS = 90.0;
    private static final double MIN_INCOMING_GRID_SECONDS = 8.0;
    private static final double WEAK_GRID_SHARE = 0.5;
    // overlap speed fit (overlapFit): span in out beats, pairs needed, pairing window (share of a beat), beats each
    // side of the handoff weighted up and by how much, loosest fit (s), most speed change
    private static final double FIT_MIN_BEATS = 16.0;
    private static final int FIT_MIN_PAIRS = 8;
    private static final double FIT_PAIR_SHARE = 0.15;
    private static final double FIT_ANCHOR_BEATS = 4.0;
    private static final double FIT_ANCHOR_WEIGHT = 4.0;
    private static final int FIT_MIN_ANCHOR_PAIRS = 4;
    private static final double FIT_MAX_RMS = 0.020;
    private static final double FIT_MAX_CHANGE = 0.02;

    // score weights, terms ~[-1,1]
    private static final double W_DURATION = 1.0;
    private static final double W_PHRASE = 0.3;
    // a fill or sweep shorter than this doesn't start a phrase
    private static final double PHRASE_MIN_SECTION_BARS = 4.0;
    private static final double W_OUTRO = 1.2;
    // unmatched cut off the phrase line: costs as much as missing the outro and the phrase together
    private static final double W_OFF_PHRASE = W_OUTRO + W_PHRASE;
    private static final double W_BOUNDARY = 0.4;
    private static final double W_CUT = 1.5;
    private static final double W_QUIET_OVERLAP = 0.5;
    private static final double W_ENERGY = 1.2;
    private static final double W_GROOVE = 0.3;
    private static final double W_INCOMING_DROP = 0.4;
    private static final double W_SAG = 0.5;
    private static final double W_IMPACT = 0.4;
    // share for cut on the sweep's downbeat, under-sweep entry uses whole sweep
    private static final double LIFT_CUT_SHARE = 0.5;
    private static final double IMPACT_TOLERANCE = 0.15;
    private static final double HIT_FULL_DB = 3.0;
    // outgoing counts as tail this far under body, let it ring out instead of cutting
    private static final double TAIL_DB = 9.0;
    // tail cut is covered if incoming hits or is this much louder, else sounds like a splice
    private static final double MASK_MARGIN_DB = 6.0;
    private static final double RELEASE_BARS = 1.0;
    private static final double MIN_RELEASE_SECONDS = 1.0;
    private static final double MAX_RELEASE_SECONDS = 2.5;
    private static final double CUT_RELEASE_BEATS = 1.0;
    private static final double FILTER_SWEEP_BARS = 2.0;
    // high-pass at swap, ~600 Hz
    private static final double FILTER_AT_CUT = 0.43;

    private static final double SWEEP_RELEASE_BEATS = 2.0;
    // share of cut cost an outro keeps if incoming carries groove
    private static final double OUTRO_REPLACED_SHARE = 0.3;
    // cut cost (10 loud seconds = 1) over which a swap that deletes the outro loses all credit for leaving at its
    // start, past the first loud second (a clipped tail is no deleted outro)
    private static final double OUTRO_LOST = 0.5;
    private static final double OUTRO_SPARE = 0.1;
    private static final double W_FILL = 0.4;
    private static final double DROP_BASS_DB = 6.0;
    private static final double BASSLESS_DB = 15.0;
    private static final double CALM_DB = 9.0;
    private static final double UNDER_STEP = 0.5;
    // an intro under an ending stays silent until this long before the handover: heard sooner it runs against the ending
    private static final double INTRO_OPEN_BARS = 1.5;
    private static final double W_BAR_PAIRS = 0.6;
    private static final int BAR_PAIR_REACH = 16;
    private static final double FILL_STOP_DB = 12.0;
    private static final double FILL_LOUD_DB = 8.0;
    private static final double W_ENDING = 0.7;
    private static final double END_LENGTH_SHARE = 0.6;
    private static final double BEAT_OUTRO_BARS = 8.0;
    private static final double BEAT_OUTRO_TONAL = 0.2;
    // share of the cut outro the lead plays in, over which it is the song's ending and no mixing tail
    private static final double OUTRO_LEAD_SHARE = 0.25;
    private static final double W_ENTRY_LINE = 0.5;
    private static final double W_PHRASE_CUT = 1.0;
    // a second of the outgoing voice singing on over the incoming's notes in a clashing key, and the seconds that count
    private static final double W_VOICE_OVER = 0.4;
    private static final double MAX_VOICE_OVER_SECONDS = 3.0;
    private static final double CLASHING_HARMONY = 0.3;
    private static final double W_RELEASE = 0.4;
    private static final double W_LEAD_MUTE = 1.0;
    private static final double W_INCOMING_LINE = 0.5;
    private static final double W_TONAL = 0.8;
    private static final double W_HARMONY = 0.4;
    private static final double W_PIVOT = 0.3;
    private static final double W_INCOMING_BAR = 0.3;
    private static final double W_ENTRY_SHIFT = 0.6;

    private static final double RISE_PENALTY = 0.3;
    private static final double GROOVE_DRIVE = 0.5;
    private static final double DRIVE_RISE = 0.35;
    private static final double SAG_DB = 6.0;
    // low band rise over 2 bars (dB) = bass coming in
    private static final double BASS_RISE_DB = 6.0;
    // late entry needs this much analysis after it
    private static final double MIN_KNOWN_AFTER_ENTRY = 8.0;
    private static final int MAX_CANDIDATES = 12;
    // min diff (s) to list alternatives apart
    private static final double MIN_ALTERNATIVE_GAP = 1.5;

    private static final double DRUM_CUT_SECONDS = 0.03;
    private static final double DRUM_CUT_LEAD = 0.01;

    private static final double UNMATCHED_TONAL_OVERLAP = 0.6;
    private static final double LEAD_PRESENT = 0.35;
    private static final double LAYER_GAP_SECONDS = 1.0;
    private static final double LAST_LINE_BARS = 2.0;
    // bars an outro's closing line may run on for before the outro is taken to start under it
    private static final double MAX_CLOSING_BARS = 8.0;
    private static final double CARRY_MIN_SECONDS = 0.2;
    // tonal presence from which a track plays music of its own, not just a beat
    private static final double INTRO_TONAL = 0.5;
    private static final double SWELL_OPENING_SECONDS = 0.4;
    private static final double SWELL_DB = 6.0;
    // outgoing dying away under it: this much quieter at the arrival than before the line ended
    private static final double SWELL_FALL_DB = 3.0;
    private static final double TONAL_SWAP_BEATS = 2.0;
    private static final double LEAD_SWAP_BEATS = 1.0;
    // drive below this = no beat
    private static final double BEATLESS_DRIVE = 0.25;
    private static final double SEPARATE_LEAD_OVERLAP = 0.5;
    // harmony from which a bass swap may build across its window, and the share of the build the outgoing melody must
    // play for it (see longBuild)
    private static final double LONG_BUILD_HARMONY = 0.85;
    private static final double LONG_BUILD_MELODY = 0.5;
    // weight of song's own pcp vs overlap's, see inContext
    private static final double KEY_CONTEXT = 0.5;
    // stops-dead detection: fall from close-to-body to far under within these secs
    private static final double STOP_SEARCH_SECONDS = 10.0;
    private static final double STOP_LOUD_DB = 12.0;
    private static final double HIT_PRE_ROLL = 0.02;
    private static final double STOP_SILENT_DB = 18.0;
    private static final double STOP_FALL_SECONDS = 1.0;
    // a beat this much under the one before is the ring of a hit, not a hit
    private static final double STOP_RING_DB = 6.0;
    private static final double STOP_SUSTAIN_BEATS = 0.75;
    // held tail after the stop: over a bar it loses no more than this from its first beat to its last (the first is
    // measured from this share of a beat on, past the ring of the stop itself)
    private static final double STOP_HELD_DB = 3.0;
    private static final double STOP_HELD_SKIP_BEATS = 0.25;
    // natural tail: a decay after the cut, never rising this much per step, quiet under the body by the floor within the max
    private static final double NATURAL_TAIL_RISE_DB = 1.5;
    private static final double NATURAL_TAIL_FLOOR_DB = 30.0;
    // both songs this far under their body for this long after a cut is a hole (see pastFaint)
    private static final double FAINT_DB = 16.0;
    private static final double FAINT_MIN_SECONDS = 0.4;
    private static final double FAINT_MAX_SECONDS = 3.5;
    private static final double NATURAL_TAIL_MAX_SECONDS = 6.0;
    // falls this much over the tail (a held note isn't a decay)
    private static final double NATURAL_TAIL_FALL_DB = 12.0;
    private static final double NATURAL_TAIL_CLOSE = 0.5;
    // shortest lane fade so no click
    private static final double MIN_RAMP_SECONDS = 0.25;

    private final TrackAnalysis out, in;
    private final TransitionSettings s;
    private final Melody mo, mi;
    // set as they are found in smart: grids to go by, matched beats and the incoming's speed, one cut from beat to beat,
    // the outgoing's end, bar, beat and the beats it may hand over on
    private boolean gridA, gridB, match, beatCut, held;
    private double ratio = 1.0, endA, bar, beat;
    private double[] grid;
    private final List<String> notes = new ArrayList<>();

    private TransitionPlanner(TrackAnalysis out, TrackAnalysis in, TransitionSettings s) {
        this.out = out;
        this.in = in;
        this.s = s;
        mo = new Melody(out);
        mi = new Melody(in);
    }

    public static TransitionPlan plan(TrackAnalysis out, TrackAnalysis in, TransitionSettings s,
                                      TransitionContext context) {
        if (s.keepSpeed && context.choice == null) {
            TransitionPlan own = keptSpeed(out, in, s);
            if (own != null) return own;
        }
        TransitionPlan plan = new TransitionPlanner(out, in, s).smart(context.choice, Double.NaN);
        if (context.choice == null && plan.beatMatched && startsWhenOver(plan, out)) {
            // the song is over and the incoming cuts in on a fill of its own: nothing to match, it plays at its own speed
            TransitionSettings free = s.copy();
            free.beatMatch = false;
            TransitionPlan own = new TransitionPlanner(out, in, free).smart(null, Double.NaN);
            if (startsWhenOver(own, out) && entersOnFill(own.inStart, in)) {
                s = free;
                plan = own;
            }
        }
        // the chosen transition stays, only where the incoming is picked up moves
        double heard = pastFaint(plan, out, in);
        return Double.isNaN(heard) ? plan : new TransitionPlanner(out, in, s).smart(context.choice, heard);
    }

    // region Simple and skip

    // both songs at their own speed: the mix is planned as if matched, and where it would swap the beats meet on a cut
    // instead, the outgoing's bar ending where the incoming's downbeat begins; where nothing would be matched, that plan as it is
    private static TransitionPlan keptSpeed(TrackAnalysis out, TrackAnalysis in, TransitionSettings s) {
        TransitionSettings matched = s.copy();
        matched.keepSpeed = false;
        TransitionPlan m = plan(out, in, matched, TransitionContext.AUTO_ADVANCE);
        if (!m.beatMatched) return m;
        if (Double.isNaN(m.handoffAt)) return null;
        // where the incoming is at the swap, and as much of the window before it as the incoming has
        double cut = m.inStart + m.tempoRatio * m.handoffAt;
        double lead = Math.min(m.handoffAt, cut);
        TransitionPlan.Candidate at = new TransitionPlan.Candidate(m.outStart + m.handoffAt - lead,
                m.duration - (m.handoffAt - lead), cut - lead, lead, 0.0, KEPT_SPEED);
        return plan(out, in, s, TransitionContext.at(at));
    }

    // the incoming takes over where the outgoing's music is over
    private static boolean startsWhenOver(TransitionPlan plan, TrackAnalysis out) {
        double end = Double.isNaN(out.trailingSilenceStart) ? out.durationSeconds : out.trailingSilenceStart;
        double bar = out.barSeconds(end - 60.0, end);
        return plan.handoffAt < 0.125 * bar && end - plan.outStart < bar;
    }

    // endregion

    // region Smart

    private TransitionPlan smart(TransitionPlan.Candidate choice, double pickUp) {
        endA = out.musicalEnd();
        if (out.durationSeconds - endA > 0.3) {
            note("Outgoing trailing silence: %.1f s skipped", out.durationSeconds - endA);
        }

        double inStart = 0.0;
        if (in.leadingSilenceEnd > 0.05) {
            inStart = in.leadingSilenceEnd;
            note("Incoming leading silence: starts at %.2f s", inStart);
        }

        // beat matching needs grids both sides + tempo in reach
        double tempoA = out.localBpm(endA - 45.0, endA);
        double tempoB = in.localBpm(inStart, in.analyzedSeconds);
        double tempoGap = Double.NaN, ratioNear = 1.0;
        if (tempoA > 0 && tempoB > 0) {
            ratioNear = tempoA / tempoB;
            for (double r : new double[]{tempoA / tempoB, 2.0 * tempoA / tempoB, tempoA / (2.0 * tempoB)}) {
                if (Math.abs(r - 1.0) < Math.abs(ratioNear - 1.0)) ratioNear = r;
            }
            tempoGap = Math.abs(ratioNear - 1.0) * 100.0;
        }
        boolean agree = tempoGap <= s.maxTempoAdjustPercent
                && Math.sqrt(Math.max(0.0, out.beatConfidence) * Math.max(0.0, in.beatConfidence)) >= s.minBeatConfidence;
        double floor = s.minBeatConfidence * WEAK_GRID_SHARE;
        gridA = out.hasBeatGrid(s.minBeatConfidence) || agree && out.hasBeatGrid(floor);
        gridB = (in.hasBeatGrid(s.minBeatConfidence) || agree && in.hasBeatGrid(floor))
                && in.analyzedSeconds >= MIN_INCOMING_GRID_SECONDS;
        note("Outgoing %.1f BPM (beat conf %.2f, downbeat conf %.2f)",
                tempoA, out.beatConfidence, out.downbeatConfidence);
        note("Incoming %.1f BPM (beat conf %.2f), %.1f s of it analyzed",
                tempoB, in.beatConfidence, in.analyzedSeconds);
        if (gridA && !out.hasBeatGrid(s.minBeatConfidence) || gridB && !in.hasBeatGrid(s.minBeatConfidence)) {
            notes.add("Weak beat grid trusted: its tempo agrees with the other track's");
        }

        ratio = 1.0;
        match = false;
        if (s.beatMatch && gridA && gridB && tempoA > 0 && tempoB > 0) {
            if (tempoGap <= s.maxTempoAdjustPercent && s.keepSpeed) {
                note("No beat matching: both keep their own speed (tempo gap %.1f%%), the beats meet on a cut", tempoGap);
            } else if (tempoGap <= s.maxTempoAdjustPercent) {
                ratio = ratioNear;
                match = true;
                note("Beat matching: incoming speed x%.4f (%+.2f%%)", ratio, (ratio - 1.0) * 100.0);
            } else {
                note("No beat matching: tempo gap %.1f%% exceeds %.1f%%", tempoGap, s.maxTempoAdjustPercent);
            }
        } else if (s.beatMatch) {
            notes.add("No beat matching: " + (!gridA ? "outgoing" : "incoming") + " has no reliable beat grid");
        }

        if (match) {
            // incoming on a downbeat, as early as grid allows
            double first = in.firstDownbeatAtOrAfter(inStart - 0.02);
            if (!Double.isNaN(first)) {
                double bar = in.barSeconds(first, first + 20.0);
                double aligned = first;
                while (aligned - bar >= inStart - 0.02) aligned -= bar;
                if (Math.abs(aligned - inStart) > 1e-3) {
                    note("Incoming entry moved to its downbeat at %.2f s", aligned);
                }
                inStart = Math.max(0.0, aligned);
            } else {
                match = false;
                ratio = 1.0;
                notes.add("No beat matching: incoming has no downbeat after its start");
            }
        }

        TransitionPlan.Kind kind;
        kind = match ? TransitionPlan.Kind.BASS_SWAP : TransitionPlan.Kind.BLEND;

        note("Keys: outgoing %s, incoming %s", Harmony.name(out.key), Harmony.name(in.key));

        // unmatched beats: no overlap, cut on handoff
        boolean inBeat = in.driveBetween(inStart, Math.min(in.analyzedSeconds, inStart + 8.0)) >= BEATLESS_DRIVE * in.bodyDrive;
        beatCut = !match && gridA && (gridB || inBeat);

        bar = gridA ? out.barSeconds(endA - 60.0, endA) : 2.0;
        beat = bar / 4.0;
        grid = !gridA ? null : match || beatCut ? out.downbeats : out.beats;
        held = heldEnding();
        double startOfSong = inStart;
        List<Double> entries = entryPoints(startOfSong);
        List<TransitionPlan.Candidate> candidates = search(entries, startOfSong, false);
        // only a best plan that has the voice sing over a clashing song is planned again, and only to hand over later:
        // what the cost would move earlier loses more of the song than it saves
        if (!candidates.isEmpty() && singsOver(candidates.get(0))) {
            List<TransitionPlan.Candidate> waiting = search(entries, startOfSong, true);
            if (!waiting.isEmpty() && waiting.get(0).outStart + waiting.get(0).handoff
                    > candidates.get(0).outStart + candidates.get(0).handoff + 0.05) {
                candidates = waiting;
                notes.add("The handover waits for the outgoing voice, the keys clash");
            }
        }
        TransitionPlan.Candidate best = candidates.isEmpty() ? null : candidates.get(0);
        if (choice != null && choice.outStart < endA) {
            best = choice;
        }
        double start, d;
        if (best == null) {
            d = Math.min(s.targetDurationMs / 1000.0, Math.max(1.0, endA * 0.25));
            start = Math.max(0.0, endA - d);
            notes.add("Track too short to search, plain end-aligned blend");
            kind = TransitionPlan.Kind.BLEND;
            match = false;
            ratio = 1.0;
        } else {
            start = best.outStart;
            d = best.duration;
            inStart = best.inStart;
            note("Transition %s to %s (%.1f s): %s", clock(start), clock(start + d), d, best.breakdown);
            if (!Double.isNaN(out.outroStart)) {
                note("Outgoing %s at %s",
                        !Double.isNaN(out.fadeOutStart) && out.fadeOutStart == out.outroStart ? "fade-out" : "outro",
                        clock(out.outroStart));
            }
            if (endA - (start + d) > 0.5) {
                note("Outgoing cut %.1f s before its end", endA - (start + d));
            }
            if (beatCut && Math.abs(inStart - startOfSong) > 1e-3 && Math.abs(inStart - startOfSong) < 2.5) {
                note("Incoming entry moved to %.2f s, so its downbeat lands on the cut", inStart);
            }
            if (inStart > startOfSong + 0.5) {
                note("Incoming enters at %s, skipping %.1f s of its start", clock(inStart), inStart - startOfSong);
            }
        }

        if (match && best != null) {
            double fit = overlapFit(start, d, inStart, Double.isNaN(best.handoff) ? 0.5 * d : best.handoff, 60.0 / tempoA, s.maxTempoAdjustPercent);
            if (!Double.isNaN(fit)) {
                note("Speed fitted on the overlap's beats: x%.4f (tempos gave x%.4f)", fit, ratio);
                ratio = fit;
            }
        }

        double beatA = tempoA > 0 ? 60.0 / tempoA : 0.5;
        double barA = gridA ? bar : 4.0 * beatA;
        double stopAt = stopOf();
        // the search takes a downbeat on the hit as the stop, so does this
        if (Math.abs(start - stopAt) <= 0.1) stopAt = start;
        Handoff h = best == null || Double.isNaN(best.handoff) ? null
                : handoff(start, d, inStart, best.handoff, stopAt, true);
        double handoff = h == null ? Double.NaN : h.at;
        // an intro under the ending is faded like a matched swap: its beat only starts where the outgoing's has ended
        // at their own speeds two beats never play at once: the intro's beat is cut in, not laid under
        boolean under = !s.keepSpeed && h != null && Math.abs(start + handoff - stopAt) < 0.05 && introUnder(start, inStart, stopAt);
        double overlap = h == null ? 1.0 : h.overlap;
        if (pickUp > inStart && pickUp <= entryCap(startOfSong) && Double.isNaN(sweepUnderHit(start, d, inStart))
                && swellArrival(start, inStart, beatA, barA) == null) {
            note("Incoming picked up at %.2f s, its first real sound: the cut would leave a hole"
                    + " over its faint lead-in", pickUp);
            inStart = pickUp;
        }
        if (h != null) {
            note("Melodic handoff at %s: harmony %.2f, tonal overlap %.2f%s",
                    clock(start + handoff), h.compatibility, overlap, overlap >= SEPARATE_LEAD_OVERLAP ? ""
                            : !match && Math.abs(start + handoff - stopAt) < 1e-6
                            ? " (the outgoing stops here, the incoming cuts in)"
                            : " (keys or beats clash, tonal parts swap)");
        }
        double swapAt = Double.NaN;
        boolean drumsCut = false, filterOut = false;
        // swap into uncovered tail: let it ring out, drums+bass still go on downbeat
        double release = h != null && overlap < SEPARATE_LEAD_OVERLAP
                && uncoveredTail(start + handoff, inStart + ratio * handoff, beatA) ? CUT_RELEASE_BEATS * beatA
                : Double.NaN;
        // a tail that only decays after the cut (nothing new starts) plays out to its own end instead of a beat under a
        // loud incoming (no release) it fades over its length, unless a carry or a ride under a hit takes the cut
        boolean naturalTail = false, tailCovered = Double.isNaN(release);
        if (h != null && overlap < SEPARATE_LEAD_OVERLAP
                && (!tailCovered || !carriesOrRides(start, d, handoff, inStart, barA))) {
            double tail = decayTail(start + handoff);
            if (!Double.isNaN(tail) && (tailCovered || tail > release)) {
                release = tail;
                naturalTail = true;
            }
        }
        double outEnd = Double.isNaN(release) ? handoff : handoff + release;
        Lanes lanes;
        if (kind == TransitionPlan.Kind.BASS_SWAP) {
            if (!Double.isNaN(handoff)) {
                swapAt = handoff;
            } else {
                double target = start + d / 2.0;
                double downbeat = out.nearestDownbeat(target);
                swapAt = (Double.isNaN(downbeat) ? target : downbeat) - start;
                swapAt = Math.max(d * 0.2, Math.min(d * 0.8, swapAt));
            }
            boolean wide = longBuild(start, inStart, h, barA);
            if (!wide) d = Math.max(d, Math.min(endA - start, swapAt + barA));
            lanes = bassSwapLanes(d, swapAt, s.bassSwapBeats * beatA, s.drumStagger * 0.25, barA, wide);
            if (wide) notes.add("Long build: the keys fit and the outgoing melody plays on, the incoming rises under it across the window");
            note("Bass swap at %s on the downbeat", clock(start + swapAt));
        } else if (under) {
            lanes = bassSwapLanes(d, handoff, s.bassSwapBeats * beatA, s.drumStagger * 0.25, INTRO_OPEN_BARS * barA, false);
            double quiet = underLevel(out, in, start, inStart, handoff, INTRO_OPEN_BARS * barA, barA,
                    lanes.in.mid, lanes.in.high, s.overlapHeadroomDb);
            if (quiet < 1.0) {
                double half = Math.max(0.01, 0.5 * s.bassSwapBeats * beatA);
                Envelope held = fade(quiet, 1.0, handoff - half, handoff + half, Shape.SINE);
                lanes.in.mid = multiplied(lanes.in.mid, held);
                lanes.in.high = multiplied(lanes.in.high, held);
                note("Loud intro: it stays %.1f dB down until the outgoing stops", -20.0 * Math.log10(quiet));
            }
        } else {
            lanes = blendLanes(d, s.drumStagger);
            if (!Double.isNaN(handoff)) lanes = pivoted(lanes, d, handoff);
        }
        if (h != null) {
            double leadAt = h.leadAt;
            boolean outLead = mo.max(start + leadAt, start + d) > LEAD_PRESENT;
            boolean inLead = mi.max(inStart, inStart + ratio * leadAt) > LEAD_PRESENT;
            // no beat: drum lane attacks = melody notes
            boolean outBeatless = out.driveBetween(start, start + d) < BEATLESS_DRIVE * out.bodyDrive;
            boolean inBeatless = in.driveBetween(inStart, inStart + ratio * d) < BEATLESS_DRIVE * in.bodyDrive;
            // unmatched: outgoing attacks leave with the melody, swap holds incoming attacks too
            boolean clear = overlap < SEPARATE_LEAD_OVERLAP && Double.isNaN(release)
                    && mo.max(start + handoff, start + handoff + leadSwapSeconds(beatA)) > LEAD_PRESENT;
            handoffLanes(lanes, d, handoff, leadAt, overlap, kind == TransitionPlan.Kind.BLEND,
                    tonalSwapSeconds(beatA), leadSwapSeconds(beatA), outLead, inLead, outBeatless || !match && !under,
                    inBeatless || !match && overlap < SEPARATE_LEAD_OVERLAP, clear, release, naturalTail && !tailCovered);
            // matched but clashing keys: all swap at handoff, drums too
            if (beatCut && !under || match && overlap < SEPARATE_LEAD_OVERLAP) {
                drumsCut = true;
                cutDrums(lanes, handoff, !outBeatless, !inBeatless);
                note("Drums cut at %s: %s", clock(start + handoff),
                        beatCut ? "the outgoing beat ends its bar, the incoming one starts on its downbeat"
                                : "keys clash, so the beats swap instead of overlapping");
                // matched: rest goes with drums, no tail over incoming beat
                if (match) {
                    cutAll(lanes, handoff, !Double.isNaN(release));
                    notes.add(Double.isNaN(release)
                            ? String.format(Locale.US, "Hard cut at %s: everything swaps with the drums",
                            clock(start + handoff))
                            : String.format(Locale.US, "Hard cut at %s: the drums and bass swap, the outgoing tail rings out",
                            clock(start + handoff)));
                    // later swap layers incoming drums in before
                    if (handoff > IMPACT_TOLERANCE && !inBeatless) {
                        layerDrums(lanes, handoff, overlap);
                        note("Layered: the incoming drums build from %s, its kick and the rest wait for the swap",
                                clock(start));
                    }
                }
            }
            // cutting swap (unmatched, or matched not layered)
            filterOut = overlap < SEPARATE_LEAD_OVERLAP && (!match || drumsCut && !(match && handoff > IMPACT_TOLERANCE && !inBeatless)) && !finalHit(start + handoff, barA)
                    && !(Math.abs(start + handoff - stopAt) < 0.05);
            // cut on sweep's downbeat, incoming answers it
            if (overlap < SEPARATE_LEAD_OVERLAP && out.liftAt(start + handoff, IMPACT_TOLERANCE)) {
                filterOut = false;
                note("Incoming downbeat on the outgoing sweep at %s: the sweep plays out into it",
                        clock(start + handoff));
            }
            if (outLead) note("Outgoing lead leaves at %s", clock(start + leadAt));
            if (inLead) note("Incoming lead held back until %s", clock(inStart + ratio * leadAt));
            if (!Double.isNaN(release)) {
                lanes.out.mid = heldFrom(lanes.out.mid, handoff - DRUM_CUT_LEAD);
                lanes.out.high = heldFrom(lanes.out.high, handoff - DRUM_CUT_LEAD);
                d = Math.max(d, outEnd);
                double u = inStart + ratio * handoff;
                if (naturalTail) note("Natural tail: after %s the outgoing only decays, it %s to %s",
                        clock(start + handoff), tailCovered ? "fades out under the incoming" : "plays out",
                        clock(start + outEnd));
                note("Release: the incoming (%+.1f dB) does not cover a cut into the outgoing tail at %s (%+.1f dB), so it rings out until %s",
                        in.loudnessBetween(u, u + ratio * beatA) - in.bodyLoudnessDb, clock(start + handoff),
                        out.loudnessBetween(start + handoff, start + handoff + beatA) - out.bodyLoudnessDb,
                        clock(start + outEnd));
            }
        }
        if ((kind == TransitionPlan.Kind.BASS_SWAP || under) && !drumsCut
                && s.separation == TransitionSettings.Separation.STEMS) {
            boolean outDrums = out.driveBetween(start, start + d) >= BEATLESS_DRIVE * out.bodyDrive;
            boolean inDrums = in.driveBetween(inStart, inStart + ratio * d) >= BEATLESS_DRIVE * in.bodyDrive;
            if (outDrums && inDrums) {
                swapDrums(lanes, under ? handoff : swapAt);
                note("Drums swap at %s with the bass", clock(start + (under ? handoff : swapAt)));
            }
        }

        if (h != null && s.separation == TransitionSettings.Separation.STEMS) {
            double from = start + h.leadAt;
            // past the stop a voice well under the song is its echo: the incoming one doesn't wait for that
            double line = under ? lineEnd(from, endA) : from;
            boolean echo = line > from && out.loudnessBetween(from, line) < out.bodyLoudnessDb - STOP_LOUD_DB;
            double[] layer = layerEnd(from, endA, inStart + ratio * h.leadAt, barA, !echo);
            double until = layer[0];
            if (until - from > 0.05) {
                double fade = leadSwapSeconds(beatA);
                lanes.out.vocals = Envelope.startingAt(until - start, 1.0)
                        .to(until - start + fade, 0.0, Shape.ONE_MINUS_COS).build();
                d = Math.max(d, until - start + fade);
                outEnd = Math.max(outEnd, until - start + fade);
                note("Vocal layer: the outgoing voice sings on alone until %s", clock(until));
                if (layer[3] > 0.0) {
                    lanes.in.lead = multiplied(lanes.in.lead,
                            fade(0.0, 1.0, layer[2] - start, layer[2] - start + fade, Shape.SINE));
                    note("Last line: the incoming lead waits for it, until %s",
                            clock(inStart + ratio * (layer[2] - start)));
                }
            } else if (drumsCut) {
                // voice the lead analysis misses still rings on after cut, ends over a beat
                double beat = beatA, fade = leadSwapSeconds(beatA);
                lanes.out.vocals = Envelope.startingAt(from + beat - start, 1.0)
                        .to(from + beat - start + fade, 0.0, Shape.ONE_MINUS_COS).build();
                d = Math.max(d, from + beat - start + fade);
                outEnd = Math.max(outEnd, from + beat - start + fade);
                note("Voice tail: the outgoing voice rings on for a beat after %s", clock(from));
            }
        }

        // sweep riding under an incoming hit plays out instead, see below
        double rideTo = h != null && overlap < SEPARATE_LEAD_OVERLAP
                && handoff <= IMPACT_TOLERANCE ? sweepUnderHit(start, d, inStart) : Double.NaN;
        // incoming opens on its beat alone: the outgoing melody plays out over it, without its bass, until it ends or
        // the incoming's own melody comes in
        double carry = drumsCut && !match && overlap < SEPARATE_LEAD_OVERLAP && Double.isNaN(release) && Double.isNaN(rideTo)
                ? melodyCarry(start + handoff, inStart + ratio * handoff, barA) : Double.NaN;
        if (!Double.isNaN(carry)) {
            double at = handoff, until = carry - start, fade = leadSwapSeconds(beatA);
            Envelope out1 = Envelope.startingAt(until, 1.0).to(until + fade, 0.0, Shape.ONE_MINUS_COS).build();
            lanes.out.low = multiplied(lanes.out.low, goneBy(at));
            lanes.out.mid = multiplied(heldFrom(lanes.out.mid, at - DRUM_CUT_LEAD), out1);
            lanes.out.high = multiplied(heldFrom(lanes.out.high, at - DRUM_CUT_LEAD), out1);
            lanes.out.sustain = out1;
            lanes.out.lead = out1;
            if (lanes.out.vocals != null && lanes.out.vocals.endTime() < until + fade) lanes.out.vocals = out1;
            Envelope in1 = Envelope.startingAt(until, 0.0).to(until + fade, 1.0, Shape.SINE).build();
            lanes.in.sustain = in1;
            lanes.in.lead = multiplied(lanes.in.lead, in1);
            d = Math.max(d, until + fade);
            outEnd = Math.max(outEnd, until + fade);
            filterOut = false;
            note("Melody carry: the incoming opens on its beat, the outgoing melody plays out over it until %s",
                    clock(carry));
        }

        // incoming opens on a swell while the outgoing dies away after its last line: the incoming starts early so its
        // quiet opening plays under the line's end and the swell arrives as the tail starts, no hole between
        double[] swell = h != null && !match && overlap < SEPARATE_LEAD_OVERLAP && handoff <= IMPACT_TOLERANCE
                && Double.isNaN(rideTo) && Double.isNaN(carry) ? swellArrival(start, inStart, beatA, barA) : null;
        if (swell != null) {
            double early = start - swell[0], cutAt = swell[1];
            start = swell[0];
            d += early;
            handoff = cutAt - start;
            double at = handoff, ring = clamp(RELEASE_BARS * barA, MIN_RELEASE_SECONDS, MAX_RELEASE_SECONDS);
            Envelope beatGone = goneBy(at);
            Envelope rings = Envelope.startingAt(at, 1.0).to(at + ring, 0.0, Shape.INVERSE_SQUARE).build();
            lanes.out.low = beatGone;
            lanes.out.transients = beatGone;
            lanes.out.mid = lanes.out.high = lanes.out.sustain = lanes.out.lead = rings;
            lanes.out.vocals = null;
            openIncoming(lanes);
            d = Math.max(d, at + ring);
            outEnd = Math.max(outEnd, at + ring);
            filterOut = false;
            dropNotes(notes, "Drums cut at", "Hard cut at", "Vocal layer", "Voice tail", "Release", "Natural tail", "Last line",
                    "Incoming lead held back");
            note("Swell: the incoming opens %.2f s early at %s so its kick lands on the outgoing's last beat at %s, the outgoing beat goes there, the rest rings out",
                    early, clock(start), clock(cutAt));
        }

        if (!Double.isNaN(rideTo)) {
            double at = rideTo - start;
            boolean clash = tonalOverlap(h.compatibility, true) <= 0.0;
            Envelope gone = clash ? fade(1.0, 0.0, handoff, at - DRUM_CUT_LEAD, Shape.ONE_MINUS_COS) : goneBy(at);
            lanes.out.low = gone;
            lanes.out.mid = gone;
            lanes.out.high = fade(1.0, 0.0, at - DRUM_CUT_LEAD, at - DRUM_CUT_LEAD + SWEEP_RELEASE_BEATS * beatA,
                    Shape.ONE_MINUS_COS);
            lanes.out.transients = lanes.out.sustain = lanes.out.lead = Envelope.UNITY;
            lanes.out.vocals = null;
            openIncoming(lanes);
            dropNotes(notes, "Bass swap at", "Drums cut at", "Hard cut at", "Vocal layer", "Release");
            boolean hit = hitsPush(inStart, inStart + ratio * handoff, start + handoff);
            note("%s at %s: its sweep rides on until %s, %s and its highs fade",
                    hit ? "Incoming hit on the outgoing push" : "Incoming comes in under the outgoing sweep",
                    clock(start + handoff), clock(rideTo),
                    clash ? "its bass and mids fading by then (keys clash)" : "then its bass and mids cut");
            lanes.out.highPass = filterSweep(handoff, at - DRUM_CUT_LEAD, 0.0, beatA);
            note("Filter sweep: the outgoing high-pass closes from %s to %s",
                    clock(start + handoff), clock(rideTo));
        } else if (filterOut) {
            // cutting swap: high-pass closes on outgoing over bars before, ringing part thins with it, singing voice
            // keeps filter where cut left it
            double at = handoff - DRUM_CUT_LEAD;
            double fade = leadSwapSeconds(beatA);
            lanes.out.highPass = lanes.out.vocals != null && outEnd - at > fade
                    ? filterSweep(at - FILTER_SWEEP_BARS * barA, at, outEnd - at - fade, fade)
                    : filterSweep(at - FILTER_SWEEP_BARS * barA, at, 0.0, Math.max(beatA, outEnd - at));
            note("Filter sweep: the outgoing high-pass closes from %s into the cut",
                    clock(start + at - FILTER_SWEEP_BARS * barA));
        }

        double barB = in.barSeconds(inStart, inStart + 20.0);
        return build(kind, start, d, inStart, ratio, match, swapAt, handoff, overlap, lanes, s, notes,
                candidates, s.tempoReturnBars * barB, beatA);
    }

    // speed that keeps the two grids in phase thru the overlap, or NaN to keep the tempo-window one
    private void note(String format, Object... args) {
        notes.add(String.format(Locale.US, format, args));
    }

    private double overlapFit(double start, double d, double entry, double anchor, double beat, double maxStretchPercent) {
        if (Double.isNaN(out.trackedFrom) || Double.isNaN(in.trackedFrom)) return Double.NaN;
        double from = start, to = start + d;
        // at least FIT_MIN_BEATS of span, short overlaps measure a slope over too few beats
        double lack = FIT_MIN_BEATS * beat - (to - from);
        if (lack > 0) {
            from -= 0.5 * lack;
            to += 0.5 * lack;
        }
        double inTo = Math.min(in.trackedTo, in.analyzedSeconds);
        from = Math.max(from, Math.max(out.trackedFrom, start + (in.trackedFrom - entry) / ratio));
        to = Math.min(to, Math.min(out.trackedTo, start + (inTo - entry) / ratio));
        double tolerance = FIT_PAIR_SHARE * beat * ratio;
        List<double[]> pairs = new ArrayList<>();
        for (double t : out.beats) {
            if (t < from - 1e-6 || t > to + 1e-6) continue;
            double u = entry + ratio * (t - start);
            double near = nearest(in.beats, u);
            if (Math.abs(near - u) <= tolerance) pairs.add(new double[]{t - start, near});
        }
        if (pairs.size() < FIT_MIN_PAIRS) return Double.NaN;
        // the line goes thru the entry (a downbeat the candidate was scored on), only its slope is fitted
        double sxy = 0, sxx = 0;
        for (double[] p : pairs) {
            double w = Math.abs(p[0] - anchor) <= FIT_ANCHOR_BEATS * beat ? FIT_ANCHOR_WEIGHT : 1.0;
            sxy += w * p[0] * (p[1] - entry);
            sxx += w * p[0] * p[0];
        }
        if (sxx <= 0) return Double.NaN;
        double r = sxy / sxx;
        double rms = 0;
        for (double[] p : pairs) {
            double e = (p[1] - (entry + r * p[0])) / r;
            rms += e * e;
        }
        rms = Math.sqrt(rms / pairs.size());
        // a loose line means the pairing or a grid is off: not a better speed
        if (rms > FIT_MAX_RMS) return Double.NaN;
        if (Math.abs(r / ratio - 1.0) > FIT_MAX_CHANGE || Math.abs(r - 1.0) * 100.0 > maxStretchPercent) return Double.NaN;
        // must bring the beats near the handoff closer, else the far beats carried the slope
        int near = 0;
        double before = 0, after = 0;
        for (double[] p : pairs) {
            if (Math.abs(p[0] - anchor) > FIT_ANCHOR_BEATS * beat) continue;
            near++;
            before += Math.abs(p[1] - (entry + ratio * p[0]));
            after += Math.abs(p[1] - (entry + r * p[0]));
        }
        return near >= FIT_MIN_ANCHOR_PAIRS && after < before ? r : Double.NaN;
    }

    private static double nearest(double[] sorted, double x) {
        return sorted.length == 0 ? Double.NaN : sorted[nearestIndex(sorted, x)];
    }

    // how far into the incoming an entry may be: the setting's limit, and with an entry window no further past where its
    // music begins
    private double entryCap(double startOfSong) {
        return s.entryWindowSeconds > 0 ? Math.min(s.maxEntrySkipSeconds, startOfSong + s.entryWindowSeconds)
                : s.maxEntrySkipSeconds;
    }

    // incoming entries: start, + (AUTO) later section starts and downbeats where beat/bass kicks in, on grid if any
    private List<Double> entryPoints(double startOfSong) {
        List<Double> entries = new ArrayList<>();
        entries.add(startOfSong);
        double limit = Math.min(entryCap(startOfSong), in.analyzedSeconds - MIN_KNOWN_AFTER_ENTRY);
        if (limit <= startOfSong + 1.0) return entries;

        List<Double> raw = new ArrayList<>();
        if (!Double.isNaN(in.introEnd)) raw.add(in.introEnd);
        for (TrackAnalysis.Section section : in.sections) raw.add(section.start);
        if (gridB && in.bodyDrive > 0) {
            for (boolean bass : new boolean[]{false, true}) {
                double runBest = Double.NaN, runRise = 0.0;
                for (double db : in.downbeats) {
                    if (db <= startOfSong) continue;
                    double bar = in.barSeconds(db - 10.0, db + 10.0);
                    if (db - 2.0 * bar < startOfSong) continue;
                    double rise = db > limit ? 0.0 : bass
                            ? in.driveBetween(db - 2.0 * bar, db) < GROOVE_DRIVE * in.bodyDrive ? 0.0
                            : (in.lowDbBetween(db, db + 2.0 * bar) - in.lowDbBetween(db - 2.0 * bar, db)) / BASS_RISE_DB
                            : (in.driveBetween(db, db + 2.0 * bar) - in.driveBetween(db - 2.0 * bar, db)) / in.bodyDrive
                              / DRIVE_RISE;
                    if (rise > 1.0) {
                        if (Double.isNaN(runBest) || rise > runRise) {
                            runBest = db;
                            runRise = rise;
                        }
                    } else if (!Double.isNaN(runBest)) {
                        raw.add(runBest);
                        runBest = Double.NaN;
                    }
                    if (db > limit) break;
                }
                if (!Double.isNaN(runBest)) raw.add(runBest);
            }
        }
        for (double t : raw) {
            // song start isn't a later entry even if snapping moves it
            if (t <= startOfSong + 1.0) continue;
            if (gridB) {
                double db = in.nearestDownbeat(t);
                if (!Double.isNaN(db) && Math.abs(db - t) < 1.5) t = db;
            }
            if (t <= startOfSong + 1.0 || t > limit) continue;
            if (!holds(entries, t, 1.0)) entries.add(t);
        }
        if (gridB) for (double hit : in.downbeats) {
            double t = fillBefore(hit, in);
            if (Double.isNaN(t) || t <= startOfSong + 1.0) continue;
            if (t > limit) break;
            if (!holds(entries, t, 0.2)) entries.add(t);
        }
        return entries;
    }

    private static double fillBefore(double hit, TrackAnalysis in) {
        double half = 0.5 * in.barSeconds(hit - 10.0, hit + 10.0);
        if (hit - half < 0.0 || hit + 1.0 > in.analyzedSeconds) return Double.NaN;
        double stop = Double.POSITIVE_INFINITY, gap = Double.POSITIVE_INFINITY, fill = 0.0, after = 0.0;
        int n = 0;
        for (double t = hit - 0.35; t < hit - 0.05; t += 0.05) stop = Math.min(stop, highDb(in, t));
        for (double t = hit - half; t < hit - 0.35; t += 0.05, n++) {
            fill += highDb(in, t);
            after += highDb(in, t + half);
            // the short gaps between the hits of a beat are no stop: it is quieter than any of them
            gap = Math.min(gap, Math.min(highDb(in, t), highDb(in, t + half)));
        }
        if (n == 0) return Double.NaN;
        return gap - stop >= FILL_STOP_DB && fill / n >= after / n - FILL_LOUD_DB ? hit - half : Double.NaN;
    }

    private static boolean entersOnFill(double at, TrackAnalysis in) {
        double hit = in.nearestDownbeat(at + 0.5 * in.barSeconds(at - 10.0, at + 10.0));
        double fill = Double.isNaN(hit) ? Double.NaN : fillBefore(hit, in);
        return !Double.isNaN(fill) && Math.abs(fill - at) < 0.15;
    }

    private static double highDb(TrackAnalysis t, double seconds) {
        int i = (int) Math.floor(seconds * TrackAnalysis.CURVE_RATE);
        return t.highDb[Math.max(0, Math.min(t.highDb.length - 1, i))];
    }

    private List<TransitionPlan.Candidate> search(List<Double> entries, double startOfSong, boolean voiceOver) {
        double minD = s.minDurationMs / 1000.0;
        double maxD = Math.max(minD, s.maxDurationMs / 1000.0);
        double target = Math.max(minD, Math.min(maxD, s.targetDurationMs / 1000.0));
        double from = Math.max(0.0, endA - maxD - MAX_CUT_SECONDS);
        double to = endA - minD;

        List<Double> starts = new ArrayList<>();
        // unmatched need no bar alignment, melodic handoff wants finer start
        boolean everyBeat = !match;
        if (gridA) {
            for (double db : everyBeat ? out.beats : out.downbeats) if (db >= from && db <= to) starts.add(db);
        }
        if (starts.isEmpty()) {
            for (double t = from; t <= to; t += 0.5) starts.add(t);
        }
        double stop = stopOf();
        if (!Double.isNaN(stop)) for (double t : starts) if (Math.abs(t - stop) <= 0.1) stop = t;
        if (!Double.isNaN(stop) && (starts.isEmpty() || stop > starts.get(starts.size() - 1) + 0.1)) starts.add(stop);
        List<Double> durations = new ArrayList<>();
        if (gridA) {
            for (int k = 1; k * bar <= maxD + 1e-6; k++) if (k * bar >= minD - 1e-6) durations.add(k * bar);
        }
        if (durations.isEmpty()) {
            for (double dd = minD; dd <= maxD + 1e-6; dd += 0.5) durations.add(dd);
        }
        double driveRef = Math.max(out.bodyDrive, in.bodyDrive);
        boolean energyKnown = driveRef > 0;

        double outroAt = outroHeard(bar);
        double outroSung = outroSung(bar);
        boolean beatOutro = gridA && !Double.isNaN(out.outroStart) && endA - out.outroStart >= BEAT_OUTRO_BARS * bar
                && tonalPresence(out, out.outroStart, endA) < BEAT_OUTRO_TONAL;
        List<Double> bridged = new ArrayList<>(entries);
        for (double arrival : entries) {
            if (!arrivesAt(arrival)) continue;
            for (int i = 0; i < out.pushes.length; i++) {
                double e = arrival - ratio * (out.lifts[i] - out.pushes[i]);
                if (out.pushes[i] < from || out.pushes[i] > to || e < startOfSong) continue;
                if (!holds(bridged, e, 0.05)) bridged.add(e);
            }
        }
        List<TransitionPlan.Candidate> all = new ArrayList<>();
        for (double entry : bridged) {
            double entryCost = entry > startOfSong + 0.5 ? -W_CUT * loudSeconds(in, startOfSong, entry, 0.05) / 10.0 : 0.0;
            double midLine = 0.0;
            if (entry > startOfSong + 1.0 && !entersOnFill(entry, in)
                    && Math.min(mi.max(entry - 0.35, entry), mi.max(entry, entry + 0.4)) > LEAD_PRESENT) {
                midLine = -W_ENTRY_LINE;
            }
            List<Double> entryStarts = new ArrayList<>(starts);
            double one = !beatCut ? Double.NaN : gridB ? firstOne(entry) : firstBeat(entry);
            if (!Double.isNaN(one)) {
                // starts putting outgoing downbeat on incoming's first one
                for (double db : out.downbeats) {
                    double t = db - (one - entry);
                    if (t >= from && t <= to) entryStarts.add(t);
                }
            }
            double opening = firstOne(entry);
            for (double hit : in.impacts) {
                if (hit < entry || hit > entry + IMPACT_TOLERANCE) continue;
                for (double push : out.pushes) {
                    double t = push - (hit - entry) / ratio;
                    if (t >= from && t <= to) entryStarts.add(t);
                }
            }
            if (!Double.isNaN(opening) && !in.impactAt(opening, IMPACT_TOLERANCE) && opensOnBeat(entry, opening)) {
                for (int i = 0; i < out.lifts.length; i++) {
                    double t = out.lifts[i] - (opening - entry) / ratio;
                    if (t >= from && t <= to) entryStarts.add(t);
                    t = out.pushes[i] - (opening - entry) / ratio;
                    if (onTheOne(out, out.pushes[i]) && t >= from && t <= to) entryStarts.add(t);
                }
            }
            for (int i = 0; i < out.pushes.length; i++) {
                double push = out.pushes[i];
                if (push < from || push > to || !bridges(entry, out.lifts[i] - push)) continue;
                entryStarts.add(push);
            }
            // unmatched: a start without a beat plays under the ending, so that its drop lands where the outgoing stops
            double introDrop = match || Double.isNaN(stop) ? Double.NaN : dropAfterIntro(in, entry, s);
            if (!Double.isNaN(introDrop) && dropAt(stop) - (introDrop - entry) >= from) {
                entryStarts.add(dropAt(stop) - (introDrop - entry));
            }
            for (double start : entryStarts) {
                for (double d : durations) for (int variant = 0; variant < 2; variant++) {
                    // Past the end only when handing over at the stop
                    boolean pastEnd = start + d > endA + 0.25;
                    if (pastEnd && (Double.isNaN(stop) || start > stop + 1e-6)) continue;
                    boolean layered = variant == 1;
                    double build = layered ? layerBuild(start, d, bar) : Double.NaN;
                    // a build may end on the final hit: the incoming's drums come in under the last bars and it takes
                    // over where the outgoing stops, so the ending plays in full
                    boolean toStop = layered && !Double.isNaN(build) && Math.abs(start + build - stop) < 0.1;
                    if (toStop) build = stop - start;
                    if (layered && (!match || pastEnd && !toStop
                            || Double.isNaN(build)
                            || in.driveBetween(entry, entry + ratio * build) < BEATLESS_DRIVE * in.bodyDrive)) continue;
                    Handoff handoff = handoff(start, d, entry, layered ? build : pastEnd ? stop - start : Double.NaN, stop, voiceOver);
                    if (handoff != null && Double.isNaN(handoff.at)) continue;
                    // Keys that fit blend instead, so a build is only for a swap
                    if (layered && handoff.overlap >= SEPARATE_LEAD_OVERLAP) continue;
                    // past the end a swap leaves nothing to play, unless it is on the stop or a layered swap whose
                    // build ends there
                    if (pastEnd && handoff.overlap < SEPARATE_LEAD_OVERLAP
                            && Math.abs(start - stop) > 1e-6 && !toStop) continue;
                    // beat cut: entry moved so incoming downbeat is on handoff
                    double inAt = handoff == null ? entry : handoff.entry;
                    boolean swap = handoff != null && handoff.overlap < SEPARATE_LEAD_OVERLAP;
                    double heardEnd = swap ? Math.min(start + d, start + handoff.at + tonalSwapSeconds(beat)) : start + d;
                    double rideTo = swap && handoff.at <= IMPACT_TOLERANCE ? sweepUnderHit(start, d, inAt) : Double.NaN;
                    if (!Double.isNaN(rideTo)) heardEnd = rideTo + SWEEP_RELEASE_BEATS * beat;
                    heardEnd = Math.min(heardEnd, endA);
                    boolean blendToStop = pastEnd && !swap && handoff != null;
                    double dHeard = blendToStop ? handoff.at : d;
                    double together = !swap ? dHeard : layered ? build
                            : match ? (Double.isNaN(rideTo) ? 0.0 : heardEnd - (start + handoff.at))
                            : heardEnd - (start + handoff.at);
                    // outgoing during overlap, at least last 2 s
                    double heardFrom = Math.min(start, heardEnd - 2.0);
                    // a window on the stop: the outgoing is what played up to it, not the silence after
                    double heardTo = heardEnd;
                    if (Math.abs(start - stop) < 1e-6) {
                        heardFrom = start - 2.0;
                        heardTo = start;
                    } else if (blendToStop) {
                        heardTo = stop;
                    }
                    // sweep riding on: incoming full from where it resolves, unless impact answered or it opened under the sweep (then intro builds as written)
                    boolean impactRide = !Double.isNaN(rideTo) && in.impactAt(inAt + ratio * handoff.at, IMPACT_TOLERANCE);
                    boolean introRide = !Double.isNaN(rideTo) && playsIntro(inAt, inAt + ratio * (rideTo - start));
                    double cutTo = !swap ? inAt : inAt + ratio * (Double.isNaN(rideTo) ? handoff.at : rideTo - start);
                    double sagShare = !swap || layered || impactRide || introRide ? 0.0
                            : together <= 0.0 ? hitShare(cutTo, ratio * beat, ratio * bar)
                            : sagAfterCut(cutTo, ratio * beat, ratio * bar);
                    double sag = -W_SAG * sagShare;
                    double score = 0.0;
                    StringBuilder why = new StringBuilder();

                    double dur = blendToStop && !match ? 0.0 : -W_DURATION * (swap
                            ? !match ? Math.abs(d - minD)
                            : Math.abs(together - target) + (layered ? 0.0 : Math.abs(d - minD))
                            : Math.abs(dHeard - target)) / target;
                    // matched handover where the song is over: little is left to overlap, so its shortness counts
                    // less
                    if (match && gridA && handoff != null && handoff.at < 0.5 * beat && endA - start < bar
                            && (!Double.isNaN(out.outroStart) || isDrop(inAt + ratio * handoff.at, 0.6 * bar * ratio))) {
                        dur *= END_LENGTH_SHARE;
                    }
                    score += append(why, "len", dur);

                    // cut with nothing together: window only plays incoming (rise to stop: nor has an unmatched cut
                    // on the stop where keys fit, so the incoming could have risen under the ending
                    boolean bareStop = swap && !match && Math.abs(start - stop) < 1e-6
                            && tonalOverlap(handoff.compatibility, match) >= SEPARATE_LEAD_OVERLAP;
                    if (gridA && together > 0.0 && !bareStop) {
                        int bars = (int) Math.round((layered ? build : dHeard) / bar);
                        double phrase = bars % 4 == 0 ? W_PHRASE : bars % 2 == 0 ? W_PHRASE / 3.0 : 0.0;
                        score += append(why, "phrase", phrase);
                    }

                    double heard = !Double.isNaN(rideTo) ? rideTo : handoff == null ? start : start + handoff.at;
                    if (!Double.isNaN(out.outroStart)) {
                        double x = (start - outroSung) / bar, y = (heard - (layered ? outroAt : outroSung)) / bar;
                        double outro = W_OUTRO * Math.exp(-(layered ? y * y : Math.min(x * x, y * y)));
                        if (beatOutro && match && handoff != null && start >= out.outroStart - 0.5 * bar) outro = W_OUTRO;
                        boolean leaves = swap || match;
                        if (leaves && !beatOutro && heardEnd < endA && !carriesOn(heardEnd, inAt + ratio * handoff.at, match && energyKnown, driveRef)) {
                            double lost = clamp((cutCost(heardEnd) - OUTRO_SPARE) / OUTRO_LOST, 0.0, 1.0);
                            outro *= 1.0 - lost;
                            boolean onSweep = !Double.isNaN(rideTo) || out.liftAt(heard, beat);
                            for (double push : out.pushes) onSweep |= Math.abs(push - heard) < beat;
                            double ending = onSweep ? 0.0 : -W_ENDING * lost;
                            score += append(why, "ending lost", ending);
                        }
                        score += append(why, "outro", outro);
                    }

                    double boundary = 0.0;
                    for (TrackAnalysis.Section section : out.sections) {
                        double gap = Math.min(Math.abs(section.start - start), Math.abs(section.start - heard));
                        if (gap <= 0.6 * bar) {
                            boundary = W_BOUNDARY;
                            break;
                        }
                    }
                    score += append(why, "section", boundary);

                    double inHand = inAt + ratio * (handoff == null ? 0.0 : handoff.at);
                    double cutCost = cutCost(heardEnd);
                    if (swap && !beatOutro && !Double.isNaN(out.outroStart) && heardEnd < endA
                            && carriesOn(heardEnd, inHand, match && energyKnown, driveRef)) {
                        double outro = cutCost(Math.max(heardEnd, out.outroStart));
                        cutCost -= (1.0 - OUTRO_REPLACED_SHARE) * outro;
                    }
                    double cut = -W_CUT * cutCost;
                    score += append(why, "cut", cut);

                    double risesMidLine = swap || handoff == null || handoff.at < bar ? 0.0 : midLine;
                    score += append(why, "rises mid-line", risesMidLine);

                    double pairs = !match || handoff == null || together < 2.0 * bar ? 0.0
                            : -W_BAR_PAIRS * barPairsOff(out, start + handoff.at, in, inAt + ratio * handoff.at);
                    score += append(why, "bar pairs", pairs);

                    // the song is over, the incoming's fill takes over and leads into its hit
                    if (handoff != null && (together <= 0.0 || handoff.at < 0.5 * beat && endA - start < bar)
                            && inHand > startOfSong + 1.0 && entersOnFill(inHand, in)) {
                        score += append(why, "fill into hit", W_FILL);
                    }

                    double drop = match && gridA && isDrop(inHand, 0.6 * bar * ratio)
                            || blendToStop && introUnder(start, inAt, stop) ? W_INCOMING_DROP : 0.0;
                    score += append(why, "incoming drop", drop);

                    boolean impact = false, hitOnSweep = false;
                    for (double push : out.pushes) {
                        if (push < start - IMPACT_TOLERANCE || push > start + d) continue;
                        double at = inAt + ratio * (push - start);
                        if (in.impactAt(at, IMPACT_TOLERANCE)) impact = true;
                        if (hitsPush(inAt, at, push)) hitOnSweep = true;
                    }
                    // sweep incoming comes in under: answered as far as it plays without sag
                    double impactScore = hitOnSweep || !Double.isNaN(rideTo) ? W_IMPACT * (1.0 - sagShare)
                            : swap && !layered && out.liftAt(start + handoff.at, IMPACT_TOLERANCE)
                            ? W_IMPACT * LIFT_CUT_SHARE * (isDrop(inHand, 0.5 * ratio * beat) ? 1.0
                            : 1.0 - hitShare(inHand, ratio * beat, ratio * bar)) : 0.0;
                    score += append(why, "hit on sweep", impactScore);

                    // quiet outgoing leaves room, a cut doesn't (quiet bar = hole)
                    double overlapLevel = out.loudnessBetween(heardFrom, heardTo);
                    boolean fading = !Double.isNaN(out.fadeOutStart) && heardFrom > out.fadeOutStart + beat;
                    double quiet = together <= 0.0 || fading || bareStop ? 0.0
                            : W_QUIET_OVERLAP * clamp((out.bodyLoudnessDb - overlapLevel) / 9.0, 0.0, 1.0);
                    score += append(why, "quiet", quiet);

                    score += append(why, "entry skip", entryCost);
                    // matched: the incoming opens a bar before the swap (bassSwapLanes), what it plays before goes unheard like a skip
                    if (match && !layered && handoff != null && gridA && handoff.at > bar && !longBuild(start, inAt, handoff, bar)) {
                        double head = -W_CUT * loudSeconds(in, inAt, inAt + ratio * (handoff.at - bar), 0.05) / 10.0;
                        score += append(why, "unheard head", head);
                    }
                    score += append(why, "sag after cut", sag);

                    if (energyKnown) {
                        double outDrive = out.driveBetween(heardFrom, heardTo) / driveRef;
                        double inTo = Math.min(in.analyzedSeconds, entry + ratio * d + 4.0);
                        // window past what is known: judged on the last known 2 s, not skipped
                        double inFrom = Math.max(entry, Math.min(entry + ratio * 0.5 * d, inTo - 2.0));
                        if (inTo - inFrom >= 2.0) {
                            double inDrive = in.driveBetween(inFrom, inTo) / driveRef;
                            double gap = outDrive - inDrive;
                            double energy = gap > 0 ? impact ? 0.0 : -W_ENERGY * Math.min(1.0, gap)
                                    : -W_ENERGY * RISE_PENALTY * Math.min(1.0, -gap);
                            score += append(why, "energy", energy);
                            if (match && outDrive > GROOVE_DRIVE && inDrive > GROOVE_DRIVE) {
                                score += append(why, "groove", W_GROOVE);
                            }
                        }
                    }

                    double handoffAt = Double.NaN;
                    if (handoff != null) {
                        handoffAt = handoff.at;
                        score += handoff.score;
                        why.append(handoff.why);
                    }

                    all.add(new TransitionPlan.Candidate(start, d, inAt, handoffAt, score,
                            why.toString()));
                }
            }
        }
        all.sort((a, b) -> Double.compare(b.score, a.score));
        List<TransitionPlan.Candidate> distinct = new ArrayList<>();
        for (TransitionPlan.Candidate c : all) {
            boolean near = false;
            for (TransitionPlan.Candidate k : distinct) {
                near |= Math.abs(k.inStart - c.inStart) < 0.5
                        && Math.abs(k.outStart - c.outStart) < MIN_ALTERNATIVE_GAP
                        && Math.abs(k.duration - c.duration) < MIN_ALTERNATIVE_GAP;
            }
            if (near) continue;
            distinct.add(c);
            if (distinct.size() == MAX_CANDIDATES) break;
        }
        return distinct;
    }

    // layered swap build: all but last bar, ends on outgoing downbeat
    private double layerBuild(double start, double d, double bar) {
        double build = d - bar;
        if (build < bar - 1e-6) return Double.NaN;
        double db = out.nearestDownbeat(start + build);
        if (Double.isNaN(db) || Math.abs(db - (start + build)) > 0.1) return Double.NaN;
        return db - start;
    }

    private double sagAfterCut(double u, double beat, double bar) {
        for (double v = u; v < u + bar; v += 0.05) {
            if (v + beat > in.analyzedSeconds) return 0.0;
            if (in.loudnessBetween(v, v + beat) >= in.bodyLoudnessDb - SAG_DB) return (v - u) / bar;
        }
        return 1.0;
    }

    private double hitShare(double u, double beat, double bar) {
        for (double v = u; v < u + bar; v += 0.05) {
            if (v + beat > in.analyzedSeconds) return 0.0;
            if (in.loudnessBetween(v, v + beat) >= in.bodyLoudnessDb - HIT_FULL_DB
                    && (in.bodyDrive <= 0.0 || in.driveBetween(v, v + beat) >= GROOVE_DRIVE * in.bodyDrive)) {
                return (v - u) / bar;
            }
        }
        return 1.0;
    }

    // does the matched incoming carry a groove on from inHand about as strong as the outro it replaces (cut from
    // heardEnd)
    private boolean carriesOn(double heardEnd, double inHand, boolean known, double driveRef) {
        if (!known || Double.isNaN(out.outroStart)) return false;
        double from = Math.max(heardEnd, out.outroStart);
        if (endA > from && mo.seconds(from, endA) > OUTRO_LEAD_SHARE * (endA - from)) return false;
        double cutDrive = out.driveBetween(Math.max(heardEnd, out.outroStart), endA) / driveRef;
        double carried = in.driveBetween(inHand, Math.min(in.analyzedSeconds, inHand + 8.0)) / driveRef;
        return carried >= GROOVE_DRIVE && carried >= 0.9 * cutDrive;
    }

    // high-energy section (not the start) near t?
    private boolean isDrop(double t, double tolerance) {
        for (TrackAnalysis.Section section : in.sections) {
            if (section.start > 1.0 && section.energy == TrackAnalysis.Energy.HIGH
                    && Math.abs(section.start - t) <= tolerance) return true;
        }
        return false;
    }

    // downbeats from the last section start (at least PHRASE_MIN_SECTION_BARS long: fills and sweeps don't start a
    // phrase) to t, counted on the tracked downbeats so drift can't slip a bar; NaN when either is off them
    private double barsSinceSection(double t, double bar) {
        double last = lastSectionStart(t, bar);
        if (Double.isInfinite(last)) return Double.NaN;
        int from = nearestIndex(out.downbeats, last), to = nearestIndex(out.downbeats, t);
        if (from < 0 || to < 0 || Math.abs(out.downbeats[from] - last) > 0.15 * bar
                || Math.abs(out.downbeats[to] - t) > 0.15 * bar) return Double.NaN;
        return Math.max(0, to - from);
    }

    private double lastSectionStart(double t, double bar) {
        double last = Double.NEGATIVE_INFINITY;
        for (TrackAnalysis.Section section : out.sections) {
            if (section.start <= t + 0.3 * bar && section.end - section.start >= PHRASE_MIN_SECTION_BARS * bar) last = section.start;
        }
        return last;
    }

    // off the phrase line at t: bars counted and not a multiple of 4, or the section start sits on the downbeats but t
    // is off them (mid-bar)
    private boolean offPhrase(double t, double bar) {
        // the outro is a section of its own even where the sections run through it: past its start the bars count from
        // there, so leaving on the outro start is on the line
        double outro = out.outroStart;
        if (!Double.isNaN(outro) && outro <= t + 0.3 * bar && outro > lastSectionStart(t, bar)) {
            int from = nearestIndex(out.downbeats, outro), to = nearestIndex(out.downbeats, t);
            if (from >= 0 && to >= 0 && Math.abs(out.downbeats[from] - outro) <= 0.15 * bar) {
                return Math.abs(out.downbeats[to] - t) > 0.15 * bar || Math.max(0, to - from) % 4 != 0;
            }
        }
        double since = barsSinceSection(t, bar);
        if (!Double.isNaN(since)) return since % 4 != 0;
        double last = lastSectionStart(t, bar);
        int from = nearestIndex(out.downbeats, last), to = nearestIndex(out.downbeats, t);
        return !Double.isInfinite(last) && from >= 0 && Math.abs(out.downbeats[from] - last) <= 0.15 * bar
                && Math.abs(out.downbeats[to] - t) > 0.15 * bar;
    }

    private static int nearestIndex(double[] sorted, double x) {
        if (sorted.length == 0) return -1;
        int i = Arrays.binarySearch(sorted, x);
        if (i >= 0) return i;
        i = -i - 1;
        if (i == 0) return 0;
        if (i == sorted.length) return i - 1;
        return x - sorted[i - 1] <= sorted[i] - x ? i - 1 : i;
    }

    private static boolean isDownbeat(TrackAnalysis a, double t) {
        double db = a.nearestDownbeat(t);
        return !Double.isNaN(db) && Math.abs(db - t) < 1e-6;
    }

    // lead presence from audio
    private static final class Melody {
        private static final double RATE = TrackAnalysis.CURVE_RATE;
        private final double[] lead;
        private final double[] leadSum, tonalSum;

        Melody(TrackAnalysis track) {
            int n = (int) Math.ceil(track.durationSeconds * RATE);
            lead = new double[n];
            leadSum = new double[n + 1];
            tonalSum = new double[n + 1];
            for (int i = 0; i < n; i++) {
                double t = i / RATE;
                double v = track.leadAt(t);
                lead[i] = v;
                leadSum[i + 1] = leadSum[i] + v;
                tonalSum[i + 1] = tonalSum[i] + track.tonalPresenceAt(t);
            }
        }

        double max(double from, double to) {
            if (to <= from) return 0.0;
            int lo = Math.max(0, (int) Math.floor(from * RATE));
            int hi = Math.min(lead.length, (int) Math.ceil(to * RATE));
            double m = 0.0;
            for (int i = lo; i < hi; i++) m = Math.max(m, lead[i]);
            return m;
        }

        // secs of lead presence in span
        double seconds(double from, double to) {
            return span(leadSum, from, to);
        }

        double tonalSeconds(double from, double to) {
            return span(tonalSum, from, to);
        }

        private static double span(double[] sum, double from, double to) {
            if (to <= from) return 0.0;
            int n = sum.length - 1;
            int lo = Math.max(0, Math.min(n, (int) Math.floor(from * RATE)));
            int hi = Math.max(lo, Math.min(n, (int) Math.ceil(to * RATE)));
            return (sum[hi] - sum[lo]) / RATE;
        }
    }

    // at: wall time tonal+bass pass over. leadAt: leads pass over (= at if all swaps). entry: incoming media time deck
    // starts, moved for beat cut
    private record Handoff(double at, double leadAt, double entry, double compatibility, double overlap, double score,
                           String why) {
    }

    // how well tonal parts of both spans fit one key, 0-1
    private double compatibility(double start, double d, double entry) {
        double[] a = inContext(out.chromaBetween(start, start + d), out.keyProfile());
        double[] b = inContext(in.chromaBetween(entry, Math.min(in.analyzedSeconds, entry + ratio * d + 4.0)),
                in.keyProfile());
        return Harmony.compatibility(a, b);
    }

    private static double[] inContext(double[] local, double[] song) {
        double localSum = 0.0, songSum = 0.0;
        for (int i = 0; i < 12; i++) {
            localSum += local[i];
            songSum += song[i];
        }
        if (localSum <= 0.0 || songSum <= 0.0) return local;
        double[] c = new double[12];
        for (int i = 0; i < 12; i++) c[i] = local[i] + KEY_CONTEXT * localSum * song[i] / songSum;
        return c;
    }

    private static double tonalOverlap(double compatibility, boolean match) {
        double x = clamp((compatibility * (match ? 1.0 : UNMATCHED_TONAL_OVERLAP) - 0.25) / 0.5, 0.0, 1.0);
        return x * x * (3.0 - 2.0 * x);
    }

    private static double tonalSwapSeconds(double beat) {
        return clamp(TONAL_SWAP_BEATS * beat, 0.5, 1.5);
    }

    private static double leadSwapSeconds(double beat) {
        return clamp(LEAD_SWAP_BEATS * beat, 0.25, 0.8);
    }

    // voiceOver: the outgoing voice singing on over the incoming's notes in a clashing key costs picks moments in
    // overlap where melody passes over
    private Handoff handoff(double start, double d, double entry, double only, double stop, boolean voiceOver) {
        // a bass swap: the outgoing leaves over the bar after the swap, whatever the window still holds
        boolean barExit = match;
        // window on final hit is heard vs last bars, not silence after
        double compatibility = Math.abs(start - stop) < 1e-6 ? compatibility(start - bar, bar, entry)
                : compatibility(start, d, entry);
        // on the stop nothing of the outgoing is left to blend with, and unmatched beats can't build across it
        boolean under = !s.keepSpeed && !Double.isNaN(only) && Math.abs(start + only - stop) < 0.05 && introUnder(start, entry, stop);
        double a = !match && Math.abs(start - stop) < 1e-6 ? 0.0 : tonalOverlap(compatibility, match || under);
        boolean together = a < SEPARATE_LEAD_OVERLAP, cuts = together;
        double swap = tonalSwapSeconds(beat);
        // swap can be at overlap start if outgoing lead done, blend keeps room around pivot
        double lo = together ? 0.0 : 0.15 * d;
        double hi = d - Math.max(swap, a * 0.15 * d);
        List<Double> times = new ArrayList<>();
        if (!Double.isNaN(only)) {
            times.add(only);
        } else if (cuts) {
            // nothing of incoming before a swap so window starts with it: bar line where outgoing beat ends, final hit, or push into sweep
            if (grid == null || !beatCut || isDownbeat(out, start) || Math.abs(start - stop) < 1e-6
                    || out.pushAt(start, IMPACT_TOLERANCE) && !Double.isNaN(sweepUnderHit(start, d, entry))) {
                times.add(0.0);
            }
        } else if (grid != null) {
            for (double t : grid) if (t - start >= lo && t - start <= hi) times.add(t - start);
        }
        if (times.isEmpty() && cuts) return new Handoff(Double.NaN, Double.NaN, entry, compatibility, a, 0.0, "");
        if (times.isEmpty()) for (double t = lo; t <= hi; t += 0.25) times.add(t);
        if (times.isEmpty()) times.add(clamp(d / 2.0, 0.0, d));

        // [phrase cut, release, lead muted, incoming mid-line, tonal, pivot, incoming bar, entry shift, off phrase, buried]
        double[] terms = new double[11], bestTerms = new double[11];
        boolean atStop = Math.abs(start - stop) < 1e-6;
        double inBeat = in.barSeconds(entry, entry + 20.0) / 4.0;
        boolean inGrid = in.downbeats.length >= 2;
        double bestScore = Double.NEGATIVE_INFINITY, bestAt = Double.NaN, bestEntry = entry;
        for (double tau : times) {
            double e = beatCut && !under ? onTheOne(entry, tau) : entry;
            // an entry timed to come in under a sweep lands its arrival on the sweep's downbeat
            if (e != entry && cuts && tau <= IMPACT_TOLERANCE && !Double.isNaN(sweepUnderHit(start, d, entry))
                    && Double.isNaN(sweepUnderHit(start, d, e))) {
                e = entry;
            }
            if (beatCut && cuts) e = audibleAt(e, ratio * tau);
            double score = 0.0;
            if (together) score += leadTerms(start, e, tau, bar, vocalLayer(s), terms);
            // under an incoming that rides in on a sweep the outgoing plays on to the sweep's downbeat: its lead is cut
            // or let go there, not on the push
            double rideEnd = cuts && tau <= IMPACT_TOLERANCE ? sweepUnderHit(start, d, e) : Double.NaN;
            if (!Double.isNaN(rideEnd)) {
                double[] there = new double[4];
                leadTerms(start, e, rideEnd - start, bar, vocalLayer(s), there);
                score += there[0] + there[1] - terms[0] - terms[1];
                terms[0] = there[0];
                terms[1] = there[1];
            }
            terms[4] = -W_TONAL * (1.0 - a) * (Math.min(1.0, mi.tonalSeconds(e, e + ratio * tau) / 4.0)
                    + Math.min(1.0, mo.tonalSeconds(start + tau + swap, start + d) / 8.0));
            terms[5] = -W_PIVOT * a * Math.abs(tau / d - 0.5) * 2.0;
            terms[6] = 0.0;
            if (inGrid && tau > 0.05) {
                double u = e + ratio * tau, db = in.nearestDownbeat(u);
                if (!Double.isNaN(db)) {
                    terms[6] = -W_INCOMING_BAR * (1.0 - a) * Math.min(1.0, Math.abs(u - db) / inBeat);
                }
            }
            // later entry skips what incoming played first
            terms[7] = e > entry ? -W_ENTRY_SHIFT * Math.min(1.0, loudSeconds(in, entry, e, 0.05) / inBeat) : 0.0;
            // the outgoing leaves at the handoff, any kind: on a phrase line (4 bars on from the last section start)
            // where bars are counted, unless the off-line one is much better
            boolean ride = cuts && tau <= IMPACT_TOLERANCE && !Double.isNaN(sweepUnderHit(start, d, e));
            // the final hit inside a window is its own point too
            boolean onStop = Math.abs(start + tau - stop) < 0.05;
            terms[8] = grid != null && !atStop && !onStop && !ride && offPhrase(start + tau, bar) ? -W_OFF_PHRASE : 0.0;
            // what the outgoing still plays in the window after it has left counts as cut, like music after the window
            terms[9] = barExit && !together
                    ? -W_CUT * loudSeconds(out, start + tau + bar, Math.min(start + d, endA), 0.05) / 10.0 : 0.0;
            terms[10] = voiceOver && together && vocalLayer(s) && compatibility < CLASHING_HARMONY
                    ? -W_VOICE_OVER * voiceOver(start + tau, endA, e + ratio * tau, bar) : 0.0;
            score += terms[4] + terms[5] + terms[6] + terms[7] + terms[8] + terms[9] + terms[10];
            if (score > bestScore) {
                bestScore = score;
                bestAt = tau;
                bestEntry = e;
                System.arraycopy(terms, 0, bestTerms, 0, terms.length);
            }
        }
        double leadAt = bestAt;
        if (!together) {
            double bestLead = Double.NEGATIVE_INFINITY;
            double[] lead = new double[4];
            // rising under the ending: the outgoing sings its ending out, the leads pass only once it has (on the stop
            // at the latest), never the incoming's lead over a line the ending still sings
            boolean rise = !match && !under && bestAt > 0.0 && Math.abs(start + bestAt - stop) < 0.05;
            double last = rise ? bestAt : d - 0.3;
            for (double lambda = 0.0; lambda <= last; lambda = lambda < last && lambda + 0.25 > last && rise ? last : lambda + 0.25) {
                // (a held ending is the song's voice or chord to the stop, whatever the lead curve makes of it)
                if (rise && lambda < last && (held || mo.max(start + lambda, start + last) > LEAD_PRESENT)) continue;
                // A blend has no cut for the vocal layer to carry a line over
                double score = leadTerms(start, bestEntry, lambda, bar, false, terms);
                double muted = -W_LEAD_MUTE * mo.seconds(start + lambda, start + d) / 3.0;
                terms[2] += muted;
                score += muted;
                if (score > bestLead) {
                    bestLead = score;
                    leadAt = lambda;
                    System.arraycopy(terms, 0, lead, 0, 4);
                }
            }
            if (under) {
                double waits = W_LEAD_MUTE * mi.seconds(bestEntry, bestEntry + ratio * Math.min(leadAt, bestAt)) / 3.0;
                lead[2] += waits;
                bestLead += waits;
            }
            System.arraycopy(lead, 0, bestTerms, 0, 4);
            bestScore += bestLead;
        }
        double harmony = -W_HARMONY * (1.0 - compatibility);
        StringBuilder why = new StringBuilder();
        String[] names = {"phrase cut", "release", "lead muted", "incoming mid-line", "tonal", "pivot", "incoming bar",
                "entry shift", "off phrase", "buried", "voice over"};
        for (int i = 0; i < names.length; i++) append(why, names[i], bestTerms[i]);
        append(why, "harmony", harmony);
        return new Handoff(bestAt, leadAt, bestEntry, compatibility, a, bestScore + harmony,
                why.length() > 0 ? ", " + why : "");
    }

    // entry moved up to ~half bar so nearest incoming downbeat lands on `at`. entry's first beat counts as downbeat
    private double onTheOne(double entry, double at) {
        double u = entry + at, bar = in.barSeconds(u - 10.0, u + 10.0);
        double best = Double.NaN;
        for (double db : gridB ? in.downbeats : new double[0]) {
            if (db >= at && (Double.isNaN(best) || Math.abs(db - u) < Math.abs(best - u))) best = db;
        }
        double first = firstBeat(entry);
        if (!Double.isNaN(first) && first >= at && (Double.isNaN(best) || Math.abs(first - u) < Math.abs(best - u))) {
            best = first;
        }
        if (Double.isNaN(best) || Math.abs(best - u) > 0.6 * bar) return entry;
        return best - at;
    }

    // a cut lands on music: an entry that puts the incoming's still silent lead-in on the cut
    private double audibleAt(double entry, double at) {
        double u = entry + at, beat = in.barSeconds(u - 10.0, u + 10.0) / 4.0;
        double floor = in.bodyLoudnessDb - NATURAL_TAIL_FLOOR_DB, step = 1.0 / TrackAnalysis.CURVE_RATE;
        if (u > in.leadingSilenceEnd + 4.0 * beat) return entry;
        double loud = in.bodyLoudnessDb - STOP_LOUD_DB, faint = 0.5 * (floor + loud);
        for (double t = u; t < u + 4.0 * beat; t += 0.01) {
            if (in.loudnessAt(t) < floor) continue;
            // a faint lead-in (nearer silence than the hit it runs into) is no music next to the song that just
            // stopped: the hit is the first sound
            double hit = t;
            while (hit < u + 4.0 * beat && in.loudnessAt(hit) < faint) hit += 0.01;
            if (hit < u + 4.0 * beat && in.loudnessAt(hit) >= loud) {
                if (hit < u + 0.5 * beat) return entry;
                double cell = Math.floor(hit * TrackAnalysis.CURVE_RATE + 1e-6) / TrackAnalysis.CURVE_RATE;
                double at0 = Math.max(u, cell);
                for (double i : in.impacts) if (i >= cell && i <= cell + 2.0 * step) at0 = Math.max(u, i - HIT_PRE_ROLL);
                return entry + (at0 - u);
            }
            if (t < u + 0.5 * beat) return entry;
            double on = Math.max(u, t - step);
            for (double b : in.beats) {
                if (b >= t - step && b <= t + step) {
                    on = Math.max(u, b);
                    break;
                }
            }
            for (double imp : in.impacts) if (imp >= t - step && imp <= t + step) on = Math.max(u, imp - HIT_PRE_ROLL);
            return entry + (on - u);
        }
        return entry;
    }

    private static double pastFaint(TransitionPlan p, TrackAnalysis out, TrackAnalysis in) {
        if (p.beatMatched || !(p.handoffAt <= IMPACT_TOLERANCE) || p.tonalOverlap >= SEPARATE_LEAD_OVERLAP) return Double.NaN;
        double t = p.outStart + p.handoffAt, u = p.inStart + p.tempoRatio * p.handoffAt, step = 1.0 / TrackAnalysis.CURVE_RATE;
        if (out.loudnessBetween(t - 0.6, t - 0.1) < out.bodyLoudnessDb - STOP_LOUD_DB) return Double.NaN;
        double hit = u, limit = Math.min(in.analyzedSeconds, u + FAINT_MAX_SECONDS), hole = 0.0, longest = 0.0;
        while (hit < limit && in.loudnessAt(hit) < in.bodyLoudnessDb - STOP_LOUD_DB) {
            double x = t + (hit - u) / p.tempoRatio;
            double level = power(in.loudnessAt(hit) - in.bodyLoudnessDb, p.incoming, hit)
                    + (x < out.musicalEnd() ? power(out.loudnessAt(x) - out.bodyLoudnessDb, p.outgoing, x) : 0.0);
            hole = level < Math.pow(10.0, -FAINT_DB / 10.0) ? hole + 0.01 : 0.0;
            longest = Math.max(longest, hole);
            hit += 0.01;
        }
        if (hit >= limit || longest < FAINT_MIN_SECONDS) return Double.NaN;
        double on = Math.max(u, Math.floor(hit * TrackAnalysis.CURVE_RATE + 1e-6) / TrackAnalysis.CURVE_RATE);
        for (double b : in.beats) if (Math.abs(b - on - 0.5 * step) <= 1.5 * step) on = Math.max(u, b);
        for (double i : in.impacts) if (Math.abs(i - on) <= 2.0 * step) on = Math.max(u, i - HIT_PRE_ROLL);
        return p.inStart + (on - u);
    }

    // what a deck lets through of a level (dB) at song time t, as power
    private static double power(double db, DeckAutomation a, double t) {
        double band = Math.max(a.low.valueAt(t), Math.max(a.mid.valueAt(t), a.high.valueAt(t)));
        double held = a.vocals == null ? a.sustain.valueAt(t) : Math.max(a.sustain.valueAt(t), a.vocals.valueAt(t));
        double gain = a.master.valueAt(t) * band * Math.max(a.transients.valueAt(t), held);
        return Math.pow(10.0, db / 10.0) * gain * gain;
    }

    // first beat of entry if music starts right there, else NaN (hit-opening songs, tracker locks a beat late)
    private double firstBeat(double entry) {
        double beat = in.barSeconds(entry - 10.0, entry + 10.0) / 4.0;
        double first = Double.NaN;
        for (double b : in.beats) {
            if (b < entry - 0.05) continue;
            if (b - entry < beat) first = b;
            break;
        }
        if (entry <= in.leadingSilenceEnd + 0.05) {
            double floor = in.bodyLoudnessDb - STOP_LOUD_DB;
            for (double t = entry; t < entry + beat && (Double.isNaN(first) || t < first - 0.05); t += 0.01) {
                if (in.loudnessAt(t) < floor) continue;
                // curve coarse: a crossing within two steps of a detected hit is that hit rising (a soft swell into it
                // crosses early), so start on it
                double step = 1.0 / TrackAnalysis.CURVE_RATE;
                for (double hit : in.impacts) {
                    if (hit >= t - step && hit <= t + 2.0 * step) return Math.max(entry, hit - HIT_PRE_ROLL);
                }
                return Math.max(entry, t - step);
            }
        }
        return first;
    }

    // first downbeat incoming plays from entry, see onTheOne
    private double firstOne(double entry) {
        double first = firstBeat(entry);
        return Double.isNaN(first) ? in.firstDownbeatAtOrAfter(entry) : first;
    }

    private double leadTerms(double start, double entry, double at, double bar, boolean layer, double[] terms) {
        double t = start + at, u = entry + ratio * at;
        double before = mo.max(t - 0.4, t), after = mo.max(t, t + 0.6);
        double[] carried = layer ? carriedLine(t, u, bar) : null;
        terms[0] = finalHit(t, bar) || carried != null ? 0.0
                : -W_PHRASE_CUT * Math.max(Math.min(before, after), 0.5 * after);
        terms[1] = W_RELEASE * mo.max(t - 2.5, t - 0.3) * (1.0 - after);
        // incoming lead held back for the line is muted too
        double muted = carried != null && carried[3] > 0.0 ? u + ratio * (carried[2] - t) : u;
        terms[2] = -W_LEAD_MUTE * mi.seconds(entry, muted) / 3.0;
        // only what incoming plays counts, from its entry
        terms[3] = -W_INCOMING_LINE * Math.min(mi.max(Math.max(entry, u - 0.4), u), mi.max(u, u + 0.6));
        return terms[0] + terms[1] + terms[2] + terms[3];
    }

    private double[] layerEnd(double from, double end, double u, double bar, boolean hold) {
        double line = lineEnd(from, end), until = line;
        for (double t = from; t < line; t += 0.05) {
            double inT = u + ratio * (t - from);
            if (mi.max(inT, inT + 0.05) > LEAD_PRESENT) {
                until = t;
                break;
            }
        }
        double inFrom = until, held = 0.0;
        // closing words, or under a bar of the line left: incoming lead waits rather than cut the line
        boolean closing = line - from <= LAST_LINE_BARS * bar && mo.max(line, out.musicalEnd()) <= LEAD_PRESENT;
        if (hold && until < line && (closing || line - until <= bar)) {
            // comes in at its next gap within a bar, else fades in at the line end: a voice fading in reads as a mix, one cut off as a mistake
            inFrom = line;
            for (double t = line; t <= line + bar; t += 0.05) {
                double inT = u + ratio * (t - from);
                if (mi.max(inT - 0.2, inT) <= LEAD_PRESENT) {
                    inFrom = t;
                    break;
                }
            }
            until = line;
            held = 1.0;
        }
        return new double[]{until, line, inFrom, held};
    }

    private double lineEnd(double from, double end) {
        double sung = Double.NaN;
        for (double t = from; t < end; t += 0.05) {
            if (mo.max(t, t + 0.05) > LEAD_PRESENT) sung = t + 0.05;
            else if (t - (Double.isNaN(sung) ? from : sung) > LAYER_GAP_SECONDS) break;
        }
        return Double.isNaN(sung) ? from : Math.min(sung, end);
    }

    private double outroHeard(double bar) {
        double o = out.outroStart, end = out.musicalEnd();
        if (Double.isNaN(o) || mo.max(o, o + 0.25) <= LEAD_PRESENT) return o;
        double line = lineEnd(o, end);
        if (line - o > LAST_LINE_BARS * bar || mo.max(line, end) > LEAD_PRESENT) return o;
        double closing = o;
        for (double db : out.downbeats) if (db > o + 0.05 && db < line - 0.05) closing = db;
        return closing;
    }

    // where the outro starts once its closing lines are sung out: a song still singing at outro start ends with them
    private double outroSung(double bar) {
        double o = out.outroStart, end = out.musicalEnd();
        if (Double.isNaN(o) || mo.max(o, o + 0.5) <= LEAD_PRESENT) return o;
        double last = o;
        for (double t = o; t < end; t += 0.05) if (mo.max(t, t + 0.05) > LEAD_PRESENT) last = t + 0.05;
        return last - o > MAX_CLOSING_BARS * bar ? o : last;
    }

    private double[] carriedLine(double t, double u, double bar) {
        double[] e = layerEnd(t, Math.min(out.musicalEnd(), t + bar + LAYER_GAP_SECONDS + 0.05), u, bar, true);
        // stopped by the incoming lead before its line ends = still cut mid-line
        return e[0] > t + 0.05 && e[0] <= t + bar && e[0] >= e[1] - 0.05 ? e : null;
    }

    private boolean singsOver(TransitionPlan.Candidate c) {
        if (!vocalLayer(s) || Double.isNaN(c.handoff)
                || compatibility(c.outStart, c.duration, c.inStart) >= CLASHING_HARMONY) return false;
        double t = c.outStart + c.handoff;
        return voiceOver(t, endA, c.inStart + ratio * c.handoff, out.barSeconds(t - 30.0, t)) > 0.0;
    }

    // seconds the vocal layer has the outgoing voice sing on from t over notes of the incoming (at u)
    private double voiceOver(double t, double end, double u, double bar) {
        double until = layerEnd(t, end, u, bar, true)[0], over = 0.0;
        for (double x = t; x < until && over < MAX_VOICE_OVER_SECONDS; x += 0.05) {
            if (mo.max(x, x + 0.05) > LEAD_PRESENT && in.tonalPresenceAt(u + ratio * (x - t)) > INTRO_TONAL) over += 0.05;
        }
        return over;
    }

    // where the outgoing music playing at t ends when carried over the incoming's opening beat
    private double melodyCarry(double t, double u, double bar) {
        if (finalHit(t, bar) || !playing(t - 0.1)) return Double.NaN;
        double until = Double.NaN;
        for (double x = t; x < Math.min(endA, t + LAST_LINE_BARS * bar); x += 0.05) {
            double inX = u + ratio * (x - t);
            if (!playing(x) || in.leadAt(inX) > LEAD_PRESENT || in.tonalPresenceAt(inX) > INTRO_TONAL) {
                until = x;
                break;
            }
        }
        if (Double.isNaN(until) || until - t < CARRY_MIN_SECONDS) return Double.NaN;
        return in.driveBetween(u, u + ratio * (until - t)) >= BEATLESS_DRIVE * in.bodyDrive ? until : Double.NaN;
    }

    // {plan start, outgoing beat its kick lands on} for an incoming opening on a swell (from u) while the outgoing dies
    // away from t, or null
    private double[] swellArrival(double t, double u, double beat, double bar) {
        if (u > in.leadingSilenceEnd + ratio * beat) return null;
        double m = firstBeat(u);
        if (Double.isNaN(m)) m = u;
        double opening = in.loudnessBetween(m, m + SWELL_OPENING_SECONDS), arrival = Double.NaN;
        double end = Math.min(in.analyzedSeconds, m + ratio * bar);
        for (double x = m + SWELL_OPENING_SECONDS; x + 0.25 <= end; x += 0.05) {
            double level = in.loudnessBetween(x, x + 0.25);
            if (level >= opening + SWELL_DB && level >= in.bodyLoudnessDb - TAIL_DB) {
                arrival = x;
                break;
            }
        }
        if (Double.isNaN(arrival) || opening < in.bodyLoudnessDb - STOP_SILENT_DB) return null;
        double frame = 1.0 / TrackAnalysis.CURVE_RATE, peak = Double.NEGATIVE_INFINITY, kick = arrival;
        for (double x = m; x < end; x += frame) peak = Math.max(peak, in.lowDbAt(x + frame / 2));
        for (double x = m; x < end; x += frame) {
            if (in.lowDbAt(x + frame / 2) >= peak - SWELL_DB) {
                kick = x;
                break;
            }
        }
        double struck = in.lowDbAt(kick + frame / 2), dip = struck;
        for (double x = kick + frame; x < Math.min(end, kick + ratio * beat + frame / 2); x += frame) {
            double low = in.lowDbAt(x + frame / 2);
            if (dip <= struck - HIT_FULL_DB && low >= struck + HIT_FULL_DB) {
                kick = x;
                break;
            }
            dip = Math.min(dip, low);
        }
        // its beat comes in with it: a crescendo already carrying its low end is no swell to hand over on
        if (in.lowDbBetween(m, m + SWELL_OPENING_SECONDS) > in.lowDbBetween(kick, kick + ratio * beat / 2) - TAIL_DB) {
            return null;
        }
        double land = gridA ? nearest(out.beats, t) : Double.NaN;
        if (Double.isNaN(land) || Math.abs(land - t) > beat / 2) land = t;
        double before = out.loudnessBetween(t - beat, t), after = out.loudnessBetween(t, t + beat);
        boolean dying = after <= before - SWELL_FALL_DB && out.loudnessBetween(t + beat, t + 2.0 * beat) < after
                && before >= out.bodyLoudnessDb - STOP_SILENT_DB;
        if (!dying || mo.max(Math.min(t, land), t + beat) > LEAD_PRESENT) return null;
        // the outgoing closes its bar on the downbeat before: an accent louder than the beats before it or a last word,
        // gone by the next beat
        int k = gridA ? nearestIndex(out.beats, land) : -1;
        if (k >= 3 && out.beats[k] == land && isDownbeat(out, out.beats[k - 1])) {
            double close = out.beats[k - 1], half = beat / 2;
            double level = out.loudnessBetween(close, close + half);
            boolean accent = level > Math.max(out.loudnessBetween(out.beats[k - 2], out.beats[k - 2] + half),
                    out.loudnessBetween(out.beats[k - 3], out.beats[k - 3] + half));
            boolean word = mo.max(close, close + half) >= LEAD_PRESENT;
            if ((accent || word) && out.loudnessBetween(land, land + half) <= level - SWELL_FALL_DB) land = close;
        }
        return new double[]{land - (kick - u) / ratio, land};
    }

    private boolean playing(double t) {
        return mo.max(t, t + 0.1) > LEAD_PRESENT || out.tonalPresenceAt(t) > INTRO_TONAL;
    }

    private static boolean vocalLayer(TransitionSettings s) {
        return s.separation == TransitionSettings.Separation.STEMS;
    }

    // t = outgoing's last downbeat?
    private boolean finalHit(double t, double bar) {
        double db = out.nearestDownbeat(t);
        double end = Double.isNaN(out.trailingSilenceStart) ? out.durationSeconds : out.trailingSilenceStart;
        return out.bodyDrive > 0.0 && !Double.isNaN(db) && Math.abs(db - t) < 0.1 && t + 1.25 * bar < end
                && out.driveBetween(t + bar, t + 2.0 * bar) < BEATLESS_DRIVE * out.bodyDrive
                && mo.max(t + 0.5 * bar, t + 2.0 * bar) < LEAD_PRESENT;
    }

    // would a cut at t (incoming from u) stop an uncovered tail dead?
    private boolean uncoveredTail(double t, double u, double beat) {
        double taken = out.loudnessBetween(t, t + beat) - out.bodyLoudnessDb;
        if (taken > -TAIL_DB || taken < -STOP_SILENT_DB) return false;
        if (u + ratio * beat > in.analyzedSeconds) return false;
        double heard = in.loudnessBetween(u, u + ratio * beat) - in.bodyLoudnessDb;
        return heard < -HIT_FULL_DB && heard < taken + MASK_MARGIN_DB;
    }

    private double sweepUnderHit(double start, double d, double inAt) {
        for (int i = 0; i < out.pushes.length; i++) {
            double push = out.pushes[i], lift = out.lifts[i];
            if (push < start - IMPACT_TOLERANCE || lift > start + d) continue;
            if (hitsPush(inAt, inAt + ratio * (push - start), push)) return lift;
            if (Math.abs(push - start) <= IMPACT_TOLERANCE && bridges(inAt, lift - push)) return lift;
        }
        return Double.NaN;
    }

    // incoming from inAt on an outgoing push comes in under the following sweep: under body all the way, arrives at full on the downbeat or plays intro
    private boolean bridges(double inAt, double sweepSeconds) {
        double arrival = inAt + ratio * sweepSeconds;
        if (arrival > in.analyzedSeconds || in.loudnessBetween(inAt, arrival) >= in.bodyLoudnessDb - HIT_FULL_DB) {
            return false;
        }
        return playsIntro(inAt, arrival) || arrivesAt(arrival);
    }

    // incoming from inAt to t plays real opening music (not near-silent pre-roll like video ambience, leaves a hole
    // under a sweep) where the first full part starts when the entry leads up to it with little beat, NaN if it doesn't
    static double dropAfterIntro(TrackAnalysis in, double entry, TransitionSettings s) {
        double min = s.minDurationMs / 1000.0, max = Math.max(min, s.maxDurationMs / 1000.0);
        for (TrackAnalysis.Section section : in.sections) {
            if (section.start < entry + min || section.energy != TrackAnalysis.Energy.HIGH) continue;
            if (section.start > entry + max) break;
            double at = in.nearestDownbeat(section.start);
            if (Double.isNaN(at) || Math.abs(at - section.start) > 0.5) at = section.start;
            if (in.driveBetween(entry, at - 1.0) >= GROOVE_DRIVE * in.bodyDrive) break;
            double bar = in.barSeconds(at, at + 10.0), body = in.lowDbBetween(at + 2.0 * bar, at + 10.0 * bar);
            for (double t = at; t <= at + 2.0 * bar; t += 0.1) {
                if (in.lowDbBetween(t, t + 0.3) < body - DROP_BASS_DB) continue;
                double one = in.nearestDownbeat(t);
                return !Double.isNaN(one) && one > at + 0.5 * bar && Math.abs(one - t) < 0.3 * bar ? one : at;
            }
            return at;
        }
        return bassArrives(in, entry, min, max);
    }

    // where the bass first strikes after an opening without any: its plucks and hats may play over the ending, no bass
    // beats against it
    private static double bassArrives(TrackAnalysis in, double entry, double min, double max) {
        double full = Double.NEGATIVE_INFINITY;
        for (TrackAnalysis.Section section : in.sections) {
            full = Math.max(full, in.lowDbBetween(section.start, Math.min(section.end, in.analyzedSeconds)));
        }
        for (double one : in.downbeats) {
            if (one < entry + min || one > entry + max || one + 1.0 > in.analyzedSeconds) continue;
            if (in.lowDbBetween(one, one + 0.3) < full - DROP_BASS_DB) continue;
            boolean bassless = in.lowDbBetween(one - min, one - 0.1) < full - BASSLESS_DB;
            boolean calm = in.loudnessBetween(entry, one - 0.5) < in.bodyLoudnessDb - CALM_DB;
            return bassless && !calm ? one : Double.NaN;
        }
        return Double.NaN;
    }

    private boolean introUnder(double start, double entry, double stop) {
        if (match || !(start < stop)) return false;
        return Math.abs(dropAt(stop) - start - (dropAfterIntro(in, entry, s) - entry)) < 0.05;
    }

    // how far the intro is let in under the ending, 1 in full: where both are loud, the last seconds before the
    // handover would jump out, louder than the ending and than what comes after
    static double underLevel(TrackAnalysis out, TrackAnalysis in, double start, double entry, double at, double open,
                                     double bar, Envelope inMid, Envelope inHigh, double headroomDb) {
        double level = 1.0, around = Math.max(out.loudnessBetween(start + at - open, start + at),
                in.loudnessBetween(entry + at, entry + at + 2.0 * bar));
        for (double t = at - open; t <= at - UNDER_STEP; t += 0.5 * UNDER_STEP) {
            double ending = out.loudnessBetween(start + t, start + t + UNDER_STEP);
            double mid = inMid.valueAt(t + 0.5 * UNDER_STEP), high = inHigh.valueAt(t + 0.5 * UNDER_STEP);
            double intro = 0.5 * (mid * mid + high * high)
                    * Math.pow(10.0, in.loudnessBetween(entry + t, entry + t + UNDER_STEP) / 10.0);
            double room = Math.pow(10.0, (Math.max(ending, around) + Math.max(0.0, headroomDb)) / 10.0) - Math.pow(10.0, ending / 10.0);
            if (intro > room) level = Math.min(level, Math.sqrt(room / intro));
        }
        return level;
    }

    // where that drop lands: the bar line the outgoing's last hit leads into, else the hit itself
    private double dropAt(double stop) {
        double one = out.nearestDownbeat(stop), beat = out.barSeconds(stop - 20.0, stop) / 4.0;
        if (!Double.isNaN(one) && one < stop) one += 4.0 * beat;
        return !Double.isNaN(one) && one - stop < 1.1 * beat ? one : stop;
    }

    // 0 where the pairs of bars of both agree at these moments or either has none, up to 1 where they are a bar apart
    static double barPairsOff(TrackAnalysis out, double outAt, TrackAnalysis in, double inAt) {
        double a = barPair(out, outAt), b = barPair(in, inAt);
        return a * b < 0.0 ? Math.sqrt(-a * b) : 0.0;
    }

    // music that changes its chords every second bar: how surely the bar at t starts such a pair (+) or is its second
    // (-), 0 if it changes as much on either
    static double barPair(TrackAnalysis track, double t) {
        double[] ones = track.downbeats;
        int at = 0;
        for (int i = 1; i < ones.length; i++) if (Math.abs(ones[i] - t) < Math.abs(ones[at] - t)) at = i;
        double[] sum = new double[2], square = new double[2];
        int[] n = new int[2];
        for (int i = Math.max(1, at - BAR_PAIR_REACH); i < Math.min(ones.length - 1, at + BAR_PAIR_REACH + 1); i++) {
            double half = 0.5 * (ones[i + 1] - ones[i]);
            double[] a = track.chromaBetween(ones[i] - half, ones[i]), b = track.chromaBetween(ones[i], ones[i] + half);
            double aa = 0.0, bb = 0.0, ab = 0.0;
            for (int c = 0; c < 12; c++) {
                aa += a[c] * a[c];
                bb += b[c] * b[c];
                ab += a[c] * b[c];
            }
            if (aa <= 0.0 || bb <= 0.0) continue;
            double change = Math.sqrt(Math.max(0.0, 1.0 - ab / Math.sqrt(aa * bb)));
            int side = Math.abs(i - at) % 2;
            sum[side] += change;
            square[side] += change * change;
            n[side]++;
        }
        if (n[0] < 6 || n[1] < 6) return 0.0;
        double m0 = sum[0] / n[0], m1 = sum[1] / n[1];
        double error = Math.sqrt((square[0] / n[0] - m0 * m0) / n[0] + (square[1] / n[1] - m1 * m1) / n[1]);
        double sure = error <= 0.0 ? 0.0 : (m0 - m1) / error;
        return Math.signum(sure) * clamp((Math.abs(sure) - 2.0) / 2.0, 0.0, 1.0);
    }

    private boolean playsIntro(double inAt, double t) {
        return inAt <= in.leadingSilenceEnd + IMPACT_TOLERANCE
                && in.loudnessBetween(inAt, t) >= in.bodyLoudnessDb - STOP_SILENT_DB;
    }

    // incoming from inAt answers outgoing push with a hit at t: impact, or opening downbeat at full if push is on outgoing one. off-beat push would put the one there
    private boolean hitsPush(double inAt, double t, double push) {
        return in.impactAt(t, IMPACT_TOLERANCE) || onTheOne(out, push) && opensOnBeat(inAt, t);
    }

    private static boolean onTheOne(TrackAnalysis a, double t) {
        double db = a.nearestDownbeat(t);
        return !Double.isNaN(db) && Math.abs(db - t) <= IMPACT_TOLERANCE;
    }

    private boolean opensOnBeat(double inAt, double t) {
        double one = in.nearestDownbeat(t);
        return !Double.isNaN(one) && one - inAt <= IMPACT_TOLERANCE && arrivesAt(t);
    }

    private boolean arrivesAt(double t) {
        double one = in.nearestDownbeat(t);
        if (Double.isNaN(one) || Math.abs(one - t) > IMPACT_TOLERANCE || in.bodyDrive <= 0.0) return false;
        double bar = in.barSeconds(one, one + 8.0);
        return one + bar <= in.analyzedSeconds && in.loudnessBetween(one, one + bar) >= in.bodyLoudnessDb - HIT_FULL_DB
                && in.driveBetween(one, one + bar) >= GROOVE_DRIVE * in.bodyDrive;
    }

    private double stopOf() {
        double stop = firstStop();
        if (Double.isNaN(stop) || !gridA) return stop;
        // a voice or chord held on at its level after the beat stops is still the song: the handover waits bar by bar
        // until what is left only decays (a ring-out has fallen within its bar, a held note hasn't)
        double bar = out.barSeconds(endA - 30.0, endA), beat = bar / 4.0, floor = out.bodyLoudnessDb - STOP_SILENT_DB;
        while (stop + bar <= endA + 0.1) {
            double first = out.loudnessBetween(stop + STOP_HELD_SKIP_BEATS * beat, stop + beat);
            double last = out.loudnessBetween(stop + bar - beat, stop + bar);
            if (first < floor || last < floor || last < first - STOP_HELD_DB) break;
            stop += bar;
        }
        return stop;
    }

    private boolean heldEnding() {
        return stopOf() > firstStop() + 0.1;
    }

    private double firstStop() {
        double last = Double.NaN;
        for (double t = endA; t > Math.max(0.0, endA - STOP_SEARCH_SECONDS); t -= 0.05) {
            if (out.loudnessAt(t) >= out.bodyLoudnessDb - STOP_LOUD_DB) {
                last = t;
                break;
            }
        }
        if (Double.isNaN(last)) return Double.NaN;
        double silent = Double.NaN;
        for (double t = last; t <= last + STOP_FALL_SECONDS; t += 0.05) {
            if (t >= out.durationSeconds || out.loudnessAt(t) < out.bodyLoudnessDb - STOP_SILENT_DB) {
                silent = t;
                break;
            }
        }
        if (Double.isNaN(silent)) return Double.NaN;
        if (!gridA || out.beats.length < 2) return last;
        double beat = out.barSeconds(endA - 30.0, endA) / 4.0, b = Double.NaN;
        for (double x : out.beats) if (x < silent - 0.1) b = x;
        if (Double.isNaN(b)) return last;
        while (b + beat < silent - 0.1) b += beat;
        // beat on a loudness step edge may sit just after hit's step (other uploads shift steps), half step before counts
        double floor = out.bodyLoudnessDb - STOP_LOUD_DB, edge = 0.5 / TrackAnalysis.CURVE_RATE;
        for (double x = b; x > last - 4.0 * beat; x -= beat) {
            double here = Math.max(out.loudnessAt(x - edge), out.loudnessAt(x));
            if (here < floor) continue;
            if (here < Math.max(out.loudnessAt(x - beat - edge), out.loudnessAt(x - beat)) - STOP_RING_DB) continue;
            // the bar's last beat, music still at its level most of a beat on and gone across the bar line: the song
            // plays its bar out and stops on the line (a hit has fallen by then, a held chord doesn't break off)
            double held = out.loudnessAt(x + STOP_SUSTAIN_BEATS * beat), line = out.nearestDownbeat(x + beat);
            if (!Double.isNaN(line) && Math.abs(line - (x + beat)) < 0.1 && held >= here - STOP_RING_DB
                    && out.loudnessAt(x + (2.0 - STOP_SUSTAIN_BEATS) * beat) < held - STOP_RING_DB) {
                return line;
            }
            return x;
        }
        return b;
    }

    // would a covered cut be taken by the outgoing melody carrying over the incoming beat, or a sweep riding under its hit?
    private boolean carriesOrRides(double start, double d, double handoff, double inStart, double bar) {
        if (handoff <= IMPACT_TOLERANCE && !Double.isNaN(sweepUnderHit(start, d, inStart))) return true;
        return !match && beatCut && !Double.isNaN(melodyCarry(start + handoff, inStart + ratio * handoff, bar));
    }

    // secs from t until the outgoing has decayed under the floor (or its music ends), NaN if anything rises on the way
    // or it runs past the max: then it's music still, not a tail
    private double decayTail(double t) {
        double step = 0.25, floor = out.bodyLoudnessDb - NATURAL_TAIL_FLOOR_DB;
        double first = out.loudnessAt(t), prev = first, low = first, peak = first, top = Double.NaN;
        for (double x = t + step; x <= t + NATURAL_TAIL_MAX_SECONDS + 1e-9; x += step) {
            if (x >= endA) return first - low >= NATURAL_TAIL_FALL_DB ? endA - t : Double.NaN;
            double l = out.loudnessAt(x);
            boolean rises = l > prev + NATURAL_TAIL_RISE_DB || l > low + NATURAL_TAIL_RISE_DB;
            if (rises) {
                if (l > peak - NATURAL_TAIL_RISE_DB) return Double.NaN;
                top = Double.isNaN(top) ? l : Math.max(top, l);
            } else if (!Double.isNaN(top) && l < prev) {
                peak = top;
                top = Double.NaN;
            }
            if (l < floor) return x - t;
            prev = l;
            low = Math.min(low, l);
        }
        return Double.NaN;
    }

    // loudness weighted secs, 0 at 18 dB under body to 1 at body
    private static double loudSeconds(TrackAnalysis a, double from, double to, double step) {
        double sum = 0.0, floor = a.bodyLoudnessDb - 18.0;
        for (double t = from; t < to; t += step) sum += clamp((a.loudnessAt(t) - floor) / 18.0, 0.0, 1.0) * step;
        return sum;
    }

    // of the outgoing skipped after the overlap / 10 (quiet tail cheap, 10 s chorus = 1)
    private double cutCost(double from) {
        return loudSeconds(out, from, endA, 0.1) / 10.0;
    }

    // endregion

    // region Lanes

    // lanes in wall time relative to start. outgoing vocals alone, null = sustain/lead decide
    private static final class Lanes {
        DeckAutomation.Builder out = DeckAutomation.builder(), in = DeckAutomation.builder();
    }

    private static void openIncoming(Lanes l) {
        l.in = DeckAutomation.builder();
    }

    // high-pass closing from `from` to FILTER_AT_CUT at `to`, even in pitch, then fully over `close` s
    private static Envelope filterSweep(double from, double to, double hold, double close) {
        if (to <= from) from = to - 1e-3;
        return Envelope.startingAt(from, 1.0).to(to, FILTER_AT_CUT, Shape.LINEAR).hold(to + hold)
                .to(to + hold + close, 0.0, Shape.SINE).build();
    }

    private static Envelope fade(double from, double to, double start, double end, Shape shape) {
        if (end <= start) end = start + 1e-3;
        return Envelope.startingAt(start, from).to(end, to, shape).build();
    }

    // silent just before a cut at `at`
    private static Envelope goneBy(double at) {
        return fade(1.0, 0.0, at - DRUM_CUT_LEAD - DRUM_CUT_SECONDS, at - DRUM_CUT_LEAD, Shape.LINEAR);
    }

    private static Envelope fullBy(double before, double at) {
        return fade(before, 1.0, at - DRUM_CUT_LEAD - DRUM_CUT_SECONDS, at - DRUM_CUT_LEAD, Shape.LINEAR);
    }

    private static Envelope fadeOut(double d, double u0, double u1) {
        return fade(1.0, 0.0, u0 * d, u1 * d, Shape.ONE_MINUS_COS);
    }

    private static Envelope fadeIn(double d, double u0, double u1) {
        return fade(0.0, 1.0, u0 * d, u1 * d, Shape.SINE);
    }

    private static Lanes blendLanes(double d, double stagger) {
        Lanes l = new Lanes();
        l.in.high = fadeIn(d, 0.0, 0.55);
        l.in.mid = fadeIn(d, 0.1, 0.65);
        l.in.low = fadeIn(d, 0.4, 0.7);
        l.out.low = fadeOut(d, 0.4, 0.7);
        l.out.mid = fadeOut(d, 0.35, 1.0);
        l.out.high = fadeOut(d, 0.45, 1.0);
        drumLanes(l, stagger, 0.15 * d, 0.5 * d, 0.55 * d, 0.95 * d);
        return l;
    }

    // ramps of a bar around the swap, not the whole window: the incoming opens over the bar before (highs first), the
    // outgoing leaves over the bar after
    private boolean longBuild(double start, double inAt, Handoff h, double bar) {
        if (h == null || h.at <= 0.0 || h.compatibility < LONG_BUILD_HARMONY) return false;
        if (mo.tonalSeconds(start, start + h.at) < LONG_BUILD_MELODY * h.at) return false;
        // incoming lead heard over the outgoing's music before the swap (leads pass early)
        double early = h.leadAt < h.at - bar ? mi.seconds(inAt + ratio * h.leadAt, inAt + ratio * h.at) : 0.0;
        return early < 0.5 * bar;
    }

    // `wide`: ramps across the whole window (longBuild), else over a bar each side of the swap
    private static Lanes bassSwapLanes(double d, double swapAt, double swapSeconds, double stagger, double bar, boolean wide) {
        Lanes l = new Lanes();
        double half = Math.max(0.01, swapSeconds / 2.0);
        double open = Math.max(0.0, swapAt - Math.min(swapAt, bar)), close = wide ? d : Math.min(d, swapAt + bar);
        l.in.low = fade(0.0, 1.0, swapAt - half, swapAt + half, Shape.SINE);
        l.out.low = fade(1.0, 0.0, swapAt - half, swapAt + half, Shape.ONE_MINUS_COS);
        l.in.high = fade(0.0, 1.0, wide ? 0.0 : open, swapAt, Shape.SINE);
        l.in.mid = wide ? fade(0.0, 1.0, 0.15 * d, Math.min(d, swapAt + 0.15 * d), Shape.SINE)
                : fade(0.0, 1.0, open + 0.25 * (swapAt - open), swapAt, Shape.SINE);
        l.out.mid = fade(1.0, 0.0, swapAt, close, Shape.ONE_MINUS_COS);
        l.out.high = fade(1.0, 0.0, wide ? Math.max(0.0, swapAt - 0.1 * d) : swapAt, close, Shape.ONE_MINUS_COS);
        if (wide) drumLanes(l, stagger, 0.15 * d, 0.5 * d, 0.55 * d, 0.95 * d);
        else drumLanes(l, stagger, open, swapAt, swapAt, close);
        return l;
    }

    // move blend middle to pivot, stretch halves onto [0,pivot] and [pivot,d]
    private static Lanes pivoted(Lanes l, double d, double pivot) {
        java.util.function.DoubleUnaryOperator map = t -> t <= d / 2.0 ? pivot * (t / (d / 2.0))
                : pivot + (d - pivot) * ((t - d / 2.0) / (d / 2.0));
        l.out.map(e -> e.timeMapped(map));
        l.in.map(e -> e.timeMapped(map));
        return l;
    }

    private static void handoffLanes(Lanes l, double d, double at, double leadAt, double overlap, boolean blend,
                                     double tonalSwap,
                                     double leadSwap, boolean outLead, boolean inLead, boolean outBeatless,
                                     boolean inBeatless, boolean clear, double release, boolean naturalTail) {
        double closed = clamp(overlap, 0.0, 1.0);
        if (closed < 1.0) {
            double inFrom = at - 0.25 * tonalSwap, inTo = at + 0.75 * tonalSwap;
            // cleared outgoing / far-under tail hardly clashes with incoming at full: incoming chords come with downbeat so no gap
            l.in.sustain = clear || !Double.isNaN(release)
                    ? Envelope.startingAt(at, closed).to(at + DRUM_CUT_SECONDS, 1.0, Shape.LINEAR).build()
                    : Envelope.startingAt(Math.max(0.0, Math.min(inFrom, d)), closed)
                    .to(Math.max(0.0, inTo), 1.0, Shape.SINE).build();
            l.out.sustain = clear
                    ? Envelope.startingAt(at - 0.5 * leadSwap, 1.0).to(at, closed, Shape.ONE_MINUS_COS).build()
                    : naturalTail
                    // the tail fades on its own: held, closed only as it dies
                    ? Envelope.startingAt(at + Math.max(0.0, release - NATURAL_TAIL_CLOSE), 1.0)
                    .to(at + release, closed, Shape.ONE_MINUS_COS).build()
                    : !Double.isNaN(release)
                    ? Envelope.startingAt(at, 1.0).to(at + release, closed, Shape.INVERSE_SQUARE).build()
                    : Envelope.startingAt(at, 1.0).to(at + tonalSwap, closed, Shape.ONE_MINUS_COS).build();
            if (outBeatless) l.out.transients = multiplied(l.out.transients, l.out.sustain);
            if (inBeatless) l.in.transients = multiplied(l.in.transients, l.in.sustain);
            double open = at + 0.5 * tonalSwap;
            l.in.mid = completedBy(l.in.mid, open, closed);
            l.in.high = completedBy(l.in.high, open, closed);
            if (blend) {
                double half = 0.5 * tonalSwap;
                l.in.low = squeezed(l.in.low, at, half, closed);
                l.out.low = squeezed(l.out.low, at, half, closed);
            }
        }
        if (outLead && Double.isNaN(release)) {
            double end = clear ? Math.min(leadAt, at) : leadAt + leadSwap;
            l.out.lead = Envelope.startingAt(end - (clear ? 0.5 : 1.0) * leadSwap, 1.0).to(end, 0.0, Shape.ONE_MINUS_COS).build();
        }
        if (inLead) l.in.lead = Envelope.startingAt(leadAt, 0.0).to(leadAt + leadSwap, 1.0, Shape.SINE).build();
    }

    private static Envelope multiplied(Envelope a, Envelope b) {
        java.util.TreeSet<Double> times = new java.util.TreeSet<>();
        for (Envelope e : new Envelope[]{a, b}) {
            for (int i = 0; i < e.pointCount(); i++) {
                times.add(e.timeAt(i));
                if (i + 1 < e.pointCount() && e.valueAtPoint(i) != e.valueAtPoint(i + 1)) {
                    for (double t = e.timeAt(i) + 0.02; t < e.timeAt(i + 1); t += 0.02) times.add(t);
                }
            }
        }
        Envelope.Builder out = null;
        for (double t : times) {
            double v = a.valueAt(t) * b.valueAt(t);
            out = out == null ? Envelope.startingAt(t, v) : out.to(t, v, Shape.LINEAR);
        }
        return out.build();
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

    private static void drumLanes(Lanes l, double stagger, double outFrom, double outTo, double inFrom, double inTo) {
        stagger = clamp(stagger, 0.0, 1.0);
        l.out.transients = stagger <= 0.0 ? Envelope.UNITY : fade(1.0, 1.0 - stagger, outFrom, outTo, Shape.SMOOTHSTEP);
        l.in.transients = stagger <= 0.0 ? Envelope.UNITY : fade(1.0 - stagger, 1.0, inFrom, inTo, Shape.SMOOTHSTEP);
    }

    // swap drums on downbeat `at`: outgoing gone just before (no kick there), incoming full from it
    private static void cutDrums(Lanes l, double at, boolean out, boolean in) {
        if (out) l.out.transients = multiplied(l.out.transients, goneBy(at));
        if (in) {
            l.in.transients = fullBy(0.0, at);
            openBands(l, at);
        }
    }

    private static void openBands(Lanes l, double at) {
        l.in.low = fullFrom(l.in.low, at);
        l.in.mid = fullFrom(l.in.mid, at);
        l.in.high = fullFrom(l.in.high, at);
    }

    // swap everything on `at` like cutDrums. `release` = only outgoing bass goes, mids/highs left to the release
    private static void cutAll(Lanes l, double at, boolean release) {
        Envelope gone = goneBy(at);
        l.out.low = multiplied(l.out.low, gone);
        if (!release) {
            l.out.mid = multiplied(l.out.mid, gone);
            l.out.high = multiplied(l.out.high, gone);
        }
        openBands(l, at);
        l.in.transients = fullFrom(l.in.transients, at);
        l.in.sustain = fullFrom(l.in.sustain, at);
        l.in.lead = fullFrom(l.in.lead, at);
    }

    // layered swap build before cut at `at`: incoming drums rise over first half via mids+highs only (kick low end would double). bass/tonal/lead stay till cut
    private static void layerDrums(Lanes l, double at, double closed) {
        Envelope rise = Envelope.startingAt(0.0, 0.0).to(0.5 * at, 1.0, Shape.SINE).build();
        l.in.transients = rise;
        l.in.mid = rise;
        l.in.high = rise;
        l.in.low = fullBy(0.0, at);
        l.in.sustain = fullBy(clamp(closed, 0.0, 1.0), at);
        l.in.lead = fullBy(0.0, at);
    }

    private static Envelope heldFrom(Envelope lane, double at) {
        Envelope.Builder b = Envelope.startingAt(lane.startTime(), lane.valueAtPoint(0));
        for (int i = 1; i < lane.pointCount() && lane.timeAt(i) < at; i++) {
            b.to(lane.timeAt(i), lane.valueAtPoint(i), lane.shapeAt(i - 1));
        }
        return at > lane.startTime() ? b.to(at, lane.valueAt(at), Shape.LINEAR).build() : b.build();
    }

    private static Envelope fullFrom(Envelope lane, double at) {
        double from = at - DRUM_CUT_LEAD - DRUM_CUT_SECONDS, to = at - DRUM_CUT_LEAD;
        double first = Math.min(lane.startTime(), from);
        Envelope.Builder b = Envelope.startingAt(first, lane.valueAt(first));
        for (int i = 1; i < lane.pointCount() && lane.timeAt(i) < from; i++) {
            if (lane.timeAt(i) > first) b.to(lane.timeAt(i), lane.valueAtPoint(i), lane.shapeAt(i - 1));
        }
        if (from > first) b.to(from, lane.valueAt(from), Shape.LINEAR);
        return b.to(to, 1.0, Shape.LINEAR).build();
    }

    // like cutDrums but incoming drums keep playing before (kick held by bass lane), full on downbeat
    private static void swapDrums(Lanes l, double at) {
        double from = at - DRUM_CUT_LEAD - DRUM_CUT_SECONDS, to = at - DRUM_CUT_LEAD;
        l.out.transients = multiplied(l.out.transients, goneBy(at));
        Envelope in = l.in.transients;
        Envelope.Builder b = Envelope.startingAt(in.startTime(), in.valueAtPoint(0));
        for (int i = 1; i < in.pointCount() && in.timeAt(i) < from; i++) b.to(in.timeAt(i), in.valueAtPoint(i), in.shapeAt(i - 1));
        l.in.transients = b.to(from, in.valueAt(from), Shape.LINEAR).to(to, 1.0, Shape.LINEAR).build();
    }

    private static TransitionPlan build(TransitionPlan.Kind kind, double start, double d, double inStart,
                                        double ratio, boolean match, double swapAt,
                                        double handoffAt, double tonalOverlap, Lanes l,
                                        TransitionSettings s, List<String> notes,
                                        List<TransitionPlan.Candidate> candidates,
                                        double tempoReturnSeconds, double beatSeconds) {
        double dip = Math.pow(10.0, -Math.max(0.0, s.overlapHeadroomDb) / 20.0);
        Envelope outMaster = Envelope.startingAt(0.0, 1.0).to(0.5 * d, dip, Shape.SMOOTHSTEP).hold(d)
                .to(d + 0.01, 0.0, Shape.LINEAR).build();
        Envelope inMaster = Envelope.startingAt(0.0, 1.0).to(0.5 * d, dip, Shape.SMOOTHSTEP)
                .to(d, 1.0, Shape.SMOOTHSTEP).build();

        DeckAutomation outgoing = l.out.master(outMaster).map(e -> e.shifted(start)).build();
        DeckAutomation.Builder in = l.in.master(inMaster).map(e -> e.scaled(ratio).shifted(inStart)).highPass(Envelope.UNITY);
        if (match && Math.abs(ratio - 1.0) > 1e-3) {
            double overlapEnd = inStart + ratio * d;
            in.speed(Envelope.startingAt(inStart, ratio).hold(overlapEnd)
                    .to(overlapEnd + Math.max(beatSeconds, tempoReturnSeconds), 1.0, Shape.SMOOTHSTEP).build());
        }
        return new TransitionPlan(kind, start, d, inStart, ratio, match, swapAt, handoffAt, tonalOverlap,
                outgoing, in.build(), notes, candidates);
    }

    // endregion

    private static double append(StringBuilder sb, String name, double value) {
        if (Math.abs(value) < 0.005) return value;
        if (sb.length() > 0) sb.append(", ");
        sb.append(name).append(String.format(Locale.US, " %+.2f", value));
        return value;
    }

    // is there one closer than `within`
    private static boolean holds(List<Double> times, double t, double within) {
        for (double x : times) if (Math.abs(x - t) < within) return true;
        return false;
    }

    private static void dropNotes(List<String> notes, String... starts) {
        for (String start : starts) notes.removeIf(n -> n.startsWith(start));
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    // mean tonal presence over [from,to), sampled every 0.1 s
    private static double tonalPresence(TrackAnalysis a, double from, double to) {
        double sum = 0.0;
        int n = 0;
        for (double t = from; t < to; t += 0.1, n++) sum += a.tonalPresenceAt(t);
        return n == 0 ? 0.0 : sum / n;
    }

    public static String clock(double seconds) {
        if (Double.isNaN(seconds)) return "-";
        long tenths = Math.round(seconds * 10.0);
        long m = Math.floorDiv(tenths, 600);
        return String.format(Locale.US, "%d:%04.1f", m, (tenths - 600 * m) / 10.0);
    }
}
