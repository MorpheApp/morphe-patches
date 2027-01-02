/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import android.os.SystemClock;

import java.util.Locale;
import java.util.concurrent.ExecutorService;

import app.morphe.extension.music.crossfade.plan.TransitionPlan;
import app.morphe.extension.music.patches.AdaptiveCrossfadePatch;

/**
 * transitions off sabr
 * the player loads the next song only once the current one ended and nothing gets fetched ahead
 * so the song is clipped a bit early, its end decoded from what the player downloaded plays on while the next loads, then fades under it
 */
final class NaturalEnd {
    private static final long LOAD_ALLOWANCE_MS = 3_000;
    // next song loads meanwhile
    private static final long PRE_ROLL_MS = 5_000;
    private static final long SET_UP_MS = 4_000;
    private static final long BRIDGE_LEAD_MS = 3_500;
    private static final long BRIDGE_MIN_MS = 400;
    private static final long GIVE_WAY_MS = 300;
    private static final int MAX_BRIDGES = 3;
    // from this long before the clip, enough for the handoff at any speed, plus the next song's skipped start since it can come late
    private static final double DECODE_BEFORE_SECONDS = 0.75 + SkipBridge.MOST_LEAD_FACTOR;
    private static final double DECODE_PAST_SECONDS = 20.0;
    // silence the decoder fills past the song's own end
    private static final double DECODE_TRAIL_SECONDS = 0.2;

    private static final ExecutorService decoder = Threads.render("crossfade-end");

    private static final class End {
        final String id;
        final long cutMs;
        final double from;
        final int rate, channels;
        final double silentFrom;
        volatile float[] pcm;
        volatile int frames;
        volatile boolean failed;
        volatile boolean notDownloaded;
        volatile boolean otherFormat;
        volatile long failedAtMs;
        final long startedAtMs = SystemClock.uptimeMillis();

        End(String id, long cutMs, double from, int rate, int channels, double silentFrom) {
            this.id = id;
            this.cutMs = cutMs;
            this.from = from;
            this.rate = rate;
            this.channels = channels;
            this.silentFrom = silentFrom;
        }
    }

    private static String forId;
    private static End end;
    // kept, a seek past a plan and back needs its end again
    private static End otherEnd;
    private static GaplessTransition.Render planRender, introRender;
    private static TransitionPlan introPlan;
    private static String introKey;
    private static final long PLAN_SLACK_MS = 2_000;
    private static long clipMs = -1;
    private static int bridges;
    private static final long SEEK_LANDS_MS = 1_000;
    private static AudioTap.Deck soughtDeck;
    private static int soughtEpoch;
    private static long soughtUntilMs;
    private static String lastWhy;

    private NaturalEnd() {
    }

