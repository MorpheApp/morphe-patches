/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import java.lang.ref.WeakReference;

import app.morphe.extension.music.shared.VideoInformation;

/**
 * marks on the player seek bar
 * line where the transition starts and the furthest a seek keeps it, a marquee over the bar end while it is worked on
 */
public final class SeekBarMarks {
    private static final float MARQUEE_FROM = 0.75f, MARQUEE_FADE = 0.4f;
    private static final float STRIPE_DP = 6f, PERIOD_DP = 12f, SLANT_DP = 3f, SPEED_DP_PER_S = 18f;
    private static final float LINE_DP = 2f, LINE_OVER_DP = 5f;
    private static final int STRIPE_COLOR = 0xB3FFFFFF, LINE_COLOR = 0xFFFFFFFF;
    // short work shows nothing, a marquee stays at least this long
    private static final long SHOW_AFTER_MS = 300, MIN_SHOWN_MS = 1_000;
    private static final float FADE_MS = 250f;
    private static final int FLASH_COLOR = 0xFF00E676;
    private static final long FLASH_HOLD_MS = 150;
    private static final float FLASH_FADE_MS = 800f;
    private static final float SPARKLE_DP = 9f, SPARKLE_GAP_DP = 4f;
    private static final long PASS_STEP_MS = 2_000;
    private static final float RIDE_SLIDE_MS = 2_000f;
    private static final float SPIN_DEG_PER_S = 45f;
    private static final int STRETCH_ALPHA = 0xB3;
    private static final float TICK_OVER_DP = 2f;
    // bar position runs on from its last change, it changes once a sec
    private static final long RUN_ON_MS = 1_200;
    private static final long SAME_LENGTH_MS = 500;
    // a ride that never saw the overlay hold gives up this long after its swap was due
    private static final long RIDE_SLACK_MS = 5_000;

    private static final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint stripes = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint sparkle = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint tint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Path path = new Path();
    private static final Path sparklePath = new Path();
    private static final Path clip = new Path();
    private static final RectF band = new RectF();
    private static float shaderFrom = Float.NaN, shaderTo = Float.NaN;
    private static boolean failed;

    private static WeakReference<View> bar = new WeakReference<>(null);
    private static String forId;
    private static long workSince = -1, marqueeSince = -1;
    private static long busySince = -1, busyAt;
    private static final long SHOW_WORK_MS = 30_000;
    private static boolean showMarquee, showLine;
    private static boolean lineSmart, flashSmart;
    private static float lineAt;
    private static float marqueeAlpha, lineAlpha, sparkleAlpha;
    private static long lastFrameMs;
    private static long lastPosition = -1;
    private static boolean passed;
    private static long lineLimit = -1;
    private static long soughtAtMs = -1;
    private static final long COMES_BACK_MS = 3_000;
    private static long flashSince = -1, flashLimit;
    private static float flashAt;
    private static String flashId;
    private static String logged;
    private static long lineLength, lineSwap = -1;
    private static long rideSince = -1, rideLength, rideFrom, rideSwap;
    private static String rideId;
    private static boolean rideHeld;
    private static float rideAngle;
    private static long rideFrameMs;
    private static float rideEndAt;
    private static long rideMs;
    private static long rideEndSince = -1;
    private static boolean rideEndSwap;
    private static long barPosition = -1, barLength = -1, barAt, barPrevious = -1;

    static {
        line.setStrokeCap(Paint.Cap.ROUND);
        stripes.setStyle(Paint.Style.FILL);
        sparkle.setStyle(Paint.Style.FILL);
    }

    private SeekBarMarks() {
    }

