/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2618
 * https://github.com/MorpheApp/morphe-patches/pull/7017
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.spoof;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.util.Arrays;

public class SabrStallDetectorTest {

    /**
     * Next request policy with a readahead and a wait of 2 seconds.
     */
    private static final byte[] WAIT = {35, 6, 0x08, (byte) 0xA0, 0x01, 0x20, (byte) 0xD0, 0x0F};
    private static final byte[] NO_WAIT = {35, 3, 0x08, (byte) 0xA0, 0x01};
    private static final byte[] MEDIA = {20, 2, 0x18, 0x01, 21, 3, 1, 2, 3};

    private final SabrStallDetector detector = new SabrStallDetector();

    private boolean respond(byte[]... parts) {
        Object callbacks = new Object();
        detector.onRequest(callbacks);
        boolean isStalled = false;
        for (byte[] part : parts) {
            isStalled = detector.isStalled(callbacks, ByteBuffer.wrap(part));
        }
        return isStalled;
    }

    private void respondOften(byte[] part) {
        for (int i = 1; i < SabrStallDetector.MIN_RESPONSES_WITHOUT_MEDIA; i++) {
            assertFalse(respond(part));
        }
    }

    @Test
    public void stalledAfterSomeResponsesWithoutMedia() {
        assertFalse(respond(NO_WAIT, MEDIA));
        respondOften(WAIT);
        assertTrue(respond(WAIT));
        assertTrue(respond(WAIT));
    }

    @Test
    public void mediaEndsTheStall() {
        respondOften(WAIT);
        assertTrue(respond(WAIT));
        assertFalse(respond(WAIT, MEDIA));
        respondOften(WAIT);
        assertTrue(respond(WAIT));
    }

    @Test
    public void notStalledWithoutWait() {
        for (int i = 0; i < 20; i++) {
            assertFalse(respond(NO_WAIT));
        }
    }

    @Test
    public void partsCanBeSplit() {
        respondOften(WAIT);
        assertFalse(respond(Arrays.copyOf(WAIT, 5)));
        assertTrue(respond(Arrays.copyOf(WAIT, 5), Arrays.copyOfRange(WAIT, 5, WAIT.length)));
    }

    @Test
    public void unknownCallbacksAreIgnored() {
        respondOften(WAIT);
        assertTrue(respond(WAIT));
        assertFalse(detector.isStalled(new Object(), ByteBuffer.wrap(WAIT)));
    }
}