    static void tick(GaplessTransition.GaplessSource s, String id, long length, long position) {
        if (!id.equals(forId)) reset();
        forId = id;
        if (clipMs >= 0 && (!id.equals(GaplessTransition.clippedId) || GaplessTransition.clippedAtMs != clipMs)) {
            // taken back elsewhere like by a seek, set up again from here
            SkipBridge.dropNatural(id, "its clip was taken back");
            clipMs = -1;
            planTail = null;
        }
        // deck still plays where a seek leaves, nothing set up on it
        boolean sought = SystemClock.uptimeMillis() < soughtUntilMs;
        if (sought && AudioTap.latestDeck() == soughtDeck && soughtDeck != null && soughtDeck.epoch() == soughtEpoch) return;
        if (!sought && clipMs >= 0 && clipMs - position >= GaplessTransition.UNCLIP_LEAD_MS
                && clipMs - position < GaplessTransition.UNCLIP_LEAD_MS + GIVE_WAY_MS && !SkipBridge.naturalFor(id)) {
            startBridge(id, position);
            if (!SkipBridge.naturalFor(id)) {
                takeBack(s, id, position, "no bridge by the last moment, it plays to its end");
                lastWhy = "too late to set up its end";
                return;
            }
        }
        // in its last moments the clip cant be taken back, what was set up plays out
        if (clipMs >= 0 && clipMs - position < GaplessTransition.UNCLIP_LEAD_MS) {
            startBridge(id, position);
            return;
        }
        if (!TrackLibrary.queueReadFor(id)) return;
        String next = TrackLibrary.nextOf(id);
        double fade = GaplessTransition.simpleSeconds(id, length);
        float[] level = AdaptiveCrossfadePatch.playerLevel();
        AudioTap.Deck deck = AudioTap.latestDeck();
        String no = s == null ? "no player source" : AdaptiveCrossfadePatch.playsElsewhere() ? "it plays outside ExoPlayer" : next == null ? "no next song is known"
                : fade <= 0 ? "no crossfade length" : !SingleOutput.follows(level[1]) ? "not played at normal speed"
                : deck == null ? "no deck" : null;
        if (no != null) {
            takeBack(s, id, position, no);
            return;
        }

        if (!GaplessTransition.settled(id, next, length, position)) return;

        TailRender tail = null;
        long cut = -1;
        TrackLibrary.Prepared p = TrackLibrary.preparedFrom(id, length / 1000.0);
        TransitionPlan plan = p == null ? null : p.plan;
        if (plan != null && p.enters() && p.inId.equals(next)) {
            long planCut = GaplessTransition.ms(TailRender.clipAt(plan)) - PRE_ROLL_MS;
            if (planCut - position >= GaplessTransition.MIN_LEAD_MS || clipMs == planCut) {
                GaplessTransition.Render r = planRender = rendered(planRender, id, p.inId, plan, clipMs == planCut);
                if (r.tail != null) {
                    tail = r.tail;
                    cut = planCut;
                } else if (waitsFor(r, planCut - position)) {
                    // end beside the tail, not after it
                    AudioTap.Deck own = AudioTap.playingDeck();
                    if (own != null) endFor(id, planCut, length, fade, own);
                    return;
                }
            }
        }
        TailRender planned = tail;
        double entry = SkippedParts.entry(id, length, next);
        if (cut < 0 && entry > 0) {
            // simple crossfade past the next song's skipped start, which runs silently before
            TransitionPlan simple = introPlan(id, length, next, entry);
            long introCut = GaplessTransition.ms(TailRender.clipAt(simple)) - PRE_ROLL_MS;
            if (introCut - position >= GaplessTransition.MIN_LEAD_MS || clipMs == introCut) {
                if (TrackLibrary.planComing(id, next) && clipMs != introCut
                        && introCut - position > GaplessTransition.MIN_LEAD_MS + SET_UP_MS + PLAN_SLACK_MS) return;
                GaplessTransition.Render r = introRender = rendered(introRender, id, next, simple, clipMs == introCut);
                if (r.tail != null) {
                    tail = r.tail;
                    cut = introCut;
                } else if (waitsFor(r, introCut - position)) {
                    return;
                }
            }
        }
        if (cut < 0) {
            // set up as soon as the player downloaded the end, unless a plan is still coming
            if (TrackLibrary.planComing(id, next) && SkippedParts.end(id, length) - position > GaplessTransition.UNPLANNED_SET_MS) return;
            cut = simpleCut(id, length);
            // sponsorblock jumps right up to it past the setup point, make it at the end instead
            if (clipMs != cut && SkippedParts.within(id, cut - GaplessTransition.MIN_LEAD_MS, SkippedParts.end(id, length))) {
                takeBack(s, id, position, "a part is skipped right before its end");
                return;
            }
        }

        if (clipMs != cut) {
            if (cut - position < GaplessTransition.MIN_LEAD_MS) {
                // too late for this end, one set up before stays, else the song just ends
                if (clipMs < 0) takeBack(s, id, position, "too late to set up its end");
                else startBridge(id, position);
                return;
            }
            AudioTap.Deck own = AudioTap.playingDeck();
            if (own == null) return;
            End e = endFor(id, cut, length, fade, own);
            if (e.pcm == null) return;
            if (clipMs >= 0) SkipBridge.dropNatural(id, "its end moved");
            GaplessTransition.clip(s, id, cut);
            clipMs = cut;
            bridges = 0;
            lastWhy = null;
            waitWhy = null;
            CrossfadeLog.info(String.format(Locale.US, "natural end: %s clipped at %s, %s", id, TrackLibrary.clock(cut / 1000.0),
                    tail != null ? (tail == planned ? "the plan into " : "a simple crossfade past the skipped start of ") + tail.inId
                            + " " + (PRE_ROLL_MS / 1000) + " s on"
                            : String.format(Locale.US, "a simple %.1f s crossfade into what loads after it%s", fade,
                                    Engine.ENABLED ? ", no plan ready" : "")));
        }
        planTail = tail;
        startBridge(id, position);
    }

