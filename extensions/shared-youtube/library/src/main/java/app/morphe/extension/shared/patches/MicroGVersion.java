/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import androidx.annotation.Nullable;

/**
 * Numeric parts of a MicroG version name such as "7.1.0-dev.2".
 */
record MicroGVersion(int major, int minor, int patch) {

    /**
     * Oldest Morphe MicroG version that can update itself.
     */
    private static final MicroGVersion SELF_UPDATE_MINIMUM = new MicroGVersion(7, 2, 2);

    /**
     * @return The version, or null if the name does not start with a number.
     *         Other parts that are not a number are 0, as are all parts after them.
     */
    @Nullable
    static MicroGVersion parse(@Nullable String versionName) {
        if (versionName == null) return null;

        String[] parts = versionName.split("-")[0].split("\\.");
        int[] parsed = new int[3];
        for (int i = 0; i < Math.min(parsed.length, parts.length); i++) {
            try {
                parsed[i] = Integer.parseInt(parts[i]);
            } catch (NumberFormatException ex) {
                if (i == 0) return null;
                break;
            }
        }
        return new MicroGVersion(parsed[0], parsed[1], parsed[2]);
    }

    boolean canSelfUpdate() {
        if (!hasSameMajorMinor(SELF_UPDATE_MINIMUM)) return !isOutdated(SELF_UPDATE_MINIMUM);
        return patch >= SELF_UPDATE_MINIMUM.patch;
    }

    /**
     * Intentionally only checks the major and minor version,
     * to avoid nagging the user about 0.0.x updates.
     */
    boolean isOutdated(MicroGVersion latest) {
        return major != latest.major ? major < latest.major : minor < latest.minor;
    }

    private boolean hasSameMajorMinor(MicroGVersion other) {
        return major == other.major && minor == other.minor;
    }
}
