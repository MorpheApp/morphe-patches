/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7303
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

/**
 * Position of a Classic miniplayer button. Overlay positions use physical left/right,
 * as the corner-resize gestures do, regardless of the app's layout direction.
 */
public enum ClassicMiniplayerButtonPosition {
    FOOTER(0, 0),
    TOP_LEFT(0, 0),
    TOP_LEFT_INSET(1, 0),
    TOP_RIGHT_INSET(2, 0),
    TOP_RIGHT(3, 0),
    MIDDLE_LEFT(0, 1),
    MIDDLE_RIGHT(3, 1),
    BOTTOM_LEFT(0, 2),
    BOTTOM_LEFT_INSET(1, 2),
    BOTTOM_RIGHT_INSET(2, 2),
    BOTTOM_RIGHT(3, 2);

    private final int horizontal;
    private final int vertical;

    ClassicMiniplayerButtonPosition(int horizontal, int vertical) {
        this.horizontal = horizontal;
        this.vertical = vertical;
    }

    record Bounds(int left, int top, int size) {
        boolean overlaps(Bounds other) {
            return size > 0 && other.size > 0
                    && left < other.left + other.size && other.left < left + size
                    && top < other.top + other.size && other.top < top + size;
        }
    }

    /**
     * Resolve duplicate saved positions without obscuring another control. Preserve every
     * distinct requested position first; move only duplicates to the nearest free anchor.
     * Does not rewrite anyone's saved preference.
     */
    private static List<ClassicMiniplayerButtonPosition> distinctPositions(
            List<ClassicMiniplayerButtonPosition> requested) {
        var used = EnumSet.of(FOOTER);
        var resolved = new ArrayList<ClassicMiniplayerButtonPosition>(requested.size());
        for (var position : requested) {
            resolved.add(used.add(position) ? position : null);
        }
        for (int i = 0; i < resolved.size(); i++) {
            if (resolved.get(i) != null) continue;
            var wanted = requested.get(i);
            ClassicMiniplayerButtonPosition best = null;
            double bestDistance = Double.POSITIVE_INFINITY;
            for (var candidate : values()) {
                if (used.contains(candidate)) continue;
                // Stable as the miniplayer is resized. Prefer another inset when a
                // button was deliberately moved away from a corner.
                double dx = (candidate.horizontal - wanted.horizontal) / 3.0;
                double dy = (candidate.vertical - wanted.vertical) / 2.0;
                double distance = dx * dx + dy * dy;
                if (!wanted.isCorner() && candidate.isCorner()) distance += 2;
                if (distance < bestDistance) {
                    bestDistance = distance;
                    best = candidate;
                }
            }
            if (best == null) throw new IllegalArgumentException("Too many overlay buttons");
            used.add(best);
            resolved.set(i, best);
        }
        return resolved;
    }

    private boolean isCorner() {
        return (horizontal == 0 || horizontal == 3) && vertical != 1;
    }

    private Bounds bounds(int width, int height, int size, int gap) {
        int freeX = width - size;
        int freeY = height - size;
        // One button width inward, plus a small gap. Compress the inset when the
        // video is narrow, keeping the left/right inset anchors distinct.
        int inset = Math.min(freeX / 3, size + gap);
        int left = switch (horizontal) {
            case 0 -> 0;
            case 1 -> inset;
            case 2 -> freeX - inset;
            default -> freeX;
        };
        int top = switch (vertical) {
            case 0 -> 0;
            case 1 -> freeY / 2;
            default -> freeY;
        };
        return new Bounds(left, top, size);
    }

    /**
     * Fit the visible overlay buttons into the video, including a very short video above
     * the keyboard. Shrink only as much as needed to keep their touch targets separate.
     */
    static List<Bounds> layout(List<ClassicMiniplayerButtonPosition> requested,
                               int width, int height, int preferredSize, int gap) {
        if (requested.contains(FOOTER)) throw new IllegalArgumentException("Footer button in overlay");
        width = Math.max(0, width);
        height = Math.max(0, height);
        var positions = distinctPositions(requested);
        // Preserve the original corner-button sizing rule when no new positions conflict.
        int size = Math.max(0, Math.min(preferredSize, Math.min(width, height) / 2));
        var result = new ArrayList<Bounds>(positions.size());
        while (true) {
            result.clear();
            boolean overlaps = false;
            for (var position : positions) {
                var bounds = position.bounds(width, height, size, gap);
                for (var previous : result) {
                    if (bounds.overlaps(previous)) overlaps = true;
                }
                result.add(bounds);
            }
            if (!overlaps || size == 0) return result;
            size--;
        }
    }
}
