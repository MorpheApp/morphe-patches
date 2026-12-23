/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.spoof;

import static app.morphe.extension.shared.spoof.SabrReadaheadLimit.MEDIA_HEADER_DURATION_MS_FIELD;
import static app.morphe.extension.shared.spoof.SabrReadaheadLimit.MEDIA_HEADER_ITAG_FIELD;
import static app.morphe.extension.shared.spoof.SabrReadaheadLimit.MEDIA_HEADER_START_MS_FIELD;
import static app.morphe.extension.shared.spoof.SabrReadaheadLimit.PART_MEDIA_HEADER;
import static app.morphe.extension.shared.spoof.SabrReadaheadLimit.PART_NEXT_REQUEST_POLICY;
import static app.morphe.extension.shared.spoof.SabrReadaheadLimit.POLICY_BACKOFF_TIME_MS_FIELD;
import static app.morphe.extension.shared.spoof.SabrReadaheadLimit.POLICY_TARGET_AUDIO_READAHEAD_MS_FIELD;
import static app.morphe.extension.shared.spoof.SabrReadaheadLimit.POLICY_TARGET_VIDEO_READAHEAD_MS_FIELD;
import static app.morphe.extension.shared.spoof.SabrRequestBody.CLIENT_INFO_CLIENT_NAME_FIELD;
import static app.morphe.extension.shared.spoof.SabrRequestBody.CLIENT_INFO_CLIENT_VERSION_FIELD;
import static app.morphe.extension.shared.spoof.SabrRequestBody.CLIENT_INFO_DEVICE_MAKE_FIELD;
import static app.morphe.extension.shared.spoof.SabrRequestBody.CLIENT_INFO_DEVICE_MODEL_FIELD;
import static app.morphe.extension.shared.spoof.SabrRequestBody.CLIENT_INFO_GL_FIELD;
import static app.morphe.extension.shared.spoof.SabrRequestBody.CLIENT_INFO_HL_FIELD;
import static app.morphe.extension.shared.spoof.SabrRequestBody.CLIENT_INFO_OS_NAME_FIELD;
import static app.morphe.extension.shared.spoof.SabrRequestBody.CLIENT_INFO_OS_VERSION_FIELD;
import static app.morphe.extension.shared.spoof.SabrRequestBody.CLIENT_INFO_VISITOR_DATA_FIELD;
import static app.morphe.extension.shared.spoof.SabrRequestBody.REQUEST_STREAMER_CONTEXT_FIELD;
import static app.morphe.extension.shared.spoof.SabrRequestBody.STREAMER_CONTEXT_CLIENT_INFO_FIELD;
import static app.morphe.extension.shared.spoof.SabrRequestBody.STREAMER_CONTEXT_PO_TOKEN_FIELD;

import android.os.SystemClock;
import android.util.Base64;

import androidx.annotation.Nullable;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.WireFormat;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.innertube.utils.ProtoFields;
import app.morphe.extension.shared.utils.StreamUtils;

/**
 * Debug logging of SABR media requests and responses while spoofing.
 * Logs which client the requests name, the parts of the responses that are not media, and how fast
 * each response is received compared to how fast its media plays, which shows why playback buffers.
 */
final class SabrMediaLogger {
    // UMP parts of media responses that are logged.
    private static final int PART_SABR_ERROR = 44;
    private static final int PART_RELOAD_PLAYER_RESPONSE = 46;
    private static final int PART_PLAYBACK_START_POLICY = 47;
    private static final int PART_SNACKBAR_MESSAGE = 67;

    private static final int STREAM_PROTECTION_STATUS_OK = 1;

    private static final int REQUEST_CLIENT_ABR_STATE_FIELD = 1;
    private static final int CLIENT_ABR_STATE_PLAYER_TIME_MS_FIELD = 28;
    private static final int CLIENT_ABR_STATE_PLAYBACK_RATE_FIELD = 35;

    /**
     * The responses, by the native callbacks of their request.
     */
    private static final Map<Object, MediaResponse> responses =
            Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * The response of the last request, which is logged when the next request starts.
     */
    @Nullable
    private static MediaResponse lastResponse;

