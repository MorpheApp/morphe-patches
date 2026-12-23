/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.utils;

/**
 * Reddit uses the id of a post both with and without the prefix of its kind,
 * such as {@code t3_1abcde} and {@code 1abcde}.
 */
public final class PostIds {

    private static final String PREFIX = "t3_";

    private PostIds() {
    }

    public static String withPrefix(String postId) {
        return postId.startsWith(PREFIX) ? postId : PREFIX + postId;
    }

    public static String withoutPrefix(String postId) {
        return postId.startsWith(PREFIX) ? postId.substring(PREFIX.length()) : postId;
    }
}
