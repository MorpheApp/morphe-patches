/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import androidx.annotation.Nullable;

import app.morphe.extension.youtube.settings.Settings;

/**
 * Java side access to the restart-scoped Captions flags. Unit tests cannot load
 * {@link Settings}, so they install an override before any caption code runs.
 */
public final class CaptionsActive {
    @Nullable
    private static volatile Boolean captionsOverride;
    @Nullable
    private static volatile Boolean morpheStyleOverride;

    private CaptionsActive() {
    }

    public static boolean captions() {
        Boolean override = captionsOverride;
        return override != null ? override : Settings.CAPTIONS_ACTIVE;
    }

    public static boolean morpheStyle() {
        Boolean override = morpheStyleOverride;
        return override != null ? override : Settings.MORPHE_CAPTION_STYLE_ACTIVE;
    }

    /** Unit tests only. */
    static void overrideForTest(@Nullable Boolean captions, @Nullable Boolean morpheStyle) {
        captionsOverride = captions;
        morpheStyleOverride = morpheStyle;
    }
}
