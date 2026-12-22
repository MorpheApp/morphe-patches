/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6808
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import app.morphe.extension.reddit.settings.Settings;

/**
 * Reddit keeps 25 recently visited communities. After each visit it deletes the older ones,
 * and "See all" shows all 25 while the sidebar shows a few of them.
 */
@SuppressWarnings("unused")
public final class RecentlyVisitedLimitPatch {
    /**
     * Communities Reddit keeps, and the number "See all" requests.
     */
    public static final int DEFAULT_LIMIT = 25;
    public static final int MIN_LIMIT = 1;
    public static final int MAX_LIMIT = 250;

    private static final String CLEANUP_QUERY_LIMIT = "LIMIT " + DEFAULT_LIMIT;

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * @param value Text entered in settings.
     */
    public static boolean isValidLimit(String value) {
        // At most 3 digits, so parsing cannot overflow.
        return value.matches("[0-9]{1,3}") && isValidLimit(Integer.parseInt(value));
    }

    private static boolean isValidLimit(int limit) {
        return limit >= MIN_LIMIT && limit <= MAX_LIMIT;
    }

    private static int getLimit() {
        final int limit = Settings.RECENTLY_VISITED_LIMIT.get();
        // An invalid imported value keeps the original behavior.
        return isValidLimit(limit) ? limit : DEFAULT_LIMIT;
    }

    /**
     * Injection point.
     */
    public static int getQueryLimit(int original) {
        final int limit = getLimit();
        return original == DEFAULT_LIMIT ? limit : Math.min(original, limit);
    }

    /**
     * Injection point.
     *
     * @param original Query that deletes all but the latest communities.
     */
    public static String getCleanupQuery(String original) {
        final int limit = getLimit();
        if (limit == DEFAULT_LIMIT) {
            return original;
        }
        return original.replace(CLEANUP_QUERY_LIMIT, "LIMIT " + limit);
    }
}
