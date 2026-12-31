/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.casting;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import org.junit.Test;

import java.net.InetAddress;
import java.util.List;

import app.morphe.extension.shared.cast.CastDeviceFinder.CastDevice;

public class CastSpeakerTest {

    /**
     * A stereo pair or speaker group is announced on the address of one of its speakers, with another port.
     */
    @Test
    public void speakerGroupIsListedNextToTheSpeakerThatHostsIt() throws Exception {
        InetAddress host = InetAddress.getByName("192.0.2.102");
        CastSpeaker.onFound(new CastDevice("Speaker", host, 8009));
        CastSpeaker.onFound(new CastDevice("Speaker pair", host, 32000));
        // Each search finds the same devices again.
        CastSpeaker.onFound(new CastDevice("Speaker", host, 8009));

        List<CastSpeaker> found = CastSpeaker.getFound();
        assertEquals(List.of("Speaker", "Speaker pair"), found.stream().map(CastSpeaker::name).toList());
        // The list marks the active speaker by its id.
        assertNotEquals(found.get(0).id(), found.get(1).id());
    }
}
