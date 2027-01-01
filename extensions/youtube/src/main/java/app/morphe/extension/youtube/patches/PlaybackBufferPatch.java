/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3386
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import androidx.annotation.Nullable;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.WireFormat;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.innertube.utils.ProtoFields;
import app.morphe.extension.shared.patches.MediaHttpRequest;
import app.morphe.extension.shared.spoof.SabrResponseReader;
import app.morphe.extension.shared.spoof.SpoofVideoStreamsPatch;
import app.morphe.extension.shared.utils.StreamUtils;
import app.morphe.extension.youtube.innertube.ClientAbrStateOuterClass.ClientAbrState;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.ShortsPlayerState;

@SuppressWarnings("unused")
public class PlaybackBufferPatch {

    public enum PlaybackBufferSize {
        DEFAULT(1),
        LOW(2),
        MEDIUM(4),
        MAXIMUM(8);

        /**
         * Upper limit for the buffer memory, regardless of the selected size.
         */
        private static final int MAX_BYTE_LIMIT = 128 * 1024 * 1024;

        private final int multiplier;

        PlaybackBufferSize(int multiplier) {
            this.multiplier = multiplier;
        }

        public long scaleBufferedDurationUs(long bufferedUs) {
            if (this == DEFAULT) {
                return bufferedUs;
            }
            return bufferedUs / multiplier;
        }

        public int scaleByteLimit(int bytes) {
            if (this == DEFAULT) {
                return bytes;
            }

            final long scaled = (long) bytes * multiplier;
            return (int) Math.min(scaled, Math.max(bytes, MAX_BYTE_LIMIT));
        }

        /**
         * @return How much media SABR streams buffer ahead. The server starts with about 10 seconds.
         */
        long getSabrReadaheadMs() {
            return 10_000L * multiplier;
        }
    }

    private static final int PART_MEDIA_HEADER = 20;
    private static final int MEDIA_HEADER_LENGTH_FIELD = 14;
    private static final int MEDIA_HEADER_FORMAT_FIELD = 13;
    private static final int MEDIA_HEADER_TIME_FIELD = 15;

    private static final int PART_NEXT_REQUEST_POLICY = 35;
    private static final int POLICY_AUDIO_READAHEAD_MS_FIELD = 1;
    private static final int POLICY_VIDEO_READAHEAD_MS_FIELD = 2;
    private static final int POLICY_BACKOFF_MS_FIELD = 4;

    private static final int REQUEST_CLIENT_ABR_STATE_FIELD = 1;
    private static final int REQUEST_BUFFERED_RANGE_FIELD = 3;
    private static final int REQUEST_AUDIO_FORMAT_FIELD = 16;
    private static final int REQUEST_PLAYING_AUDIO_ITAG_FIELD = 23;
    private static final int CLIENT_ABR_STATE_PLAYER_TIME_MS_FIELD = 28;
    /**
     * Time since the playback was started or the user sought.
     */
    private static final int CLIENT_ABR_STATE_TIME_SINCE_SEEK_MS_FIELD = 29;

    private static final int FORMAT_ITAG_FIELD = 1;
    private static final int FORMAT_LAST_MODIFIED_FIELD = 2;
    private static final int RANGE_FORMAT_FIELD = 1;
    private static final int RANGE_TIME_FIELD = 6;
    private static final int RANGE_IS_DISK_CACHE_FIELD = 7;
    private static final int RANGE_BYTES_FIELD = 13;
    private static final int TIME_START_FIELD = 1;
    private static final int TIME_DURATION_FIELD = 2;
    private static final int TIME_TIMESCALE_FIELD = 3;

    /**
     * The server sends more media only if less than its readahead is buffered, which is at least 8 seconds.
     * So it is told that this much is buffered.
     */
    private static final long TOLD_BUFFERED_MS = 5_000;

    /**
     * Segments of a format can have small gaps between them, because their times are rounded.
     */
    private static final long MAX_SEGMENT_GAP_MS = 100;

    /**
     * More media is buffered only after this much was played since the start or the last seek,
     * otherwise the video starts later because much more is received before it.
     */
    private static final long MIN_PLAYED_MS = 1_000;

    /**
     * Memory that the media buffered ahead can use, as the app keeps it in the Java heap.
     */
    private static final long MAX_SABR_BUFFERED_BYTES =
            Math.min(100L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 5);

