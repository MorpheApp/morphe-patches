/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7246
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.smartdownloads.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

import app.morphe.extension.music.patches.smartdownloads.sync.SmartSyncPayload.SyncTrack;
import app.morphe.extension.shared.TestEnvironment;
import app.morphe.extension.shared.utils.StreamUtils;

public class SmartSyncPayloadTest {

    private static final long CREATED_SEC = 1_790_000_000L;

    @BeforeClass
    public static void setUp() {
        TestEnvironment.bootstrap();
    }

    private static SyncTrack track(String videoId, int flags, int playCount, long lastPlayedSec) {
        return new SyncTrack(videoId, flags, playCount, 1, lastPlayedSec, "", "");
    }

    private static SmartSyncPayload payload(SyncTrack... tracks) {
        SmartSyncPayload payload = new SmartSyncPayload(CREATED_SEC);
        for (SyncTrack track : tracks) {
            payload.add(track);
        }
        return payload;
    }

    /**
     * @return A backup with any JSON, in the format of the first release.
     */
    private static String describe(String json) throws Exception {
        return SmartSyncPayload.MARKER_START + "\n"
                + Base64.getEncoder().encodeToString(
                        StreamUtils.compressGzip(json.getBytes(StandardCharsets.UTF_8)))
                + "\n" + SmartSyncPayload.MARKER_END;
    }

    @Test
    public void keepsEverySongAndItsState() throws Exception {
        SmartSyncPayload payload = payload(
                new SyncTrack("abcdefghijk", SmartSyncPayload.FLAG_PINNED | SmartSyncPayload.FLAG_LIKED,
                        12, 4, 1_789_999_999L, "Title \"1\"", "Artist é"),
                new SyncTrack("ABC-EFG_IJK", SmartSyncPayload.FLAG_EXCLUDED, 0, 0, 0, "", ""));

        SmartSyncPayload decoded = SmartSyncPayload.decode(payload.encode().text());

        assertNotNull(decoded);
        assertEquals(CREATED_SEC, decoded.createdSec);
        assertEquals(payload.tracks, decoded.tracks);
        assertEquals(payload.getContentHash(), decoded.getContentHash());
    }

    @Test
    public void readsTextThatWasEditedAroundTheBackup() throws Exception {
        String text = payload(track("abcdefghijk", 1, 1, 1)).encode().text();
        // Lines can end differently after an edit.
        SmartSyncPayload decoded = SmartSyncPayload.decode("My note\n" + text.replace("\n", "\r\n") + "\nMore");

        assertNotNull(decoded);
        assertEquals(1, decoded.tracks.size());
    }

    @Test
    public void doesNotReadBrokenBackups() throws Exception {
        String text = payload(track("abcdefghijk", 1, 1, 1)).encode().text();
        final int end = text.indexOf(SmartSyncPayload.MARKER_END);

        assertNull(SmartSyncPayload.decode(""));
        assertNull(SmartSyncPayload.decode("Only text"));
        assertNull("Cut off", SmartSyncPayload.decode(text.substring(0, end)));
        assertNull("Characters are missing",
                SmartSyncPayload.decode(text.substring(0, end - 20) + text.substring(end)));
        assertNull("Markers in the wrong order", SmartSyncPayload.decode(
                SmartSyncPayload.MARKER_END + SmartSyncPayload.MARKER_START));
        assertNull("Not JSON", SmartSyncPayload.decode(describe("text")));
        assertNull("Newer format", SmartSyncPayload.decode(describe("{\"v\":2,\"ts\":1,\"t\":[]}")));
    }

    @Test
    public void doesNotUnpackHugeData() throws Exception {
        String description = describe("{\"v\":1,\"ts\":1,\"t\":[],\"x\":\"" + "a".repeat(5_000_000) + "\"}");

        assertNull(SmartSyncPayload.decode(description));
    }

    @Test
    public void ignoresInvalidSongs() throws Exception {
        SmartSyncPayload decoded = SmartSyncPayload.decode(describe("{\"v\":1,\"ts\":1,\"t\":["
                + "[\"../../../abc\",1,1,1,1],[\"\",1,1,1,1],5,[],[\"abcdefghijk\",1,-5,-1,-9]]}"));

        assertNotNull(decoded);
        assertEquals(Set.of("abcdefghijk"), decoded.tracks.keySet());
        assertEquals(new SyncTrack("abcdefghijk", 1, 0, 0, 0, "", ""), decoded.tracks.get("abcdefghijk"));
    }

