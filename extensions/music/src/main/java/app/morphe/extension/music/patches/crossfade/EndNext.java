/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import android.os.SystemClock;

import androidx.annotation.Nullable;

import app.morphe.extension.music.crossfade.plan.TransitionPlan;
import app.morphe.extension.music.patches.AdaptiveCrossfadePatch;
import app.morphe.extension.music.shared.VideoInformation;

/** follows which song comes after an ending one until the next is heard, main thread */
final class EndNext {
    // taps come in bursts
    private static final long SETTLE_MS = 150;
    private static final long PLAN_WAIT_MS = 800;

    private static Object end;
    private static long lengthMs;
    private static Boolean decidedRepeat;
    private static boolean decidedWrap;
    private static String expected;
    private static long expectedSinceMs;
    private static GaplessTransition.Render render;
    private static boolean handed;
    private static boolean ridesOut;
    // repeat one has to stay changed this long before the app gets moved
    private static final long CORRECT_AFTER_MS = 250, LOADED_AFTER_MS = 500;
    private static final long MOVE_AGAIN_MS = 900, MOVE_LIMIT_MS = 2_500;
    private static long decidedAtMs, changedSinceMs;
    private static String target;
    private static long movedAtMs;
    private static boolean forward, movedAgain;

    private EndNext() {
    }

    @Nullable
    static String expected(String out, @Nullable String current, boolean repeats, @Nullable String queued) {
        if (current != null && !current.isEmpty() && !current.equals(out)) return current;
        if (repeats) return out;
        return out.equals(queued) ? null : queued;
    }

    static void tick() {
        Object b = SkipBridge.ending();
        if (b != end) {
            end = b;
            lengthMs = VideoInformation.getVideoLength();
            decidedRepeat = null;
            expected = null;
            render = null;
            target = null;
            changedSinceMs = 0;
            ridesOut = b != null && SkipBridge.plannedSmart(b);
        }
        if (b == null) return;
        long now = SystemClock.uptimeMillis();
        String out = SkipBridge.endingId(b), current = VideoInformation.getVideoId();
        if (target != null) follow(b, current, now);
        else if (correct(b, out, current, now)) return;
        if (!SkipBridge.awaitsNext(b)) return;
        Boolean decided = decidedRepeat;
        String next = target != null ? target : expected(out, current,
                decided != null ? decided || decidedWrap : AdaptiveCrossfadePatch.repeatsSong() || QueueReader.wrapsOnto(out),
                TrackLibrary.nextOf(out));
        if (next == null) return;
        if (!next.equals(expected)) {
            expected = next;
            expectedSinceMs = now;
            render = null;
            handed = false;
            SkipBridge.keepTail(b);
            // not cued under the wrong song while the right plan is still coming
            String was = SkipBridge.plannedNext(b);
            if (was != null && !was.equals(next)) {
                SkipBridge.holdTail(b);
                SeekBarMarks.putOut(out, "another song comes than planned");
                ridesOut = false;
            } else if (was != null && !ridesOut && SkipBridge.plannedSmart(b)) {
                ridesOut = true;
                SeekBarMarks.rideOn(out, lengthMs, SkipBridge.plannedSwapMs(b));
            }
            PlayerOverlay.retarget(b, next);
        }
        String planned = SkipBridge.plannedNext(b);
        if (planned == null && ridesOut) {
            ridesOut = false;
            SeekBarMarks.putOut(out, "a simple crossfade takes over");
        }
        if (planned == null || planned.equals(next) || now - expectedSinceMs < SETTLE_MS) return;
        GaplessTransition.Render r = render;
        if (r == null) {
            TrackLibrary.Prepared p = TrackLibrary.preparedFrom(out, lengthMs / 1000.0);
            TransitionPlan plan = p == null ? null : p.plan;
            if (plan != null && p.enters() && p.inId.equals(next)) {
                CrossfadeLog.info("natural end: " + next + " comes after " + out + " now, not " + planned + ": its plan takes over");
                SkipBridge.awaitTail(b, TailRender.clipAt(plan));
                render = GaplessTransition.render(out, next, plan);
            } else if (target == null && now - expectedSinceMs > PLAN_WAIT_MS) {
                SkipBridge.dropPlan(b, next + " comes next, not " + planned + ", with no plan");
            }
            return;
        }
        if (r.failed) {
            SkipBridge.dropPlan(b, "the tail into " + next + " could not be rendered");
        } else if (r.tail != null && !handed) {
            handed = true;
            SkipBridge.swapTail(b, r.tail);
            ridesOut = true;
            SeekBarMarks.rideOn(out, lengthMs, GaplessTransition.swapMs(r.tail));
        }
    }

    static void movesOn() {
        tick();
        if (end != null && decidedRepeat == null) {
            decidedRepeat = AdaptiveCrossfadePatch.repeatsSong();
            decidedWrap = QueueReader.wrapsOnto(SkipBridge.endingId(end));
            decidedAtMs = SystemClock.uptimeMillis();
        }
    }

    @Nullable
    static String correction(String out, @Nullable String current, boolean loadedRepeat, boolean repeats, @Nullable String queued) {
        if (loadedRepeat == repeats || current == null || current.isEmpty()) return null;
        if (repeats) return current.equals(out) ? null : out;
        return !current.equals(out) || out.equals(queued) ? null : queued;
    }

    private static boolean correct(Object b, String out, String current, long now) {
        Boolean decided = decidedRepeat;
        boolean repeats = AdaptiveCrossfadePatch.repeatsSong();
        if (decided == null || decided == repeats) {
            changedSinceMs = 0;
            return false;
        }
        if (changedSinceMs == 0) changedSinceMs = now;
        if (now - changedSinceMs < CORRECT_AFTER_MS || now - decidedAtMs < LOADED_AFTER_MS) return false;
        String to = correction(out, current, decided, repeats, TrackLibrary.nextOf(out));
        if (to != null && repeats && PlayerOverlay.holds(b) && GaplessTransition.rejoin(b)) return true;
        if (to == null || !PlayerOverlay.holds(b) || !SkipBridge.reopen(b)) return false;
        CrossfadeLog.info("natural end: repeat turned " + (repeats ? "on" : "off") + " before " + current + " took over from "
                + out + ": the app moves to " + to);
        decidedRepeat = repeats;
        changedSinceMs = 0;
        target = to;
        forward = !repeats;
        movedAgain = false;
        movedAtMs = now;
        SkipBridge.moving(b, true);
        PlayerOverlay.waitAgain(b);
        ridesOut = false;
        SeekBarMarks.putOut(out, "the app moves to another song");
        PlayerOverlay.retarget(b, to);
        if (!GaplessTransition.move(forward)) movedAtMs = now - MOVE_AGAIN_MS;
        return true;
    }

    private static void follow(Object b, String current, long now) {
        if (target.equals(current)) {
            expectedSinceMs = now;
        } else if (now - movedAtMs > MOVE_LIMIT_MS) {
            CrossfadeLog.info("natural end: the app did not move to " + target + ", " + current + " plays");
        } else {
            if (now - movedAtMs > MOVE_AGAIN_MS && !movedAgain) {
                movedAgain = true;
                // previous a few secs into a song restarts it, the second one goes back
                if (forward) AdaptiveCrossfadePatch.endSkip();
                else GaplessTransition.move(false);
            }
            return;
        }
        target = null;
        SkipBridge.moving(b, false);
    }
}
