/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/4376
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

/** Keeps bilingual native windows in language order, retaining each effect layer. */
@SuppressWarnings("unused")
final class NativeCaptionPlacement {
    record Bounds(int left, int top, int right, int bottom) {
        boolean overlaps(Bounds other) {
            return left < other.right && right > other.left && top < other.bottom && bottom > other.top;
        }

        /** Outward rounding keeps fractional translations, scales and noncentral pivots apart. */
        static Bounds of(View view) {
            final float x = CaptionPresentation.x(view) + view.getPivotX() * (1 - view.getScaleX());
            final float y = CaptionPresentation.y(view) + view.getPivotY() * (1 - view.getScaleY());
            return new Bounds((int) Math.floor(x), (int) Math.floor(y),
                    (int) Math.ceil(x + view.getWidth() * view.getScaleX()),
                    (int) Math.ceil(y + view.getHeight() * view.getScaleY()));
        }
    }

    record Placement(int[] offsets, int[] primaryOffsets) {}

    private static final class Lane {
        final List<View> views = new ArrayList<>(1);
        final List<Bounds> windows = new ArrayList<>(1);
        boolean fixed;
        boolean unsupported;
        int dx;

        void add(View view) {
            views.add(view);
            windows.add(Bounds.of(view));
            fixed |= !CaptionPosition.hasDefaultPlacement(view);
            unsupported |= view.getRotation() != 0 || view.getRotationX() != 0 || view.getRotationY() != 0
                    || view.getScaleX() <= 0 || view.getScaleY() <= 0;
        }

        void fitWidth(int left, int right, boolean companion) {
            int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
            for (Bounds w : windows) {
                min = Math.min(min, w.left);
                max = Math.max(max, w.right);
            }
            dx = fixed || unsupported ? 0 : CaptionViewportPolicy.fitOffset(min, max, left, right);
            if (dx != 0) windows.replaceAll(w -> new Bounds(w.left + dx, w.top, w.right + dx, w.bottom));
            if (companion && (min + dx < left || max + dx > right)) unsupported = true;
        }

        void placeAlone(int top, int bottom, boolean companion, int lowerGap) {
            int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
            for (Bounds w : windows) {
                min = Math.min(min, w.top);
                max = Math.max(max, w.bottom);
            }
            int dy = fixed || unsupported ? 0 : CaptionViewportPolicy.fitOffset(min, max, top, bottom);
            if (lowerGap >= 0 && !fixed && !unsupported && windows.size() == 1)
                dy = reserveBelow(dy, min, top, max - min + lowerGap);
            final boolean hidden = companion && (unsupported || min + dy < top || max + dy > bottom);
            for (View view : views) CaptionPresentation.adjust(view, dx, dy, hidden);
        }

        void place(@Nullable int[] offsets, boolean hidden) {
            for (int i = 0; i < views.size(); i++)
                CaptionPresentation.adjust(views.get(i), dx, offsets == null ? 0 : offsets[i], hidden);
        }
    }

    /** Never move a solitary upper lane out of bounds just to anticipate another lane. */
    static int reserveBelow(int dy, int y, int top, int space) {
        return space > 0 && y + dy - top >= space ? dy - space : dy;
    }

    /** A taller late companion can occupy spare space only inside the safe area. */
    static int fitReservation(int dy, Bounds bounds, int top, int bottom, int shift) {
        if (shift > 0) return dy + Math.min(shift, Math.max(0, bottom - bounds.bottom - dy));
        return reserveBelow(dy, bounds.top, top, -shift);
    }

