/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.spoof.requests;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.protobuf.CodedOutputStream;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.PlayerConfig;

public class StreamingDataRequestTest {
    private static final int PLAYBACK_START_CONFIG_FIELD = 60102073;
    private static final int AUDIO_CONFIG_FIELD = 55405814;

    private static byte[] playerConfigWithStartConfig(byte[] startConfigBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        CodedOutputStream coded = CodedOutputStream.newInstance(out);
        if (startConfigBytes != null) {
            coded.writeByteArray(PLAYBACK_START_CONFIG_FIELD, startConfigBytes);
        }
        coded.flush();
        return out.toByteArray();
    }

    private static byte[] samplePlaybackStartConfig(long startMs) throws IOException {
        // Minimal nested PlaybackStartPolicy-shaped message (field 6 -> field 1 = startMs).
        ByteArrayOutputStream inner = new ByteArrayOutputStream();
        CodedOutputStream innerCoded = CodedOutputStream.newInstance(inner);
        innerCoded.writeInt64(1, startMs);
        innerCoded.flush();

        ByteArrayOutputStream outer = new ByteArrayOutputStream();
        CodedOutputStream outerCoded = CodedOutputStream.newInstance(outer);
        outerCoded.writeByteArray(6, inner.toByteArray());
        outerCoded.flush();
        return outer.toByteArray();
    }

    @Test
    public void preservesPlaybackStartConfigFromAppPlayerConfig() throws IOException {
        byte[] expectedStartConfig = samplePlaybackStartConfig(123_000L);
        byte[] appPlayerConfig = playerConfigWithStartConfig(expectedStartConfig);

        // Spoofed client config without playbackStartConfig, carrying another field.
        ByteArrayOutputStream spoofedOut = new ByteArrayOutputStream();
        CodedOutputStream spoofedCoded = CodedOutputStream.newInstance(spoofedOut);
        ByteArrayOutputStream audioOut = new ByteArrayOutputStream();
        CodedOutputStream audioCoded = CodedOutputStream.newInstance(audioOut);
        audioCoded.writeBool(4, false);
        audioCoded.flush();
        spoofedCoded.writeByteArray(AUDIO_CONFIG_FIELD, audioOut.toByteArray());
        spoofedCoded.flush();

        byte[] merged = StreamingDataRequest.addAppPlayerConfig(
                spoofedOut.toByteArray(), appPlayerConfig);
        PlayerConfig parsed = PlayerConfig.parseFrom(merged);

        assertTrue(parsed.hasPlaybackStartConfig());
        assertArrayEquals(expectedStartConfig, parsed.getPlaybackStartConfig().toByteArray());
        assertTrue(parsed.hasAudioConfig());
    }

    @Test
    public void clearsPlaybackStartConfigWhenAbsentInAppPlayerConfig() throws IOException {
        byte[] spoofedWithStaleStart = playerConfigWithStartConfig(samplePlaybackStartConfig(45_000L));
        byte[] emptyAppConfig = playerConfigWithStartConfig(null);

        byte[] merged = StreamingDataRequest.addAppPlayerConfig(
                spoofedWithStaleStart, emptyAppConfig);
        PlayerConfig parsed = PlayerConfig.parseFrom(merged);

        assertFalse(parsed.hasPlaybackStartConfig());
    }
}
