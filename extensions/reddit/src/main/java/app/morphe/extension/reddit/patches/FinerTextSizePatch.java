/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5605
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.reddit.settings.Settings;

@SuppressWarnings("unused")
public final class FinerTextSizePatch {

    /**
     * Text scale steps of the Increase text size slider: 85% to 150% in 5% steps, then 180% and 200%.
     */
    private static final List<Float> TEXT_SIZE_STEPS = Collections.unmodifiableList(Arrays.asList(
            0.85f, 0.9f, 0.95f, 1.0f, 1.05f, 1.1f, 1.15f, 1.2f,
            1.25f, 1.3f, 1.35f, 1.4f, 1.45f, 1.5f, 1.8f, 2.0f
    ));

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    /**
     * Injection point.
     */
    public static List<?> getTextSizeSteps(List<?> original) {
        return Settings.FINER_TEXT_SIZE.get()
                ? TEXT_SIZE_STEPS
                : original;
    }
}
