/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.shared;

import androidx.annotation.Nullable;

public final class ChannelIds {
    private static final String CHANNEL_ID_PREFIX = "UC";
    private static final int CHANNEL_ID_LENGTH = 24;

    private ChannelIds() {
    }

    /**
     * @param id Can also be a browse id. The browse id of a channel page is the id of the channel.
     */
    public static boolean isChannelId(@Nullable String id) {
        return id != null && id.length() == CHANNEL_ID_LENGTH && id.startsWith(CHANNEL_ID_PREFIX);
    }
}
