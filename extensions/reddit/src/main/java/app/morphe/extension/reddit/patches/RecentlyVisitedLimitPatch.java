/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6808
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import androidx.annotation.Nullable;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;

/**
 * Reddit limits both the communities it displays and the history it keeps.
 * The sidebar and "See all" share a query, but request different numbers of communities.
 * After each new or repeat visit, Reddit prunes the current account's history separately.
 */
@SuppressWarnings("unused")
public final class RecentlyVisitedLimitPatch {
    public static final int DEFAULT_LIMIT = 25;
    public static final int MIN_LIMIT = 1;
    public static final int MAX_LIMIT = 250;

    private RecentlyVisitedLimitPatch() {
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    private static boolean isValidLimit(int limit) {
        return limit >= MIN_LIMIT && limit <= MAX_LIMIT;
    }

    /**
     * @return The limit entered in settings or imported from JSON, or null if invalid.
     */
    @Nullable
    public static Integer parseLimit(String input) {
        if (!input.matches("[0-9]{1,3}")) return null;
        final int limit = Integer.parseInt(input);
        return isValidLimit(limit) ? limit : null;
    }

    public static int getLimit() {
        final int limit = Settings.RECENTLY_VISITED_LIMIT.get();
        // Never use an invalid imported value in the deletion query.
        return isValidLimit(limit) ? limit : DEFAULT_LIMIT;
    }

    /**
     * Injection point. "See all" requests 25 communities and the sidebar requests three.
     * Only the full list can grow beyond the requested count.
     */
    public static int getQueryLimit(int original) {
        try {
            final int limit = getLimit();
            if (limit == DEFAULT_LIMIT) {
                return original;
            }

            final int queryLimit = original == DEFAULT_LIMIT ? limit : Math.min(original, limit);
            if (queryLimit != original) {
                Logger.printDebug(() -> "Changing recent community query limit from " + original + " to " + queryLimit);
            }
            return queryLimit;
        } catch (Exception ex) {
            Logger.printException(() -> "getQueryLimit failure", ex);
            return original;
        }
    }

    /**
     * Injection point. Adjusts the number of communities retained by Reddit's deletion query.
     */
    public static String getCleanupQuery(String original) {
        try {
            final int limit = getLimit();
            if (limit == DEFAULT_LIMIT) {
                return original;
            }
            return original.replace("LIMIT " + DEFAULT_LIMIT, "LIMIT " + limit);
        } catch (Exception ex) {
            Logger.printException(() -> "getCleanupQuery failure", ex);
            return original;
        }
    }
}
