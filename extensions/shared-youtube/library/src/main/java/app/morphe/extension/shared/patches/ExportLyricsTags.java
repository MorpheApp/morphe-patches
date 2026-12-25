/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6790
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import androidx.annotation.Nullable;

/**
 * Lyrics to embed into an exported audio file. The app extension that holds the lyrics state
 * registers a {@link Provider}, so the shared exporter does not depend on it.
 *
 * @param ttml TTML lyrics, or null.
 * @param lrc  LRC lyrics, or null.
 */
public record ExportLyricsTags(@Nullable String ttml, @Nullable String lrc) {

    public interface Provider {
        /**
         * @return The lyrics tags for {@code videoId}, or null when none are available.
         */
        @Nullable
        ExportLyricsTags provide(String videoId);
    }

    @Nullable
    private static volatile Provider provider;

    public static void register(Provider provider) {
        ExportLyricsTags.provider = provider;
    }

    /**
     * @return The lyrics of the video, or null if there are none or no provider is registered.
     */
    @Nullable
    public static ExportLyricsTags forVideo(String videoId) {
        Provider current = provider;
        return current == null ? null : current.provide(videoId);
    }
}
