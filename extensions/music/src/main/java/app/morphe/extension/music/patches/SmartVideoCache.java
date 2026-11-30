/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.Looper;

import androidx.annotation.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.music.shared.VideoInformation;

/** Local SQLite store. Call disk operations on the shared background worker. */
public final class SmartVideoCache {
    private static final String NAME = "smart_video_cache.db";
    private static final String TABLE = "verified_links";
    private static final int VERSION = 3;
    private static final String SESSION_TABLE = "queue_pair_session";
    private static final int LOOKUP_LIMIT = 2;
    // Reserved for a future reliable negative result. No negative rows are written in Phase 4.
    static final long NEGATIVE_CACHE_MAX_AGE_MS = 24 * 60 * 60 * 1_000L;
    private static final Object DISK_LOCK = new Object();
    private static final Epoch EPOCH = new Epoch();
    @Nullable private static Database helper;

    record Mapping(String audioId, String videoId, String videoType, String title, String artist,
                   String artistId, long audioMs, long videoMs, String source, String evidence,
                   boolean manual, @Nullable Long offsetMs) {
        boolean valid() {
            return VideoInformation.isVideoId(audioId) && VideoInformation.isVideoId(videoId)
                    && !audioId.equals(videoId) && !EnableAudioVideoSwitchPatch.AUDIO_TYPE.equals(videoType)
                    && AudioVideoSearch.isMusicType(videoType)
                    && findable(title, 512) && (manual ? artist.length() <= 256 && artistId.length() <= 128
                            : findable(artist, 256) && findable(artistId, 128))
                    && findable(source, 64) && findable(evidence, 64)
                    && audioMs > 0 && videoMs > 0;
        }

        private static boolean findable(String text, int max) {
            return !text.trim().isEmpty() && text.length() <= max;
        }

        String target(AudioVideoSearch.Direction direction) {
            return direction == AudioVideoSearch.Direction.VIDEO ? videoId : audioId;
        }
    }

    record SessionPair(String headphones, String picture, String selected, int index, String queueDigest,
                       boolean videoPair, @Nullable Long offsetMs) {
    }

    static void saveSession(@Nullable Context context, long ticket, SessionPair pair, EnableAudioVideoSwitchPatch.Condition stillCurrent) {
        if (!usable(context)) return;
        synchronized (DISK_LOCK) {
            if (!current(ticket) || !stillCurrent.ok()) return;
            try {
                var values = new ContentValues();
                values.put("slot", 0);
                values.put("headphones", pair.headphones());
                values.put("picture", pair.picture());
                values.put("selected", pair.selected());
                values.put("queue_index", pair.index());
                values.put("queue_digest", pair.queueDigest());
                values.put("video_pair", pair.videoPair() ? 1 : 0);
                values.put("offset_ms", pair.offsetMs());
                database(context).getWritableDatabase().replaceOrThrow(SESSION_TABLE, null, values);
            } catch (RuntimeException ex) {
                logError(0, ex);
            }
        }
    }

    static void clearSession(@Nullable Context context, long ticket, EnableAudioVideoSwitchPatch.Condition stillCurrent) {
        if (!usable(context)) return;
        synchronized (DISK_LOCK) {
            if (!current(ticket) || !stillCurrent.ok()) return;
            try {
                if (context.getDatabasePath(NAME).exists()) {
                    database(context).getWritableDatabase().delete(SESSION_TABLE, "slot = 0", null);
                }
            } catch (RuntimeException ex) {
                logError(0, ex);
            }
        }
    }

