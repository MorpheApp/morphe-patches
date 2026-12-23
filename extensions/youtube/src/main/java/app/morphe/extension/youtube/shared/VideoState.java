/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.shared;

import androidx.annotation.Nullable;

/**
 * VideoState playback state.
 */
public enum VideoState {
    NEW,
    PLAYING,
    PAUSED,
    RECOVERABLE_ERROR,
    UNRECOVERABLE_ERROR,
    ENDED;

    private static final EnumState<VideoState> state = new EnumState<>(values(), null);

    public static Event<VideoState> getOnChange() {
        return state.getOnChange();
    }

    public static void setFromString(String enumName) {
        state.setFromString(enumName);
    }

    /**
     * Depending on which hook this is called from,
     * this value may not be up to date with the actual playback state.
     */
    @Nullable
    public static VideoState getCurrent() {
        return state.getCurrent();
    }
}
