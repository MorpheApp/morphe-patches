/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.album;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

public class PlayAlbumSongsPatchPlaylistTest {

    private static final int[] PANEL_PATH = {7, 125354411, 7, 91700600, 1, 58174010, 4, 278751218, 1, 50631000};

    @Test
    public void readPlaylistPageReturnsAllRegularTracksForNormalPlaylist() {
        byte[] response = watchNextResponse("PL12345", true,
                entry("vidA", 0, "set-1"),
                entry("vidB", 1, "set-2"));

        PlayAlbumSongsPatch.AlbumQueuePage page =
                PlayAlbumSongsPatch.readPlaylistPage(response, "PL12345");

        assertEquals(List.of("vidA", "vidB"), page.songVideoIds());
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

        assertEquals(List.of("vidA"), page.songVideoIds());
        assertNull(page.next());
    }

    @Test
    public void readPlaylistPageIgnoresMismatchedPlaylistPanel() {
        byte[] response = watchNextResponse("RDAMVMother", true,
                entry("vidX", 0, "set-x"));

        PlayAlbumSongsPatch.AlbumQueuePage page =
                PlayAlbumSongsPatch.readPlaylistPage(response, "PL12345");

        assertTrue(page.songVideoIds().isEmpty());
        assertNull(page.next());
    }

    private static byte[] watchNextResponse(String playlistId, boolean hasMore, byte[]... entries) {
        ByteArrayOutputStream panel = new ByteArrayOutputStream();
        writeString(panel, 5, playlistId);
        for (byte[] e : entries) {
            AlbumProto.writeBytes(panel, 2, e);
        }
        if (hasMore) {
            AlbumProto.writeBytes(panel, 15, new byte[0]);
        }
        byte[] wrapped = panel.toByteArray();
        for (int i = PANEL_PATH.length - 1; i >= 0; i--) {
            ByteArrayOutputStream outer = new ByteArrayOutputStream();
            AlbumProto.writeBytes(outer, PANEL_PATH[i], wrapped);
            wrapped = outer.toByteArray();
        }
        return wrapped;
    }

    private static byte[] entry(String videoId, long index, String setVideoId) {
        ByteArrayOutputStream watch = new ByteArrayOutputStream();
        writeString(watch, 1, videoId);
        writeVarintField(watch, 3, index);

        ByteArrayOutputStream nav = new ByteArrayOutputStream();
        AlbumProto.writeBytes(nav, 48687757, watch.toByteArray());

        ByteArrayOutputStream renderer = new ByteArrayOutputStream();
        AlbumProto.writeBytes(renderer, 7, nav.toByteArray());
        writeString(renderer, 26, setVideoId);

        ByteArrayOutputStream entry = new ByteArrayOutputStream();
        AlbumProto.writeBytes(entry, 51779701, renderer.toByteArray());
        return entry.toByteArray();
    }

    private static void writeString(ByteArrayOutputStream out, int fieldNumber, String value) {
        AlbumProto.writeBytes(out, fieldNumber, value.getBytes(StandardCharsets.UTF_8));
    }

    private static void writeVarintField(ByteArrayOutputStream out, int fieldNumber, long value) {
        writeVarint(out, ((long) fieldNumber) << 3);
        writeVarint(out, value);
    }

    private static void writeVarint(ByteArrayOutputStream out, long value) {
        while ((value & ~0x7FL) != 0) {
            out.write((int) ((value & 0x7FL) | 0x80L));
            value >>>= 7;
        }
        out.write((int) value);
    }
}
