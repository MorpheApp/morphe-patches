/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7289
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.support.v7.widget.RecyclerView;
import android.view.ViewGroup;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.shared.PlayerType;

/**
 * Rows of the watch page to change once something they need is known, since they are not laid out again for it.
 */
final class WaitingRows {
    /** Main thread only. */
    private static final Set<ViewGroup> rows = Collections.newSetFromMap(new WeakHashMap<>());

    static {
        PlayerType.getOnChange().addObserver(type -> {
            if (type == PlayerType.WATCH_WHILE_MAXIMIZED) update();
        });
        // The row of a new video can be shown before the channel of the video is known.
        VideoInformation.onChannelIdChange.addObserver(channelId -> update());
    }

    private WaitingRows() {
    }

    static void add(ViewGroup row) {
        rows.add(row);
    }

    /** Can be called from any thread. */
    static void update() {
        Utils.runOnMainThread(() -> {
            List<ViewGroup> waiting = new ArrayList<>(rows);
            rows.clear();
            for (ViewGroup row : waiting) {
                if (row instanceof RecyclerView list) {
                    ActionButtonSpacing.schedule(list);
                } else {
                    ChannelSubscriberCount.schedule(row);
                }
            }
        });
    }
}
