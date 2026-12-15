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
import android.database.sqlite.SQLiteStatement;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Leaves posts the user has already viewed out of the Home, Following and Popular feeds
 * the next time a feed page loads.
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

    private static final String DATABASE_NAME = "morphe_viewed_posts.db";
    private static final int DATABASE_VERSION = 1;
    private static final String TABLE_VIEWED = "viewed";
    private static final String POST_ID_PREFIX = "t3_";
    private static final int MAX_POSTS = 10000;

    @Nullable
    private static Store store;

    private static final class Store extends SQLiteOpenHelper {
        private Store(Context context) {
            super(context, DATABASE_NAME, null, DATABASE_VERSION);
        }

        @Override
        public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_VIEWED
                    + " (id TEXT PRIMARY KEY, opened INTEGER NOT NULL, time INTEGER NOT NULL)");
        }

        @Override
        public void onOpen(SQLiteDatabase db) {
            if (!db.isReadOnly()) {
                db.execSQL("DELETE FROM " + TABLE_VIEWED
                        + " WHERE id NOT IN (SELECT id FROM " + TABLE_VIEWED
                        + " ORDER BY time DESC LIMIT " + MAX_POSTS + ")");
            }
        }

        @Override
        public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        }
    }

    private HideViewedPostsPatch() {
    }

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    private static synchronized Store getStore() {
        if (store == null) {
            store = new Store(Utils.getContext());
        }
        return store;
    }

    private static String stripPrefix(String linkId) {
        return linkId.startsWith(POST_ID_PREFIX)
                ? linkId.substring(POST_ID_PREFIX.length())
                : linkId;
    }

    /**
     * Injection point.
     */
    public static void onPostOpened(@Nullable String linkId) {
        try {
            // The hooked method is a coroutine and is called again with null when it resumes.
            if (linkId == null || Settings.HIDE_VIEWED_POSTS.get() == ViewedPosts.OFF) {
                return;
            }

            String id = stripPrefix(linkId);
            if (id.isEmpty()) {
                return;
            }

            final long now = System.currentTimeMillis();
            Utils.runOnBackgroundThread(() -> {
                try {
                    SQLiteDatabase db = getStore().getWritableDatabase();
                    try (SQLiteStatement statement = db.compileStatement(
                            "INSERT OR REPLACE INTO " + TABLE_VIEWED + " (id, opened, time) VALUES (?, 1, ?)")) {
                        statement.bindString(1, id);
                        statement.bindLong(2, now);
                        statement.executeInsert();
                    }
                } catch (Exception ex) {
                    Logger.printException(() -> "onPostOpened background failure", ex);
                }
            });
        } catch (Exception ex) {
            Logger.printException(() -> "onPostOpened failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onPostsSeen(@Nullable List<?> linkIds) {
        try {
            if (linkIds == null || linkIds.isEmpty()
                    || Settings.HIDE_VIEWED_POSTS.get() != ViewedPosts.OPENED_OR_SEEN) {
                return;
            }

            List<String> ids = new ArrayList<>(linkIds.size());
            for (Object item : linkIds) {
                if (item instanceof String linkId) {
                    String id = stripPrefix(linkId);
                    if (!id.isEmpty()) {
                        ids.add(id);
                    }
                }
            }
            if (ids.isEmpty()) {
                return;
            }

            final long now = System.currentTimeMillis();
            Utils.runOnBackgroundThread(() -> {
                try {
                    SQLiteDatabase db = getStore().getWritableDatabase();
                    db.beginTransaction();
                    try (SQLiteStatement insertIgnore = db.compileStatement(
                            "INSERT OR IGNORE INTO " + TABLE_VIEWED + " (id, opened, time) VALUES (?, 0, ?)");
                         SQLiteStatement updateTime = db.compileStatement(
                                 "UPDATE " + TABLE_VIEWED + " SET time = ? WHERE id = ?")) {
                        for (String id : ids) {
                            insertIgnore.bindString(1, id);
                            insertIgnore.bindLong(2, now);
                            if (insertIgnore.executeInsert() == -1) {
                                updateTime.bindLong(1, now);
                                updateTime.bindString(2, id);
                                updateTime.executeUpdateDelete();
                            }
                        }
                        db.setTransactionSuccessful();
                    } finally {
                        db.endTransaction();
                    }
                } catch (Exception ex) {
                    Logger.printException(() -> "onPostsSeen background failure", ex);
                }
            });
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
            ViewedPosts setting = Settings.HIDE_VIEWED_POSTS.get();
            if (setting == ViewedPosts.OFF || !isFilteredFeed(feedType)) {
                return elements;
            }

            final int size = elements.size();
            Set<String> ids = new HashSet<>();
            for (int i = 0; i < size; i++) {
                if (elements.get(i) instanceof FeedElement feedElement) {
                    String linkId = feedElement.getLinkId();
                    if (linkId != null) {
                        String id = stripPrefix(linkId);
                        if (!id.isEmpty()) {
                            ids.add(id);
                        }
                    }
                }
            }
            if (ids.isEmpty()) {
                return elements;
            }

            Set<String> viewedIds = queryViewed(ids, setting == ViewedPosts.OPENED);
            if (viewedIds.isEmpty()) {
                return elements;
            }

            List<Object> filtered = new ArrayList<>(size);
            int lastHiddenIndex = -1;
            int lastHiddenFilteredIndex = -1;
            boolean keptFeedElement = false;

            for (int i = 0; i < size; i++) {
                Object element = elements.get(i);
                if (element instanceof FeedElement feedElement) {
                    String linkId = feedElement.getLinkId();
                    if (linkId != null && viewedIds.contains(stripPrefix(linkId))) {
                        lastHiddenIndex = i;
                        lastHiddenFilteredIndex = filtered.size();
                        continue;
                    }
                    keptFeedElement = true;
                }
                filtered.add(element);
            }

            if (lastHiddenIndex >= 0 && !keptFeedElement) {
                // Keep one post, so the feed is not empty and loads the next page on scroll.
                filtered.add(lastHiddenFilteredIndex, elements.get(lastHiddenIndex));
            }

            final int hiddenCount = size - filtered.size();
            if (hiddenCount == 0) {
                return elements;
            }

            Logger.printDebug(() -> "Hiding " + hiddenCount + " viewed posts");
            return filtered;
        } catch (Exception ex) {
            Logger.printException(() -> "filterFeedElements failure", ex);
            return elements;
        }
    }

    private static boolean isFilteredFeed(@Nullable Object feedType) {
        if (!(feedType instanceof Enum<?> type)) {
            return false;
        }

        String name = type.name();
        return "HOME".equals(name) || "FOLLOWING".equals(name) || "POPULAR".equals(name);
    }

    private static Set<String> queryViewed(Set<String> ids, boolean openedOnly) {
        StringBuilder sql = new StringBuilder("SELECT id FROM " + TABLE_VIEWED + " WHERE id IN (");
        final int count = ids.size();
        for (int i = 0; i < count; i++) {
            if (i > 0) {
                sql.append(',');
            }
            sql.append('?');
        }
        sql.append(')');
        if (openedOnly) {
            sql.append(" AND opened = 1");
        }

        Set<String> found = new HashSet<>();
        String[] args = ids.toArray(new String[0]);
        SQLiteDatabase db = getStore().getReadableDatabase();
        try (Cursor cursor = db.rawQuery(sql.toString(), args)) {
            while (cursor.moveToNext()) {
                found.add(cursor.getString(0));
            }
        }
        return found;
    }

    public static void clear() {
        try {
            Utils.runOnBackgroundThread(() -> {
                try {
                    getStore().getWritableDatabase().delete(TABLE_VIEWED, null, null);
                } catch (Exception ex) {
                    Logger.printException(() -> "clear background failure", ex);
                }
            });
        } catch (Exception ex) {
            Logger.printException(() -> "clear failure", ex);
        }
    }
}