    @Test
    public void leavesOutTheLeastImportantSongs() throws Exception {
        SmartSyncPayload payload = new SmartSyncPayload(CREATED_SEC);
        Random random = new Random(1);
        for (int i = 0; i < 1000; i++) {
            // Songs that were played last come first, so the order in the list does not matter.
            String videoId = String.format(Locale.ROOT, "%04d%07x", i, random.nextInt(0x0FFFFFFF));
            payload.add(new SyncTrack(videoId, 0, random.nextInt(100), 1,
                    CREATED_SEC - i * 1000L - random.nextInt(1000), "Title " + videoId, "Artist"));
        }
        payload.add(track("pinnedSong1", SmartSyncPayload.FLAG_PINNED, 0, 0));
        payload.add(track("protected11", SmartSyncPayload.FLAG_PROTECTED, 0, 0));
        payload.add(track("downloaded1", SmartSyncPayload.FLAG_CACHED, 0, 0));

        SmartSyncPayload.Description description = payload.encode();
        SmartSyncPayload decoded = SmartSyncPayload.decode(description.text());

        assertTrue(description.text().length() <= SmartSyncPayload.MAX_DESCRIPTION_LENGTH);
        assertNotNull(decoded);
        assertEquals(description.songCount(), decoded.tracks.size());
        assertTrue("Some songs do not fit", decoded.tracks.size() < payload.tracks.size());
        assertTrue("The space is used", description.text().length() > SmartSyncPayload.MAX_DESCRIPTION_LENGTH - 100);

        List<String> saved = List.copyOf(decoded.tracks.keySet());
        assertEquals(Set.of("pinnedSong1", "protected11"), Set.copyOf(saved.subList(0, 2)));
        assertEquals("downloaded1", saved.get(2));
        for (int i = 3; i < saved.size(); i++) {
            assertTrue(saved.get(i).startsWith(String.format(Locale.ROOT, "%04d", i - 3)));
        }
    }

    @Test
    public void shortensNamesWithoutSplittingAnEmoji() throws Exception {
        SmartSyncPayload decoded = SmartSyncPayload.decode(payload(new SyncTrack("abcdefghijk", 0, 1, 1, 1,
                "a".repeat(35) + "😀", "b".repeat(100))).encode().text());

        assertNotNull(decoded);
        SyncTrack track = decoded.tracks.get("abcdefghijk");
        assertNotNull(track);
        assertEquals("a".repeat(35), track.title());
        assertEquals("b".repeat(24), track.artist());
    }

    @Test
    public void mergeKeepsTheSongsOfBoth() {
        SmartSyncPayload merged = SmartSyncPayload.merge(
                payload(new SyncTrack("abcdefghijk", SmartSyncPayload.FLAG_LIKED, 2, 5, 10, "", "Artist"),
                        track("onlyLocal11", 0, 1, 1)),
                payload(new SyncTrack("abcdefghijk", SmartSyncPayload.FLAG_PINNED, 7, 1, 5, "Title", "Other"),
                        track("onlyRemote1", SmartSyncPayload.FLAG_EXCLUDED, 1, 1)));

        assertEquals(Set.of("abcdefghijk", "onlyLocal11", "onlyRemote1"), merged.tracks.keySet());
        assertEquals(new SyncTrack("abcdefghijk", SmartSyncPayload.FLAG_LIKED | SmartSyncPayload.FLAG_PINNED,
                7, 5, 10, "Title", "Artist"), merged.tracks.get("abcdefghijk"));
        assertTrue(merged.tracks.get("onlyRemote1").hasFlag(SmartSyncPayload.FLAG_EXCLUDED));
    }

    @Test
    public void mergeDoesNotChangeIfASongIsExcluded() {
        final int excluded = SmartSyncPayload.FLAG_EXCLUDED;
        SyncTrack included = track("abcdefghijk", SmartSyncPayload.FLAG_CACHED, 1, 1);
        SyncTrack notWanted = track("abcdefghijk", excluded, 1, 1);

        assertFalse(SmartSyncPayload.merge(payload(included), payload(notWanted))
                .tracks.get("abcdefghijk").hasFlag(excluded));
        assertEquals(excluded, SmartSyncPayload.merge(payload(notWanted), payload(included))
                .tracks.get("abcdefghijk").flags());
    }
}
