/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4080
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 *
 * Niconico-style live/replay comments implementation is adapted from
 * https://github.com/david419kr/niconico-yt-morphe-patches (GPLv3)
 * Feature design is based on david419kr/niconico-yt (MIT License)
 */

package app.morphe.extension.youtube.niconicocomments;

import java.util.Collections;
import java.util.List;

/**
 * Immutable subset of a YouTube live-chat item needed by the overlay.
 */
record NiconicoComment(String id, String text, List<Segment> segments, boolean membership,
                       int backgroundColor, long videoOffsetMs) {
    @SuppressWarnings("SameParameterValue")
    NiconicoComment(
            String id,
            String text,
            boolean membership,
            int backgroundColor,
            long videoOffsetMs
    ) {
        this(
                id,
                text,
                Collections.singletonList(Segment.text(text)),
                membership,
                backgroundColor,
                videoOffsetMs
        );
    }

    NiconicoComment(
            String id,
            String text,
            List<Segment> segments,
            boolean membership,
            int backgroundColor,
            long videoOffsetMs
    ) {
        this.id = id;
        this.text = text;
        this.segments = List.copyOf(segments);
        this.membership = membership;
        this.backgroundColor = backgroundColor;
        this.videoOffsetMs = videoOffsetMs;
    }

    /**
     * Number of characters shown, counting each emoji image as one character.
     */
    int length() {
        int length = 0;
        for (Segment segment : segments) {
            length += segment.isEmoji() ? 1 : segment.text.codePointCount(0, segment.text.length());
        }
        return length;
    }

    static final class Segment {
        final String text;
        final String imageUrl;
        /**
         * If the text is a translation, which can have its own color.
         */
        final boolean translated;

        private Segment(String text, String imageUrl, boolean translated) {
            this.text = text;
            this.imageUrl = imageUrl;
            this.translated = translated;
        }

        static Segment text(String text) {
            return new Segment(text, "", false);
        }

        static Segment translated(String text) {
            return new Segment(text, "", true);
        }

        static Segment emoji(String fallbackText, String imageUrl) {
            return new Segment(fallbackText, imageUrl, false);
        }

        boolean isEmoji() {
            return !imageUrl.isEmpty();
        }
    }
}