    @Nullable
    static SessionPair readSession(@Nullable Context context, long ticket) {
        if (!usable(context)) return null;
        synchronized (DISK_LOCK) {
            if (!current(ticket)) return null;
            try {
                if (!context.getDatabasePath(NAME).exists()) return null;
                var db = database(context).getReadableDatabase();
                try (Cursor row = db.query(SESSION_TABLE, new String[]{"headphones", "picture", "selected",
                        "queue_index", "queue_digest", "video_pair", "offset_ms"},
                        "slot = 0", null, null, null, null)) {
                    if (!row.moveToFirst()) return null;
                    String headphones = row.getString(0);
                    String picture = row.getString(1);
                    boolean videoPair = row.getInt(5) != 0;
                    Long offset = row.isNull(6) ? null : row.getLong(6);
                    if (!videoPair) {
                        // Only this exact confirmed Audio/Video mapping may supply persistent timing.
                        try (Cursor mapping = db.query(TABLE, new String[]{"active", "offset_ms"},
                                "audio_id = ? AND video_id = ?", new String[]{headphones, picture},
                                null, null, null)) {
                            if (mapping.moveToFirst()) {
                                if (mapping.getInt(0) == 0) return null;
                                if (!mapping.isNull(1)) offset = mapping.getLong(1);
                            }
                        }
                    }
                    return new SessionPair(headphones, picture, row.getString(2), row.getInt(3),
                            row.getString(4), videoPair, offset);
                }
            } catch (RuntimeException ex) {
                logError(0, ex);
                return null;
            }
        }
    }

    public record Stats(long links, long bytes) {
    }

    private SmartVideoCache() {
    }

    static long ticket() {
        return EPOCH.ticket();
    }

    static boolean current(long ticket) {
        return EPOCH.current(ticket);
    }

    static void remember(long ticket, Runnable action) {
        EPOCH.ifCurrent(ticket, action);
    }

    /** Fence old disk and RAM writes immediately, even while the delete is still queued. */
    public static boolean beginClear() {
        return EPOCH.beginClear(EnableAudioVideoSwitchPatch::clearRamMappings);
    }

    public static void endClear() {
        EPOCH.endClear();
    }

    static List<Mapping> lookup(@Nullable Context context, long ticket, String id,
                                AudioVideoSearch.Direction direction, long operation) {
        if (!usable(context)) return List.of();
        synchronized (DISK_LOCK) {
            if (!current(ticket)) return List.of();
            try {
                if (!context.getDatabasePath(NAME).exists()) {
                    EnableAudioVideoSwitchPatch.debug(operation, () -> "cache miss");
                    return List.of();
                }
                try (Cursor rows = database(context).getReadableDatabase().query(TABLE,
                        new String[]{"audio_id", "video_id", "video_type", "title", "artist", "artist_id",
                                "audio_ms", "video_ms", "source", "evidence", "manual", "offset_ms"},
                        (direction == AudioVideoSearch.Direction.VIDEO ? "audio_id" : "video_id")
                                + " = ? AND active = 1",
                        new String[]{id}, null, null, "manual DESC, verified_at DESC, audio_id, video_id",
                        Integer.toString(LOOKUP_LIMIT))) {
                    List<Mapping> result = new ArrayList<>(LOOKUP_LIMIT);
                    while (rows.moveToNext()) {
                        Mapping pair = new Mapping(rows.getString(0), rows.getString(1), rows.getString(2),
                                rows.getString(3), rows.getString(4), rows.getString(5), rows.getLong(6),
                                rows.getLong(7), rows.getString(8), rows.getString(9), rows.getInt(10) != 0,
                                rows.isNull(11) ? null : rows.getLong(11));
                        if (pair.valid()) result.add(pair);
                    }
                    EnableAudioVideoSwitchPatch.debug(operation,
                            () -> result.isEmpty() ? "cache miss" : "cache hit rows=" + result.size());
                    return current(ticket) ? result : List.of();
                }
            } catch (RuntimeException ex) {
                logError(operation, ex);
                return List.of();
            }
        }
    }