    static long cut(String id, long length) {
        long cut = simpleCut(id, length);
        String next = TrackLibrary.nextOf(id);
        TrackLibrary.Prepared p = TrackLibrary.preparedFrom(id, length / 1000.0);
        TransitionPlan plan = p == null ? null : p.plan;
        if (plan != null && p.enters() && p.inId.equals(next)) {
            cut = Math.min(cut, GaplessTransition.ms(TailRender.clipAt(plan)) - PRE_ROLL_MS);
        }
        double entry = next == null || GaplessTransition.simpleSeconds(id, length) <= 0 ? 0 : SkippedParts.entry(id, length, next);
        if (entry > 0) {
            cut = Math.min(cut, GaplessTransition.ms(TailRender.clipAt(introPlan(id, length, next, entry))) - PRE_ROLL_MS);
        }
        return cut;
    }

    private static TransitionPlan introPlan(String id, long length, String next, double entry) {
        double fade = GaplessTransition.simpleSeconds(id, length);
        double start = SkippedParts.end(id, length) / 1000.0 - fade - GaplessTransition.END_MARGIN_SECONDS;
        String key = id + " " + next + " " + start + " " + fade + " " + entry + " " + Engine.plainFade().curve;
        if (!key.equals(introKey)) {
            introKey = key;
            introPlan = GaplessTransition.simplePlan(start, fade, entry);
        }
        return introPlan;
    }

    private static long simpleCut(String id, long length) {
        double fade = GaplessTransition.simpleSeconds(id, length);
        return SkippedParts.end(id, length) - Math.round(fade * 1000) - Math.round(GaplessTransition.END_MARGIN_SECONDS * 1000) - LOAD_ALLOWANCE_MS;
    }

    static boolean clipped(String id) {
        return clipMs >= 0 && id.equals(forId) && id.equals(GaplessTransition.clippedId)
                && GaplessTransition.clippedAtMs == clipMs;
    }

    private static TailRender planTail;

    static TailRender clippedTail() {
        return planTail;
    }

    private static void startBridge(String id, long position) {
        long cut = clipMs;
        End e = end != null && end.cutMs == cut ? end : otherEnd;
        if (cut < 0 || e == null || e.cutMs != cut || e.pcm == null || !id.equals(GaplessTransition.clippedId)
                || GaplessTransition.clippedAtMs != cut) {
            return;
        }
        long left = cut - position;
        double lead = BRIDGE_LEAD_MS * SkipBridge.leadFactor();
        if (left > lead || SkipBridge.naturalFor(id)) return;
        if (left < BRIDGE_MIN_MS || bridges >= MAX_BRIDGES) {
            if (bridges == 0) waits(id, left, "too close to its clip");
            return;
        }
        AudioTap.Deck deck = AudioTap.playingDeck();
        if (deck == null || Double.isNaN(deck.heardByOutput())) {
            waits(id, left, deck == null ? "no deck plays" : "its deck's output gives no position");
            return;
        }
        bridges++;
        float[] level = AdaptiveCrossfadePatch.playerLevel();
        if (!SkipBridge.atEnd(deck, id, cut / 1000.0, e.pcm, e.frames, e.from, e.rate, e.channels, level[0], planTail)) {
            String all = AudioTap.decksNow();
            CrossfadeLog.info(() -> String.format(Locale.US, "natural end: %s has no bridge, its deck plays %d Hz x%d, the end"
                    + " was decoded at %d Hz x%d:%s", id, deck.sampleRate(), deck.channels(), e.rate, e.channels, all));
        } else if (left < lead - 1000) {
            String why = waitWhy;
            CrossfadeLog.info(String.format(Locale.US, "natural end: %s set up late, %d ms before its clip, %s", id, left,
                    why != null ? "after waiting: " + why : "nothing waited for it"));
        }
    }

