/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.content.ContextWrapper;
import android.database.sqlite.SQLiteException;

import org.junit.Test;

import java.io.File;
import java.util.concurrent.atomic.AtomicInteger;

import static junit.framework.TestCase.assertEquals;
import static junit.framework.TestCase.assertFalse;
import static junit.framework.TestCase.assertTrue;

public class SmartVideoCacheTest {
    @Test
    public void clearFencesOldAndConcurrentWritesWithoutBlockingOnDisk() {
        SmartVideoCache.Epoch epoch = new SmartVideoCache.Epoch();
        AtomicInteger ram = new AtomicInteger(1);
        long inFlight = epoch.ticket();
        assertTrue(epoch.beginClear(() -> ram.set(0)));
        long duringClear = epoch.ticket();
        assertFalse(epoch.beginClear(ram::incrementAndGet));
        epoch.ifCurrent(inFlight, ram::incrementAndGet);
        epoch.endClear();
        epoch.ifCurrent(duringClear, ram::incrementAndGet);
        epoch.ifCurrent(inFlight, ram::incrementAndGet);
        assertEquals(0, ram.get());
        epoch.ifCurrent(epoch.ticket(), ram::incrementAndGet);
        assertEquals(1, ram.get());
    }

    @Test
    public void failedSwitchDoesNotOpenDatabaseAndSqliteErrorsDegradeToMiss() {
        AtomicInteger attempts = new AtomicInteger();
        ContextWrapper unavailable = new ContextWrapper(null) {
            @Override public File getDatabasePath(String name) {
                attempts.incrementAndGet();
                throw new SQLiteException("fixture");
            }
        };
        SmartVideoCache.Mapping pair = new SmartVideoCache.Mapping("AAAAAAAAAAA", "BBBBBBBBBBB",
                EnableAudioVideoSwitchPatch.VIDEO_TYPE, "Song", "Artist", "artist-id",
                190_000, 195_000, "MUSIC", "verified_player_mv", false, null);
        long ticket = SmartVideoCache.ticket();
        SmartVideoCache.saveConfirmed(unavailable, ticket, pair, false, 0);
        assertEquals(0, attempts.get());
        assertTrue(SmartVideoCache.lookup(unavailable, ticket, pair.audioId(),
                AudioVideoSearch.Direction.VIDEO, 0).isEmpty());
        assertEquals(1, attempts.get());
    }
}
