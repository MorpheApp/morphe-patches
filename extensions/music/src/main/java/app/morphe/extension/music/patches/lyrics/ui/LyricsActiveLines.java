/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2269
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import app.morphe.extension.music.patches.lyrics.derive.LyricsTuningConfig;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.LyricsRetiming;
import app.morphe.extension.music.patches.lyrics.model.Word;

final class LyricsActiveLines {

    private LyricsActiveLines() {
    }

    static final long BG_LATE_START_MS = 550L;
    static final long BG_OPEN_LEAD_MS = 250L;
    static final long BG_EARLY_END_MS = 600L;
    static final long BG_LINGER_MS = 300L;

    // Captured so no view is read here.
    record LineSecondary(boolean isLineView, boolean isSecondary, int parentLineIndex) {
    }

    // Replaces direct view reads.
    record SecondaryMap(LineSecondary[] lines) {
    }

    record Context(List<LyricsRetiming.RetimedEntry> retimedLyrics,
                   long[] retimedAdjustedEndMax,
                   List<Boolean> lineIsBackground,
                   SecondaryMap secondary) {
    }

    static boolean isSecondaryLineAt(int index, Context ctx) {
        if (index <= 0) {
            return false;
        }
        LineSecondary[] lines = ctx.secondary().lines();
        if (index < lines.length && lines[index].isLineView()) {
            return lines[index].isSecondary() && lines[index].parentLineIndex() >= 0;
        }
        if (index < ctx.retimedLyrics().size()) {
            return ctx.retimedLyrics().get(index).isSecondary();
        }
        return index < ctx.lineIsBackground().size()
                && Boolean.TRUE.equals(ctx.lineIsBackground().get(index));
    }

    static int leadLineIndex(int index, Context ctx) {
        int lead = index;
        LineSecondary[] lines = ctx.secondary().lines();
        if (lead >= 0 && lead < lines.length
                && lines[lead].isLineView()
                && lines[lead].isSecondary() && lines[lead].parentLineIndex() >= 0) {
            lead = lines[lead].parentLineIndex();
        }
        while (lead > 0 && isSecondaryLineAt(lead, ctx)) {
            lead--;
        }
        return lead;
    }

    static List<Integer> leadLineIndices(Iterable<Integer> indices, Context ctx) {
        Set<Integer> leads = new TreeSet<>();
        for (int idx : indices) {
            final int lead = leadLineIndex(idx, ctx);
            if (lead >= 0 && lead < ctx.retimedLyrics().size()) {
                leads.add(lead);
            }
        }
        return new ArrayList<>(leads);
    }

    static Set<Integer> computeActiveLines(long currentTimeMs, Context ctx) {
        List<LyricsRetiming.RetimedEntry> retimed = ctx.retimedLyrics();
        if (retimed.isEmpty()) {
            return Collections.emptySet();
        }
        final long scanTime = currentTimeMs + LyricsTuningConfig.get().scroll().highlightLookAheadMs();
        // End a line at the real time: look-ahead would cut ~190ms off an overlapping line's last word.
        List<Integer> scanned = new ArrayList<>(LyricsRetiming.findActiveRetimedLineIndices(
                retimed, ctx.retimedAdjustedEndMax(), currentTimeMs, 0L));
        final int nextStarted = LyricsRetiming.findLastStartedLineIndex(retimed, scanTime);
        // Only look ahead to a line that has not really ended yet; otherwise a finished line
        // stays lit during the pause before the next one starts.
        if (nextStarted >= 0 && !scanned.contains(nextStarted)
                && currentTimeMs <= retimed.get(nextStarted).effectiveEndMs()) {
            scanned.add(nextStarted);
            Collections.sort(scanned);
        }
        Set<Integer> set = new TreeSet<>(scanned);
        for (int i : scanned) {
            final int lead = leadLineIndex(i, ctx);
            if (lead >= 0) {
                set.add(lead);
            }
        }

        LineSecondary[] secLines = ctx.secondary().lines();
        for (int i = 0; i < secLines.length; i++) {
            LineSecondary line = secLines[i];
            if (!line.isLineView() || !line.isSecondary()) {
                continue;
            }
            final int pIdx = line.parentLineIndex();
            if (pIdx < 0 || !set.contains(pIdx)) {
                continue;
            }
            boolean shouldActivateSec = true;
            if (i < retimed.size() && pIdx < retimed.size()) {
                LyricsRetiming.RetimedEntry secEntry = retimed.get(i);
                LyricsRetiming.RetimedEntry parEntry = retimed.get(pIdx);
                if (secEntry.startMs() > parEntry.startMs() + BG_LATE_START_MS
                        && scanTime < secEntry.startMs() - BG_OPEN_LEAD_MS) {
                    // Late vocal opens only shortly before it is sung.
                    shouldActivateSec = false;
                } else if (secEntry.actualEndTimeMs() > secEntry.startMs()
                        && secEntry.actualEndTimeMs() < parEntry.actualEndTimeMs() - BG_EARLY_END_MS
                        && currentTimeMs > secEntry.actualEndTimeMs() + BG_LINGER_MS) {
                    // Early-ended vocal closes again after it ends.
                    shouldActivateSec = false;
                }
            }
            if (shouldActivateSec) {
                set.add(i);
            } else {
                set.remove(i);
            }
        }
        trimConsecutiveBackgroundOverlap(set, currentTimeMs, ctx);
        return set;
    }