    private static String waitWhy;

    private static void waits(String id, long left, String why) {
        if (why.equals(waitWhy)) return;
        waitWhy = why;
        String all = AudioTap.decksNow();
        CrossfadeLog.info(() -> String.format(Locale.US, "natural end: %s not bridged yet, %d ms before its clip, %s:%s",
                id, left, why, all));
    }

    private static End endFor(String id, long cut, long length, double fade, AudioTap.Deck deck) {
        double silentFrom = SkippedParts.silentFrom(id, length);
        if (!fits(end, id, cut, silentFrom, deck)) {
            End e = end;
            end = otherEnd;
            otherEnd = e;
        }
        if (fits(end, id, cut, silentFrom, deck) && !(end.failed && retries(end))) return end;
        int rate = deck.sampleRate(), channels = deck.channels();
        // bridge takes over earlier by what the deck holds unheard at the end
        double from = cut / 1000.0 - DECODE_BEFORE_SECONDS - deck.latencySeconds();
        double to = Math.min(length / 1000.0 + DECODE_TRAIL_SECONDS, cut / 1000.0 + DECODE_PAST_SECONDS + SkippedParts.nextStart(TrackLibrary.nextOf(id)) / 1000.0);
        double needed = Math.min(to, cut / 1000.0 + LOAD_ALLOWANCE_MS / 1000.0 + fade + 1.0);
        End d = end = new End(id, cut, from, rate, channels, silentFrom);
        decoder.execute(() -> decode(d, to, needed));
        return d;
    }

    private static boolean fits(End e, String id, long cut, double silentFrom, AudioTap.Deck deck) {
        return e != null && e.id.equals(id) && e.cutMs == cut && e.silentFrom == silentFrom && e.rate == deck.sampleRate()
                && e.channels == deck.channels()
                && e.from <= cut / 1000.0 - DECODE_BEFORE_SECONDS - deck.latencySeconds() + 0.01;
    }

    static boolean planAhead(String id, String next, long length, long position) {
        if (TrackLibrary.planPossible(id, next)) return true;
        TrackLibrary.Prepared p = TrackLibrary.preparedFrom(id, length / 1000.0);
        if (p == null || !p.enters() || !p.inId.equals(next)) return false;
        long planCut = GaplessTransition.ms(TailRender.clipAt(p.plan)) - PRE_ROLL_MS;
        GaplessTransition.Render r = planRender;
        return !(clipped(id) && clipMs == planCut) && planCut - position >= GaplessTransition.MIN_LEAD_MS
                && (r == null || r.plan != p.plan || r.tail != null || waitsFor(r, planCut - position));
    }

    private static boolean retries(End e) {
        return !e.otherFormat && SystemClock.uptimeMillis() - e.failedAtMs >= GaplessTransition.NOT_DOWNLOADED_RETRY_MS
                && (!e.notDownloaded || MediaTap.grewAt(e.id) >= e.startedAtMs);
    }

    static boolean working(String id) {
        if (!id.equals(forId)) return false;
        if (GaplessTransition.working(planRender, id) || GaplessTransition.working(introRender, id)) return true;
        End e = end;
        if (e == null || !e.id.equals(id) || e.cutMs == clipMs || e.pcm != null) return false;
        // like a tail, sabr downloads the end only close to it so waiting costs nothing
        return !e.failed || e.notDownloaded && !PlaybackStreams.playingIsSabr() && GaplessTransition.downloading(id);
    }

