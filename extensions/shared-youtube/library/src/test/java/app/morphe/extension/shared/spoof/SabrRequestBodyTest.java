/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6439
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.spoof;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.protobuf.CodedOutputStream;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import app.morphe.extension.shared.innertube.utils.ProtoFields;
import app.morphe.extension.shared.utils.StreamUtils;

public class SabrRequestBodyTest {
    private static final int OTHER_FIELD = 1;

    private static byte[] streamerContext(byte[] clientInfo, byte[] poToken) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CodedOutputStream output = CodedOutputStream.newInstance(bytes);
        output.writeByteArray(SabrRequestBody.STREAMER_CONTEXT_CLIENT_INFO_FIELD, clientInfo);
        output.writeByteArray(SabrRequestBody.STREAMER_CONTEXT_PO_TOKEN_FIELD, poToken);
        output.flush();
        return bytes.toByteArray();
    }

    private static byte[] request(byte[] streamerContext) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CodedOutputStream output = CodedOutputStream.newInstance(bytes);
        output.writeInt32(OTHER_FIELD, 42);
        output.writeByteArray(SabrRequestBody.REQUEST_STREAMER_CONTEXT_FIELD, streamerContext);
        output.flush();
        return bytes.toByteArray();
    }

    private static byte[] clientInfo(String clientVersion) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CodedOutputStream output = CodedOutputStream.newInstance(bytes);
        output.writeString(SabrRequestBody.CLIENT_INFO_CLIENT_VERSION_FIELD, clientVersion);
        output.flush();
        return bytes.toByteArray();
    }

    @Test
    public void clientIsReplacedInCompressedBody() throws IOException {
        byte[] body = StreamUtils.compressGzip(
                request(streamerContext(clientInfo("app"), "app token".getBytes(StandardCharsets.UTF_8))));
        byte[] newClientInfo = clientInfo("tv");

        byte[] newBody = StreamUtils.compressGzip(
                SabrRequestBody.replaceClientInfo(StreamUtils.decompressIfGzip(body), newClientInfo));

        assertTrue(StreamUtils.isGzip(newBody));
        byte[] newContext = ProtoFields.readBytes(StreamUtils.decompressIfGzip(newBody),
                SabrRequestBody.REQUEST_STREAMER_CONTEXT_FIELD);
        assertArrayEquals(newClientInfo, ProtoFields.readBytes(newContext,
                SabrRequestBody.STREAMER_CONTEXT_CLIENT_INFO_FIELD));
        assertNull(ProtoFields.readBytes(newContext, SabrRequestBody.STREAMER_CONTEXT_PO_TOKEN_FIELD));
    }

    @Test(expected = IOException.class)
    public void compressedBodyIsNotReadAsMessage() throws IOException {
        byte[] body = StreamUtils.compressGzip(request(streamerContext(clientInfo("app"), new byte[]{1})));
        SabrRequestBody.replaceClientInfo(body, clientInfo("tv"));
    }
}
