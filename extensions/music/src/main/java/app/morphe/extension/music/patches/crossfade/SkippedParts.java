/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import android.graphics.Canvas;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.sponsorblock.MusicSponsorBlockConfig;
import app.morphe.extension.shared.sponsorblock.SegmentPlaybackController;
import app.morphe.extension.shared.sponsorblock.SegmentsAhead;
import app.morphe.extension.shared.sponsorblock.objects.SegmentCategory;
import app.morphe.extension.shared.sponsorblock.objects.SponsorSegment;

/** parts of the current and next song that sponsorblock skips, transitions treat them as not there */
public final class SkippedParts {
    // part this close to the end reaches it, no music left to go on to
    private static final long END_SLACK_MS = 2_000;
    private static final long MIN_SONG_MS = 30_000;
    private static final long START_SLACK_MS = 2_000;
    // longer skipped starts dont run under the song before, sponsorblock skips them
    static final long MAX_ENTRY_MS = 60_000;
    private static final long MIN_ENTRY_MS = 500;
    private static final long ENTRY_ROOM_MS = 35_000;
    private static final long ENTRY_CLEAR_MS = 20_000;

    private static boolean on() {
        return MusicSponsorBlockConfig.isPatchIncluded() && Settings.SB_ENABLED.get();
    }

    /** skipped parts of one song as sorted [start, end) pairs that dont touch */
    private static final class Parts {
        final String id;
        final long[][] ms;

        Parts(String id, long[][] ms) {
            this.id = id;
            this.ms = ms;
        }
    }

    private static final Parts NONE = new Parts("", new long[0][]);
    private static volatile Parts now = NONE, next = NONE;
    private static boolean failed;

    private SkippedParts() {
    }

    // screen can still show the song before
    private static String segmentsOf = "", lastSegmentsOf = "";
    @Nullable
    private static SponsorSegment[] segments, lastSegments;

    private static void keep(String id) {
        if (!id.equals(SegmentPlaybackController.getCurrentVideoId())) return;
        SponsorSegment[] s = SegmentPlaybackController.getSegments();
        if (!id.equals(segmentsOf)) {
            lastSegmentsOf = segmentsOf;
            lastSegments = segments;
            segmentsOf = id;
            segments = null;
        }
        if (s != null) segments = s;
    }

    /** Injection point. */
    public static boolean drawHeld(Canvas canvas) {
        if (!Engine.ENABLED) return false;
        try {
            PlayerOverlay.Hold hold = PlayerOverlay.current();
            if (hold == null) return false;
            SponsorSegment[] shown = hold.outId.equals(segmentsOf) ? segments : hold.outId.equals(lastSegmentsOf) ? lastSegments : null;
            SegmentPlaybackController.drawSegmentTimeBars(canvas, shown, hold.outLengthMs);
            return true;
        } catch (Exception e) {
            CrossfadeLog.error("drawHeld failed", e);
            return false;
        }
    }

    static boolean update(String id) {
        if (id == null || failed) return false;
        try {
            keep(id);
            if (on() && now.id.equals(id) && !id.equals(SegmentPlaybackController.getCurrentVideoId())) return false;
            long[][] ms = read(id);
            Parts was = now;
            if (was.id.equals(id) ? Arrays.deepEquals(was.ms, ms) : ms.length == 0 && was.ms.length == 0) {
                return false;
            }
            now = new Parts(id, ms);
            if (ms.length > 0) CrossfadeLog.info("skipped of " + id + ": " + describe(ms));
            else if (was.id.equals(id)) CrossfadeLog.info("skipped of " + id + ": nothing any more");
            return true;
        } catch (Throwable t) {
            failed = true;
            CrossfadeLog.error("skipped parts not read", t);
            return false;
        }
    }

    static boolean updateNext(@Nullable String id) {
        if (failed) return false;
        try {
            Parts was = next;
            if (id == null || !on()) {
                next = NONE;
                return was != NONE;
            }
            boolean same = was.id.equals(id);
            SponsorSegment[] segments = SegmentsAhead.of(id);
            if (segments == null) {
                if (same) return false;
                next = NONE;
                return was != NONE;
            }
            // an undone skip counts for that play, not the next
            long[][] ms = parts(segments, false);
            if (same && Arrays.deepEquals(was.ms, ms)) return false;
            next = new Parts(id, ms);
            if (ms.length > 0) CrossfadeLog.info("skipped of " + id + ", next: " + describe(ms));
            return ms.length > 0 || same;
        } catch (Throwable t) {
            failed = true;
            CrossfadeLog.error("skipped parts of the next song not read", t);
            return false;
        }
    }

