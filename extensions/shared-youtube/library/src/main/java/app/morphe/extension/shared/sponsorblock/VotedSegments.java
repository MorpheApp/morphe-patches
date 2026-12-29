/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7186
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.sponsorblock;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.sponsorblock.SponsorBlockApi.SettingsAdapter;
import app.morphe.extension.shared.sponsorblock.objects.SponsorSegment.SegmentVote;

/**
 * UUIDs of the segments and chapters the user voted on, since the API does not return the votes of a user.
 * Downvoted segments stay hidden for the user, as the API still returns them until enough other users downvote them.
 */
public final class VotedSegments {

    /**
     * The oldest votes are forgotten first, so the settings do not grow forever.
     */
    static final int MAX_SAVED = 1000;

    private static final String SEPARATOR = ",";

    private VotedSegments() {}

    @Nullable
    private static StringSetting setting(SegmentVote vote) {
        SettingsAdapter settings = SponsorBlockApi.config().settings();
        return switch (vote) {
            case UPVOTE   -> settings.upvotedSegments();
            case DOWNVOTE -> settings.downvotedSegments();
            case UNDO     -> null;
        };
    }

    /**
     * @return The UUIDs saved with the vote, oldest first. Empty if the host app does not support voting.
     */
    public static Set<String> load(SegmentVote vote) {
        Set<String> uuids = new LinkedHashSet<>();
        StringSetting setting = setting(vote);
        if (setting != null && !setting.get().isEmpty()) {
            Collections.addAll(uuids, setting.get().split(SEPARATOR));
        }
        return uuids;
    }

    /**
     * @return The vote of the user by UUID. Segments without a vote are not included.
     */
    public static Map<String, SegmentVote> loadAll() {
        Map<String, SegmentVote> votes = new HashMap<>();
        for (SegmentVote vote : SegmentVote.values()) {
            for (String uuid : load(vote)) {
                votes.put(uuid, vote);
            }
        }
        return votes;
    }

    /**
     * Replaces any earlier vote of the user on the segment.
     *
     * @return If the saved downvotes changed, and the segment must be hidden or restored.
     */
    static boolean save(String uuid, SegmentVote vote) {
        update(SegmentVote.UPVOTE, uuid, vote);
        return update(SegmentVote.DOWNVOTE, uuid, vote);
    }

    /**
     * @return If the UUIDs saved with savedVote changed.
     */
    private static boolean update(SegmentVote savedVote, String uuid, SegmentVote newVote) {
        StringSetting setting = setting(savedVote);
        if (setting == null) {
            return false;
        }

        Set<String> uuids = load(savedVote);
        final boolean changed = newVote == savedVote ? uuids.add(uuid) : uuids.remove(uuid);
        if (changed) {
            if (uuids.size() > MAX_SAVED) {
                uuids.remove(uuids.iterator().next());
            }
            setting.save(String.join(SEPARATOR, uuids));
        }
        return changed;
    }
}
