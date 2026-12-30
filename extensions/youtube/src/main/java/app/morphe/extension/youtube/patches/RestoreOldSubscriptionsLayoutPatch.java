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

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.utils.StreamUtils;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
import app.morphe.extension.youtube.patches.utils.requests.SignedOutConfigRequest;
import app.morphe.extension.youtube.patches.utils.requests.SignedOutConfigRequest.Config;
import app.morphe.extension.youtube.settings.Settings;

/**
 * YouTube replaces the posts of the subscribed channels in the Subscriptions tab with shelves of
 * community posts, for the accounts of an A/B test. The server picks the layout, and the requests
 * of the app tell it the experiments of the account.
 * The requests of the Subscriptions tab are sent with the experiments of a phone without an account.
 */
@SuppressWarnings("unused")
public final class RestoreOldSubscriptionsLayoutPatch {

    private static final boolean RESTORE_OLD_SUBSCRIPTIONS_LAYOUT = Settings.RESTORE_OLD_SUBSCRIPTIONS_LAYOUT.get();

    private static final String INNERTUBE_PATH = "/youtubei/v1/";
    private static final String BROWSE_PATH = INNERTUBE_PATH + "browse";
    private static final String SUBSCRIPTIONS_BROWSE_ID = ClassicSubscriptionsLayoutPatch.SUBSCRIPTIONS_BROWSE_ID;

    /**
     * Fields of the browse request. Opening the tab sends the browse ID,
     * and refreshing or scrolling it sends only a continuation.
     */
    private static final int BROWSE_ID_FIELD = 2;
    private static final int CONTINUATION_FIELD = 7;

    private static final int CONTEXT_FIELD = 1;
    private static final int CLIENT_FIELD = 1;
    private static final int CONFIG_INFO_FIELD = 62;

    private static final int COLD_CONFIG_DATA_FIELD = 1;
    private static final int COLD_HASH_DATA_FIELD = 3;
    private static final int HOT_HASH_DATA_FIELD = 5;

    /**
     * The config is fetched when the app starts, so the tab usually does not wait for it.
     */
    private static final int MAX_MILLISECONDS_TO_WAIT_FOR_CONFIG = 3000;

    @Nullable
    private static CompletableFuture<Config> configFuture;

    private static synchronized CompletableFuture<Config> getConfigFuture() {
        // Fetch again if the last fetch failed.
        if (configFuture == null || (configFuture.isDone() && configFuture.getNow(null) == null)) {
            configFuture = CompletableFuture.supplyAsync(SignedOutConfigRequest::fetch, Utils::runOnBackgroundThread);
        }
        return configFuture;
    }

    /**
     * Injection point.
     */
    @Nullable
    public static byte[] overrideRequestBody(@Nullable String url, Map<String, String> headers, @Nullable byte[] body) {
        try {
            if (!RESTORE_OLD_SUBSCRIPTIONS_LAYOUT || url == null || body == null || !url.contains(INNERTUBE_PATH)) {
                return body;
            }

            CompletableFuture<Config> future = getConfigFuture();
            if (!url.contains(BROWSE_PATH)) {
                return body;
            }

            final boolean isGzip = StreamUtils.isGzip(body);
            List<ProtoNode> request = ProtoNode.parseShallow(isGzip ? StreamUtils.decompressGzip(body) : body);
            if (!isSubscriptions(request)) {
                return body;
            }

            ProtoNode context = ProtoNode.field(request, CONTEXT_FIELD);
            ProtoNode client = context == null ? null : ProtoNode.field(context.parseChildren(), CLIENT_FIELD);
            ProtoNode configInfo = client == null ? null : ProtoNode.field(client.parseChildren(), CONFIG_INFO_FIELD);
            if (configInfo == null) {
                Logger.printDebug(() -> "Subscriptions request has no config");
                return body;
            }

            Config config = future.get(MAX_MILLISECONDS_TO_WAIT_FOR_CONFIG, TimeUnit.MILLISECONDS);
            if (config == null) {
                return body;
            }

            // The app can send the config empty. If it does not, the last value of a field is the one that is used.
            final int originalLength = configInfo.getPayload().length;
            configInfo.setPayload(ProtoNode.concat(
                    configInfo.getPayload(),
                    ProtoNode.encodeString(COLD_CONFIG_DATA_FIELD, config.coldConfigData()),
                    ProtoNode.encodeString(COLD_HASH_DATA_FIELD, config.coldHashData()),
                    ProtoNode.encodeString(HOT_HASH_DATA_FIELD, config.hotHashData())
            ));
            byte[] message = ProtoNode.write(request);
            Logger.printDebug(() -> "Replaced the config of the Subscriptions request, original length: " + originalLength
                    + " new length: " + configInfo.getPayload().length);
            return isGzip ? StreamUtils.compressGzip(message) : message;
        } catch (TimeoutException ex) {
            Logger.printInfo(() -> "Config is not fetched yet, Subscriptions request is not changed");
        } catch (Exception ex) {
            Logger.printException(() -> "overrideRequestBody failure", ex);
        }
        return body;
    }

    private static boolean isSubscriptions(@Nullable List<ProtoNode> request) {
        ProtoNode browseId = ProtoNode.field(request, BROWSE_ID_FIELD);
        if (browseId != null && browseId.getPayload().length > 0) {
            return SUBSCRIPTIONS_BROWSE_ID.equals(browseId.decodeUtf8());
        }

        ProtoNode continuation = ProtoNode.field(request, CONTINUATION_FIELD);
        if (continuation == null) {
            return false;
        }
        // The token is a message with the browse ID of the page it continues.
        byte[] token = Base64.decode(Uri.decode(continuation.decodeUtf8()), Base64.URL_SAFE);
        return new String(token, StandardCharsets.ISO_8859_1).contains(SUBSCRIPTIONS_BROWSE_ID);
    }
}