    /**
     * The bitrate of a format follows the largest segments, and lowers slowly after them.
     */
    private static final double BITRATE_DECAY = 0.9;

    /**
     * Bytes per millisecond of the formats that were received. Each video adds only a few of them.
     */
    private static final Map<Format, Double> receivedBitrates = Collections.synchronizedMap(new HashMap<>());

    /**
     * Editors of the responses, by the native callbacks of their request.
     */
    private static final Map<Object, ResponseEditor> responseEditors =
            Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Media that is buffered in memory without gaps from the playback position, for both audio and video.
     */
    record BufferedMedia(long playerTimeMs, long timeSinceSeekMs, long endMs, double bytesPerMs) {
    }

    /**
     * The first request after the app starts is always of a new playback.
     */
    private static long lastTimeSinceSeekMs = Long.MAX_VALUE;
    private static long firstPlayerTimeMs;

    private record BufferedRange(boolean isAudio, long startMs, long endMs, double bytesPerMs) {
    }

    /**
     * The last modified time is different for each video.
     */
    private record Format(long itag, long lastModified) {
        static Format parse(byte[] format) throws IOException {
            return new Format(ProtoFields.readVarint(format, FORMAT_ITAG_FIELD, -1),
                    ProtoFields.readVarint(format, FORMAT_LAST_MODIFIED_FIELD, 0));
        }
    }

    /**
     * Raises the readahead in the response of a request, and reads the bitrate of its media.
     */
    private static final class ResponseEditor {
        private final long readaheadMs;
        private final SabrResponseReader reader = new SabrResponseReader(
                this::onPolicy, PART_NEXT_REQUEST_POLICY,
                (partType, part) -> onMediaHeader(part), PART_MEDIA_HEADER);
        private ByteBuffer receivedChunk;
        private ByteBuffer nativeChunk;

        /**
         * @param readaheadMs Readahead that lower targets are raised to, or 0 to only read the bitrate.
         */
        ResponseEditor(long readaheadMs) {
            this.readaheadMs = readaheadMs;
        }

        synchronized ByteBuffer read(ByteBuffer chunk) {
            receivedChunk = nativeChunk = chunk;
            reader.read(chunk);
            ByteBuffer result = nativeChunk;
            receivedChunk = nativeChunk = null;
            return result;
        }

        private void onPolicy(ByteBuffer chunk, int offset, int length) {
            // Offsets are of the chunk that was received, so only one policy of a chunk can be changed.
            if (nativeChunk == receivedChunk) {
                nativeChunk = raiseReadahead(nativeChunk, offset, length, readaheadMs);
            }
        }
    }

    /**
     * Injection point.
     * <p>
     * Dividing the buffered duration is the same as multiplying the duration limits.
     */
    public static long scaleBufferedDurationUs(long bufferedUs) {
        return Settings.PLAYBACK_BUFFER_SIZE.get().scaleBufferedDurationUs(bufferedUs);
    }

    /**
     * Injection point.
     */
    public static int scaleByteLimit(int bytes) {
        return Settings.PLAYBACK_BUFFER_SIZE.get().scaleByteLimit(bytes);
    }