    /** Swaps brief sequential background-vocal transitions atomically while keeping genuine overlaps active. */
    private static void trimConsecutiveBackgroundOverlap(
            Set<Integer> activeSet, long currentTimeMs, Context ctx) {
        List<Integer> activeLeads = leadLineIndices(activeSet, ctx);
        if (activeLeads.size() < 2) {
            return;
        }
        boolean anyHasBg = false;
        for (int lead : activeLeads) {
            if (!secondaryIndicesOf(lead, ctx).isEmpty()) {
                anyHasBg = true;
                break;
            }
        }
        if (!anyHasBg) {
            return;
        }

        final int lastLead = activeLeads.get(activeLeads.size() - 1);
        final int prevLead = activeLeads.get(activeLeads.size() - 2);
        final boolean isConsecutive = areConsecutiveLeadLines(prevLead, lastLead, ctx);
        final boolean prevHasBg = !secondaryIndicesOf(prevLead, ctx).isEmpty();
        final boolean lastHasBg = !secondaryIndicesOf(lastLead, ctx).isEmpty();
        final boolean keepPrev = isConsecutive
                && (!prevHasBg || !lastHasBg
                    || hasGenuineOverlapWithNext(prevLead, lastLead, ctx)
                    || (!hasActiveMainVocals(prevLead, currentTimeMs, ctx)
                        && hasTrailingBgEcho(prevLead, lastLead, currentTimeMs, ctx)
                        && !isLineSyncedLookAheadHandoff(prevLead, lastLead, currentTimeMs, ctx)));

        activeSet.removeIf(idx -> {
            final int lead = leadLineIndex(idx, ctx);
            if (lead == lastLead) {
                return false;
            }
            if (keepPrev && lead == prevLead) {
                return false;
            }
            return !hasGenuineOverlapWithNext(lead, lastLead, ctx);
        });
    }

    private static boolean hasGenuineOverlapWithNext(int prevLead, int lastLead, Context ctx) {
        List<LyricsRetiming.RetimedEntry> retimed = ctx.retimedLyrics();
        if (prevLead < 0 || prevLead >= retimed.size()) {
            return false;
        }
        return groupActualEndMs(prevLead, ctx) - retimed.get(lastLead).startMs()
                > LyricsRetiming.RETIMING_OVERLAP_THRESHOLD_MS;
    }

    /** {@return the background vocal lines of a lead line, which come before the next lead line} */
    private static List<Integer> secondaryIndicesOf(int leadIdx, Context ctx) {
        LineSecondary[] secLines = ctx.secondary().lines();
        final int limit = Math.max(secLines.length, ctx.retimedLyrics().size());
        List<Integer> result = new ArrayList<>();
        for (int i = leadIdx + 1; i < limit; i++) {
            if (!isSecondaryLineAt(i, ctx)) {
                if (i < secLines.length && secLines[i].isLineView() && !secLines[i].isSecondary()) {
                    break;
                }
                continue;
            }
            if (leadLineIndex(i, ctx) == leadIdx) {
                result.add(i);
            }
        }
        return result;
    }

    /** {@return when the lead line or the last of its background vocals really ends} */
    private static long groupActualEndMs(int leadIdx, Context ctx) {
        List<LyricsRetiming.RetimedEntry> retimed = ctx.retimedLyrics();
        long endMs = retimed.get(leadIdx).actualEndTimeMs();
        for (int i : secondaryIndicesOf(leadIdx, ctx)) {
            if (i < retimed.size()) {
                endMs = Math.max(endMs, retimed.get(i).actualEndTimeMs());
            }
        }
        return endMs;
    }

    private static boolean areConsecutiveLeadLines(int prevLead, int lastLead, Context ctx) {
        if (lastLead <= prevLead) {
            return false;
        }
        for (int i = prevLead + 1; i < lastLead; i++) {
            if (!isSecondaryLineAt(i, ctx)) {
                return false;
            }
        }
        return true;
    }