    // adapt off leaves the bar to the app
    static void update() {
        if (failed || !Engine.ENABLED) return;
        try {
            String id = VideoInformation.getVideoId();
            long length = VideoInformation.getVideoLength();
            long position = VideoInformation.getVideoTime();
            PlayerOverlay.Hold hold = PlayerOverlay.current();
            boolean on = GaplessTransition.active() && id != null && !id.isEmpty() && length > 0 && hold == null;
            long now = SystemClock.uptimeMillis();
            if (showLine && hold != null && GaplessTransition.active() && hold.outId.equals(forId)) {
                flash(forId, Math.min(lineLimit, Math.max(0, position)), now);
                CrossfadeLog.info("seek bar marks: the overlay holds " + forId + " before its line was seen passed, it flashes");
            }
            boolean sameSong = id != null && id.equals(forId);
            if (!sameSong) {
                forId = id;
                workSince = marqueeSince = busySince = -1;
                showLine = false;
                passed = false;
                lastPosition = -1;
                lineLimit = -1;
            }
            long limit = on ? GaplessTransition.seekLimitMs(id) : -1;
            if (limit >= length) limit = -1;
            if (sameSong && showLine && limit >= 0 && lastPosition >= 0 && lastPosition < limit
                    && position >= limit && position - lastPosition < PASS_STEP_MS) {
                CrossfadeLog.info("seek bar marks: played into the line of " + id + " at " + TrackLibrary.clock(position / 1000.0));
                flash(id, limit, now);
            }
            // seeked back before it or the transition gave way, line shows as it would
            if (passed && (limit < 0 || position < limit)) passed = false;
            if (flashSince >= 0 && id != null && id.equals(flashId) && position < flashLimit) flashSince = -1;
            // not while the overlay holds the bar, the app position jumps to the start as it moves on
            // a seek back into the outgoing shows in the hold, see rideTick
            if (rideSince >= 0 && hold == null && id != null && id.equals(rideId) && position < rideFrom) {
                CrossfadeLog.info("seek bar marks: seeked back before the line of " + rideId + ", the sparkle stops riding");
                rideSince = -1;
            }
            lastPosition = position;
            String next = TrackLibrary.nextOf(id);
            // work already set up may still move it, like a plan for a new next song
            boolean work = on && next != null
                    && length - position > GaplessTransition.MIN_LEAD_MS
                    && (TrackLibrary.working(id, next) || GaplessTransition.working(id)
                    || limit >= 0 && !GaplessTransition.settled(id, next, length, position));
            boolean far = SkippedParts.end(id, length) - position > SHOW_WORK_MS;
            // far from the end a line that a coming plan still moves doesnt show
            // marquee while it is worked on, also over the short gaps, nothing while it waits
            boolean ahead = far && (work || on && next != null && NaturalEnd.planAhead(id, next, length, position));
            if (ahead && (TrackLibrary.busy(id, next)
                    || !TrackLibrary.planPossible(id, next) && GaplessTransition.working(id))) {
                busyAt = now;
                if (busySince < 0) busySince = now;
            } else if (marqueeSince < 0 || now - busyAt >= MIN_SHOWN_MS) {
                busySince = -1;
            }
            boolean quiet = ahead && (busySince < 0 || now - busySince < SHOW_AFTER_MS);
            work |= ahead;
            workSince = !work ? -1 : workSince < 0 ? now : workSince;

            boolean marquee, shown = showLine;
            float at = lineAt;
            if (passed) {
                shown = false;
                marquee = false;
                marqueeSince = -1;
            } else if (quiet && (!shown || limit < 0 || now - workSince >= SHOW_AFTER_MS)) {
                shown = false;
                marquee = marqueeSince >= 0 && now - marqueeSince < MIN_SHOWN_MS;
                if (!marquee) marqueeSince = -1;
            } else if (work && now - workSince >= SHOW_AFTER_MS) {
                shown = false;
                marquee = true;
                if (marqueeSince < 0) marqueeSince = now;
            } else if (limit >= 0) {
                float target = (float) Math.max(0, limit) / length;
                // moved like after a queue change, marquee again then the line where it is now
                if (shown && target != at) shown = false;
                if (!shown && marqueeSince < 0 && comesBack(limit, lineLimit, soughtAtMs, now)) shown = true;
                if (!shown && marqueeSince < 0) marqueeSince = now;
                shown = shown || now - marqueeSince >= MIN_SHOWN_MS;
                marquee = !shown;
                if (shown) {
                    marqueeSince = -1;
                    at = target;
                    lineLimit = limit;
                }
            } else {
                shown = false;
                marquee = on && marqueeSince >= 0 && now - marqueeSince < MIN_SHOWN_MS;
                if (!marquee) marqueeSince = -1;
            }
            boolean smart = shown && GaplessTransition.smart(id);
            long swap = smart ? GaplessTransition.swapMs(id) : -1;
            if (CrossfadeLog.enabled()) {
                // inputs too, a song that never shows a line says what held it back
                String state = String.format(java.util.Locale.US,
                        "seek bar marks: %s%s for %s | active %b, overlay %b, limit %s, next %s, working %b, passed %b",
                        shown ? "line at " + TrackLibrary.clock(at * length / 1000.0) : marquee ? "marquee" : "nothing",
                        smart ? " (smart)" : "", id, GaplessTransition.active(), PlayerOverlay.current() != null,
                        limit < 0 ? "none" : TrackLibrary.clock(limit / 1000.0), next, work, passed);
                if (!state.equals(logged)) {
                    logged = state;
                    CrossfadeLog.info(state);
                }
            }
            if (marquee != showMarquee || shown != showLine || at != lineAt || smart != lineSmart) {
                if (marquee != showMarquee || shown != showLine || smart != lineSmart) lastFrameMs = now;
                showMarquee = marquee;
                showLine = shown;
                lineSmart = smart;
                lineAt = at;
                invalidate();
            }
            if (shown) {
                lineLength = length;
                lineSwap = swap;
            }
        } catch (Throwable t) {
            failed = true;
            CrossfadeLog.error("seek bar marks: not updated", t);
        }
    }