    static void afterLayout(ViewGroup parent, CaptionViewportPolicy.Bounds area, boolean compact) {
        final int left = (int) Math.ceil(area.left()), right = (int) Math.floor(area.right());
        final int top = (int) Math.ceil(area.top()), bottom = (int) Math.floor(area.bottom());
        Lane first = null, second = null;
        CaptionTracks.MergedOutput merge = null;
        UploadedCaptionPair timelines = null;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View view = parent.getChildAt(i);
            if (view.getVisibility() != View.VISIBLE || view.getWidth() <= 0 || view.getHeight() <= 0
                    || !(view instanceof StableCaptionBlocks.Window window)
                    || !(window.patch_getCaptionCue() instanceof StableCaptionBlocks.Cue cue)) continue;
            if (!cue.patch_isCaptionVisible()) continue;
            var frame = cue.patch_getBlockFrame();
            if (frame == null || frame.state.nativePair == null) {
                if ((compact || DualCaptionOverlay.active(view)) && CaptionPosition.hasDefaultPlacement(view)) {
                    Bounds bounds = Bounds.of(view);
                    int dy = CaptionViewportPolicy.fitOffset(bounds.top, bounds.bottom, top, bottom);
                    if (!compact && CaptionPosition.position() < 0)
                        dy = fitReservation(dy, bounds, top, bottom,
                                Math.round(DualCaptionOverlay.reservationOffset(view, 0)));
                    CaptionPresentation.adjust(view, CaptionViewportPolicy.fitOffset(bounds.left, bounds.right,
                            left, right), dy, false);
                }
                continue;
            }
            if (merge == null) merge = CaptionTracks.mergedOutput();
            if (!merge.contains(frame)) {
                CaptionPresentation.adjust(view, 0, 0, true);
                continue;
            }
            if (!frame.nativeStyle && !DualCaptionOverlay.hasText(view)) continue;
            // The delivery slots omit a reused primary. Only the installed pair knows both timelines.
            timelines = frame.state.nativePair.tracks;
            if (frame.secondaryNativeCaption()) {
                if (second == null) second = new Lane();
                second.add(view);
            } else {
                if (first == null) first = new Lane();
                first.add(view);
            }
        }
        if (merge != null && !merge.canPresent()) {
            if (first != null) first.place(null, true);
            if (second != null) second.place(null, true);
            return;
        }
        // Each source owns its intentional gaps. An active companion can stand alone.
        if (first != null) first.fitWidth(left, right, false);
        if (second != null) second.fitWidth(left, right, true);
        if (timelines == null) return;
        float density = parent.getResources().getDisplayMetrics().density;
        int gap = Math.max(1, Math.round(2 * density));
        final boolean custom = (first == null || !first.fixed) && (second == null || !second.fixed)
                && CaptionProfiles.independent();
        if (custom) gap = CaptionProfiles.gapPixels(CaptionProfiles.gap(), density, gap);
        final boolean below = custom && CaptionProfiles.primaryBelow();
        if (first == null || second == null) {
            final boolean companion = first == null;
            Lane solo = companion ? second : first;
            final boolean reserve = companion == below && !compact && timelines.first() != null && timelines.second() != null
                    && CaptionPosition.position() < 0;
            solo.placeAlone(top, bottom, companion, reserve ? gap : -1);
            return;
        }
        Placement fit = first.unsupported || second.unsupported ? null
                : fitLanguages(first.windows, second.windows, top, bottom, gap,
                        below, first.fixed, second.fixed);
        if (fit != null) first.place(fit.primaryOffsets, false);
        else first.placeAlone(top, bottom, false, -1);
        second.place(fit == null ? null : fit.offsets, fit == null);
    }

    /** Null withholds only the companion. Neither role is resized, and protected anchors never move. */
    @Nullable
    static Placement fitLanguages(List<Bounds> first, List<Bounds> second, int top, int bottom, int gap,
                                  boolean primaryBelow, boolean fixedFirst, boolean fixedSecond) {
        // An authored companion has the same visibility contract alone and beside a primary.
        if (fixedSecond) for (Bounds window : second) {
            if (window.top < top || window.bottom > bottom) return null;
        }
        if (fixedFirst && fixedSecond) {
            for (Bounds a : first) for (Bounds b : second) if (a.overlaps(b)) return null;
            return new Placement(new int[second.size()], new int[first.size()]);
        }
        List<Bounds> upper = primaryBelow ? second : first, lower = primaryBelow ? first : second;
        final int fixed = fixedFirst ? (primaryBelow ? 1 : 0) : fixedSecond ? (primaryBelow ? 0 : 1) : -1;
        Placement placed = ordered(upper, lower, top, bottom, gap, fixed);
        if (placed == null && fixed >= 0) {
            placed = ordered(lower, upper, top, bottom, gap, 1 - fixed);
            primaryBelow = !primaryBelow;
        }
        return placed == null || !primaryBelow ? placed : new Placement(placed.primaryOffsets, placed.offsets);
    }

    /** Constant work for the common dialogue pair. The multi-window solver also preserves effect groups. */
    @Nullable
    private static Placement single(Bounds a, Bounds b, int top, int bottom, int gap, int fixed) {
        final int minA = fixed == 0 ? 0 : top - a.top;
        int maxA = fixed == 0 ? 0 : bottom - a.bottom;
        int minB = fixed == 1 ? 0 : top - b.top;
        final int maxB = fixed == 1 ? 0 : bottom - b.bottom;
        final boolean related = a.left < b.right && b.left < a.right;
        if (related) {
            if (fixed < 0 && !CaptionViewportPolicy.fitsLanes(a.bottom - a.top, b.bottom - b.top, gap, bottom - top))
                return null;
            // Keep the lower dialogue window on its native baseline. Move it down only
            // when the upper one cannot clear it without leaving the viewport.
            final int distance = a.bottom + gap - b.top;
            maxA = Math.min(maxA, maxB - distance);
            if (fixed < 0 && a.bottom == b.bottom) maxA = Math.min(maxA, Math.max(minA, -distance));
        }
        final int dyA = Math.max(minA, Math.min(0, maxA));
        if (related) minB = Math.max(minB, a.bottom + dyA + gap - b.top);
        if (minA > maxA || minB > maxB) return null;
        return new Placement(new int[]{Math.max(minB, Math.min(0, maxB))}, new int[]{dyA});
    }

    private record Relation(int before, int after, int distance) {}

    @Nullable
    private static Placement ordered(List<Bounds> primary, List<Bounds> secondary,
                                     int top, int bottom, int gap, int fixedLanguage) {
        if (primary.size() == 1 && secondary.size() == 1)
            return single(primary.get(0), secondary.get(0), top, bottom, gap, fixedLanguage);
        // Zero movement already satisfies every constraint if both stacks fit and are separated.
        int upperBottom = top, lowerTop = bottom;
        for (Bounds window : primary) {
            if (window.top < top) { upperBottom = bottom; break; }
            upperBottom = Math.max(upperBottom, window.bottom);
        }
        for (Bounds window : secondary) {
            if (window.bottom > bottom) { lowerTop = top; break; }
            lowerTop = Math.min(lowerTop, window.top);
        }
        if (upperBottom < bottom && lowerTop > top && lowerTop - upperBottom >= gap)
            return new Placement(new int[secondary.size()], new int[primary.size()]);

        List<Bounds> windows = new ArrayList<>(primary);
        windows.addAll(secondary);
        List<List<Integer>> groups = groups(primary);
        for (List<Integer> group : groups(secondary)) {
            List<Integer> indices = new ArrayList<>();
            for (int i : group) indices.add(i + primary.size());
            groups.add(indices);
        }
        int count = groups.size();
        int[] ids = new int[windows.size()], lower = new int[count], upper = new int[count];
        for (int g = 0; g < count; g++) {
            lower[g] = Integer.MIN_VALUE;
            upper[g] = Integer.MAX_VALUE;
            for (int i : groups.get(g)) {
                ids[i] = g;
                lower[g] = Math.max(lower[g], top - windows.get(i).top);
                upper[g] = Math.min(upper[g], bottom - windows.get(i).bottom);
            }
            int language = groups.get(g).get(0) < primary.size() ? 0 : 1;
            if (language == fixedLanguage) lower[g] = upper[g] = 0;
            if (lower[g] > upper[g]) return null;
        }
        List<Relation> relations = new ArrayList<>();
        for (int i = 0; i < windows.size(); i++) for (int j = i + 1; j < windows.size(); j++) {
            Bounds a = windows.get(i), b = windows.get(j);
            if (ids[i] == ids[j] || a.left >= b.right || a.right <= b.left) continue;
            if (i < primary.size() && j >= primary.size()) {
                relations.add(new Relation(ids[i], ids[j], a.bottom + gap - b.top));
            } else if (a.bottom <= b.top) {
                relations.add(new Relation(ids[i], ids[j], a.bottom - b.top));
            } else if (b.bottom <= a.top) {
                relations.add(new Relation(ids[j], ids[i], b.bottom - a.top));
            }
        }
        // Reserve room from the bottom upwards, including other windows of the same language.
        for (int pass = 0; pass < count; pass++) {
            boolean changed = false;
            for (Relation r : relations) {
                int limit = upper[r.after] - r.distance;
                if (upper[r.before] <= limit) continue;
                upper[r.before] = limit;
                if (limit < lower[r.before]) return null;
                changed = true;
            }
            if (!changed) break;
            if (pass == count - 1) return null;
        }
        int[] offsets = new int[count];
        for (int i = 0; i < count; i++) offsets[i] = Math.max(lower[i], Math.min(0, upper[i]));
        // Keep authored positions where possible, moving later windows only as far as required.
        for (int pass = 0; pass < count; pass++) {
            boolean changed = false;
            for (Relation r : relations) {
                int position = offsets[r.before] + r.distance;
                if (offsets[r.after] >= position) continue;
                if (position > upper[r.after]) return null;
                offsets[r.after] = position;
                changed = true;
            }
            if (!changed) break;
            if (pass == count - 1) return null;
        }
        int[] first = new int[primary.size()], second = new int[secondary.size()];
        for (int i = 0; i < first.length; i++) first[i] = offsets[ids[i]];
        for (int i = 0; i < second.length; i++) second[i] = offsets[ids[i + first.length]];
        return new Placement(second, first);
    }

    private static List<List<Integer>> groups(List<Bounds> windows) {
        List<List<Integer>> result = new ArrayList<>();
        boolean[] visited = new boolean[windows.size()];
        for (int start = 0; start < windows.size(); start++) {
            if (visited[start]) continue;
            List<Integer> group = new ArrayList<>();
            result.add(group);
            group.add(start);
            visited[start] = true;
            for (int index = 0; index < group.size(); index++) {
                Bounds member = windows.get(group.get(index));
                for (int next = 0; next < windows.size(); next++) {
                    if (!visited[next] && member.overlaps(windows.get(next))) {
                        visited[next] = true;
                        group.add(next);
                    }
                }
            }
        }
        return result;
    }
}