    private static void decode(End e, double to, double needed) {
        StreamPackets packets = null;
        try {
            packets = StreamPackets.open(e.id);
            int frames = (int) Math.ceil((to - e.from) * e.rate);
            TailRender.Decoded d = TailRender.decode(packets, e.from, frames, e.rate, e.channels);
            double reached = e.from + (double) d.frames / e.rate;
            if (d.frames < frames && !d.ended && reached < needed) {
                throw new StreamPackets.NotDownloaded(String.format(Locale.US, "not downloaded from %.1f s", reached));
            }
            TailRender.silence(d.pcm, d.frames, e.channels, e.rate, e.from, e.silentFrom);
            e.frames = d.frames;
            e.pcm = d.pcm;
            CrossfadeLog.info(() -> String.format(Locale.US, "natural end: %s decoded %s to %s", e.id,
                    TrackLibrary.clock(e.from), TrackLibrary.clock(reached)));
        } catch (Throwable t) {
            e.notDownloaded = t instanceof StreamPackets.NotDownloaded;
            e.failedAtMs = SystemClock.uptimeMillis();
            e.failed = true;
            e.otherFormat = t instanceof TailRender.OtherFormat;
            if (t instanceof StreamPackets.NotDownloaded) {
                CrossfadeLog.info("natural end: " + e.id + " not decoded yet, " + t.getMessage());
            } else if (e.otherFormat) {
                String all = AudioTap.decksNow();
                CrossfadeLog.info(() -> String.format(Locale.US, "natural end: %s not decoded, it %s, the decks:%s",
                        e.id, t.getMessage(), all));
            } else {
                String all = AudioTap.decksNow();
                CrossfadeLog.info(() -> String.format(Locale.US, "natural end: %s decoded for %d Hz x%d, the decks:%s",
                        e.id, e.rate, e.channels, all));
                CrossfadeLog.error("natural end: " + e.id + " not decoded", t);
            }
        } finally {
            if (packets != null) packets.release();
        }
    }

    private static void takeBack(GaplessTransition.GaplessSource s, String id, long position, String why) {
        SkipBridge.dropNatural(id, why);
        if (clipMs >= 0 && id.equals(GaplessTransition.clippedId)) GaplessTransition.unclip(s, id, position, why);
        if (clipMs >= 0 || !why.equals(lastWhy)) {
            CrossfadeLog.info("natural end: none for " + id + ", " + why);
        }
        lastWhy = why;
        clipMs = -1;
        planTail = null;
    }

    static void sought(String id) {
        if (!id.equals(forId)) return;
        bridges = 0;
        waitWhy = null;
        soughtDeck = AudioTap.latestDeck();
        soughtEpoch = soughtDeck == null ? 0 : soughtDeck.epoch();
        soughtUntilMs = SystemClock.uptimeMillis() + SEEK_LANDS_MS;
        SkipBridge.soughtAway(id);
    }

    static void paused() {
        bridges = 0;
    }

    static void reset() {
        soughtDeck = null;
        soughtUntilMs = 0;
        forId = null;
        end = null;
        otherEnd = null;
        planRender = null;
        introRender = null;
        planTail = null;
        clipMs = -1;
        bridges = 0;
        lastWhy = null;
        waitWhy = null;
    }

    private static GaplessTransition.Render rendered(GaplessTransition.Render r, String id, String next, TransitionPlan plan,
                                                     boolean clipped) {
        AudioTap.Deck own = AudioTap.playingDeck();
        // one rendered before its deck played, again for the deck of the song before
        boolean otherFormat = r != null && own != null && !clipped
                && (r.rate != own.sampleRate() || r.channels != own.channels());
        return r == null || r.plan != plan || GaplessTransition.retries(r) || otherFormat
                ? GaplessTransition.render(id, next, plan) : r;
    }

    private static boolean waitsFor(GaplessTransition.Render r, long left) {
        return (!r.failed || GaplessTransition.waitsForDownload(r) || r.decodedRate != 0)
                && left > GaplessTransition.TAIL_WAIT_LEAD_MS;
    }

    static void idle(GaplessTransition.GaplessSource s, String id, String why) {
        if (id != null) SkipBridge.dropNatural(id, why);
        reset();
    }
}