    private static boolean hasActiveMainVocals(int leadIdx, long currentTimeMs, Context ctx) {
        List<Word> words = ctx.retimedLyrics().get(leadIdx).line().words();
        if (words == null) {
            return false;
        }
        for (Word w : words) {
            if (currentTimeMs >= w.startMs() && currentTimeMs < w.endMs()) {
                return true;
            }
        }
        return false;
    }

    /** {@return whether a background vocal of prevLead is still sung after its main words ended} */
    private static boolean hasTrailingBgEcho(
            int prevLead, int lastLead, long currentTimeMs, Context ctx) {
        List<LyricsRetiming.RetimedEntry> retimed = ctx.retimedLyrics();
        List<Word> words = retimed.get(prevLead).line().words();
        if (words == null || words.isEmpty()) {
            return false;
        }
        // Keep trailing secondary vocals open only when main words finished before lastLead entered look-ahead.
        final long nextEnterMs = retimed.get(lastLead).startMs() - LyricsTuningConfig.get().scroll().highlightLookAheadMs();
        if (words.get(words.size() - 1).endMs() > nextEnterMs) {
            return false;
        }
        for (int i : secondaryIndicesOf(prevLead, ctx)) {
            if (i < retimed.size()) {
                LyricsRetiming.RetimedEntry sec = retimed.get(i);
                if (currentTimeMs >= sec.startMs() && currentTimeMs < sec.actualEndTimeMs()) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isLineSyncedLookAheadHandoff(
            int prevLead, int lastLead, long currentTimeMs, Context ctx) {
        List<LyricsRetiming.RetimedEntry> retimed = ctx.retimedLyrics();
        List<Word> prevWords = retimed.get(prevLead).line().words();
        if (prevWords != null && !prevWords.isEmpty()) {
            return false;
        }
        // Without word timings, drop prevLead once look-ahead pre-lights lastLead.
        return currentTimeMs >= retimed.get(lastLead).startMs() - LyricsTuningConfig.get().scroll().highlightLookAheadMs();
    }

    static int computePrimaryActiveIndex(Set<Integer> activeSet, long currentTimeMs,
                                         Context ctx, int previousPrimaryActiveIndex) {
        List<LyricsRetiming.RetimedEntry> retimed = ctx.retimedLyrics();
        if (retimed.isEmpty()) {
            return -1;
        }
        final int idx = leadLineIndex(LyricsRetiming.calculatePrimaryRetimedLineIndex(
                        retimed, leadLineIndices(activeSet, ctx), currentTimeMs, previousPrimaryActiveIndex),
                ctx);
        return Math.max(0, idx);
    }

    static long lineEndMs(List<LyricsLine> lines, int index, long lastWordEndMs, Context ctx) {
        long end = lines.get(index).endTimeMs();
        if (lastWordEndMs != LyricsLine.NO_TIME) {
            end = (end == LyricsLine.NO_TIME) ? lastWordEndMs : Math.max(end, lastWordEndMs);
        }
        if (end == LyricsLine.NO_TIME && index < ctx.retimedLyrics().size()) {
            end = ctx.retimedLyrics().get(index).actualEndTimeMs();
        }
        if (end == LyricsLine.NO_TIME) {
            end = (index + 1 < lines.size()) ? lines.get(index + 1).startTimeMs() : Long.MAX_VALUE;
        }
        return end;
    }

    static long currentPauseAfterLineMs(long pos, int refIdx, Context ctx) {
        List<LyricsRetiming.RetimedEntry> retimed = ctx.retimedLyrics();
        if (retimed.isEmpty()) {
            return Long.MIN_VALUE;
        }
        List<Integer> curActive = LyricsRetiming.findActiveRetimedLineIndices(
                retimed, ctx.retimedAdjustedEndMax(), pos, 0L);
        final int currentIdx = leadLineIndex(LyricsRetiming.calculatePrimaryRetimedLineIndex(
                retimed, curActive, pos, Math.max(0, refIdx)), ctx);
        if (currentIdx < 0 || currentIdx >= retimed.size()) {
            return Long.MIN_VALUE;
        }
        long rawEnd = retimed.get(currentIdx).actualEndTimeMs();
        int nextMainIdx = currentIdx + 1;
        while (nextMainIdx < retimed.size() && isSecondaryLineAt(nextMainIdx, ctx)) {
            rawEnd = Math.max(rawEnd, retimed.get(nextMainIdx).actualEndTimeMs());
            nextMainIdx++;
        }
        return nextMainIdx < retimed.size()
                ? retimed.get(nextMainIdx).startMs() - rawEnd
                : Long.MIN_VALUE;
    }
}
