/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.autoexport;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.function.Predicate;

public class AutoExportSnapshotTest {

    private static final Predicate<String> ALL_KNOWN = key -> true;
    private static final Predicate<String> NONE_KNOWN = key -> false;

    @Test
    public void toJsonOfEmptyTextIsAnEmptyObject() {
        assertEquals("{}", AutoExportSnapshot.toJson(""));
    }

    @Test
    public void toJsonOfNullIsAnEmptyObject() {
        assertEquals("{}", AutoExportSnapshot.toJson(null));
    }

    @Test
    public void toJsonWrapsTheExportText() {
        assertEquals("{\"show_menu_icons\": true}", AutoExportSnapshot.toJson("\n \"show_menu_icons\": true,"));
    }

    @Test
    public void toJsonKeepsAFullObject() {
        assertEquals("{\"a\": 1}", AutoExportSnapshot.toJson("{\"a\": 1}"));
    }

    @Test
    public void toJsonOfTwoEntriesKeepsBoth() {
        assertEquals("{\"a\": 1,\n\"b\": 2}", AutoExportSnapshot.toJson("\"a\": 1,\n\"b\": 2,"));
    }

    @Test
    public void settingsFileNameUsesTheAppName() {
        assertEquals("morphe_youtube_settings.json", AutoExportSnapshot.settingsFileName("YouTube"));
    }

    @Test
    public void settingsFileNameReplacesSpaces() {
        assertEquals("morphe_youtube_music_settings.json", AutoExportSnapshot.settingsFileName("YouTube Music"));
    }

    @Test
    public void backupFileNameAddsTheBackupSuffix() {
        assertEquals("morphe_reddit_settings.json.bak", AutoExportSnapshot.backupFileName("Reddit"));
    }

    @Test
    public void emptyTextIsNotImportable() {
        assertFalse(AutoExportSnapshot.isImportable("", ALL_KNOWN));
    }

    @Test
    public void textThatIsNotJsonIsNotImportable() {
        assertFalse(AutoExportSnapshot.isImportable("not json", ALL_KNOWN));
    }

    @Test
    public void anEmptyObjectIsNotImportable() {
        assertFalse(AutoExportSnapshot.isImportable("{}", ALL_KNOWN));
    }

    @Test
    public void unknownKeysAreNotImportable() {
        assertFalse(AutoExportSnapshot.isImportable("{\"unknown\": 1}", NONE_KNOWN));
    }

    @Test
    public void aKnownKeyIsImportable() {
        assertTrue(AutoExportSnapshot.isImportable("{\"unknown\": 1}", ALL_KNOWN));
    }

    @Test
    public void theBraceLessExportFormIsImportable() {
        assertTrue(AutoExportSnapshot.isImportable("\"a\": 1,", ALL_KNOWN));
    }

    @Test
    public void sameContentIgnoresSurroundingSpace() {
        assertTrue(AutoExportSnapshot.isSameContent("a", " a "));
    }

    @Test
    public void differentContentIsNotTheSame() {
        assertFalse(AutoExportSnapshot.isSameContent("a", "b"));
    }

    @Test
    public void nullContentIsNotTheSame() {
        assertFalse(AutoExportSnapshot.isSameContent(null, "a"));
    }
}
