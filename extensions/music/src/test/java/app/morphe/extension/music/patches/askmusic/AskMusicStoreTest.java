/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7079
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.askmusic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.List;

import app.morphe.extension.music.patches.askmusic.AskMusicStore.Memory;
import app.morphe.extension.shared.TestEnvironment;

public class AskMusicStoreTest {

    @BeforeClass
    public static void setUp() {
        TestEnvironment.bootstrap();
    }

    @Before
    public void clear() {
        AskMusicStore.clearMemory();
    }

    @Test
    public void sameTasteIsSavedOnce() {
        AskMusicStore.addMemory("User likes jazz songs");
        AskMusicStore.addNote("jazz");
        AskMusicStore.addNote("The user dislikes jazz");

        assertEquals(List.of("User likes jazz songs", "The user dislikes jazz"), AskMusicStore.loadMemory().all());
    }

    @Test
    public void notesAreMergedOnceThereAreEnoughOrTheDayIsOver() {
        AskMusicStore.addNote("jazz");
        Memory memory = AskMusicStore.loadMemory();
        assertFalse(memory.shouldMergeNotes(memory.notesDate()));
        assertTrue(memory.shouldMergeNotes("2000-01-01"));

        for (int i = 0; i < 7; i++) AskMusicStore.addNote("artist " + i);
        memory = AskMusicStore.loadMemory();
        assertTrue(memory.shouldMergeNotes(memory.notesDate()));
    }

    @Test
    public void mergeNeverLosesMemories() {
        AskMusicStore.addMemory("rock");
        AskMusicStore.addNote("jazz");
        Memory before = AskMusicStore.loadMemory();

        assertFalse("Empty reply", AskMusicStore.saveMergedNotes(before, "Summary", List.of()));
        assertEquals(before, AskMusicStore.loadMemory());

        AskMusicStore.addMemory("pop");
        assertFalse("Changed since", AskMusicStore.saveMergedNotes(before, "Summary", List.of("rock and jazz")));
        assertEquals(List.of("rock", "pop", "jazz"), AskMusicStore.loadMemory().all());

        assertTrue(AskMusicStore.saveMergedNotes(AskMusicStore.loadMemory(), "Summary", List.of("rock, pop, jazz")));
        assertEquals(new Memory("Summary", List.of("rock, pop, jazz"), List.of(), ""), AskMusicStore.loadMemory());
    }
}