    /** The caller supplies evidence only after the queue reports a successful switch. */
    static void saveConfirmed(@Nullable Context context, long ticket, Mapping pair, boolean switched, long operation) {
        if (!switched || !pair.valid()) return;
        if (!usable(context)) return;
        synchronized (DISK_LOCK) {
            if (!current(ticket)) return;
            try {
                SQLiteDatabase db = database(context).getWritableDatabase();
                long now = System.currentTimeMillis();
                ContentValues values = values(pair, now);
                db.beginTransaction();
                try {
                    values.put("saved_at", now);
                    long inserted = db.insertWithOnConflict(TABLE, null, values, SQLiteDatabase.CONFLICT_IGNORE);
                    if (inserted == -1) {
                        values.remove("saved_at");
                        // Existing manual metadata, offsets and selections survive automated writes.
                        String selection = "audio_id = ? AND video_id = ?" + (pair.manual ? "" : " AND manual = 0");
                        if (!pair.manual || pair.offsetMs() == null) values.remove("offset_ms");
                        db.update(TABLE, values, selection, key(pair));
                    }
                    db.setTransactionSuccessful();
                } finally {
                    db.endTransaction();
                }
                EnableAudioVideoSwitchPatch.debug(operation, () -> "cache save");
            } catch (RuntimeException ex) {
                logError(operation, ex);
            }
        }
    }

    static void touch(@Nullable Context context, long ticket, Mapping pair, long operation) {
        ContentValues values = new ContentValues();
        values.put("verified_at", System.currentTimeMillis());
        update(context, ticket, pair, values, "cache revalidated", operation);
    }

    static void invalidate(@Nullable Context context, long ticket, Mapping pair, long operation) {
        ContentValues values = new ContentValues();
        values.put("active", 0);
        update(context, ticket, pair, values, "cache invalidate", operation);
    }

    private static void update(@Nullable Context context, long ticket, Mapping pair, ContentValues values,
                               String action, long operation) {
        if (!usable(context)) return;
        synchronized (DISK_LOCK) {
            if (!current(ticket)) return;
            try {
                if (context.getDatabasePath(NAME).exists() && database(context).getWritableDatabase().update(
                        TABLE, values, "audio_id = ? AND video_id = ? AND active = 1", key(pair)) != 0) {
                    EnableAudioVideoSwitchPatch.debug(operation, () -> action);
                }
            } catch (RuntimeException ex) {
                logError(operation, ex);
            }
        }
    }

    @Nullable
    public static Stats stats(Context context) {
        if (!usable(context)) return null;
        synchronized (DISK_LOCK) {
            try {
                File file = context.getDatabasePath(NAME);
                if (!file.exists()) return new Stats(0, 0);
                long links = DatabaseUtils.queryNumEntries(database(context).getReadableDatabase(), TABLE);
                long bytes = file.length();
                for (String suffix : new String[]{"-journal", "-wal", "-shm"}) {
                    bytes += new File(file.getPath() + suffix).length();
                }
                return new Stats(links, bytes);
            } catch (RuntimeException ex) {
                logError(0, ex);
                return null;
            }
        }
    }

    /** Caller completes the generation fence even when work cannot be scheduled. */
    public static boolean clear(Context context) {
        if (!usable(context)) return false;
        synchronized (DISK_LOCK) {
            try {
                if (helper != null) {
                    helper.close();
                    helper = null;
                }
                File file = context.getDatabasePath(NAME);
                boolean removed = !file.exists() || context.deleteDatabase(NAME);
                EnableAudioVideoSwitchPatch.debug(0, () -> "cache clear success=" + removed);
                return removed;
            } catch (RuntimeException ex) {
                logError(0, ex);
                return false;
            }
        }
    }

    private static boolean usable(@Nullable Context context) {
        return context != null && (Looper.getMainLooper() == null || Looper.myLooper() != Looper.getMainLooper());
    }

    private static Database database(Context context) {
        if (helper == null) helper = new Database(context.getApplicationContext());
        return helper;
    }

    private static String[] key(Mapping pair) {
        return new String[]{pair.audioId, pair.videoId};
    }

