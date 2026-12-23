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

/**
 * PlayerControls visibility state.
 */
@SuppressWarnings("unused")
public enum PlayerControlsVisibility {
    PLAYER_CONTROLS_VISIBILITY_UNKNOWN,
    PLAYER_CONTROLS_VISIBILITY_WILL_HIDE,
    PLAYER_CONTROLS_VISIBILITY_HIDDEN,
    PLAYER_CONTROLS_VISIBILITY_WILL_SHOW,
    PLAYER_CONTROLS_VISIBILITY_SHOWN;

    private static final EnumState<PlayerControlsVisibility> state =
            new EnumState<>(values(), PLAYER_CONTROLS_VISIBILITY_UNKNOWN);

    public static Event<PlayerControlsVisibility> getOnChange() {
        return state.getOnChange();
    }

    public static void setFromString(String enumName) {
        state.setFromString(enumName);
    }

    public static PlayerControlsVisibility getCurrent() {
        return state.getCurrent();
    }
}
