/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6782
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.util.List;

import app.morphe.extension.shared.ByteTrieSearch;

public class ProtoNodeTest {

    private static final int ENTRY_FIELD = 2;
    private static final int OTHER_FIELD = 9;
    private static final int COMMAND_FIELD = 1;
    private static final int ENDPOINT_FIELD = 139608561;
    private static final int PARAMS_FIELD = 66;

    /**
     * Field 4 with the varint 65, which is also the printable text " A".
     */
    private static final byte[] MESSAGE_LIKE_TEXT = {0x20, 0x41};

    private static byte[] endpoint(boolean withParams) throws IOException {
        return ProtoNode.encode(output -> {
            output.writeUInt64(5, 7);
            output.writeByteArray(3, MESSAGE_LIKE_TEXT);
            if (withParams) {
                output.writeString(PARAMS_FIELD, "carousel params");
            }
            output.writeString(8, "reel_watch_follow_up_survey");
        });
    }

    private static byte[] response(boolean withParams) throws IOException {
        byte[] entry = ProtoNode.concat(
                ProtoNode.encodeMessage(COMMAND_FIELD, ProtoNode.encodeMessage(ENDPOINT_FIELD, endpoint(withParams))),
                ProtoNode.encodeString(4, "entry text"));
        return ProtoNode.concat(
                ProtoNode.encodeMessage(ENTRY_FIELD, entry),
                ProtoNode.encodeMessage(OTHER_FIELD, ProtoNode.encodeString(1, "other")));
    }

    @Test
    public void shallowParseDoesNotParseNestedFields() throws IOException {
        List<ProtoNode> message = ProtoNode.parseShallow(response(true));
        assertNotNull(message);
        assertEquals(2, message.size());
        for (ProtoNode node : message) {
            assertFalse(node.isText());
            assertNull(node.children);
        }
    }

    @Test
    public void parseChildrenReadsMessagesThatLookLikeText() throws IOException {
        List<ProtoNode> recursive = ProtoNode.parse(endpoint(false));
        assertNotNull(recursive);
        assertTrue(ProtoNode.field(recursive, 3).isText());

        List<ProtoNode> shallow = ProtoNode.parseShallow(endpoint(false));
        assertNotNull(shallow);
        List<ProtoNode> nested = ProtoNode.field(shallow, 3).parseChildren();
        assertNotNull(nested);
        assertEquals(Long.valueOf(0x41), ProtoNode.field(nested, 4).getVarint());
    }

    @Test
    public void removingNestedFieldKeepsOtherBytes() throws IOException {
        List<ProtoNode> message = ProtoNode.parseShallow(response(true));
        assertNotNull(message);

        ProtoNode entry = ProtoNode.field(message, ENTRY_FIELD);
        List<ProtoNode> command = ProtoNode.field(entry.parseChildren(), COMMAND_FIELD).parseChildren();
        List<ProtoNode> endpoint = ProtoNode.field(command, ENDPOINT_FIELD).parseChildren();
        ProtoNode params = ProtoNode.field(endpoint, PARAMS_FIELD);
        assertNotNull(params);

        params.remove();

        assertTrue(ProtoNode.isModified(message));
        assertArrayEquals(response(false), ProtoNode.write(message));
    }

    @Test
    public void unmodifiedMessageIsWrittenUnchanged() throws IOException {
        byte[] response = response(true);
        List<ProtoNode> message = ProtoNode.parseShallow(response);
        assertNotNull(message);
        ProtoNode.field(message, ENTRY_FIELD).parseChildren();

        assertFalse(ProtoNode.isModified(message));
        assertArrayEquals(response, ProtoNode.write(message));
    }

    @Test
    public void payloadContainsSearchesOnlyThePayload() throws IOException {
        ByteTrieSearch survey = new ByteTrieSearch(
                ByteTrieSearch.convertStringsToBytes("reel_watch_follow_up_survey"));
        ByteTrieSearch other = new ByteTrieSearch(ByteTrieSearch.convertStringsToBytes("other"));

        List<ProtoNode> message = ProtoNode.parseShallow(response(true));
        assertNotNull(message);
        ProtoNode entry = ProtoNode.field(message, ENTRY_FIELD);

        assertTrue(entry.payloadContains(survey));
        assertFalse(entry.payloadContains(other));
        assertTrue(ProtoNode.field(message, OTHER_FIELD).payloadContains(other));
    }
}
