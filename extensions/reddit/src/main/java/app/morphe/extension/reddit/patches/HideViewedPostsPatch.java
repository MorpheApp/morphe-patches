/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6493
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.ListFilters;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Hides posts the user has already viewed from the Home, Following and Popular feeds.
 * <p>
 * The ids of viewed posts are saved in a database. Each feed page is filtered when it loads,
 * so posts that are viewed in a loaded page stay until the feed loads again.
 */
@SuppressWarnings("unused")
public final class HideViewedPostsPatch {
    public enum ViewedPosts {
        OFF,
        OPENED,
        OPENED_OR_SEEN
    }

    /**
     * Added to Reddit's feed element base class during patching. The class already has this method.
     */
    public interface FeedElement {
        String getLinkId();
    }

    /**
     * Added to Reddit's post class during patching. The class already has these methods.
     */
    public interface Link {
        String getId();

        String getTitle();

        String getSubredditNamePrefixed();

        boolean getPromoted();
    }

    public record ViewedPost(String id, String title, @Nullable String community, boolean opened, long time) {
    }

    private record Title(@Nullable String title, @Nullable String community) {
    }

    private static final String POST_ID_PREFIX = "t3_";
    private static final int MAX_RECENT_TITLES = 500;
    private static final Title PROMOTED = new Title(null, null);

