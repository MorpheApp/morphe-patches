/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3386
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.spoof.SabrReadaheadLimit.BITRATE_DECAY;
import static app.morphe.extension.shared.spoof.SabrReadaheadLimit.MAX_BUFFERED_BYTES;
import static app.morphe.extension.shared.spoof.SabrReadaheadLimit.MEDIA_HEADER_CONTENT_LENGTH_FIELD;
import static app.morphe.extension.shared.spoof.SabrReadaheadLimit.PART_MEDIA_HEADER;
import static app.morphe.extension.shared.spoof.SabrReadaheadLimit.PART_NEXT_REQUEST_POLICY;
import static app.morphe.extension.shared.spoof.SabrReadaheadLimit.POLICY_BACKOFF_TIME_MS_FIELD;
import static app.morphe.extension.shared.spoof.SabrReadaheadLimit.POLICY_TARGET_AUDIO_READAHEAD_MS_FIELD;
import static app.morphe.extension.shared.spoof.SabrReadaheadLimit.POLICY_TARGET_VIDEO_READAHEAD_MS_FIELD;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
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

        /**
         * About how much media the server buffers ahead when a SABR stream starts.
         */
        private static final long SABR_SERVER_READAHEAD_MS = 10_000;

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
         * @return How much media SABR streams buffer ahead.
         */
        long getSabrReadaheadMs() {
            return SABR_SERVER_READAHEAD_MS * multiplier;
        }
    }

    private static final int MEDIA_HEADER_FORMAT_FIELD = 13;
    private static final int MEDIA_HEADER_TIME_FIELD = 15;

    private static final int REQUEST_CLIENT_ABR_STATE_FIELD = 1;
    private static final int REQUEST_BUFFERED_RANGE_FIELD = 3;
    private static final int REQUEST_AUDIO_FORMAT_FIELD = 16;
    private static final int REQUEST_PLAYING_AUDIO_ITAG_FIELD = 23;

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
     * Each video adds only a few formats, so this keeps the formats of the videos that were last played.
     */
    private static final int MAX_RECEIVED_BITRATES = 64;

    /**
     * Bytes per millisecond of the formats that were received.
     */
    private static final Map<Format, Double> receivedBitrates = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(MAX_RECEIVED_BITRATES, true));

    /**
     * Editors of the responses, by the native callbacks of their request.
     */
    private static final Map<Object, ResponseEditor> responseEditors =
            Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Media that is buffered in memory without gaps from the playback position.
     */
    record BufferedMedia(long endMs, double bytesPerMs) {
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
        @Nullable
        private ByteBuffer receivedChunk;
        @Nullable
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
            if (nativeChunk != receivedChunk) {
                return;
            }
            try {
                nativeChunk = raiseReadahead(receivedChunk, offset, length, readaheadMs);
            } catch (IOException ex) {
                Logger.printInfo(() -> "Could not read next request policy", ex);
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
            // The media buffered of a live stream is not cleared when the quality is changed,
            // and a Short loops with the media that is buffered.
            if (VideoInformation.isLiveStream() || ShortsPlayerState.isOpen()) {
                return request;
            }
            byte[] body = request.patch_getBody();
            if (body == null || SpoofVideoStreamsPatch.getSabrStreamUri(request) == null) {
                return request;
            }

            List<ProtoNode> message = ProtoNode.parseShallow(StreamUtils.decompressIfGzip(body));
            ProtoNode abrStateField = ProtoNode.field(message, REQUEST_CLIENT_ABR_STATE_FIELD);
            if (abrStateField == null) {
                return request;
            }
            ClientAbrState abrState = ClientAbrState.parseFrom(abrStateField.getPayload());
            final long playerTimeMs = abrState.getPlayerTimeMs();
            // Also checked if nothing is buffered, as in the first request after seeking.
            final boolean isStarted = isPlaybackStarted(playerTimeMs, abrState.getTimeSinceSeekMs());
            BufferedMedia media = readBufferedMedia(message, abrState);
            if (media == null || !isStarted) {
                Logger.printDebug(() -> "SABR readahead of the server is used, position: " + playerTimeMs
                        + " buffered media: " + media);
                responseEditors.put(callbacks, new ResponseEditor(0));
                return request;
            }
            final long readaheadMs = Math.min(size.getSabrReadaheadMs(),
                    (long) (MAX_BUFFERED_BYTES / media.bytesPerMs));
            final long bufferedMs = media.endMs - playerTimeMs;
            responseEditors.put(callbacks, new ResponseEditor(readaheadMs));

            final boolean isMoved = bufferedMs > TOLD_BUFFERED_MS && bufferedMs < readaheadMs;
            Logger.printDebug(() -> "SABR position: " + playerTimeMs + " buffered: " + bufferedMs
                    + " readahead: " + readaheadMs + " moved: " + isMoved);
            if (!isMoved) {
                return request;
            }
            byte[] newMessage = replacePlayerTime(message, media.endMs - TOLD_BUFFERED_MS);
            return request.patch_withBodyAndHeaders(
                    StreamUtils.isGzip(body) ? StreamUtils.compressGzip(newMessage) : newMessage,
                    request.patch_getHeaders());
        } catch (Exception ex) {
            Logger.printException(() -> "onMediaRequest failure", ex);
            return request;
        }
    }

    /**
     * Injection point.
     * Called with each chunk of a media response, before native code reads it.
     */
    @Nullable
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
            final long bytes = ProtoFields.readVarint(header, MEDIA_HEADER_CONTENT_LENGTH_FIELD, 0);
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
     * @param message The fields of a VideoPlaybackAbrRequest.
     * @return The media that is buffered of both the audio and the video, or null if the quality is 'Auto',
     *         or one of them is not buffered at the playback position, such as after seeking, or while only audio plays.
     */
    @Nullable
    static BufferedMedia readBufferedMedia(List<ProtoNode> message, ClientAbrState abrState) throws IOException {
        // With 'Auto' quality the app plays all the buffered media before a better quality,
        // such as after entering fullscreen, so more media would keep the low quality for longer.
        // The server itself buffers more after about 30 seconds of playback.
        if (abrState.getStickyResolution() <= 0) {
            return null;
        }

        Set<Long> audioItags = new HashSet<>();
        for (ProtoNode field : message) {
            switch (field.getFieldNumber()) {
                case REQUEST_AUDIO_FORMAT_FIELD -> audioItags.add(
                        ProtoFields.readVarint(field.getPayload(), FORMAT_ITAG_FIELD, -1));
                case REQUEST_PLAYING_AUDIO_ITAG_FIELD -> audioItags.add(field.getVarint());
            }
        }

        List<BufferedRange> ranges = new ArrayList<>();
        for (ProtoNode field : message) {
            if (field.getFieldNumber() != REQUEST_BUFFERED_RANGE_FIELD) {
                continue;
            }
            byte[] range = field.getPayload();
            byte[] format = ProtoFields.readBytes(range, RANGE_FORMAT_FIELD);
            byte[] time = ProtoFields.readBytes(range, RANGE_TIME_FIELD);
            // The disk cache can still have the quality that played before the quality was changed.
            if (format == null || time == null
                    || ProtoFields.readVarint(range, RANGE_IS_DISK_CACHE_FIELD, 0) != 0) {
                continue;
            }
            final long timescale = ProtoFields.readVarint(time, TIME_TIMESCALE_FIELD, 0);
            if (timescale <= 0) {
                continue;
            }
            final long start = ProtoFields.readVarint(time, TIME_START_FIELD, 0);
            final long duration = ProtoFields.readVarint(time, TIME_DURATION_FIELD, 0);
            final long startMs = start * 1000 / timescale;
            final long endMs = (start + duration) * 1000 / timescale;
            // A range can also be shorter than a millisecond.
            if (endMs <= startMs) {
                continue;
            }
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

        BufferedMedia audio = getBufferedTrack(ranges, true, abrState.getPlayerTimeMs());
        BufferedMedia video = getBufferedTrack(ranges, false, abrState.getPlayerTimeMs());
        return audio == null || video == null ? null : new BufferedMedia(
                Math.min(audio.endMs, video.endMs), audio.bytesPerMs + video.bytesPerMs);
    }

    /**
     * @param ranges Sorted by their start.
     * @return The media of the audio or the video, or null if it is not buffered at the playback position.
     */
    @Nullable
    private static BufferedMedia getBufferedTrack(List<BufferedRange> ranges, boolean isAudio, long playerTimeMs) {
        long endMs = playerTimeMs;
        double bytesPerMs = 0;
        for (BufferedRange range : ranges) {
            if (range.isAudio == isAudio && range.startMs <= endMs + MAX_SEGMENT_GAP_MS && range.endMs > endMs) {
                endMs = range.endMs;
                bytesPerMs = Math.max(bytesPerMs, range.bytesPerMs);
            }
        }
        return bytesPerMs > 0 ? new BufferedMedia(endMs, bytesPerMs) : null;
    }

    /**
     * @param message The fields of a VideoPlaybackAbrRequest that has a playback position.
     * @return The encoded message. Its other fields are copied as they are.
     */
    static byte[] replacePlayerTime(List<ProtoNode> message, long playerTimeMs) throws IOException {
        ProtoNode abrState = ProtoNode.field(message, REQUEST_CLIENT_ABR_STATE_FIELD);
        ProtoNode.field(abrState.parseChildren(), ClientAbrState.PLAYERTIMEMS_FIELD_NUMBER).setVarint(playerTimeMs);
        return ProtoNode.write(message);
    }

    /**
     * Larger targets can need more bytes, so the chunk is copied. The chunk itself is not changed,
     * because the app receives the next one in it.
     *
     * @param chunk  Buffer whose position and limit are of the chunk.
     * @param offset Index of the first byte of a NextRequestPolicy message.
     * @return The chunk with the raised targets, or the same chunk if no target is raised.
     */
    static ByteBuffer raiseReadahead(ByteBuffer chunk, int offset, int length, long readaheadMs) throws IOException {
        byte[] header = policyHeader(length);
        final int headerStart = offset - header.length;
        // The header is in the previous chunk if the response was split after it.
        if (headerStart < chunk.position() || !slice(chunk, headerStart, offset).equals(ByteBuffer.wrap(header))) {
            return chunk;
        }

        byte[] policy = new byte[length];
        slice(chunk, offset, offset + length).get(policy);
        // The server has no more media to send now. With a raised target
        // the app would repeat the request until the target is reached.
        if (ProtoFields.readVarint(policy, POLICY_BACKOFF_TIME_MS_FIELD, 0) > 0) {
            return chunk;
        }
        List<ProtoNode> fields = ProtoNode.parseShallow(policy);
        if (fields == null) {
            return chunk;
        }
        for (int fieldNumber : new int[]{
                POLICY_TARGET_AUDIO_READAHEAD_MS_FIELD, POLICY_TARGET_VIDEO_READAHEAD_MS_FIELD}) {
            ProtoNode target = ProtoNode.field(fields, fieldNumber);
            Long serverMs = target == null ? null : target.getVarint();
            if (serverMs != null && serverMs < readaheadMs) {
                target.setVarint(readaheadMs);
            }
        }
        if (!ProtoNode.isModified(fields)) {
            return chunk;
        }

        byte[] newPolicy = ProtoNode.write(fields);
        byte[] newHeader = policyHeader(newPolicy.length);
        final int newSize = chunk.remaining() - header.length - length + newHeader.length + newPolicy.length;
        // Native code reads the memory of the buffer.
        ByteBuffer newChunk = chunk.isDirect() ? ByteBuffer.allocateDirect(newSize) : ByteBuffer.allocate(newSize);
        newChunk.put(slice(chunk, chunk.position(), headerStart))
                .put(newHeader)
                .put(newPolicy)
                .put(slice(chunk, offset + length, chunk.limit()));
        newChunk.flip();
        return newChunk;
    }

    private static ByteBuffer slice(ByteBuffer chunk, int start, int end) {
        ByteBuffer slice = chunk.duplicate();
        slice.position(start);
        slice.limit(end);
        return slice;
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
