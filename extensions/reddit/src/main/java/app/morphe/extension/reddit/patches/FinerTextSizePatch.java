/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5605
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;

@SuppressWarnings("unused")
public final class FinerTextSizePatch {

    private static final List<Float> TEXT_SIZE_STEPS = buildTextSizeSteps();

    private static List<Float> buildTextSizeSteps() {
        List<Float> steps = new ArrayList<>(16);
        for (int percent = 85; percent <= 150; percent += 5) {
            steps.add(percent / 100f);
        }
        steps.add(180 / 100f);
        steps.add(200 / 100f);
        return Collections.unmodifiableList(steps);
    }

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
        try {
            return isPatchIncluded() && Settings.FINER_TEXT_SIZE.get()
                    ? TEXT_SIZE_STEPS
                    : original;
        } catch (Exception ex) {
            Logger.printException(() -> "getTextSizeSteps failure", ex);
            return original;
        }
    }
}
