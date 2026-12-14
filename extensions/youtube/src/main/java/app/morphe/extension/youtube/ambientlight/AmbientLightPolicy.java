/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6085
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.ambientlight;

import app.morphe.extension.youtube.ambientlight.AmbientLightController.AmbientPlacement;
import app.morphe.extension.youtube.shared.PlayerType;

/**
 * Pure placement and fade-curve rules for Enhanced Ambient mode, separated from Android View/EGL
 * state so they can be verified directly by JVM unit tests.
 */
final class AmbientLightPolicy {
    static final int DIMMED_STRENGTH = 64;
    static final int FULL_STRENGTH = 256;
    /** Smooth fade-in duration when a video's first ambient light frame appears. */
    static final long ENTRY_FADE_DURATION_MS = 320;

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
}
