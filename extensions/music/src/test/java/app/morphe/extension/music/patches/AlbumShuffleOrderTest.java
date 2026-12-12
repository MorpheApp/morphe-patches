/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6166
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.Set;

public class AlbumShuffleOrderTest {
    @Test
    public void midAlbumShuffleKeepsUnplayedTracksBeforeTheOriginalStart() {
        List<String> album = List.of("a", "b", "c", "d", "e", "f", "g");
        List<String> nativeShuffle = List.of("e", "f", "d", "a", "g", "c", "b");
        List<String> desired = AlbumShuffleOrder.excludeStarted(album, nativeShuffle, "e", Set.of("c", "d"));
        assertEquals(List.of("c", "d", "e", "f", "a", "g", "b"), desired);
        assertEquals(desired, applyMoves(nativeShuffle, desired, "e"));
        assertEquals(album, applyMoves(desired, album, "e"));
    }

    @Test
    public void aChangedQueueOrAmbiguousItemIdsAreIneligible() {
        assertFalse(AlbumShuffleOrder.sameItems(List.of("a", "b"), List.of("a", "c")));
        assertFalse(AlbumShuffleOrder.sameItems(List.of("a", "a"), List.of("a", "a")));
        List<String> changed = List.of("a", "c");
        assertEquals(changed, AlbumShuffleOrder.excludeStarted(List.of("a", "b"), changed, "a", Set.of("b")));
    }

    @Test
    public void aServerShuffleCanChangeTheButtonBeforeTheQueueArrives() {
        List<String> original = List.of("one", "two", "three", "four", "five");
        List<String> partial = List.of("three", "five");
        List<String> shuffled = List.of("three", "five", "two", "four", "one");

        assertTrue(AlbumShuffleOrder.awaitingReplacement(original, original, true));
        assertTrue(AlbumShuffleOrder.awaitingReplacement(original, partial, true));
        assertTrue(AlbumShuffleOrder.awaitingReplacement(original, partial, false));
        assertFalse(AlbumShuffleOrder.awaitingReplacement(original, shuffled, true));
        assertFalse(AlbumShuffleOrder.awaitingReplacement(original, original, false));
        assertEquals(List.of("one", "two", "three", "five", "four"),
                AlbumShuffleOrder.excludeStarted(original, shuffled, "three", Set.of("one", "two", "three")));
    }

    @Test
    public void nativeMovesNeverPickUpThePlayingItem() {
        Random random = new Random(763);
        List<String> desired = List.of("a", "b", "c", "d", "e", "f", "g", "h");
        List<String> nativeOrder = new ArrayList<>(desired);
        for (int attempt = 0; attempt < 1000; attempt++) {
            Collections.shuffle(nativeOrder, random);
            String current = desired.get(random.nextInt(desired.size()));
            assertEquals(desired, applyMoves(nativeOrder, desired, current));
        }
    }

    private static List<String> applyMoves(List<String> initial, List<String> desired, String current) {
        List<String> actual = new ArrayList<>(initial);
        for (int i = 0; i < actual.size() * 2; i++) {
            int[] move = AlbumShuffleOrder.nextMove(actual, desired, current);
            if (move == null) {
                break;
            }
            assertTrue(move[0] >= 0);
            String item = actual.remove(move[0]);
            assertNotEquals(current, item);
            actual.add(move[1], item);
        }
        return actual;
    }
}
