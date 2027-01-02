/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7407
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.List;

import app.morphe.extension.shared.innertube.utils.ProtoFields;
import app.morphe.extension.youtube.innertube.ClientAbrStateOuterClass.ClientAbrState;
import app.morphe.extension.youtube.patches.PlaybackBufferPatch.BufferedMedia;
import app.morphe.extension.youtube.patches.utils.ProtoNode;

public class PlaybackBufferPatchTest {
    private static final int AUDIO = 251;
    private static final int VIDEO_240P = 133;
    private static final int VIDEO_480P = 135;
    private static final int VIDEO_1080P = 299;

    private static byte[] range(int itag, double startSeconds, double endSeconds, boolean isDiskCache) throws IOException {
        final long start = (long) (startSeconds * 1000);
        final long duration = (long) (endSeconds * 1000) - start;
        return ProtoNode.encodeMessage(3, ProtoNode.encode(output -> {
            output.writeByteArray(1, ProtoNode.encode(format -> format.writeInt32(1, itag)));
            output.writeByteArray(6, ProtoNode.encode(time -> {
                time.writeInt64(1, start);
                time.writeInt64(2, duration);
                time.writeInt64(3, 1000);
            }));
            if (isDiskCache) {
                output.writeInt32(7, 1);
            }
            output.writeInt64(13, duration * 10);
        }));
    }

    private static byte[] request(double playerTimeSeconds, byte[]... ranges) throws IOException {
        return request(1080, playerTimeSeconds, ranges);
    }

    private static byte[] request(int resolution, double playerTimeSeconds, byte[]... ranges) throws IOException {
        byte[] abrState = ProtoNode.encode(output -> {
            // The last selected quality is kept after selecting 'Auto'.
            output.writeInt32(16, 1080);
            output.writeInt32(18, 1080);
            if (resolution > 0) {
                output.writeInt32(21, resolution);
            }
            output.writeInt64(28, (long) (playerTimeSeconds * 1000));
            output.writeInt64(29, 77);
        });
        return ProtoNode.concat(ProtoNode.encodeMessage(1, abrState), ProtoNode.concat(ranges),
                ProtoNode.encode(output -> output.writeInt32(23, AUDIO)));
    }

    private static BufferedMedia readBufferedMedia(byte[] request) throws IOException {
        return PlaybackBufferPatch.readBufferedMedia(ProtoNode.parseShallow(request),
                ClientAbrState.parseFrom(ProtoFields.readBytes(request, 1)));
    }

    @Test
    public void trackThatEndsFirstIsUsed() throws IOException {
        BufferedMedia media = readBufferedMedia(request(2,
                range(VIDEO_480P, 0, 22.1, false), range(AUDIO, 0, 20, false)));
        assertEquals(new BufferedMedia(20_000, 20), media);
    }

    @Test
    public void autoQualityIsNotBuffered() throws IOException {
        assertNull(readBufferedMedia(request(0, 2,
                range(VIDEO_480P, 0, 22.1, false), range(AUDIO, 0, 20, false))));
    }

    @Test
    public void diskCacheOfThePreviousQualityIsNotUsed() throws IOException {
        // 240p was selected while 1080p was playing. The player has dropped the 1080p after the playing segment.
        BufferedMedia media = readBufferedMedia(request(37.2,
                range(VIDEO_1080P, 33.7, 39.2, false), range(AUDIO, 0, 120, false),
                range(VIDEO_1080P, 22.1, 110.3, true), range(AUDIO, 0, 120, true),
                range(VIDEO_480P, 0, 104.8, true)));
        assertEquals(39_200, media.endMs());

        media = readBufferedMedia(request(37.7, range(VIDEO_1080P, 33.7, 39.2, false),
                range(VIDEO_240P, 39.2, 50.1, false), range(AUDIO, 0, 120, false)));
        assertEquals("The qualities play one after the other", 50_100, media.endMs());
    }

    @Test
    public void mediaAfterAGapIsNotUsed() throws IOException {
        BufferedMedia media = readBufferedMedia(request(10,
                range(VIDEO_480P, 183.8, 266.8, false), range(AUDIO, 0, 30, false),
                range(AUDIO, 180, 270, false), range(VIDEO_480P, 6.8, 34, false)));
        assertEquals(30_000, media.endMs());
    }

    @Test
    public void nothingIsUsedWithoutBothTracksAtThePosition() throws IOException {
        assertNull("First request", readBufferedMedia(request(0)));
        assertNull("Only audio", readBufferedMedia(request(5, range(AUDIO, 0, 30, false))));
        assertNull("After seeking", readBufferedMedia(request(186,
                range(VIDEO_480P, 0, 137, false), range(AUDIO, 0, 140, false))));
    }

    private static byte[] format(int itag, long lastModified) throws IOException {
        return ProtoNode.encode(output -> {
            output.writeInt32(1, itag);
            output.writeInt64(2, lastModified);
        });
    }

    private static byte[] time(long start, long duration, long timescale) throws IOException {
        return ProtoNode.encode(output -> {
            output.writeInt64(1, start);
            output.writeInt64(2, duration);
            output.writeInt64(3, timescale);
        });
    }

    private static byte[] rangeWithoutSize(byte[] format, byte[] time) throws IOException {
        return ProtoNode.encodeMessage(3, ProtoNode.encode(output -> {
            output.writeByteArray(1, format);
            output.writeByteArray(6, time);
        }));
    }