    static void sought() {
        soughtAtMs = SystemClock.uptimeMillis();
    }

    static boolean comesBack(long limit, long lineLimit, long soughtAtMs, long now) {
        return limit == lineLimit && soughtAtMs >= 0 && now - soughtAtMs < COMES_BACK_MS;
    }

    public static void draw(View view, Rect rect, Canvas canvas) {
        if (!Engine.ENABLED || failed || rect == null || rect.width() <= 0) return;
        try {
            if (bar.get() != view) bar = new WeakReference<>(view);
            long now = SystemClock.uptimeMillis();
            float step = Math.min(1f, (now - lastFrameMs) / FADE_MS);
            lastFrameMs = now;
            marqueeAlpha = toward(marqueeAlpha, showMarquee ? 1f : 0f, step);
            lineAlpha = toward(lineAlpha, showLine ? 1f : 0f, step);
            sparkleAlpha = toward(sparkleAlpha, showLine && lineSmart ? 1f : 0f, step);
            if (!GaplessTransition.active()) flashSince = rideSince = rideEndSince = -1;
            // bar's own times run ahead of the monitor position
            if (showLine && GaplessTransition.active() && PlayerOverlay.current() == null
                    && Math.abs(barLength - lineLength) <= SAME_LENGTH_MS && barPrevious >= 0
                    && barPrevious < lineLimit && barPosition >= lineLimit && barPosition - barPrevious < PASS_STEP_MS) {
                CrossfadeLog.info("seek bar marks: the bar played into the line of " + forId + " at "
                        + TrackLibrary.clock(barPosition / 1000.0));
                flash(forId, lineLimit, now);
            }
            float flash = flashSince < 0 ? 0f : flashAlpha(now - flashSince);
            if (flash <= 0f) flashSince = -1;
            rideTick(view, now);
            float rideEnd = rideEndSince < 0 ? 0f : rideEndSwap ? flashAlpha(now - rideEndSince)
                    : 1f - (now - rideEndSince) / FADE_MS;
            if (rideEnd <= 0f) rideEndSince = -1;
            boolean riding = rideSince >= 0 || rideEndSince >= 0;
            // overlay holds the outgoing progress on the bar, only a flash or ride goes on there
            if (!GaplessTransition.active() || PlayerOverlay.current() != null) {
                marqueeAlpha = lineAlpha = sparkleAlpha = 0f;
                if (flash <= 0f && !riding) {
                    unlift();
                    return;
                }
            }
            float density = Resources.getSystem().getDisplayMetrics().density;
            float left = rect.left, right = rect.right, width = rect.width();
            boolean animating = marqueeAlpha != (showMarquee ? 1f : 0f) || lineAlpha != (showLine ? 1f : 0f)
                    || sparkleAlpha != (showLine && lineSmart ? 1f : 0f) || flash > 0f || riding;
            if (lineAlpha > 0f) line(canvas, rect, left + width * lineAt, LINE_COLOR, lineAlpha, LINE_OVER_DP, density);
            if (flash > 0f) line(canvas, rect, left + width * flashAt, FLASH_COLOR, flash, LINE_OVER_DP, density);
            boolean sparkled = sparkleAlpha > 0f
                    && sparkle(canvas, view, rect, left + width * lineAt, LINE_COLOR, sparkleAlpha, density, 0f);
            if (flash > 0f && flashSmart) {
                sparkled |= sparkle(canvas, view, rect, left + width * flashAt, FLASH_COLOR, flash, density, 0f);
            }
            if (rideSince >= 0) {
                float from = left + width * ((float) rideFrom / rideLength);
                float to = left + width * ((float) rideSwap / rideLength);
                float x = slid(from, to, now);
                if (x > from) stretch(canvas, rect, from, x);
                line(canvas, rect, to, FLASH_COLOR, 1f, TICK_OVER_DP, density);
                line(canvas, rect, x, FLASH_COLOR, 1f, LINE_OVER_DP, density);
                sparkled |= sparkle(canvas, view, rect, x, FLASH_COLOR, 1f, density, rideAngle);
            } else if (rideEndSince >= 0) {
                int color = rideEndSwap ? LINE_COLOR : FLASH_COLOR;
                float x = left + width * rideEndAt;
                line(canvas, rect, x, color, rideEnd, LINE_OVER_DP, density);
                sparkled |= sparkle(canvas, view, rect, x, color, rideEnd, density, rideAngle);
            }
            if (!sparkled) unlift();
            if (marqueeAlpha > 0f) marquee(canvas, rect, left + width * MARQUEE_FROM, right, density);
            if (animating || marqueeAlpha > 0f) view.postInvalidateOnAnimation();
        } catch (Throwable t) {
            failed = true;
            CrossfadeLog.error("seek bar marks: not drawn", t);
            try {
                unlift();
            } catch (Throwable e) {
                CrossfadeLog.warn("seek bar marks: not lowered again", e);
            }
        }
    }

