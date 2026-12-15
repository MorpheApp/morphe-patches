/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 * Additional adaptations from https://github.com/itolkien/morphe-universal-captions
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.captions;

/** Persisted viewer choices and the native selection reasons that give those choices precedence. */
public final class CaptionVisibility {
    private CaptionVisibility() {}

    public enum AutoCaptionsStyle {
        DEFAULT,
        BOTH_ENABLED,
        BOTH_DISABLED,
        WITH_VOLUME_ONLY,
        WITHOUT_VOLUME_ONLY,
        INHERIT;

        boolean disableAutoCaptions(boolean original, boolean automaticSelection) {
            return this == DEFAULT || this == INHERIT || !automaticSelection
                    ? original : this != BOTH_ENABLED && this != WITH_VOLUME_ONLY;
        }

        boolean allowsForcedCaptions() {
            return this != BOTH_DISABLED;
        }

        boolean disableMuteAutoCaptions(boolean original) {
            return switch (this) {
                case DEFAULT, INHERIT -> original;
                case BOTH_ENABLED, WITHOUT_VOLUME_ONLY -> true;
                case BOTH_DISABLED, WITH_VOLUME_ONLY -> false;
            };
        }
    }

    /**
     * Reason of a caption track selection, when YouTube selects the track itself
     * because the caption tracks of a video are loaded. The selections of the user have other reasons.
     */
    static final int SELECTION_REASON_TRACKS_LOADED = 2;
    static final int SELECTION_REASON_MUTE = 4;

    // The player CC button uses the default selection type with this dispatch reason.
    private static final int SELECTION_REASON_USER = 1;

    public enum ManualVisibility {
        LEGACY, UNSET, ON, OFF;

        static ManualVisibility migrateShorts(AutoCaptionsStyle previous) {
            return switch (previous) {
                case BOTH_ENABLED -> ON;
                case BOTH_DISABLED -> OFF;
                default -> UNSET;
            };
        }

        boolean enableDefaultSelection(AutoCaptionsStyle mode, boolean original) {
            return original || this == ON || (this != OFF && mode == AutoCaptionsStyle.BOTH_ENABLED);
        }

        boolean disableCaptions(AutoCaptionsStyle mode, boolean original, boolean automaticSelection) {
            return switch (this) {
                case ON -> false;
                case OFF -> true;
                default -> mode.disableAutoCaptions(original, automaticSelection);
            };
        }

        boolean disableCaptionsForReason(AutoCaptionsStyle mode, boolean original, boolean automaticSelection,
                                         int reason) {
            return isManualSelection(reason) ? original : disableCaptions(mode, original, automaticSelection);
        }

        boolean useMuteAutoCaptions(AutoCaptionsStyle mode, boolean original) {
            return switch (this) {
                case ON, OFF -> false;
                default -> mode.disableMuteAutoCaptions(original);
            };
        }
    }

    static boolean isManualSelection(int reason) {
        return reason == SELECTION_REASON_USER;
    }
}
