/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5791
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.jam;

import static org.junit.Assert.*;
import java.util.Base64;
import org.junit.Test;

public class JamPlaybackTargetTest {
    @Test public void playlistContextOnASongPreservesTheSelectedVideo() {
        byte[] endpoint = Base64.getDecoder().decode("6qjduQEZCgthYmNkZWZnaGlqaxIKUExfZXhhbXBsZQ==");
        assertEquals("abcdefghijk", QueueCommand.watchVideo(endpoint));
        assertNull(QueueCommand.watchPlaylist(endpoint));
    }

    @Test public void playlistOnlyWatchAndNativeCollectionHaveTheSameTarget() {
        byte[] watch = Base64.getDecoder().decode("6qjduQEMEgpQTF9leGFtcGxl");
        byte[] collection = Base64.getDecoder().decode("0vTzyAEMCgpQTF9leGFtcGxl");
        assertEquals("PL_example", QueueCommand.watchPlaylist(watch));
        assertEquals("PL_example", QueueCommand.watchPlaylist(collection));
        assertArrayEquals(collection, QueueCommand.playPlaylist("PL_example"));
    }

    @Test public void invalidPlaylistCannotBeDispatched() {
        assertNull(QueueCommand.watchPlaylist(new byte[]{(byte) 0xff}));
        assertThrows(IllegalArgumentException.class, () -> QueueCommand.playPlaylist("PL/invalid"));
    }
}