    /**
     * Injection point.
     * <p>
     * Called off the main thread when native code starts a media request.
     * The server only sends media if little is buffered after the playback position. So the request tells
     * a position closer to the end of the buffered media, until the selected amount is buffered.
     * The position is always inside the media that is buffered, so no media is skipped.
     */
    public static MediaHttpRequest onMediaRequest(MediaHttpRequest request, Object callbacks) {
        try {
            PlaybackBufferSize size = Settings.PLAYBACK_BUFFER_SIZE.get();
            // Spoofed clients have their own readahead.
            if (size == PlaybackBufferSize.DEFAULT || SpoofVideoStreamsPatch.isSpoofingEnabled()) {
                return request;
            }
            String url = request.patch_getUrl();
            byte[] body = request.patch_getBody();
            if (url == null || body == null || !url.contains("/videoplayback") || !url.contains("sabr=1")) {
                return request;
            }
            // The media buffered of a live stream is not cleared when the quality is changed,
            // and a Short loops with the media that is buffered.
            if (VideoInformation.isLiveStream() || ShortsPlayerState.isOpen()) {
                return request;
            }

            final boolean compressed = StreamUtils.isGzip(body);
            byte[] message = StreamUtils.decompressIfGzip(body);
            BufferedMedia media = readBufferedMedia(message);
            if (media == null || !isPlaybackStarted(media.playerTimeMs, media.timeSinceSeekMs)) {
                Logger.printDebug(() -> "SABR readahead of the server is used, buffered media: " + media);
                responseEditors.put(callbacks, new ResponseEditor(0));
                return request;
            }
            final long readaheadMs = Math.min(size.getSabrReadaheadMs(),
                    (long) (MAX_SABR_BUFFERED_BYTES / media.bytesPerMs));
            final long bufferedMs = media.endMs - media.playerTimeMs;
            responseEditors.put(callbacks, new ResponseEditor(readaheadMs));

            final boolean isMoved = bufferedMs > TOLD_BUFFERED_MS && bufferedMs < readaheadMs;
            Logger.printDebug(() -> "SABR position: " + media.playerTimeMs + " buffered: " + bufferedMs
                    + " readahead: " + readaheadMs + " moved: " + isMoved);
            if (!isMoved) {
                return request;
            }
            byte[] newMessage = replacePlayerTime(message, media.endMs - TOLD_BUFFERED_MS);
            return request.patch_withBodyAndHeaders(
                    compressed ? StreamUtils.compressGzip(newMessage) : newMessage, request.patch_getHeaders());
        } catch (Exception ex) {
            Logger.printException(() -> "onMediaRequest failure", ex);
            return request;
        }
    }

    /**
     * Injection point.
     * Called with each chunk of a media response, before native code reads it.
     */
    public static ByteBuffer onMediaResponseChunk(Object callbacks, @Nullable ByteBuffer chunk) {
        ResponseEditor editor = chunk == null ? null : responseEditors.get(callbacks);
        if (editor == null) {
            return chunk;
        }
        try {
            return editor.read(chunk);
        } catch (Exception ex) {
            responseEditors.remove(callbacks);
            Logger.printException(() -> "onMediaResponseChunk failure", ex);
            return chunk;
        }
    }

    /**
     * @param header A MediaHeader, which is sent before each segment.
     */
    static void onMediaHeader(byte[] header) {
        try {
            byte[] format = ProtoFields.readBytes(header, MEDIA_HEADER_FORMAT_FIELD);
            byte[] time = ProtoFields.readBytes(header, MEDIA_HEADER_TIME_FIELD);
            final long bytes = ProtoFields.readVarint(header, MEDIA_HEADER_LENGTH_FIELD, 0);
            // Init segments have no time.
            if (format == null || time == null || bytes <= 0) {
                return;
            }
            final long timescale = ProtoFields.readVarint(time, TIME_TIMESCALE_FIELD, 0);
            final long duration = ProtoFields.readVarint(time, TIME_DURATION_FIELD, 0);
            if (timescale > 0 && duration > 0) {
                receivedBitrates.merge(Format.parse(format), (double) bytes * timescale / (duration * 1000),
                        (oldBitrate, newBitrate) -> Math.max(newBitrate, oldBitrate * BITRATE_DECAY));
            }
        } catch (IOException ex) {
            Logger.printInfo(() -> "Could not read media header", ex);
        }
    }

    /**
     * @return If media was played since the first request after the start of the playback or the last seek.
     */
    static synchronized boolean isPlaybackStarted(long playerTimeMs, long timeSinceSeekMs) {
        if (timeSinceSeekMs < lastTimeSinceSeekMs || playerTimeMs < firstPlayerTimeMs) {
            firstPlayerTimeMs = playerTimeMs;
        }
        lastTimeSinceSeekMs = timeSinceSeekMs;
        return playerTimeMs - firstPlayerTimeMs >= MIN_PLAYED_MS;
    }

