/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils.requests;

import android.util.Base64;

import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.net.HttpURLConnection;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.RequestErrors;
import app.morphe.extension.shared.requests.Route;
import app.morphe.extension.youtube.patches.utils.ProtoNode;

/**
 * Fetches the config of a phone without an account, which has none of the experiments of the account.
 * {@link ConfigRequest} instead fetches the config of the account, for an unknown device.
 */
public final class SignedOutConfigRequest {

    public record Config(String coldConfigData, String coldHashData, String hotHashData) {
    }

    private static final int CONNECTION_TIMEOUT_MILLISECONDS = 10 * 1000;

    private static final Route.CompiledRoute GET_CONFIG = new Route(
            Route.Method.POST,
            "config" +
                    "?prettyPrint=false" +
                    "&fields=responseContext.globalConfigGroup" +
                    "(bytesSerializedColdConfigGroup,coldHashData,hotHashData)"
    ).compile();

    /**
     * Field of the config data in the serialized cold config group.
     */
    private static final int CONFIG_DATA_FIELD = 1;

    private SignedOutConfigRequest() {
    }

    /**
     * @return The config, or null if the request failed.
     */
    @Nullable
    public static Config fetch() {
        Utils.verifyOffMainThread();

        try {
            String clientVersion = Utils.getAppVersionName();
            byte[] body = InnertubeRequests.createBody(json -> json.put("context", InnertubeRequests.createContext(
                    InnertubeRequests.createAndroidClient(clientVersion, null)
                            .put("clientFormFactor", "SMALL_FORM_FACTOR"))));
            HttpURLConnection connection = ChannelIdRoutes.getConnection(
                    GET_CONFIG, clientVersion, CONNECTION_TIMEOUT_MILLISECONDS, null);
            JSONObject response = InnertubeRequests.send(connection, body, "Signed out config request");
            if (response == null) {
                return null;
            }

            JSONObject group = response.getJSONObject("responseContext").getJSONObject("globalConfigGroup");
            ProtoNode configData = ProtoNode.field(ProtoNode.parseShallow(Base64.decode(
                    group.getString("bytesSerializedColdConfigGroup"), Base64.URL_SAFE)), CONFIG_DATA_FIELD);
            if (configData == null) {
                Logger.printInfo(() -> "Signed out config has no config data");
                return null;
            }
            return new Config(configData.decodeUtf8(), group.getString("coldHashData"), group.getString("hotHashData"));
        } catch (Exception ex) {
            RequestErrors.log("Signed out config request", ex);
        }
        return null;
    }
}
