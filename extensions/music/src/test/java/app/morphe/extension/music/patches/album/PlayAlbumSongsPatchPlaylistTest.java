/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6700
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.album;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

import app.morphe.extension.shared.innertube.utils.ProtoWriter;

public class PlayAlbumSongsPatchPlaylistTest {

    private static final int[] PANEL_PATH = {7, 125354411, 7, 91700600, 1, 58174010, 4, 278751218, 1, 50631000};

    @Test
    public void readPlaylistPageReturnsAllRegularTracksForNormalPlaylist() {
        byte[] response = watchNextResponse("PL12345", true,
                entry("vidA", 0, "set-1"),
                entry("vidB", 1, "set-2"));

        PlayAlbumSongsPatch.AlbumQueuePage page =
                PlayAlbumSongsPatch.readPlaylistPage(response, "PL12345");

        assertEquals(List.of("vidA", "vidB"), page.videoIds());
        assertNotNull(page.next());
        assertEquals("vidB", page.next().videoId());
        assertEquals(1L, page.next().index());
        assertEquals("set-2", page.next().entryId());
    }

    @Test
    public void readPlaylistPageReturnsNullNextWithoutContinuation() {
        byte[] response = watchNextResponse("PL12345", false,
                entry("vidA", 0, "set-1"));

        PlayAlbumSongsPatch.AlbumQueuePage page =
                PlayAlbumSongsPatch.readPlaylistPage(response, "PL12345");

        assertEquals(List.of("vidA"), page.videoIds());
        assertNull(page.next());
    }

    @Test
    public void readPlaylistPageIgnoresMismatchedPlaylistPanel() {
        byte[] response = watchNextResponse("RDAMVMother", true,
                entry("vidX", 0, "set-x"));

        PlayAlbumSongsPatch.AlbumQueuePage page =
                PlayAlbumSongsPatch.readPlaylistPage(response, "PL12345");

        assertTrue(page.videoIds().isEmpty());
        assertNull(page.next());
    }

    private static byte[] watchNextResponse(String playlistId, boolean hasMore, byte[]... entries) {
        ProtoWriter panel = new ProtoWriter();
        panel.writeString(5, playlistId);
        for (byte[] e : entries) {
            panel.writeBytes(2, e);
        }
        if (hasMore) {
            panel.writeBytes(15, new byte[0]);
        }
        byte[] wrapped = panel.toByteArray();
        for (int i = PANEL_PATH.length - 1; i >= 0; i--) {
            ProtoWriter outer = new ProtoWriter();
            outer.writeBytes(PANEL_PATH[i], wrapped);
            wrapped = outer.toByteArray();
        }
        return wrapped;
    }

    private static byte[] entry(String videoId, long index, String setVideoId) {
        ProtoWriter watch = new ProtoWriter();
        watch.writeString(1, videoId);
        watch.writeVarint(3, index);

        ProtoWriter nav = new ProtoWriter();
        nav.writeMessage(48687757, watch);

        ProtoWriter renderer = new ProtoWriter();
        renderer.writeMessage(7, nav);
        renderer.writeString(26, setVideoId);

        ProtoWriter entry = new ProtoWriter();
        entry.writeMessage(51779701, renderer);
        return entry.toByteArray();
    }
}