    /**
     * A media response, and what was received of it.
     */
    private static final class MediaResponse {
        final SabrResponseReader reader = new SabrResponseReader(this::onPart,
                PART_SABR_ERROR, PART_RELOAD_PLAYER_RESPONSE, PART_PLAYBACK_START_POLICY, PART_SNACKBAR_MESSAGE,
                PART_MEDIA_HEADER, PART_NEXT_REQUEST_POLICY);
        final long requestTime = SystemClock.elapsedRealtime();
        /**
         * Time from the last byte of the previous response until this request, or -1 if there was none.
         */
        long idleBeforeMs = -1;
        long playerTimeMs = -1;
        float playbackRate;
        long firstChunkTime;
        long lastChunkTime;
        long bytes;
        /**
         * Media received by itag: start of the first segment, end of the last segment, and their duration, in milliseconds.
         */
        final Map<Integer, long[]> media = new LinkedHashMap<>();
        @Nullable
        String policy;
        boolean logged;

        synchronized void onChunk(int size) {
            final long now = SystemClock.elapsedRealtime();
            if (firstChunkTime == 0) {
                firstChunkTime = now;
            }
            lastChunkTime = now;
            bytes += size;
        }

        private void onPart(long partType, byte[] part) {
            try {
                if (partType == PART_MEDIA_HEADER) {
                    onMediaHeader(part);
                } else if (partType == PART_NEXT_REQUEST_POLICY) {
                    onNextRequestPolicy(part);
                } else {
                    logControlPart(partType, part);
                }
            } catch (IOException ex) {
                Logger.printInfo(() -> "Could not read SABR part " + partType, ex);
            }
        }

        private synchronized void onMediaHeader(byte[] part) throws IOException {
            int itag = -1;
            long startMs = -1;
            long durationMs = 0;
            CodedInputStream input = CodedInputStream.newInstance(part);
            for (int tag; (tag = input.readTag()) != 0; ) {
                switch (WireFormat.getTagFieldNumber(tag)) {
                    case MEDIA_HEADER_ITAG_FIELD -> itag = input.readInt32();
                    case MEDIA_HEADER_START_MS_FIELD -> startMs = input.readInt64();
                    case MEDIA_HEADER_DURATION_MS_FIELD -> durationMs = input.readInt64();
                    default -> input.skipField(tag);
                }
            }
            // Init segments have no duration.
            if (itag < 0 || startMs < 0 || durationMs <= 0) {
                return;
            }
            long[] received = media.get(itag);
            if (received == null) {
                media.put(itag, new long[]{startMs, startMs + durationMs, durationMs});
            } else {
                received[0] = Math.min(received[0], startMs);
                received[1] = Math.max(received[1], startMs + durationMs);
                received[2] += durationMs;
            }
        }

        private synchronized void onNextRequestPolicy(byte[] part) throws IOException {
            StringBuilder builder = new StringBuilder();
            CodedInputStream input = CodedInputStream.newInstance(part);
            for (int tag; (tag = input.readTag()) != 0; ) {
                final int field = WireFormat.getTagFieldNumber(tag);
                String name = switch (field) {
                    case POLICY_TARGET_AUDIO_READAHEAD_MS_FIELD -> "audio readahead";
                    case POLICY_TARGET_VIDEO_READAHEAD_MS_FIELD -> "video readahead";
                    case POLICY_BACKOFF_TIME_MS_FIELD -> "backoff";
                    default -> null;
                };
                if (name != null && WireFormat.getTagWireType(tag) == WireFormat.WIRETYPE_VARINT) {
                    builder.append(builder.length() == 0 ? "" : ", ").append(name).append(' ')
                            .append(input.readInt64()).append(" ms");
                } else {
                    input.skipField(tag);
                }
            }
            policy = builder.toString();
        }

