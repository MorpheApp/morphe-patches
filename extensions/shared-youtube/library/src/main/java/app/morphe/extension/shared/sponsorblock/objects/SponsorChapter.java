/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5572
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.sponsorblock.objects;

import androidx.annotation.NonNull;

/**
 * A chapter submitted to SponsorBlock. Chapters of a video can be nested or have gaps between them.
 */
public final class SponsorChapter {
    /**
     * Category key and action type of chapters in the SponsorBlock API.
     */
    public static final String API_KEY = "chapter";

    public final String UUID;
    public final long start;
    public final long end;
    public final String title;
    public final boolean isLocked;
    /**
     * Vote score of the chapter. Can be negative.
     */
    public final int votes;

    public SponsorChapter(String UUID, long start, long end, String title, boolean isLocked, int votes) {
        this.UUID = UUID;
        this.start = start;
        this.end = end;
        this.title = title;
        this.isLocked = isLocked;
        this.votes = votes;
    }

    public long length() {
        return end - start;
    }

    @NonNull
    @Override
    public String toString() {
        return "SponsorChapter{"
                + "start=" + start
                + ", end=" + end
                + ", title='" + title + '\''
                + '}';
    }
}