    private static void line(Canvas canvas, Rect rect, float x, int color, float alpha, float over, float density) {
        float half = rect.height() / 2f + over * density;
        float cy = rect.exactCenterY();
        line.setColor(color);
        line.setStrokeWidth(LINE_DP * density);
        line.setAlpha(Math.round(255 * alpha));
        canvas.drawLine(x, cy - half, x, cy + half, line);
    }

    private static boolean sparkle(Canvas canvas, View view, Rect rect, float x, int color, float alpha,
                                   float density, float degrees) {
        float r = SPARKLE_DP * density / 2f;
        float cy = sparkleY(view, rect, density);
        if (Float.isNaN(cy)) return false;
        float k = r * 0.18f;
        sparklePath.rewind();
        sparklePath.moveTo(x, cy - r);
        sparklePath.quadTo(x + k, cy - k, x + r, cy);
        sparklePath.quadTo(x + k, cy + k, x, cy + r);
        sparklePath.quadTo(x - k, cy + k, x - r, cy);
        sparklePath.quadTo(x - k, cy - k, x, cy - r);
        sparklePath.close();
        sparkle.setColor(color);
        sparkle.setAlpha(Math.round(255 * alpha));
        int save = canvas.save();
        if (degrees != 0f) canvas.rotate(degrees, x, cy);
        canvas.drawPath(sparklePath, sparkle);
        canvas.restoreToCount(save);
        return true;
    }

    private static float sparkleY(View view, Rect rect, float density) {
        float r = SPARKLE_DP * density / 2f;
        float cy = rect.exactCenterY() - rect.height() / 2f - LINE_OVER_DP * density - SPARKLE_GAP_DP * density - r;
        return cy - r < 0f && !lift(view, cy - r, density) ? Float.NaN : cy;
    }

    /** Injection point. */
    static void times(Object view, long position, long length) {
        try {
            // every bar gets the same times, only a change counts
            if (length != barLength) {
                barLength = length;
                barPrevious = -1;
                barPosition = position;
                barAt = SystemClock.uptimeMillis();
            } else if (position != barPosition) {
                barPrevious = barPosition;
                barPosition = position;
                barAt = SystemClock.uptimeMillis();
            }
        } catch (Throwable e) {
            CrossfadeLog.warn("seek bar marks: position not read", e);
        }
    }

