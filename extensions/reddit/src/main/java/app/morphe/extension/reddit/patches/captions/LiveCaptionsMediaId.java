/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches.captions;

import androidx.annotation.Nullable;

/**
 * Media id of the video that last started playing.
 */
final class LiveCaptionsMediaId {

    private static final String KEY_PREFIX = "MediaPlaybackKey(";
    private static final String MEDIA_ID_TOKEN = "mediaId=";
    private static final String PLAYING_STATE = "Playing";

    /**
     * Playback key of the playing video. The app reports the state again each time the position changes.
     */
    @Nullable
    private static Object playingKey;
    /**
     * Also read by the audio threads, which must not wait for the parsing.
     */
    @Nullable
    private static volatile String currentMediaId;

    private LiveCaptionsMediaId() {
    }

    static synchronized void onVideoState(@Nullable Object playbackKey, @Nullable Object state) {
        if (playbackKey == null || state == null) {
            return;
        }
        final boolean isPlayingKey = playbackKey.equals(playingKey);
        if (PLAYING_STATE.equals(state.toString())) {
            if (isPlayingKey) {
                return;
            }
            String mediaId = parseMediaId(playbackKey.toString());
            if (mediaId != null) {
                playingKey = playbackKey;
                currentMediaId = mediaId;
            }
        } else if (isPlayingKey) {
            playingKey = null;
            currentMediaId = null;
        }
    }

    @Nullable
    static String currentMediaId() {
        return currentMediaId;
    }

    @Nullable
    private static String parseMediaId(String text) {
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
        while (end < text.length() && text.charAt(end) != ',' && text.charAt(end) != ')') {
            end++;
        }
        String mediaId = text.substring(start, end).trim();
        return mediaId.isEmpty() ? null : mediaId;
    }
}