    private static byte[] mediaHeader(byte[] format, long bytes, byte[] time) throws IOException {
        return ProtoNode.encode(output -> {
            output.writeByteArray(13, format);
            output.writeInt64(14, bytes);
            output.writeByteArray(15, time);
        });
    }

    @Test
    public void bitrateOfTheResponseIsUsedWithoutTheSizeOfTheRanges() throws IOException {
        // Values of a request and its responses in 21.28.
        byte[] audio = format(AUDIO, 1726292440635339L);
        byte[] video = format(137, 1777863435793642L);
        byte[] request = request(702.38, rangeWithoutSize(audio, time(690_001, 20_000, 1000)),
                rangeWithoutSize(video, time(16_797_781, 267_267, 24_000)));
        assertNull("Nothing was received", readBufferedMedia(request));

        PlaybackBufferPatch.onMediaHeader(mediaHeader(audio, 183_474, time(690_001, 10_000, 1000)));
        PlaybackBufferPatch.onMediaHeader(mediaHeader(format(137, 5), 1_000_000, time(0, 24_000, 24_000)));
        assertNull("Same itag of another video", readBufferedMedia(request));

        PlaybackBufferPatch.onMediaHeader(mediaHeader(video, 3_369_405, time(17_364_347, 149_149, 24_000)));
        PlaybackBufferPatch.onMediaHeader(mediaHeader(video, 163_612, time(17_513_496, 74_074, 24_000)));
        BufferedMedia media = readBufferedMedia(request);
        assertEquals(710_001, media.endMs());
        assertEquals("Largest segment after one smaller", 18.35 + 542.2 * 0.9, media.bytesPerMs(), 0.1);
    }

    @Test
    public void onlyThePlayerTimeIsReplaced() throws IOException {
        byte[] message = request(2, range(AUDIO, 0, 20, false));
        List<ProtoNode> fields = ProtoNode.parseShallow(message);
        byte[] newMessage = PlaybackBufferPatch.replacePlayerTime(fields, 1_000_000);
        assertEquals(1_000_000, ProtoFields.readVarint(ProtoFields.readBytes(newMessage, 1), 28, -1));
        assertArrayEquals(message, PlaybackBufferPatch.replacePlayerTime(fields, 2000));
    }

    @Test
    public void playbackIsStartedOnceThePositionMoves() {
        // No other test calls it, so this is the first request after the app starts.
        assertFalse("Resumed video", PlaybackBufferPatch.isPlaybackStarted(50_000, 9000));
        assertFalse("New playback", PlaybackBufferPatch.isPlaybackStarted(200_000, 40));
        assertFalse("Still loading", PlaybackBufferPatch.isPlaybackStarted(200_000, 3000));
        assertTrue(PlaybackBufferPatch.isPlaybackStarted(212_000, 15_000));
        assertFalse("Seek back", PlaybackBufferPatch.isPlaybackStarted(10_000, 20));
        assertTrue(PlaybackBufferPatch.isPlaybackStarted(11_000, 1020));
    }

    private static byte[] policy(long readaheadMs, long backoffMs, int cookieSize) throws IOException {
        return ProtoNode.encode(output -> {
            output.writeInt64(1, readaheadMs);
            output.writeInt64(2, readaheadMs);
            output.writeInt64(3, 60_000);
            if (backoffMs > 0) {
                output.writeInt64(4, backoffMs);
            }
            output.writeByteArray(7, new byte[cookieSize]);
        });
    }

    private static ByteBuffer chunk(byte[] policy) {
        ByteBuffer chunk = ByteBuffer.allocate(policy.length + 10);
        chunk.position(2);
        chunk.put((byte) 21).put((byte) 35);
        if (policy.length < 128) {
            chunk.put((byte) policy.length);
        } else {
            chunk.put((byte) (0x80 | policy.length & 0x3F)).put((byte) (policy.length >> 6));
        }
        chunk.put(policy).put((byte) 99).flip().position(2);
        return chunk;
    }

    @Test
    public void readaheadIsRaised() throws IOException {
        // The second size needs a longer header after the targets are raised.
        for (int cookieSize : new int[]{4, 128 - 2 * 3 - 4 - 2 - 1, 300}) {
            byte[] policy = policy(8000, 0, cookieSize);
            ByteBuffer chunk = chunk(policy);
            final int offset = chunk.limit() - 1 - policy.length;
            ByteBuffer raised = PlaybackBufferPatch.raiseReadahead(chunk, offset, policy.length, 80_000);
            byte[] newPolicy = policy(80_000, 0, cookieSize);
            ByteBuffer expected = chunk(newPolicy);
            assertEquals(expected, raised);
            assertEquals("The chunk of the app is not changed", chunk(policy), chunk);
        }
    }

    @Test
    public void otherPoliciesAreNotChanged() throws IOException {
        for (byte[] policy : new byte[][]{policy(90_000, 0, 4), policy(8000, 2000, 4)}) {
            ByteBuffer chunk = chunk(policy);
            assertSame(chunk, PlaybackBufferPatch.raiseReadahead(
                    chunk, chunk.limit() - 1 - policy.length, policy.length, 80_000));
        }
    }
}