    private static void rideTick(View view, long now) {
        if (rideSince < 0) return;
        float dt = Math.max(0f, Math.min(0.1f, (now - rideFrameMs) / 1000f));
        rideFrameMs = now;
        PlayerOverlay.Hold hold = PlayerOverlay.current();
        boolean held = hold != null && hold.outId.equals(rideId);
        rideHeld |= held;
        boolean ours = barPosition >= 0 && Math.abs(barLength - rideLength) <= SAME_LENGTH_MS;
        boolean fresh = ours && barAt >= rideSince;
        if (rideHeld && !held) {
            // lets go at a blend handoff where the ride ends, whichever comes first
            rideEnd(rideSwap - rideMs <= SAME_LENGTH_MS, now, "the overlay let go of the bar");
            return;
        }
        if (rideHeld && barAt >= rideSince && !ours) {
            rideEnd(false, now, "the bar shows the incoming");
            return;
        }
        if (!rideHeld && now - rideSince > rideSwap - rideFrom + RIDE_SLACK_MS) {
            rideEnd(false, now, "the overlay never held the bar");
            return;
        }
        if (held && hold.returning) {
            CrossfadeLog.info("seek bar marks: a seek went back into " + rideId + ", the sparkle stops riding");
            rideSince = -1;
            return;
        }
        long at = rideMs + Math.round(dt * 1000);
        if (fresh) {
            boolean moving = barPrevious >= 0 && barPosition > barPrevious;
            long bar = barPosition + (moving ? Math.min(RUN_ON_MS, now - barAt) : 0);
            if (bar <= rideMs + PASS_STEP_MS && barPosition < barLength - SAME_LENGTH_MS) at = Math.max(rideMs, bar);
        }
        at = Math.max(rideFrom, Math.min(rideSwap, at));
        rideMs = at;
        rideAngle = (rideAngle + dt * SPIN_DEG_PER_S) % 360f;
        if (at >= rideSwap) rideEnd(true, now, "at the swap");
    }

    private static void rideEnd(boolean atSwap, long now, String why) {
        CrossfadeLog.info("seek bar marks: the sparkle of " + rideId + " ends, " + why);
        float from = (float) rideFrom / rideLength, to = (float) rideSwap / rideLength;
        rideEndAt = atSwap ? to : slid(from, to, now);
        rideSince = -1;
        rideEndSince = now;
        rideEndSwap = atSwap;
    }

    private static float slid(float from, float to, long now) {
        return from + (to - from) * expoOut(Math.min(1f, (now - rideSince) / RIDE_SLIDE_MS));
    }

    private static void stretch(Canvas canvas, Rect rect, float from, float to) {
        band.set(from, rect.top, to, rect.bottom);
        float r = band.height() / 2f;
        tint.setColor(FLASH_COLOR);
        tint.setAlpha(STRETCH_ALPHA);
        canvas.drawRoundRect(band, r, r, tint);
    }

    private static float expoOut(float t) {
        return t >= 1f ? 1f : 1f - (float) Math.pow(2, -10 * t);
    }

    private static final class Lift {
        final WeakReference<ViewGroup> group;
        final boolean clipChildren, clipToPadding;

        Lift(ViewGroup g) {
            group = new WeakReference<>(g);
            clipChildren = g.getClipChildren();
            clipToPadding = g.getClipToPadding();
        }
    }

    private static final java.util.List<Lift> lifts = new java.util.ArrayList<>();
    private static WeakReference<View> liftedFor = new WeakReference<>(null);
    private static boolean noRoom;

