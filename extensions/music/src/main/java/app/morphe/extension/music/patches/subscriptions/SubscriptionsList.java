/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7098
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.subscriptions;

import androidx.annotation.Nullable;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.protobuf.CodedInputStream;
import com.google.protobuf.CodedOutputStream;
import com.google.protobuf.WireFormat;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;

import app.morphe.extension.music.patches.ProtoMessage;
import app.morphe.extension.music.patches.subscriptions.SubscriptionsFeedPatch.BrowseClient;
import app.morphe.extension.music.patches.subscriptions.SubscriptionsFeedPatch.ClientResponse;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.FutureUtils;
import app.morphe.extension.shared.utils.Bytes;

/**
 * Reads which artists and channels the account is subscribed to, from the Subscriptions page of the library.
 * The app requests the page itself, so it is the page of the account used in the app.
 */
final class SubscriptionsList {

    private static final String SUBSCRIPTIONS_BROWSE_ID = "FEmusic_library_corpus_artists";
    private static final String CHANNEL_ID_PREFIX = "UC";

    private static final int BROWSE_ENDPOINT = 48687626;
    private static final int BROWSE_ENDPOINT_BROWSE_ID = 2;
    private static final int NEXT_CONTINUATION_DATA = 52047593;
    private static final int NEXT_CONTINUATION_DATA_CONTINUATION = 1;

    private static final long PAGE_TIMEOUT_MILLISECONDS = 10_000;

    /**
     * Far more pages than anyone has, if the server keeps sending new continuations.
     */
    private static final int MAX_PAGES = 100;

    private SubscriptionsList() {
    }

    /**
     * Must not be called from the main thread.
     *
     * @return Ids of the channels, or null if the page could not be loaded.
     */
    @Nullable
    static Collection<String> fetch(BrowseClient client) {
        Set<String> channelIds = new LinkedHashSet<>();
        byte[] response = await(client.patch_requestPage(SUBSCRIPTIONS_BROWSE_ID, Utils::runOnBackgroundThread));
        if (response == null) return null;

        Set<String> requested = new HashSet<>();
        Queue<String> continuations = new ArrayDeque<>();
        while (true) {
            for (String browseId : findStrings(response, BROWSE_ENDPOINT, BROWSE_ENDPOINT_BROWSE_ID)) {
                if (browseId.startsWith(CHANNEL_ID_PREFIX)) channelIds.add(browseId);
            }
            for (String continuation : findStrings(response, NEXT_CONTINUATION_DATA,
                    NEXT_CONTINUATION_DATA_CONTINUATION)) {
                if (requested.add(continuation)) continuations.add(continuation);
            }

            String continuation = continuations.poll();
            if (continuation == null || requested.size() > MAX_PAGES) {
                break;
            }
            response = await(client.patch_requestNextPage(continuation, Utils::runOnBackgroundThread));
            // Without this page the artists of it would be missing in the feed.
            if (response == null) return null;
        }
        return channelIds;
    }

    @Nullable
    private static byte[] await(ListenableFuture<ClientResponse> future) {
        ClientResponse response = FutureUtils.getOrCancel(future, PAGE_TIMEOUT_MILLISECONDS, "Subscriptions page");
        return response == null ? null : response.patch_getMessage().toByteArray();
    }

    /**
     * Finds messages at any depth, as the layout of the page depends on the account and the app version.
     *
     * @param messageField Number of the field of the messages, large enough to be found by its bytes.
     * @param stringField  Number of a string field of the messages.
     * @return The strings that are not empty, in the order of the response.
     */
    static List<String> findStrings(byte[] response, int messageField, int stringField) {
        final int tag = messageField << 3 | WireFormat.WIRETYPE_LENGTH_DELIMITED;
        byte[] tagBytes = new byte[CodedOutputStream.computeUInt32SizeNoTag(tag)];
        try {
            CodedOutputStream.newInstance(tagBytes).writeUInt32NoTag(tag);
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }

        List<String> strings = new ArrayList<>();
        for (int index = 0; (index = Bytes.indexOf(response, tagBytes, index)) >= 0; ) {
            index += tagBytes.length;
            try {
                CodedInputStream input = CodedInputStream.newInstance(response, index, response.length - index);
                final int length = input.readRawVarint32();
                final int start = index + input.getTotalBytesRead();
                if (length < 0 || length > response.length - start) continue;

                String value = new ProtoMessage(Arrays.copyOfRange(response, start, start + length))
                        .stringField(stringField);
                if (!value.isEmpty()) strings.add(value);
            } catch (IOException | IllegalArgumentException ex) {
                Logger.printDebug(() -> "Not a message: " + messageField, ex);
            }
        }
        return strings;
    }
}