    private static final Map<String, Title> recentTitles = Collections.synchronizedMap(
            new LinkedHashMap<>() {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Title> eldest) {
                    return size() > MAX_RECENT_TITLES;
                }
            });

    private static final class ViewedPostsDatabase extends SQLiteOpenHelper {
        static final String NAME = "morphe_viewed_posts.db";
        private static final int VERSION = 2;

        /**
         * Number of most recently viewed posts to keep.
         */
        private static final int MAX_POSTS = 10000;

        ViewedPostsDatabase(Context context) {
            super(context, NAME, null, VERSION);
        }

        @Override
        public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE viewed (id TEXT PRIMARY KEY, opened INTEGER NOT NULL, time INTEGER NOT NULL,"
                    + " title TEXT, community TEXT)");
        }

        @Override
        public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
            if (oldVersion < 2) {
                db.execSQL("ALTER TABLE viewed ADD COLUMN title TEXT");
                db.execSQL("ALTER TABLE viewed ADD COLUMN community TEXT");
            }
        }

        @Override
        public void onOpen(SQLiteDatabase db) {
            db.execSQL("DELETE FROM viewed WHERE id NOT IN"
                    + " (SELECT id FROM viewed ORDER BY time DESC LIMIT " + MAX_POSTS + ")");
        }

        /**
         * @param opened If the posts were opened, and not only seen in a feed.
         *               A post that was opened stays opened if it is seen again.
         */
        void add(List<String> postIds, boolean opened, long time) {
            final int openedValue = opened ? 1 : 0;
            SQLiteDatabase db = getWritableDatabase();
            db.beginTransaction();
            try {
                for (String id : postIds) {
                    Title info = recentTitles.get(id);
                    String title = info != null && info != PROMOTED ? info.title() : null;
                    String community = info != null && info != PROMOTED ? info.community() : null;
                    db.execSQL("INSERT OR IGNORE INTO viewed (id, opened, time, title, community)"
                                    + " VALUES (?, ?, ?, ?, ?)",
                            new Object[]{id, openedValue, time, title, community});
                    db.execSQL("UPDATE viewed SET opened = MAX(opened, ?), time = ?,"
                                    + " title = COALESCE(?, title), community = COALESCE(?, community)"
                                    + " WHERE id = ?",
                            new Object[]{openedValue, time, title, community, id});
                }
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        }

        /**
         * @return The post ids that were viewed.
         */
        Set<String> getViewed(Set<String> postIds, boolean openedOnly) {
            String sql = "SELECT id FROM viewed WHERE id IN ("
                    + String.join(",", Collections.nCopies(postIds.size(), "?")) + ")"
                    + (openedOnly ? " AND opened = 1" : "");

            Set<String> viewed = new HashSet<>();
            try (Cursor cursor = getReadableDatabase().rawQuery(sql, postIds.toArray(new String[0]))) {
                while (cursor.moveToNext()) {
                    viewed.add(cursor.getString(0));
                }
            }
            return viewed;
        }

        List<ViewedPost> getAll() {
            List<ViewedPost> posts = new ArrayList<>();
            try (Cursor cursor = getReadableDatabase().rawQuery(
                    "SELECT id, title, community, opened, time FROM viewed"
                            + " WHERE title IS NOT NULL ORDER BY time DESC",
                    null)) {
                while (cursor.moveToNext()) {
                    posts.add(new ViewedPost(
                            cursor.getString(0),
                            cursor.getString(1),
                            cursor.getString(2),
                            cursor.getInt(3) != 0,
                            cursor.getLong(4)
                    ));
                }
            }
            return posts;
        }

        void remove(String postId) {
            getWritableDatabase().delete("viewed", "id = ?", new String[]{postId});
        }

        void clear() {
            getWritableDatabase().delete("viewed", null, null);
        }
    }

    @Nullable
    private static ViewedPostsDatabase database;

    private static volatile boolean incognito;

    private HideViewedPostsPatch() {
    }

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    private static synchronized ViewedPostsDatabase getDatabase() {
        if (database == null) {
            database = new ViewedPostsDatabase(Utils.getContext());
        }
        return database;
    }

    private static String getFullId(String linkId) {
        return linkId.startsWith(POST_ID_PREFIX) ? linkId : POST_ID_PREFIX + linkId;
    }

    private static void addViewed(List<String> postIds, boolean opened) {
        final long now = System.currentTimeMillis();
        Utils.runOnBackgroundThread(() -> {
            try {
                getDatabase().add(postIds, opened, now);
            } catch (Exception ex) {
                Logger.printException(() -> "addViewed failure", ex);
            }
        });
    }

    /**
     * @return The viewed posts that have a saved title, newest first. Must be called on a background thread.
     */
    public static List<ViewedPost> getViewedPosts() {
        if (!Utils.getContext().getDatabasePath(ViewedPostsDatabase.NAME).exists()) {
            return Collections.emptyList();
        }
        try {
            return getDatabase().getAll();
        } catch (Exception ex) {
            Logger.printException(() -> "getViewedPosts failure", ex);
            return Collections.emptyList();
        }
    }

    /**
     * Forgets a single viewed post.
     */
    public static void removeViewed(String postId) {
        if (!Utils.getContext().getDatabasePath(ViewedPostsDatabase.NAME).exists()) return;

        Utils.runOnBackgroundThread(() -> {
            try {
                getDatabase().remove(postId);
            } catch (Exception ex) {
                Logger.printException(() -> "removeViewed failure", ex);
            }
        });
    }

    /**
     * Forgets all viewed posts.
     */
    public static void clearViewed() {
        recentTitles.clear();
        // Do not create the database if the feature was never used.
        if (!Utils.getContext().getDatabasePath(ViewedPostsDatabase.NAME).exists()) return;

        Utils.runOnBackgroundThread(() -> {
            try {
                getDatabase().clear();
            } catch (Exception ex) {
                Logger.printException(() -> "clearViewed failure", ex);
            }
        });
    }

    /**
     * Injection point. Called when a Link is constructed.
     */
    public static void onLinkCreated(@Nullable Object object) {
        try {
            if (incognito || Settings.HIDE_VIEWED_POSTS.get() == ViewedPosts.OFF
                    || !(object instanceof Link link)) {
                return;
            }

            String id = link.getId();
            if (id == null || id.isEmpty()) return;
            String key = getFullId(id);

            if (link.getPromoted()) {
                recentTitles.put(key, PROMOTED);
                return;
            }

            String title = link.getTitle();
            if (title == null || title.isEmpty()) return;

            String community = link.getSubredditNamePrefixed();
            // Reddit builds an ad as a normal post first and then copies it as promoted.
            synchronized (recentTitles) {
                if (recentTitles.get(key) != PROMOTED) {
                    recentTitles.put(key, new Title(title, community));
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onLinkCreated failure", ex);
        }
    }

    /**
     * Injection point. Called when the active session changes.
     */
    public static void onSessionChanged(boolean isIncognito) {
        incognito = isIncognito;
    }

    /**
     * Injection point. Called when the user opens a post.
     *
     * @param linkId Null if Reddit resumes the hooked coroutine.
     */
    public static void onPostOpened(@Nullable String linkId) {
        try {
            if (incognito || linkId == null || Settings.HIDE_VIEWED_POSTS.get() == ViewedPosts.OFF) return;

            addViewed(List.of(getFullId(linkId)), true);
        } catch (Exception ex) {
            Logger.printException(() -> "onPostOpened failure", ex);
        }
    }

    /**
     * Injection point. Called when posts are visible in a feed.
     *
     * @param linkIds Null if Reddit resumes the hooked coroutine.
     */
    public static void onPostsSeen(@Nullable List<String> linkIds) {
        try {
            if (incognito || linkIds == null || Settings.HIDE_VIEWED_POSTS.get() != ViewedPosts.OPENED_OR_SEEN) return;

            List<String> postIds = new ArrayList<>(linkIds.size());
            for (String linkId : linkIds) {
                postIds.add(getFullId(linkId));
            }
            addViewed(postIds, false);
        } catch (Exception ex) {
            Logger.printException(() -> "onPostsSeen failure", ex);
        }
    }

    /**
     * Injection point. Filters each page of the modern feeds.
     *
     * @param feedType Reddit's FeedType enum.
     * @param elements Feed elements of the page.
     */
    public static List<?> filterFeedElements(@Nullable Object feedType, List<?> elements) {
        try {
            ViewedPosts viewedPosts = Settings.HIDE_VIEWED_POSTS.get();
            if (viewedPosts == ViewedPosts.OFF || !isFilteredFeed(feedType)) return elements;

            Set<String> postIds = new HashSet<>();
            for (Object element : elements) {
                String postId = getPostId(element);
                if (postId != null) {
                    postIds.add(postId);
                }
            }
            if (postIds.isEmpty()) return elements;

            Set<String> viewed = getDatabase().getViewed(postIds, viewedPosts == ViewedPosts.OPENED);
            if (viewed.isEmpty()) return elements;

            List<?> filtered = ListFilters.removeIf(elements,
                    element -> viewed.contains(getPostId(element)));
            if (filtered.isEmpty()) {
                // Keep one post, so the feed is not empty and loads the next page on scroll.
                filtered = new ArrayList<>(elements.subList(elements.size() - 1, elements.size()));
            }

            final int hiddenCount = elements.size() - filtered.size();
            Logger.printDebug(() -> "Hiding viewed posts: " + hiddenCount);
            return filtered;
        } catch (Exception ex) {
            Logger.printException(() -> "filterFeedElements failure", ex);
            return elements;
        }
    }

    private static boolean isFilteredFeed(@Nullable Object feedType) {
        if (!(feedType instanceof Enum<?> type)) return false;

        return switch (type.name()) {
            case "HOME", "FOLLOWING", "POPULAR" -> true;
            default -> false;
        };
    }

    @Nullable
    private static String getPostId(Object element) {
        if (!(element instanceof FeedElement feedElement)) return null;

        String linkId = feedElement.getLinkId();
        return linkId == null ? null : getFullId(linkId);
    }
}