    private static boolean lift(View view, float top, float density) {
        if (liftedFor.get() == view) return true;
        if (noRoom) return false;
        unlift();
        View child = view;
        ViewParent p = view.getParent();
        float y = top;
        ViewGroup host = null;
        java.util.List<ViewGroup> between = new java.util.ArrayList<>();
        while (p instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) p;
            y += child.getTop() + child.getTranslationY() - g.getScrollY();
            boolean padded = g.getClipToPadding() && (g.getPaddingLeft() | g.getPaddingTop()
                    | g.getPaddingRight() | g.getPaddingBottom()) != 0;
            if (y >= (padded ? g.getPaddingTop() : 0)) {
                host = g;
                break;
            }
            between.add(g);
            child = g;
            p = g.getParent();
        }
        if (host == null) {
            noRoom = true;
            return false;
        }
        // the host clips its child to that child's bounds
        for (ViewGroup g : between) {
            boolean padded = (g.getPaddingLeft() | g.getPaddingTop() | g.getPaddingRight() | g.getPaddingBottom()) != 0;
            if (!g.getClipChildren() && !(padded && g.getClipToPadding())) continue;
            lifts.add(new Lift(g));
            g.setClipChildren(false);
            if (padded) g.setClipToPadding(false);
        }
        if (host.getClipChildren()) {
            lifts.add(new Lift(host));
            host.setClipChildren(false);
        }
        liftedFor = new WeakReference<>(view);
        return true;
    }

    private static void unlift() {
        for (Lift l : lifts) {
            ViewGroup g = l.group.get();
            if (g == null) continue;
            g.setClipChildren(l.clipChildren);
            g.setClipToPadding(l.clipToPadding);
        }
        lifts.clear();
        liftedFor = new WeakReference<>(null);
    }

    private static void flash(String id, long limit, long now) {
        passed = true;
        flashSince = now;
        flashLimit = limit;
        flashId = id;
        flashAt = lineAt;
        flashSmart = lineSmart;
        if (lineSmart && lineSwap > limit && lineSwap < lineLength && lineLength > 0) {
            flashSmart = false;
            flashSince = -1;
            // from the line, even where the overlay took it before the position got there
            ride(id, lineLength, lineLimit, lineSwap, now);
        }
        lineAlpha = sparkleAlpha = 0f;
        showLine = false;
        invalidate();
    }

    static void putOut(String id, String why) {
        if (rideSince >= 0 && id.equals(rideId)) rideEnd(false, SystemClock.uptimeMillis(), why);
        invalidate();
    }

    static void rideOn(String id, long length, long swap) {
        PlayerOverlay.Hold hold = PlayerOverlay.current();
        long now = SystemClock.uptimeMillis();
        long at = hold != null && hold.outId.equals(id) ? hold.outgoingAt(SystemClock.elapsedRealtime()) : barPosition;
        if (length <= 0 || at < 0 || swap <= at || swap >= length) return;
        flashSince = -1;
        ride(id, length, at, swap, now);
        invalidate();
    }

    private static void invalidate() {
        View v = bar.get();
        if (v != null) v.invalidate();
    }

    private static void ride(String id, long length, long from, long swap, long now) {
        rideSince = rideFrameMs = now;
        rideEndSince = -1;
        rideId = id;
        rideLength = length;
        rideFrom = rideMs = from;
        rideSwap = swap;
        rideHeld = false;
        rideAngle = 0f;
        CrossfadeLog.info("seek bar marks: the sparkle of " + id + " rides to its bass swap at "
                + TrackLibrary.clock(swap / 1000.0) + String.format(java.util.Locale.US, ", the bar at %s of %s",
                TrackLibrary.clock(barPosition / 1000.0), TrackLibrary.clock(barLength / 1000.0)));
    }

    private static float flashAlpha(long elapsedMs) {
        if (elapsedMs < FLASH_HOLD_MS) return 1f;
        float x = (elapsedMs - FLASH_HOLD_MS) / FLASH_FADE_MS;
        return x >= 1f ? 0f : 1f - x * x;
    }

    private static float toward(float value, float target, float step) {
        return value < target ? Math.min(target, value + step) : Math.max(target, value - step);
    }

    private static void marquee(Canvas canvas, Rect rect, float from, float to, float density) {
        band.set(from, rect.top, to, rect.bottom);
        float h = band.height();
        if (from != shaderFrom || to != shaderTo) {
            shaderFrom = from;
            shaderTo = to;
            stripes.setShader(new LinearGradient(from, 0, from + (to - from) * MARQUEE_FADE, 0,
                    STRIPE_COLOR & 0x00FFFFFF, STRIPE_COLOR, Shader.TileMode.CLAMP));
        }
        stripes.setAlpha(Math.round(255 * marqueeAlpha));
        float stripe = STRIPE_DP * density, period = PERIOD_DP * density, slant = SLANT_DP * density;
        float shift = (SystemClock.uptimeMillis() * SPEED_DP_PER_S * density / 1000f) % period;
        path.rewind();
        for (float x = from - period - slant + shift; x < to; x += period) {
            path.moveTo(x, band.bottom);
            path.lineTo(x + stripe, band.bottom);
            path.lineTo(x + stripe + slant, band.top);
            path.lineTo(x + slant, band.top);
            path.close();
        }
        clip.rewind();
        clip.addRoundRect(band, h / 2f, h / 2f, Path.Direction.CW);
        int save = canvas.save();
        canvas.clipPath(clip);
        canvas.drawPath(path, stripes);
        canvas.restoreToCount(save);
    }
}
