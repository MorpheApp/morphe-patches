/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.casting;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import org.junit.After;
import org.junit.Test;

import java.net.InetAddress;
import java.util.List;

import app.morphe.extension.shared.cast.CastDeviceFinder.CastDevice;

public class CastSpeakerTest {

    private static final InetAddress HOST = InetAddress.getLoopbackAddress();
    private static final CastDevice SPEAKER = new CastDevice("Speaker", HOST, 8009);
    private static final CastDevice SPEAKER_PAIR = new CastDevice("Speaker pair", HOST, 32000);

    @After
    public void removeSpeakers() {
        CastSpeaker.update(SPEAKER, false);
        CastSpeaker.update(SPEAKER_PAIR, false);
    }

    private static List<String> foundNames() {
        return CastSpeaker.getFound().stream().map(CastSpeaker::name).toList();
    }

    /**
     * A stereo pair or speaker group is announced on the address of one of its speakers, with another port.
     */
    @Test
    public void speakerGroupIsListedNextToTheSpeakerThatHostsIt() {
        CastSpeaker.update(SPEAKER, true);
        CastSpeaker.update(SPEAKER_PAIR, true);
        // Each search finds the same devices again.
        CastSpeaker.update(SPEAKER, true);

        assertEquals(List.of("Speaker", "Speaker pair"), foundNames());
        // The list marks the active speaker by its id.
        List<CastSpeaker> found = CastSpeaker.getFound();
        assertNotEquals(found.get(0).id(), found.get(1).id());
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
}
