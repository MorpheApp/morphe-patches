/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7186
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.sponsorblock;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

import app.morphe.extension.shared.settings.StringSetting;

/**
 * UUIDs of the segments and chapters the user downvoted. They stay hidden for the user,
 * since the API still returns them until enough other users downvote them.
 */
public final class DownvotedSegments {

    /**
     * The oldest downvotes are forgotten first, so the setting does not grow forever.
     */
    static final int MAX_SAVED = 1000;

    private static final String SEPARATOR = ",";

    private DownvotedSegments() {}

    @Nullable
    private static StringSetting setting() {
        return SponsorBlockApi.config().settings().downvotedSegments();
    }

    /**
     * @return The saved UUIDs, oldest first. Empty if the host app does not support voting.
     */
    public static Set<String> load() {
        Set<String> uuids = new LinkedHashSet<>();
        StringSetting setting = setting();
        if (setting != null && !setting.get().isEmpty()) {
            Collections.addAll(uuids, setting.get().split(SEPARATOR));
        }
        return uuids;
    }

    /**
     * @return If the saved downvotes changed.
     */
    static boolean save(String uuid, boolean downvoted) {
        StringSetting setting = setting();
        if (setting == null) {
            return false;
        }

        Set<String> uuids = load();
        final boolean changed = downvoted ? uuids.add(uuid) : uuids.remove(uuid);
        if (changed) {
            if (uuids.size() > MAX_SAVED) {
                uuids.remove(uuids.iterator().next());
            }
            setting.save(String.join(SEPARATOR, uuids));
        }
        return changed;
    }
}