    /**
     * @param message A VideoPlaybackAbrRequest.
     * @return The buffered media, or null if the quality is 'Auto', or the audio or the video is not buffered
     *         at the playback position, such as after seeking, or while only audio plays.
     */
    @Nullable
    static BufferedMedia readBufferedMedia(byte[] message) throws IOException {
        long playerTimeMs = -1;
        long timeSinceSeekMs = 0;
        Set<Long> audioItags = new HashSet<>();
        List<byte[]> rangeMessages = new ArrayList<>();
        CodedInputStream input = CodedInputStream.newInstance(message);
        for (int tag; (tag = input.readTag()) != 0; ) {
            switch (WireFormat.getTagFieldNumber(tag)) {
                case REQUEST_CLIENT_ABR_STATE_FIELD -> {
                    byte[] clientAbrState = input.readByteArray();
                    // With 'Auto' quality the app plays all the buffered media before a better quality,
                    // such as after entering fullscreen, so more media would keep the low quality for longer.
                    // The server itself buffers more after about 30 seconds of playback.
                    if (ClientAbrState.parseFrom(clientAbrState).getStickyResolution() <= 0) {
                        return null;
                    }
                    playerTimeMs = ProtoFields.readVarint(
                            clientAbrState, CLIENT_ABR_STATE_PLAYER_TIME_MS_FIELD, -1);
                    timeSinceSeekMs = ProtoFields.readVarint(
                            clientAbrState, CLIENT_ABR_STATE_TIME_SINCE_SEEK_MS_FIELD, 0);
                }
                case REQUEST_BUFFERED_RANGE_FIELD -> rangeMessages.add(input.readByteArray());
                case REQUEST_AUDIO_FORMAT_FIELD -> audioItags.add(
                        ProtoFields.readVarint(input.readByteArray(), FORMAT_ITAG_FIELD, -1));
                case REQUEST_PLAYING_AUDIO_ITAG_FIELD -> audioItags.add(input.readInt64());
                default -> input.skipField(tag);
            }
        }
        if (playerTimeMs < 0 || audioItags.isEmpty()) {
            return null;
        }

        List<BufferedRange> ranges = new ArrayList<>();
        for (byte[] range : rangeMessages) {
            byte[] format = ProtoFields.readBytes(range, RANGE_FORMAT_FIELD);
            byte[] time = ProtoFields.readBytes(range, RANGE_TIME_FIELD);
            // The disk cache can still have the quality that played before the quality was changed.
            if (format == null || time == null
                    || ProtoFields.readVarint(range, RANGE_IS_DISK_CACHE_FIELD, 0) != 0) {
                continue;
            }
            final long timescale = ProtoFields.readVarint(time, TIME_TIMESCALE_FIELD, 0);
            final long start = ProtoFields.readVarint(time, TIME_START_FIELD, 0);
            final long duration = ProtoFields.readVarint(time, TIME_DURATION_FIELD, 0);
            if (timescale <= 0 || duration <= 0) {
                continue;
            }
            final long startMs = start * 1000 / timescale;
            final long endMs = (start + duration) * 1000 / timescale;
            Format rangeFormat = Format.parse(format);
            // Older app versions, such as 21.35, do not send the size.
            final long bytes = ProtoFields.readVarint(range, RANGE_BYTES_FIELD, 0);
            Double bytesPerMs = bytes > 0
                    ? Double.valueOf((double) bytes / (endMs - startMs))
                    : receivedBitrates.get(rangeFormat);
            // How much fits in the memory is not known without the bitrate.
            if (bytesPerMs != null) {
                ranges.add(new BufferedRange(
                        audioItags.contains(rangeFormat.itag), startMs, endMs, bytesPerMs));
            }
        }
        ranges.sort(Comparator.comparingLong(BufferedRange::startMs));

        long endMs = Long.MAX_VALUE;
        double bytesPerMs = 0;
        for (boolean isAudio : new boolean[]{true, false}) {
            long trackEndMs = playerTimeMs;
            double trackBytesPerMs = 0;
            for (BufferedRange range : ranges) {
                if (range.isAudio == isAudio && range.startMs <= trackEndMs + MAX_SEGMENT_GAP_MS
                        && range.endMs > trackEndMs) {
                    trackEndMs = range.endMs;
                    trackBytesPerMs = Math.max(trackBytesPerMs, range.bytesPerMs);
                }
            }
            if (trackBytesPerMs <= 0) {
                return null;
            }
            endMs = Math.min(endMs, trackEndMs);
            bytesPerMs += trackBytesPerMs;
        }
        return new BufferedMedia(playerTimeMs, timeSinceSeekMs, endMs, bytesPerMs);
    }

