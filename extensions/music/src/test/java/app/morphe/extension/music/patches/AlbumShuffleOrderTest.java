/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.Set;

import org.junit.Test;

public class AlbumShuffleOrderTest {
    @Test
    public void midAlbumShuffleKeepsUnplayedTracksBeforeTheOriginalStart() {
        List<Long> album = List.of(1L, 2L, 3L, 4L, 5L, 6L, 7L);
        List<Long> nativeShuffle = List.of(5L, 6L, 4L, 1L, 7L, 3L, 2L);
        List<Long> desired = AlbumShuffleOrder.excludeStarted(album, nativeShuffle, 5, Set.of(3L, 4L));
        assertEquals(List.of(3L, 4L, 5L, 6L, 1L, 7L, 2L), desired);
        assertEquals(desired, applyMoves(nativeShuffle, desired, 5));
        assertEquals(album, applyMoves(desired, album, 5));
    }

    @Test
    public void aChangedQueueOrAmbiguousItemIdsAreIneligible() {
        assertFalse(AlbumShuffleOrder.sameItems(List.of(1L, 2L), List.of(1L, 3L)));
        assertFalse(AlbumShuffleOrder.sameItems(List.of(1L, 1L), List.of(1L, 1L)));
        List<Long> changed = List.of(1L, 3L);
        assertEquals(changed, AlbumShuffleOrder.excludeStarted(List.of(1L, 2L), changed, 1, Set.of(2L)));
    }

    @Test
    public void nativeMovesNeverPickUpThePlayingItem() {
        Random random = new Random(763);
        List<Long> desired = List.of(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L);
        List<Long> nativeOrder = new ArrayList<>(desired);
        for (int attempt = 0; attempt < 1000; attempt++) {
            Collections.shuffle(nativeOrder, random);
            long current = desired.get(random.nextInt(desired.size()));
            assertEquals(desired, applyMoves(nativeOrder, desired, current));
        }
    }

    private static List<Long> applyMoves(List<Long> initial, List<Long> desired, long current) {
        List<Long> actual = new ArrayList<>(initial);
        for (int i = 0; i < actual.size() * 2; i++) {
            int[] move = AlbumShuffleOrder.nextMove(actual, desired, current);
            if (move == null) {
                break;
            }
            assertTrue(move[0] >= 0);
            long item = actual.remove(move[0]);
            assertNotEquals(current, item);
            actual.add(move[1], item);
        }
        return actual;
    }
}
