/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches.captions;

import app.morphe.extension.shared.Logger;

final class LiveCaptionsMediaId {

    private static final String KEY_PREFIX = "MediaPlaybackKey(";
    private static final String MEDIA_ID_TOKEN = "mediaId=";

    private static final Object LOCK = new Object();
    private static String currentMediaId;

    private LiveCaptionsMediaId() {
    }

    static void onVideoState(Object playbackKey, Object state) {
        try {
            if (!LiveCaptions.isActive() || playbackKey == null || state == null) {
                return;
            }
            String mediaId = parseMediaId(playbackKey.toString());
            if (mediaId == null || mediaId.isEmpty()) {
                return;
            }
            String stateText = state.toString();
            synchronized (LOCK) {
                if ("Playing".equals(stateText)) {
                    currentMediaId = mediaId;
                } else if (mediaId.equals(currentMediaId)) {
                    currentMediaId = null;
                }
            }
        } catch (Throwable t) {
            Logger.printDebug(() -> "LiveCaptionsMediaId onVideoState failed: " + t);
        }
    }

    static String currentMediaId() {
        synchronized (LOCK) {
            return currentMediaId;
        }
    }

    private static String parseMediaId(String text) {
        if (text == null) {
            return null;
        }
        final int prefix = text.indexOf(KEY_PREFIX);
        if (prefix < 0) {
            return null;
        }
        int start = text.indexOf(MEDIA_ID_TOKEN, prefix + KEY_PREFIX.length());
        if (start < 0) {
            return null;
        }
        start += MEDIA_ID_TOKEN.length();
        int end = start;
        while (end < text.length()) {
            char c = text.charAt(end);
            if (c == ',' || c == ')') {
                break;
            }
            end++;
        }
        return end > start ? text.substring(start, end).trim() : null;
    }
}
