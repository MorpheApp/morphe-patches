/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4451
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.soundproof.domain;

import java.util.List;

import app.morphe.extension.music.shared.metadata.ArtistCredits;

/**
 * Splits a track credit such as "A, B & C feat. D" into the names of each artist.
 */
public final class ArtistCreditSplitter {

    private ArtistCreditSplitter() {
    }

    /**
     * @return The non-blank artist names of the credit, in their original order.
     */
    public static List<String> split(String credit) {
        return ArtistCredits.split(credit);
    }
}