    static boolean settled(String playing, @Nullable String next) {
        if (failed || !on()) return true;
        try {
            // current one's come from sponsorblock itself, which may not take it on, like offline
            boolean asks = playing.equals(SegmentPlaybackController.getCurrentVideoId());
            return !(asks && SegmentsAhead.pending(playing)) && (next == null || !SegmentsAhead.pending(next));
        } catch (Throwable t) {
            failed = true;
            CrossfadeLog.error("skipped parts not asked for", t);
            return true;
        }
    }

    private static long[][] read(String id) {
        if (!on() || !id.equals(SegmentPlaybackController.getCurrentVideoId())) return new long[0][];
        SponsorSegment[] segments = SegmentPlaybackController.getSegments();
        return segments == null ? new long[0][] : parts(segments, true);
    }

    private static long[][] parts(SponsorSegment[] segments, boolean playing) {
        List<long[]> parts = new ArrayList<>();
        for (SponsorSegment s : segments) {
            if (s.category == SegmentCategory.HIGHLIGHT || !s.shouldAutoSkip()) continue;
            if (playing && SegmentPlaybackController.isSkipUndone(s)) continue;
            parts.add(new long[]{s.start, s.end});
        }
        return merged(parts);
    }

    static long[][] merged(List<long[]> parts) {
        List<long[]> sorted = new ArrayList<>(parts);
        sorted.sort((a, b) -> Long.compare(a[0], b[0]));
        List<long[]> out = new ArrayList<>();
        for (long[] p : sorted) {
            if (p[1] <= p[0]) continue;
            long[] last = out.isEmpty() ? null : out.get(out.size() - 1);
            if (last != null && p[0] <= last[1]) last[1] = Math.max(last[1], p[1]);
            else out.add(p.clone());
        }
        return out.toArray(new long[0][]);
    }

    static long end(String id, long lengthMs) {
        Parts p = now;
        return p.id.equals(id) ? endOf(p.ms, lengthMs) : lengthMs;
    }

    static double silentFrom(String id, long lengthMs) {
        long end = lengthMs > 0 ? end(id, lengthMs) : lengthMs;
        return end < lengthMs ? end / 1000.0 : Double.POSITIVE_INFINITY;
    }

    static long endOf(long[][] parts, long lengthMs) {
        if (parts.length == 0) return lengthMs;
        long[] last = parts[parts.length - 1];
        return last[1] >= lengthMs - END_SLACK_MS && last[0] >= MIN_SONG_MS && last[0] < lengthMs ? last[0] : lengthMs;
    }

    static long startOf(long[][] parts) {
        long start = 0;
        for (long[] p : parts) {
            if (p[0] > start + START_SLACK_MS) break;
            start = Math.max(start, p[1]);
        }
        return start >= MIN_ENTRY_MS ? start : 0;
    }

    static long start(String id) {
        Parts p = now;
        return p.id.equals(id) ? startOf(p.ms) : 0;
    }

    static long nextStart(@Nullable String id) {
        Parts p = next;
        long start = p.id.equals(id) ? startOf(p.ms) : 0;
        return start <= MAX_ENTRY_MS ? start : 0;
    }

    static double entry(String outId, long outLengthMs, @Nullable String inId) {
        long start = nextStart(inId);
        if (start == 0) return 0;
        long end = end(outId, outLengthMs);
        return fitsUnder(start, end) && !within(outId, end - start - ENTRY_CLEAR_MS, end) ? start / 1000.0 : 0;
    }

    static boolean fitsUnder(long startMs, long outEndMs) {
        return outEndMs >= 2 * startMs + ENTRY_ROOM_MS;
    }

    static String key(String outId, String inId) {
        Parts o = now, i = next;
        return (o.id.equals(outId) ? describe(o.ms) : "") + "|" + (i.id.equals(inId) ? describe(i.ms) : "");
    }

    static boolean within(String id, long fromMs, long toMs) {
        Parts p = now;
        return p.id.equals(id) && overlaps(p.ms, fromMs, toMs);
    }

    static boolean overlaps(long[][] parts, long fromMs, long toMs) {
        for (long[] p : parts) if (p[0] < toMs && p[1] > fromMs) return true;
        return false;
    }

    private static String describe(long[][] ms) {
        StringBuilder b = new StringBuilder();
        for (long[] p : ms) {
            b.append(String.format(Locale.US, "%s%.1f-%.1f s", b.length() == 0 ? "" : ", ", p[0] / 1000.0, p[1] / 1000.0));
        }
        return b.toString();
    }
}
