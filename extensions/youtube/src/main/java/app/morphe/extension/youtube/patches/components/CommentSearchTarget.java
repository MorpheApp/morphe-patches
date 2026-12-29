/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.components;

import java.util.Objects;

/**
 * Identity of a comment-search dialog's origin. A reused panel id or a newly
 * attached page is not the same origin, even when its contents compare equal.
 */
record CommentSearchTarget(Object occurrence, String videoId) {
    boolean matches(CommentSearchTarget other) {
        return other != null && occurrence == other.occurrence
                && Objects.equals(videoId, other.videoId);
    }
}
