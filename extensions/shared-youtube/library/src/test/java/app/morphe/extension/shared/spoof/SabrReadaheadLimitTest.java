/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */


package app.morphe.extension.shared.spoof;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.CodedOutputStream;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;

public class SabrReadaheadLimitTest {

    /**
     * The limit if no media was received yet.
     */
    private static final long LIMIT_MS = 120_000;
    private static final int PLAYBACK_COOKIE_FIELD = 7;

    private static byte[] policy(long audioMs, long videoMs, long backoffMs) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CodedOutputStream output = CodedOutputStream.newInstance(bytes);
        output.writeInt64(SabrReadaheadLimit.POLICY_TARGET_AUDIO_READAHEAD_MS_FIELD, audioMs);
        // Has the bytes of a target that is too large.
        output.writeByteArray(PLAYBACK_COOKIE_FIELD, new byte[]{8, (byte) 0xFF, (byte) 0xFF, 0x7F});
        output.writeInt64(SabrReadaheadLimit.POLICY_BACKOFF_TIME_MS_FIELD, backoffMs);
        output.writeInt64(SabrReadaheadLimit.POLICY_TARGET_VIDEO_READAHEAD_MS_FIELD, videoMs);
        output.flush();
        return bytes.toByteArray();
    }

    private static byte[] limit(byte[] policy) {
        final int offset = 3;
        ByteBuffer chunk = ByteBuffer.allocate(offset + policy.length + 1);
        for (int i = 0; i < policy.length; i++) {
            chunk.put(offset + i, policy[i]);
        }
        SabrReadaheadLimit.limitReadahead(chunk, offset, policy.length);
        assertEquals("The reader continues from the position", 0, chunk.position());

        byte[] limited = new byte[policy.length];
        for (int i = 0; i < limited.length; i++) {
            limited[i] = chunk.get(offset + i);
        }
        return limited;
    }

    @Test
    public void targetsAreLoweredWithoutChangingTheSize() throws IOException {
        // Takes more bytes than the limit.
        final long audioMs = 1L << 40;
        CodedInputStream input = CodedInputStream.newInstance(limit(policy(audioMs, LIMIT_MS + 1, 500_000)));
        input.readTag();
        assertEquals(LIMIT_MS, input.readInt64());
        input.skipField(input.readTag());
        input.readTag();
        assertEquals("Only the targets are limited", 500_000, input.readInt64());
        input.readTag();
        assertEquals(LIMIT_MS, input.readInt64());
        assertEquals(0, input.readTag());
    }

    @Test
    public void otherPoliciesAreNotChanged() throws IOException {
        byte[] policy = policy(10_000, LIMIT_MS, 500_000);
        assertArrayEquals(policy, limit(policy));

        byte[] truncated = {8, (byte) 0xFF, (byte) 0xFF};
        assertArrayEquals(truncated, limit(truncated));
    }
}
