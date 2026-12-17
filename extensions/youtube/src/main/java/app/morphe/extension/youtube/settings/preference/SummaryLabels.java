/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

public final class SummaryLabels {

    private SummaryLabels() {
    }

    /**
     * @return The labels of the picked entries as one line, for the summary of a preference.
     */
    public static String join(Iterable<? extends CharSequence> labels) {
        return String.join(str("morphe_caption_language_separator"), labels);
    }
}
