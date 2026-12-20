/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6790
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import androidx.annotation.Nullable;

/**
 * Supplies the lyrics to embed into an exported audio file. Implemented by extensions that hold
 * lyrics state, registered here so the shared exporter does not depend on them.
 */
public final class ExportLyricsTags {

    public interface Provider {
        /**
         * @return The lyrics tags for {@code videoId}, or null when none are available.
         */
        @Nullable
        ExportLyricsTags provide(String videoId);
    }

    @Nullable
    private static volatile Provider provider;

    public static void register(@Nullable Provider provider) {
        ExportLyricsTags.provider = provider;
    }

    /** Queries the registered provider, or null when none is installed. */
    @Nullable
    public static ExportLyricsTags forVideo(String videoId) {
        Provider current = provider;
        return current == null ? null : current.provide(videoId);
    }

    private ExportLyricsTags(@Nullable String ttml, @Nullable String lrc) {
        this.ttml = ttml;
        this.lrc = lrc;
    }

    @Nullable
    private final String ttml;
    @Nullable
    private final String lrc;

    public static ExportLyricsTags of(@Nullable String ttml, @Nullable String lrc) {
        return new ExportLyricsTags(ttml, lrc);
    }

    @Nullable
    public String ttml() {
        return ttml;
    }

    @Nullable
    public String lrc() {
        return lrc;
    }
}
