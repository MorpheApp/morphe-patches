/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.jam;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import app.morphe.extension.shared.innertube.utils.ProtoWriter;

public class QueueCommandTest {
    private static final int WATCH_ENDPOINT = 48687757;
    private static final int WATCH_PLAYLIST_ENDPOINT = 52666186;
    private static final int QUEUE_EDIT_ENDPOINT = 163162354;
    private static final String VIDEO_ID = "abcdefghijk";

    private static ProtoWriter video() {
        return new ProtoWriter().writeString(1, VIDEO_ID);
    }

    private static ProtoWriter playlist() {
        return new ProtoWriter().writeString(2, "PLplaylist");
    }

    private static String[] decodeTarget(ProtoWriter target) {
        ProtoWriter operation = new ProtoWriter().writeMessage(1, target).writeVarint(2, 2);
        return QueueCommand.decode(new ProtoWriter().writeMessage(QUEUE_EDIT_ENDPOINT, operation).toByteArray());
    }

    private static byte[] watchEndpoint(ProtoWriter watch) {
        return new ProtoWriter().writeMessage(WATCH_ENDPOINT, watch).toByteArray();
    }

    @Test
    public void onlySingleOnlineTracksAreDecoded() {
        assertArrayEquals(new String[]{VIDEO_ID, "ADD"}, decodeTarget(video()));

        assertNull("playlist", decodeTarget(playlist()));
        assertNull("track of a playlist", decodeTarget(video().writeRaw(playlist().toByteArray())));
        assertNull("downloaded track", decodeTarget(video().writeVarint(3, 1)));
        assertNull("two tracks", decodeTarget(video().writeRaw(video().toByteArray())));
        assertNull("malformed", QueueCommand.decode(new byte[]{-1}));
    }

    @Test
    public void videoOfWatchEndpoint() {
        byte[] playlistWatch = watchEndpoint(video().writeRaw(playlist().toByteArray()));

        assertEquals(VIDEO_ID, QueueCommand.watchVideo(watchEndpoint(video())));
        assertEquals(VIDEO_ID, QueueCommand.watchVideo(playlistWatch));
        assertTrue(QueueCommand.isPlayback(playlistWatch));

        assertNull("no video", QueueCommand.watchVideo(watchEndpoint(playlist())));
        assertNull("two videos", QueueCommand.watchVideo(
                watchEndpoint(video().writeRaw(video().toByteArray()))));
    }

    @Test
    public void playlistOfCollection() {
        byte[] playlistWatch = watchEndpoint(playlist());
        byte[] collection = QueueCommand.playPlaylist("PLplaylist");

        assertEquals("PLplaylist", QueueCommand.watchPlaylist(playlistWatch));
        assertEquals("PLplaylist", QueueCommand.watchPlaylist(collection));
        assertTrue(QueueCommand.isPlayback(playlistWatch));
        assertTrue(QueueCommand.isPlayback(collection));

        assertNull("song of a playlist", QueueCommand.watchPlaylist(
                watchEndpoint(video().writeRaw(playlist().toByteArray()))));
        assertNull("invalid playlist", QueueCommand.watchPlaylist(new ProtoWriter()
                .writeMessage(WATCH_PLAYLIST_ENDPOINT, new ProtoWriter().writeString(1, "PL/invalid"))
                .toByteArray()));
        assertThrows(IllegalArgumentException.class, () -> QueueCommand.playPlaylist("PL/invalid"));
        assertThrows("malformed", IllegalArgumentException.class,
                () -> QueueCommand.watchPlaylist(new byte[]{-1}));
    }

    @Test
    public void otherCommandsAreNotPlayback() {
        byte[] queueEdit = QueueCommand.encode(VIDEO_ID, true);

        assertFalse(QueueCommand.isPlayback(queueEdit));
        assertNull(QueueCommand.watchPlaylist(queueEdit));
    }

    @Test
    public void createdCommandsAreRead() {
        assertArrayEquals(new String[]{VIDEO_ID, "PLAY_NEXT"},
                QueueCommand.decode(QueueCommand.encode(VIDEO_ID, true)));
        assertArrayEquals(new String[]{VIDEO_ID, "ADD"},
                QueueCommand.decode(QueueCommand.encode(VIDEO_ID, false)));
        assertEquals(VIDEO_ID, QueueCommand.watchVideo(QueueCommand.watch(VIDEO_ID)));
    }
}