    static byte[] replacePlayerTime(byte[] message, long playerTimeMs) throws IOException {
        byte[] clientAbrState = ProtoFields.readBytes(message, REQUEST_CLIENT_ABR_STATE_FIELD);
        if (clientAbrState == null) {
            return message;
        }
        return replaceField(message, REQUEST_CLIENT_ABR_STATE_FIELD, ProtoNode.encodeMessage(
                REQUEST_CLIENT_ABR_STATE_FIELD,
                replaceField(clientAbrState, CLIENT_ABR_STATE_PLAYER_TIME_MS_FIELD, ProtoNode.encode(
                        output -> output.writeInt64(CLIENT_ABR_STATE_PLAYER_TIME_MS_FIELD, playerTimeMs)))));
    }

    /**
     * @param newField The encoded field, with its tag.
     * @return The message with the field replaced. The other fields are copied as they are.
     */
    private static byte[] replaceField(byte[] message, int fieldNumber, byte[] newField) throws IOException {
        return ProtoNode.encode(output -> {
            CodedInputStream input = CodedInputStream.newInstance(message);
            int start = 0;
            for (int tag; (tag = input.readTag()) != 0; start = input.getTotalBytesRead()) {
                input.skipField(tag);
                if (WireFormat.getTagFieldNumber(tag) == fieldNumber) {
                    output.writeRawBytes(newField);
                } else {
                    output.writeRawBytes(message, start, input.getTotalBytesRead() - start);
                }
            }
        });
    }

    /**
     * Larger targets can need more bytes, so the chunk is copied. The chunk itself is not changed,
     * because the app receives the next one in it.
     *
     * @param chunk  Buffer whose position and limit are of the chunk.
     * @param offset Index of the first byte of a NextRequestPolicy message.
     * @return The chunk with the raised targets, or the same chunk if no target is raised.
     */
    static ByteBuffer raiseReadahead(ByteBuffer chunk, int offset, int length, long readaheadMs) {
        byte[] policy = new byte[length];
        ByteBuffer source = chunk.duplicate();
        source.position(offset);
        source.get(policy);
        byte[] header = policyHeader(length);
        final int headerStart = offset - header.length;
        // The header is in the previous chunk if the response was split after it.
        if (headerStart < chunk.position()) {
            return chunk;
        }
        for (int i = 0; i < header.length; i++) {
            if (chunk.get(headerStart + i) != header[i]) {
                return chunk;
            }
        }

        byte[] newPolicy = policy;
        try {
            // The server has no more media to send now. With a raised target
            // the app would repeat the request until the target is reached.
            if (ProtoFields.readVarint(policy, POLICY_BACKOFF_MS_FIELD, 0) > 0) {
                return chunk;
            }
            for (int field : new int[]{POLICY_AUDIO_READAHEAD_MS_FIELD, POLICY_VIDEO_READAHEAD_MS_FIELD}) {
                final long serverMs = ProtoFields.readVarint(policy, field, -1);
                if (serverMs >= 0 && serverMs < readaheadMs) {
                    newPolicy = replaceField(newPolicy, field,
                            ProtoNode.encode(output -> output.writeInt64(field, readaheadMs)));
                }
            }
        } catch (IOException ex) {
            Logger.printInfo(() -> "Could not read next request policy", ex);
            return chunk;
        }
        if (newPolicy == policy) {
            return chunk;
        }

        byte[] newHeader = policyHeader(newPolicy.length);
        final int newSize = chunk.remaining() - header.length - length + newHeader.length + newPolicy.length;
        // Native code reads the memory of the buffer.
        ByteBuffer newChunk = chunk.isDirect() ? ByteBuffer.allocateDirect(newSize) : ByteBuffer.allocate(newSize);
        source = chunk.duplicate();
        source.limit(headerStart);
        newChunk.put(source).put(newHeader).put(newPolicy);
        source.limit(chunk.limit());
        source.position(offset + length);
        newChunk.put(source).flip();
        return newChunk;
    }

    /**
     * @return Type and size of a policy part. The leading bits of the first byte of a size
     *         give the number of its bytes.
     */
    private static byte[] policyHeader(int length) {
        if (length < 1 << 7) {
            return new byte[]{PART_NEXT_REQUEST_POLICY, (byte) length};
        }
        if (length < 1 << 14) {
            return new byte[]{PART_NEXT_REQUEST_POLICY, (byte) (0x80 | length & 0x3F), (byte) (length >> 6)};
        }
        return new byte[]{PART_NEXT_REQUEST_POLICY, (byte) (0xC0 | length & 0x1F),
                (byte) (length >> 5), (byte) (length >> 13)};
    }
}
