/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6085
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.ambientlight;

import androidx.annotation.Nullable;

import java.util.Arrays;

import app.morphe.extension.youtube.ambientlight.AmbientLightController.AmbientPlacement;
import app.morphe.extension.youtube.shared.PlayerType;

/**
 * Pure placement, fade-curve, Litho color, geometry, and UI-thread scan scheduling rules for
 * Enhanced Ambient mode, separated from Android View/EGL state so they can be verified and
 * benchmarked directly by JVM unit tests.
 */
final class AmbientLightPolicy {
    static final int DIMMED_STRENGTH = 64;
    static final int FULL_STRENGTH = 256;
    /** Smooth fade-in duration when a video's first ambient light frame appears. */
    static final long ENTRY_FADE_DURATION_MS = 320;

    static final int LITHO_KEEP_ORIGINAL = 0;
    static final int LITHO_APPLY_SEE_THROUGH = 1;
    static final int LITHO_DEFER_PENDING = 2;

    private AmbientLightPolicy() {
    }

    /**
     * Decides whether Enhanced Ambient mode should be active for a given placement preference,
     * current {@link PlayerType}, and whether the light is already running.
     */
    static boolean allowsPlacement(AmbientPlacement placement, PlayerType type, boolean currentlyActive) {
        return switch (placement) {
            case EVERYWHERE -> type == PlayerType.WATCH_WHILE_MAXIMIZED
                    || type == PlayerType.WATCH_WHILE_FULLSCREEN
                    || type == PlayerType.WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN
                    || type == PlayerType.WATCH_WHILE_SLIDING_MINIMIZED_MAXIMIZED;
            case WATCH_PAGE_ONLY -> type == PlayerType.WATCH_WHILE_MAXIMIZED
                    || type == PlayerType.WATCH_WHILE_SLIDING_MINIMIZED_MAXIMIZED
                    || (type == PlayerType.WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN && currentlyActive);
            case FULLSCREEN_ONLY -> type == PlayerType.WATCH_WHILE_FULLSCREEN
                    || (type == PlayerType.WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN && currentlyActive);
        };
    }

    /**
     * Combines user rest strength, scroll-dim level ({@link #DIMMED_STRENGTH}..{@link #FULL_STRENGTH}),
     * and entry fade-in alpha ({@code 0}..{@link #FULL_STRENGTH}).
     */
    static int computeShownStrength(int rest, int scrollStrength, int currentEntryAlpha) {
        final int low = Math.min(DIMMED_STRENGTH, rest);
        final int scrolled = low + (rest - low) * (scrollStrength - DIMMED_STRENGTH) / (FULL_STRENGTH - DIMMED_STRENGTH);
        return (scrolled * currentEntryAlpha + FULL_STRENGTH / 2) / FULL_STRENGTH;
    }

    /**
     * Smoothstep curve for the cold-start entry fade-in, returning {@code 0..FULL_STRENGTH}.
     */
    static int entryFadeAlpha(long elapsedMs) {
        if (elapsedMs <= 0) return 0;
        if (elapsedMs >= ENTRY_FADE_DURATION_MS) return FULL_STRENGTH;
        final float t = elapsedMs / (float) ENTRY_FADE_DURATION_MS;
        final float smooth = t * t * (3f - 2f * t);
        return Math.round(FULL_STRENGTH * smooth);
    }

    /**
     * Classifies what {@link AmbientLightController#getLithoColor} should do with a Litho drawable.
     */
    static int classifyLithoDrawable(int color, int boundsWidth, int boundsHeight,
                                     int maxButtonWidth, int maxButtonHeight,
                                     boolean inWatchWindow, int watchPageColor, int appPageColor) {
        final int replacement = AmbientLightMath.seeThroughColor(color, watchPageColor, appPageColor);
        if (replacement == color) return LITHO_KEEP_ORIGINAL;
        if (replacement == 0 && boundsWidth < maxButtonWidth && boundsHeight < maxButtonHeight) {
            return LITHO_KEEP_ORIGINAL;
        }
        return inWatchWindow ? LITHO_APPLY_SEE_THROUGH : LITHO_DEFER_PENDING;
    }

    /**
     * Computes the replacement ARGB color for a watch-page Litho drawable.
     * A transparent replacement preserves 1 LSB of RGB ({@code (watchPageColor & 0x00FFFFFF) | 1})
     * so Litho's ColorDrawable does not ignore {@code 0} on pure-black themes.
     */
    static int resolveLithoColor(int color, int boundsWidth, int boundsHeight,
                                 int maxButtonWidth, int maxButtonHeight,
                                 boolean inWatchWindow, int watchPageColor, int appPageColor) {
        final int replacement = AmbientLightMath.seeThroughColor(color, watchPageColor, appPageColor);
        if (replacement == color) return color;
        if (replacement == 0 && boundsWidth < maxButtonWidth && boundsHeight < maxButtonHeight) {
            return color;
        }
        if (!inWatchWindow) return color;
        return replacement == 0 ? (watchPageColor & 0x00FFFFFF) | 1 : replacement;
    }

    /**
     * @return True if {@code panelBounds} spans the player height and overlaps the player horizontally.
     */
    static boolean isValidPlayerPanel(int[] panelBounds, int playerLeft, int playerTop,
                                      int playerRight, int playerBottom) {
        return panelBounds[1] <= playerTop
                && panelBounds[3] >= playerBottom
                && panelBounds[0] < playerRight
                && panelBounds[2] > playerLeft
                && panelBounds[2] > panelBounds[0];
    }

