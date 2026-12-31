/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.net.Uri;
import android.util.Base64;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.utils.StreamUtils;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
import app.morphe.extension.youtube.settings.Settings;

/**
 * YouTube replaces the posts of the subscribed channels in the Subscriptions tab with shelves of
 * community posts, for the accounts of an A/B test. These accounts also have no "Posts" chip.
 * Refreshing the Subscriptions tab sends the request of the "Posts" chip instead.
 */
@SuppressWarnings("unused")
public final class RestoreOldSubscriptionsLayoutPatch {

    private static final boolean RESTORE_OLD_SUBSCRIPTIONS_LAYOUT = Settings.RESTORE_OLD_SUBSCRIPTIONS_LAYOUT.get();

    private static final String BROWSE_PATH = "/youtubei/v1/browse";
    private static final String SUBSCRIPTIONS_BROWSE_ID = ClassicSubscriptionsLayoutPatch.SUBSCRIPTIONS_BROWSE_ID;

    private static final int CONTINUATION_FIELD = 7;

    private static final int TOKEN_FIELD = 80226972;
    private static final int TOKEN_BROWSE_ID_FIELD = 2;
    /**
     * Only refreshing the tab without a selected chip sends a token without params.
     */
    private static final int TOKEN_PARAMS_FIELD = 3;

    private static final int PARAMS_FILTER_FIELD = 49;
    private static final int PARAMS_UNKNOWN_FIELD = 72;
    private static final int FILTER_CHIP_FIELD = 6;

    private static final int CHIP_TYPE_FIELD = 2;
    private static final int CHIP_TYPE_VALUE_FIELD = 1;
    private static final int CHIP_TYPE_POSTS = 8;
    private static final int CHIP_NAME_FIELD = 3;
    private static final String CHIP_NAME_POSTS = "Posts";
    private static final int CHIP_UNKNOWN_FIELD = 9;
    private static final int CHIP_UNKNOWN_VALUE = 4;

    /**
     * Injection point.
     */
    @Nullable
    public static byte[] overrideRequestBody(@Nullable String url, Map<String, String> headers, @Nullable byte[] body) {
        try {
            if (!RESTORE_OLD_SUBSCRIPTIONS_LAYOUT || url == null || body == null || !url.contains(BROWSE_PATH)) {
                return body;
            }

            final boolean isGzip = StreamUtils.isGzip(body);
            List<ProtoNode> request = ProtoNode.parseShallow(isGzip ? StreamUtils.decompressGzip(body) : body);
            ProtoNode continuation = ProtoNode.field(request, CONTINUATION_FIELD);
            if (continuation == null) {
                return body;
            }

            ProtoNode token = ProtoNode.field(ProtoNode.parseShallow(Base64.decode(
                    Uri.decode(continuation.decodeUtf8()), Base64.URL_SAFE)), TOKEN_FIELD);
            List<ProtoNode> tokenFields = token == null ? null : token.parseChildren();
            ProtoNode browseId = ProtoNode.field(tokenFields, TOKEN_BROWSE_ID_FIELD);
            if (browseId == null || !SUBSCRIPTIONS_BROWSE_ID.equals(browseId.decodeUtf8())
                    || ProtoNode.field(tokenFields, TOKEN_PARAMS_FIELD) != null) {
                return body;
            }

            continuation.setText(createPostsToken());
            byte[] message = ProtoNode.write(request);
            Logger.printDebug(() -> "Subscriptions refresh requests the posts");
            return isGzip ? StreamUtils.compressGzip(message) : message;
        } catch (Exception ex) {
            Logger.printException(() -> "overrideRequestBody failure", ex);
        }
        return body;
    }

    private static String createPostsToken() throws IOException {
        byte[] chip = ProtoNode.concat(
                ProtoNode.encodeMessage(CHIP_TYPE_FIELD, ProtoNode.encode(
                        output -> output.writeInt32(CHIP_TYPE_VALUE_FIELD, CHIP_TYPE_POSTS))),
                ProtoNode.encodeString(CHIP_NAME_FIELD, CHIP_NAME_POSTS),
                ProtoNode.encode(output -> output.writeInt32(CHIP_UNKNOWN_FIELD, CHIP_UNKNOWN_VALUE))
        );
        byte[] params = ProtoNode.concat(
                ProtoNode.encodeMessage(PARAMS_FILTER_FIELD,
                        ProtoNode.encodeString(FILTER_CHIP_FIELD, encodeToken(chip))),
                ProtoNode.encodeString(PARAMS_UNKNOWN_FIELD, "")
        );
        return encodeToken(ProtoNode.encodeMessage(TOKEN_FIELD, ProtoNode.concat(
                ProtoNode.encodeString(TOKEN_BROWSE_ID_FIELD, SUBSCRIPTIONS_BROWSE_ID),
                ProtoNode.encodeString(TOKEN_PARAMS_FIELD, encodeToken(params))
        )));
    }

    private static String encodeToken(byte[] message) {
        return Base64.encodeToString(message, Base64.URL_SAFE | Base64.NO_WRAP).replace("=", "%3D");
    }
}