        /**
         * Logs the transfer of the response. The media of a format is received faster than it plays
         * if its speed is above the playback rate, and the player buffers if it is below.
         */
        synchronized void log() {
            logged = true;
            StringBuilder builder = new StringBuilder("SABR response");
            if (playerTimeMs >= 0) {
                builder.append(String.format(Locale.US, ": requested at player time %.1f s, playback rate %.2f",
                        playerTimeMs / 1000f, playbackRate));
            }
            if (idleBeforeMs >= 0) {
                builder.append(", ").append(idleBeforeMs).append(" ms after the previous response");
            }
            if (firstChunkTime == 0) {
                Logger.printDebug(() -> builder.append(", nothing received").toString());
                return;
            }
            final long transferMs = Math.max(1, lastChunkTime - requestTime);
            builder.append(", first byte after ").append(firstChunkTime - requestTime).append(" ms, ")
                    .append(bytes / 1024).append(" kB in ").append(transferMs).append(" ms");
            for (Map.Entry<Integer, long[]> entry : media.entrySet()) {
                long[] received = entry.getValue();
                builder.append(String.format(Locale.US, ", itag %d: %.1f s of media (%.1f-%.1f s",
                        entry.getKey(), received[2] / 1000f, received[0] / 1000f, received[1] / 1000f));
                if (playerTimeMs >= 0) {
                    builder.append(String.format(Locale.US, ", ends %.1f s ahead", (received[1] - playerTimeMs) / 1000f));
                }
                builder.append(String.format(Locale.US, ", speed %.1fx)", (float) received[2] / transferMs));
            }
            if (policy != null) {
                builder.append(", next request policy: ").append(policy);
            }
            String message = builder.toString();
            Logger.printDebug(() -> message);
        }
    }

    /**
     * Media requests repeat every few seconds, so a request is logged only if it differs from the last one.
     */
    @Nullable
    private static String lastLoggedRequest;

    private static final Map<Long, String> lastLoggedControlParts = new HashMap<>();

    /**
     * Media requests repeat every few seconds, so later failures are only debug logged.
     */
    private static volatile boolean decompressFailureLogged;

    private SabrMediaLogger() {
    }

    static boolean isEnabled() {
        return Logger.isDebugEnabled();
    }

    /**
     * @param urlClient Client the stream url is for.
     * @param body      The request body that is sent.
     * @param callbacks Native callbacks of the request, which are also given the response.
     */
    static void onRequest(@Nullable String urlClient, @Nullable byte[] body, Object callbacks) {
        byte[] message = null;
        boolean unreadableBody = false;
        if (body != null) {
            try {
                message = StreamUtils.decompressIfGzip(body);
            } catch (IOException ex) {
                unreadableBody = true;
                if (decompressFailureLogged) {
                    Logger.printDebug(() -> "Could not decompress SABR request");
                } else {
                    decompressFailureLogged = true;
                    Logger.printInfo(() -> "Could not decompress SABR request", ex);
                }
            }
        }
        logRequest(urlClient, message, unreadableBody);

        MediaResponse response = new MediaResponse();
        if (message != null) {
            readClientAbrState(response, message);
        }
        synchronized (SabrMediaLogger.class) {
            MediaResponse previous = lastResponse;
            if (previous != null) {
                if (!previous.logged) {
                    previous.log();
                }
                if (previous.lastChunkTime > 0) {
                    response.idleBeforeMs = response.requestTime - previous.lastChunkTime;
                }
            }
            lastResponse = response;
        }
        responses.put(callbacks, response);
    }

    static void onResponseChunk(Object callbacks, ByteBuffer chunk) {
        if (responses.isEmpty()) {
            return;
        }
        MediaResponse response = responses.get(callbacks);
        if (response == null) {
            return;
        }
        try {
            response.onChunk(chunk.remaining());
            final int status = response.reader.read(chunk);
            if (status >= 0 && status != STREAM_PROTECTION_STATUS_OK) {
                Logger.printDebug(() -> "SABR stream protection status: " + status);
            }
        } catch (Exception ex) {
            responses.remove(callbacks);
            Logger.printInfo(() -> "Could not read media response", ex);
        }
    }

    /**
     * Reads the playback position and the playback rate the request was made at.
     */
    private static void readClientAbrState(MediaResponse response, byte[] body) {
        try {
            byte[] clientAbrState = ProtoFields.readBytes(body, REQUEST_CLIENT_ABR_STATE_FIELD);
            if (clientAbrState == null) {
                return;
            }
            CodedInputStream input = CodedInputStream.newInstance(clientAbrState);
            for (int tag; (tag = input.readTag()) != 0; ) {
                final int field = WireFormat.getTagFieldNumber(tag);
                final int wireType = WireFormat.getTagWireType(tag);
                if (field == CLIENT_ABR_STATE_PLAYER_TIME_MS_FIELD && wireType == WireFormat.WIRETYPE_VARINT) {
                    response.playerTimeMs = input.readInt64();
                } else if (field == CLIENT_ABR_STATE_PLAYBACK_RATE_FIELD && wireType == WireFormat.WIRETYPE_FIXED32) {
                    response.playbackRate = input.readFloat();
                } else {
                    input.skipField(tag);
                }
            }
        } catch (IOException ex) {
            Logger.printInfo(() -> "Could not read SABR client state", ex);
        }
    }

