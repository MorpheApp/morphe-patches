/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.restorehomefeed;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads and grows the feed a list of sections is filled with.
 */
final class FeedModel {

    /**
     * The model the app passes a feed around in, with methods added to it while patching.
     */
    public interface Feed {
        /**
         * @return What the feed says about the page it is for, or null if it says nothing.
         */
        @Nullable
        String patch_getPageName();

        List<?> patch_getCells();

        /**
         * Replaces the cells of the feed.
         */
        void patch_setCells(List<?> cells);
    }

    /**
     * What the app writes into a feed to say which page it is for, followed by the browse id:
     * {@code browse-feedFEwhat_to_watch} for Home.
     */
    private static final String PAGE_PREFIX = "browse-feed";

    private FeedModel() {
    }

    /**
     * @return The browse id of the page the feed is for, or null if the feed does not say.
     */
    @Nullable
    static String pageOf(Object model) {
        String name = ((Feed) model).patch_getPageName();
        return name != null && name.startsWith(PAGE_PREFIX)
                ? name.substring(PAGE_PREFIX.length())
                : null;
    }

    static List<?> cellsOf(Object model) {
        return ((Feed) model).patch_getCells();
    }

    /**
     * Adds cells to the end of a feed, up to a total of {@code most}.
     *
     * @return How many cells the feed holds now.
     */
    static int addCells(Object model, List<?> extra, int most) {
        Feed feed = (Feed) model;
        List<?> holding = feed.patch_getCells();
        if (extra.isEmpty()) return holding.size();

        List<Object> grown = new ArrayList<>(holding);
        for (Object cell : extra) {
            if (grown.size() >= most) break;
            grown.add(cell);
        }

        feed.patch_setCells(grown);
        return grown.size();
    }
}
