/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7376
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.casting;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;

import org.junit.After;
import org.junit.Test;

import java.net.InetAddress;
import java.util.List;

import app.morphe.extension.shared.cast.CastDeviceFinder.CastDevice;

public class CastSpeakerTest {

    private static final InetAddress HOST = InetAddress.getLoopbackAddress();
    private static final CastDevice SPEAKER = new CastDevice("id1", "Speaker", HOST, 8009, false);
    private static final CastDevice SPEAKER_PAIR = new CastDevice("id2", "Speaker pair", HOST, 32000, false);

    @After
    public void removeSpeakers() {
        CastSpeaker.update(SPEAKER, false);
        CastSpeaker.update(SPEAKER_PAIR, false);
    }

    private static List<String> foundNames() {
        return CastSpeaker.getFound().stream().map(CastSpeaker::name).toList();
    }

    private static List<CastSpeaker> find(CastDevice... devices) {
        for (CastDevice device : devices) {
            CastSpeaker.update(device, true);
        }
        assertEquals(List.of("Speaker", "Speaker pair"), foundNames());
        return CastSpeaker.getFound();
    }

    /**
     * A stereo pair or speaker group is announced on the address of one of its speakers, with another port.
     */
    @Test
    public void speakerGroupIsListedNextToTheSpeakerThatHostsIt() {
        List<CastSpeaker> found = find(SPEAKER, SPEAKER_PAIR);
        // The list marks the active speaker by its id.
        assertNotEquals(found.get(0).id(), found.get(1).id());
        // Each search finds the same devices again, and a speaker keeps its connection.
        assertEquals(found, find(SPEAKER, SPEAKER_PAIR));
    }

    @Test
    public void movedSpeakerGroupReplacesItsOldEntry() {
        List<CastSpeaker> found = find(SPEAKER, SPEAKER_PAIR);
        List<CastSpeaker> foundAfterMove = find(new CastDevice("id2", "Speaker pair", HOST, 32001, false));

        assertSame(found.get(0), foundAfterMove.get(0));
        assertNotSame(found.get(1), foundAfterMove.get(1));
        // If it is the active speaker, the list still marks it.
        assertEquals(found.get(1).id(), foundAfterMove.get(1).id());

        // The old address times out after the new one answered.
        CastSpeaker.update(SPEAKER_PAIR, null);
        assertEquals(foundAfterMove, CastSpeaker.getFound());
    }

    /**
     * Only the pair plays media, and not the speakers it consists of.
     */
    @Test
    public void speakerIsListedOnlyWhileItCanPlay() {
        CastSpeaker.update(SPEAKER, false);
        CastSpeaker.update(SPEAKER_PAIR, true);
        assertEquals(List.of("Speaker pair"), foundNames());

        // The pair is separated, and later paired again.
        CastSpeaker.update(SPEAKER, true);
        CastSpeaker.update(SPEAKER_PAIR, false);
        assertEquals(List.of("Speaker"), foundNames());
        CastSpeaker.update(SPEAKER, false);
        CastSpeaker.update(SPEAKER_PAIR, true);
        assertEquals(List.of("Speaker pair"), foundNames());
    }

    @Test
    public void speakerThatDoesNotAnswerIsListed() {
        CastSpeaker.update(SPEAKER, null);
        assertEquals(List.of("Speaker"), foundNames());
    }
}