    /**
     * @return True if a fullscreen player panel overlaps the video surface (e.g. zoomed/stretched video).
     */
    static boolean isPanelOverVideo(@Nullable int[] panel, int[] video) {
        return panel != null
                && panel[0] < video[2] && panel[2] > video[0]
                && panel[1] < video[3] && panel[3] > video[1];
    }

    static boolean isPanelAtEnd(int[] panel, int[] player) {
        return panel[0] + panel[2] >= player[0] + player[2];
    }

    /**
     * Dirty-gated + exponential-backoff scheduler for full depth-48 watch-page View-tree scans.
     * Reacts within {@link #DIRTY_THROTTLE_MS} when layout changes occur, while backing off from
     * {@link #INITIAL_IDLE_INTERVAL_MS} up to {@link #MAX_IDLE_INTERVAL_MS} during static playback.
     */
    static final class PageScanScheduler {
        static final long DIRTY_THROTTLE_MS = 1_000L;
        static final long INITIAL_IDLE_INTERVAL_MS = 2_000L;
        static final long MAX_IDLE_INTERVAL_MS = 16_000L;

        private long lastScanMs;
        private long idleIntervalMs = INITIAL_IDLE_INTERVAL_MS;
        private boolean hasScanned;
        private boolean layoutDirty = true;
        private boolean urgentDirty;

        void reset() {
            lastScanMs = 0L;
            idleIntervalMs = INITIAL_IDLE_INTERVAL_MS;
            hasScanned = false;
            layoutDirty = true;
            urgentDirty = false;
        }

        void markLayoutDirty() {
            layoutDirty = true;
        }

        void markUrgentDirty() {
            urgentDirty = true;
            layoutDirty = true;
        }

        boolean shouldScan(long nowMs, boolean forceImmediate) {
            if (!hasScanned || forceImmediate || urgentDirty) {
                return true;
            }
            final long elapsed = nowMs - lastScanMs;
            if (layoutDirty) {
                return elapsed >= DIRTY_THROTTLE_MS;
            }
            return elapsed >= idleIntervalMs;
        }

        void onScanCompleted(long nowMs, boolean changed) {
            lastScanMs = nowMs;
            hasScanned = true;
            urgentDirty = false;
            layoutDirty = false;
            idleIntervalMs = changed
                    ? INITIAL_IDLE_INTERVAL_MS
                    : Math.min(MAX_IDLE_INTERVAL_MS, idleIntervalMs * 2);
        }

        long currentIdleIntervalMs() {
            return idleIntervalMs;
        }
    }

    /**
     * Zero-allocation O(1) reference-identity tracker for visible list children and sticky headers,
     * replacing per-frame {@code O(N^2)} {@code ArrayList.contains} scans.
     * <p>
     * When the visible child sequence is unchanged between frames (static playback and intra-row
     * smooth scrolling), each item is verified in a single array-slot pointer comparison with zero
     * hash lookups and zero allocations. When children shift or recycle, a preallocated power-of-two
     * open-addressed identity hash table resolves membership in {@code O(1)} per item.
     */
    static final class IdentitySnapshot<T> {
        private Object[] prevItems = new Object[32];
        private int prevCount;
        private Object[] currItems = new Object[32];
        private int currCount;
        private Object[] hashTable = new Object[64];
        private boolean samePrefix = true;
        private boolean hashBuilt;

        void beginFrame() {
            Object[] swap = prevItems;
            prevItems = currItems;
            currItems = swap;
            prevCount = currCount;
            currCount = 0;
            samePrefix = true;
            hashBuilt = false;
        }

        /**
         * Records {@code item} as visible in the current frame.
         *
         * @return {@code true} if {@code item} was NOT visible in the previous frame.
         */
        boolean recordAndCheckIsNew(T item) {
            final int idx = currCount;
            if (idx == currItems.length) {
                currItems = Arrays.copyOf(currItems, idx * 2);
            }
            currItems[idx] = item;
            currCount = idx + 1;

            if (samePrefix) {
                if (idx < prevCount && prevItems[idx] == item) {
                    return false;
                }
                samePrefix = false;
            }
            if (prevCount == 0) {
                return true;
            }
            if (!hashBuilt) {
                buildPrevHash();
                hashBuilt = true;
            }
            return !containsInPrevHash(item);
        }

        void endFrame() {
            if (currCount < prevCount) {
                Arrays.fill(currItems, currCount, Math.min(prevCount, currItems.length), null);
            }
        }

        void clear() {
            Arrays.fill(prevItems, 0, prevCount, null);
            Arrays.fill(currItems, 0, currCount, null);
            Arrays.fill(hashTable, null);
            prevCount = 0;
            currCount = 0;
            samePrefix = true;
            hashBuilt = false;
        }

        private void buildPrevHash() {
            int cap = hashTable.length;
            while (cap < prevCount * 2) {
                cap <<= 1;
            }
            if (cap != hashTable.length) {
                hashTable = new Object[cap];
            } else {
                Arrays.fill(hashTable, null);
            }
            final int mask = cap - 1;
            for (int i = 0; i < prevCount; i++) {
                Object key = prevItems[i];
                if (key == null) continue;
                int slot = mixIdentity(key) & mask;
                while (hashTable[slot] != null && hashTable[slot] != key) {
                    slot = (slot + 1) & mask;
                }
                hashTable[slot] = key;
            }
        }

        private boolean containsInPrevHash(Object item) {
            final Object[] table = hashTable;
            final int mask = table.length - 1;
            int slot = mixIdentity(item) & mask;
            while (true) {
                final Object existing = table[slot];
                if (existing == item) return true;
                if (existing == null) return false;
                slot = (slot + 1) & mask;
            }
        }

        private static int mixIdentity(Object obj) {
            final int h = System.identityHashCode(obj);
            return h ^ (h >>> 16);
        }
    }
}
