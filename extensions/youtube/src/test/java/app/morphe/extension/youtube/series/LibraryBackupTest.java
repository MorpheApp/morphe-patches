/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4415
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.series;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

public class LibraryBackupTest {
    private static final String SONG = "aaaaaaaaaaa";

    private static TrackerModels.Series series(String id, boolean watchedOnAdvance, String... hidden) {
        return new TrackerModels.Series(id, "Music", "epoch", 1, "", -1, 0, "", "complete", "", 0, 0,
                List.of(new TrackerModels.Episode(1, SONG, "Song", 180_000, true)),
                Map.of(), false, 0, false, false, watchedOnAdvance, "", Set.of(hidden));
    }

    @Test
    public void hiddenEpisodesAreRestored() {
        // A hidden video can be missing in the playlist.
        String text = LibraryBackup.encode(List.of(
                series("PLhidden", false, SONG, "bbbbbbbbbbb"), series("PLnone", false)));
        List<TrackerModels.Series> restored = LibraryBackup.decode(text).series();
        assertEquals(Set.of(SONG, "bbbbbbbbbbb"), restored.get(0).hiddenEpisodeIds());
        assertFalse(restored.get(0).progress(SONG).watched());
        assertEquals(Set.of(), restored.get(1).hiddenEpisodeIds());
    }

    @Test
    public void optionIsRestored() {
        String text = LibraryBackup.encode(List.of(series("PLon", true), series("PLoff", false)));
        List<TrackerModels.Series> restored = LibraryBackup.decode(text).series();
        assertTrue(restored.get(0).watchedOnAdvance());
        assertFalse(restored.get(1).watchedOnAdvance());
    }

    @Test
    public void earlierBackupWithoutTheOptionsIsRestored() throws Exception {
        JSONObject document = new JSONObject(LibraryBackup.encode(List.of(series("PLon", true, SONG))));
        JSONObject row = document.getJSONArray("series").getJSONObject(0);
        row.remove("watchedOnAdvance");
        row.remove("hiddenEpisodes");
        TrackerModels.Series restored = LibraryBackup.decode(document.toString()).series().get(0);
        assertFalse(restored.watchedOnAdvance());
        assertFalse(restored.isHidden(SONG));
    }
}
