/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.utils.requests;

import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.Map;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Route;
import app.morphe.extension.youtube.patches.VersionCheckPatch;

public final class ConfigRoutes {

    private static final String CLIENT_VERSION = VersionCheckPatch.IS_21_21_OR_GREATER
            // It seems that YT 21.21+ includes an experimental flag that is incompatible with the phone layout.
            // Temporarily restrict to YT 21.20.
            ? "21.20.402"
            : Utils.getAppVersionName();

    private static final int CONNECTION_TIMEOUT_MILLISECONDS = 10 * 1000;

    public static final Route.CompiledRoute GET_CONFIG = new Route(
            Route.Method.POST,
            "config" +
                    "?fields=responseContext.globalConfigGroup.bytesSerializedColdConfigGroup," +
                    "responseContext.globalConfigGroup.coldHashData" +
                    "&alt=proto"
    ).compile();

    private ConfigRoutes() {
    }

    public static byte[] configBody() {
        return InnertubeRequests.createBody(body -> {
            JSONObject client = InnertubeRequests.createAndroidClient(CLIENT_VERSION, null);
            // The modern video action bar is not enabled in tablet / unknown cold config data.
            client.put("clientFormFactor", "UNKNOWN_FORM_FACTOR");
            client.put("screenWidthPoints", 1280);
            client.put("screenHeightPoints", 720);
            client.put("screenPixelDensity", 4);
            client.put("screenDensityFloat", 4);

            body.put("context", InnertubeRequests.createContext(client));
        });
    }

    public static HttpURLConnection getConnection(Route.CompiledRoute route, Map<String, String> requestHeaders) throws IOException {
        return ChannelIdRoutes.getConnection(route, CLIENT_VERSION, CONNECTION_TIMEOUT_MILLISECONDS, requestHeaders);
    }
}