    private static ContentValues values(Mapping pair, long now) {
        ContentValues values = new ContentValues();
        values.put("audio_id", pair.audioId);
        values.put("video_id", pair.videoId);
        values.put("video_type", pair.videoType);
        values.put("title", pair.title);
        values.put("artist", pair.artist);
        values.put("artist_id", pair.artistId);
        values.put("audio_ms", pair.audioMs);
        values.put("video_ms", pair.videoMs);
        values.put("source", pair.source);
        values.put("evidence", pair.evidence);
        values.put("verified_at", now);
        values.put("manual", pair.manual ? 1 : 0);
        values.put("offset_ms", pair.offsetMs);
        values.put("active", 1);
        return values;
    }

    private static void logError(long operation, RuntimeException ex) {
        EnableAudioVideoSwitchPatch.debug(operation, () -> "cache DB error=" + ex.getClass().getSimpleName());
    }

    static final class Epoch {
        private long generation;
        private boolean clearing;

        synchronized long ticket() {
            return clearing ? -1 : generation;
        }

        synchronized boolean current(long ticket) {
            return !clearing && ticket == generation;
        }

        synchronized void ifCurrent(long ticket, Runnable action) {
            if (current(ticket)) action.run();
        }

        synchronized boolean beginClear(Runnable clearRam) {
            if (clearing) return false;
            clearing = true;
            generation++;
            clearRam.run();
            return true;
        }

        synchronized void endClear() {
            clearing = false;
        }
    }

    static final class Database extends SQLiteOpenHelper {
        Database(Context context) {
            // Android's default corruption handler deletes the DB. Keep the file for recovery.
            super(context, NAME, null, VERSION,
                    ignored -> EnableAudioVideoSwitchPatch.debug(0, () -> "cache DB corruption reported"));
        }

        @Override
        public void onCreate(SQLiteDatabase db) {
            db.execSQL("""
                    CREATE TABLE verified_links (
                        audio_id TEXT NOT NULL, video_id TEXT NOT NULL, video_type TEXT NOT NULL,
                        title TEXT NOT NULL, artist TEXT NOT NULL, artist_id TEXT NOT NULL,
                        audio_ms INTEGER NOT NULL CHECK (audio_ms > 0),
                        video_ms INTEGER NOT NULL CHECK (video_ms > 0),
                        source TEXT NOT NULL, evidence TEXT NOT NULL,
                        saved_at INTEGER NOT NULL, verified_at INTEGER NOT NULL,
                        manual INTEGER NOT NULL DEFAULT 0 CHECK (manual IN (0, 1)),
                        active INTEGER NOT NULL DEFAULT 1 CHECK (active IN (0, 1)),
                        offset_ms INTEGER, PRIMARY KEY (audio_id, video_id)
                    )
                    """);
            createIndexes(db);
            createSessionTable(db);
        }

        @Override
        public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
            if (oldVersion < 1 || oldVersion > 2 || newVersion != 3) {
                throw new SQLiteException("Unsupported cache migration");
            }
            if (oldVersion == 1) {
                db.execSQL("ALTER TABLE verified_links ADD COLUMN offset_ms INTEGER");
                createIndexes(db);
            }
            createSessionTable(db);
        }

        private static void createSessionTable(SQLiteDatabase db) {
            db.execSQL("""
                    CREATE TABLE queue_pair_session (
                        slot INTEGER PRIMARY KEY CHECK (slot = 0), headphones TEXT NOT NULL,
                        picture TEXT NOT NULL, selected TEXT NOT NULL, queue_index INTEGER NOT NULL,
                        queue_digest TEXT NOT NULL, video_pair INTEGER NOT NULL CHECK (video_pair IN (0, 1)),
                        offset_ms INTEGER
                    )
                    """);
        }

        private static void createIndexes(SQLiteDatabase db) {
            db.execSQL("CREATE INDEX IF NOT EXISTS cache_by_audio ON verified_links(audio_id, active, manual DESC, verified_at DESC, video_id)");
            db.execSQL("CREATE INDEX IF NOT EXISTS cache_by_video ON verified_links(video_id, active, manual DESC, verified_at DESC, audio_id)");
        }
    }
}