    private static synchronized void logRequest(@Nullable String urlClient, @Nullable byte[] body,
                                                boolean unreadableBody) {
        try {
            StringBuilder builder = new StringBuilder("url client: ").append(urlClient);

            byte[] streamerContext = body == null
                    ? null
                    : ProtoFields.readBytes(body, REQUEST_STREAMER_CONTEXT_FIELD);
            if (streamerContext == null) {
                builder.append(unreadableBody
                        ? ", body could not be decompressed" : ", no streamer context");
            } else {
                byte[] clientInfo = ProtoFields.readBytes(streamerContext, STREAMER_CONTEXT_CLIENT_INFO_FIELD);
                if (clientInfo == null) {
                    builder.append(", no client info");
                } else {
                    appendClientInfo(builder, clientInfo);
                }
                byte[] poToken = ProtoFields.readBytes(streamerContext, STREAMER_CONTEXT_PO_TOKEN_FIELD);
                builder.append(", poToken bytes: ").append(poToken == null ? 0 : poToken.length);
            }

            String message = builder.toString();
            if (!message.equals(lastLoggedRequest)) {
                lastLoggedRequest = message;
                Logger.printDebug(() -> "SABR request " + message);
            }
        } catch (IOException ex) {
            Logger.printInfo(() -> "Could not read SABR request", ex);
        }
    }

    @Nullable
    private static String getClientInfoFieldName(int field) {
        return switch (field) {
            case CLIENT_INFO_DEVICE_MAKE_FIELD -> "deviceMake";
            case CLIENT_INFO_DEVICE_MODEL_FIELD -> "deviceModel";
            case CLIENT_INFO_CLIENT_NAME_FIELD -> "clientName";
            case CLIENT_INFO_CLIENT_VERSION_FIELD -> "clientVersion";
            case CLIENT_INFO_OS_NAME_FIELD -> "osName";
            case CLIENT_INFO_OS_VERSION_FIELD -> "osVersion";
            case CLIENT_INFO_HL_FIELD -> "hl";
            case CLIENT_INFO_GL_FIELD -> "gl";
            default -> null;
        };
    }

    private static void appendClientInfo(StringBuilder builder, byte[] clientInfo) throws IOException {
        boolean hasVisitorData = false;
        CodedInputStream input = CodedInputStream.newInstance(clientInfo);
        for (int tag; (tag = input.readTag()) != 0; ) {
            final int field = WireFormat.getTagFieldNumber(tag);
            final int wireType = WireFormat.getTagWireType(tag);
            String name = getClientInfoFieldName(field);

            if (field == CLIENT_INFO_VISITOR_DATA_FIELD) {
                // Only whether it is set is logged.
                hasVisitorData = true;
                input.skipField(tag);
            } else if (name != null && wireType == WireFormat.WIRETYPE_VARINT) {
                builder.append(", ").append(name).append(": ").append(input.readInt64());
            } else if (name != null && wireType == WireFormat.WIRETYPE_LENGTH_DELIMITED) {
                builder.append(", ").append(name).append(": ").append(input.readString());
            } else {
                input.skipField(tag);
            }
        }
        builder.append(", visitorData: ").append(hasVisitorData ? "set" : "not set");
    }

    @Nullable
    private static String getControlPartName(long partType) {
        return switch ((int) partType) {
            case PART_SABR_ERROR -> "error";
            case PART_RELOAD_PLAYER_RESPONSE -> "reload player response";
            case PART_PLAYBACK_START_POLICY -> "playback start policy";
            case PART_SNACKBAR_MESSAGE -> "snackbar message";
            default -> null;
        };
    }

    /**
     * Logs the part as base64, which can be read with 'protoc --decode_raw'.
     * Most responses have the same playback start policy, so a part is logged only if it changed.
     */
    private static synchronized void logControlPart(long partType, byte[] part) {
        String encoded = Base64.encodeToString(part, Base64.NO_WRAP);
        if (!encoded.equals(lastLoggedControlParts.put(partType, encoded))) {
            Logger.printDebug(() -> "SABR " + getControlPartName(partType) + ": " + encoded);
        }
    }
}
