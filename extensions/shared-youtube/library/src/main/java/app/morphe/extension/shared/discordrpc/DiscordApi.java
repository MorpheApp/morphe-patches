/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.discordrpc;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;

/**
 * Discord REST requests and the client properties of the gateway.
 * Requests are made with the OAuth access token. All requests block and must be made off the main thread.
 */
public final class DiscordApi {

    /**
     * Discord application the presence belongs to, and that the user authorizes.
     * Its external assets endpoint turns artwork URLs into images Discord can show.
     */
    static final String APPLICATION_ID = "1520733289256845464";

    static final String USER_AGENT = "Morphe";

    private static final String API_URL = "https://discord.com/api/v10/";
    private static final int TIMEOUT_MS = 10_000;

    private DiscordApi() {
    }

    /**
     * Properties of the gateway identify payload.
     */
    static JSONObject identifyProperties() throws JSONException {
        return new JSONObject()
                .put("os", "Android")
                .put("browser", USER_AGENT)
                .put("device", USER_AGENT);
    }

    /**
     * Value of the Authorization header and of the gateway token.
     */
    static String authorization(String accessToken) {
        return "Bearer " + accessToken;
    }

    /**
     * @return Display name of the account the access token belongs to.
     * @throws IOException If the token is not accepted, with the HTTP status as the message.
     */
    public static String fetchUserName(String accessToken) throws IOException, JSONException {
        Utils.verifyOffMainThread();
        HttpURLConnection connection = openConnection("users/@me", accessToken);
        final int status = connection.getResponseCode();
        if (status != Requester.HTTP_STATUS_CODE_SUCCESS) {
            connection.disconnect();
            throw new IOException("HTTP " + status);
        }

        JSONObject user = Requester.parseJSONObjectAndDisconnect(connection);
        String name = user.optString("global_name");
        return name.isBlank() || user.isNull("global_name")
                ? user.getString("username")
                : name;
    }

    /**
     * Registers an image URL with Discord, which then proxies the image.
     *
     * @return Asset key of the image to use in the presence, or null if Discord did not accept it.
     */
    @Nullable
    static String fetchExternalAsset(String accessToken, String imageUrl) {
        Utils.verifyOffMainThread();
        try {
            HttpURLConnection connection = openConnection(
                    "applications/" + APPLICATION_ID + "/external-assets", accessToken);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json");

            byte[] body = new JSONObject()
                    .put("urls", new JSONArray().put(imageUrl))
                    .toString()
                    .getBytes(StandardCharsets.UTF_8);
            Requester.writeBody(connection, body);

            final int status = connection.getResponseCode();
            if (status != Requester.HTTP_STATUS_CODE_SUCCESS) {
                Logger.printDebug(() -> "External asset request failed with HTTP " + status);
                connection.disconnect();
                return null;
            }

            JSONArray assets = Requester.parseJSONArray(connection);
            connection.disconnect();
            String path = assets.length() > 0
                    ? assets.getJSONObject(0).optString("external_asset_path")
                    : "";
            return path.isBlank() ? null : "mp:" + path;
        } catch (IOException | JSONException ex) {
            Logger.printDebug(() -> "External asset request failed", ex);
            return null;
        }
    }

    /**
     * Uploads an image that has no URL. This only works if Activities are enabled for the Discord application.
     *
     * @param image WebP image.
     * @return Null if Discord did not accept the image.
     */
    @Nullable
    static UploadedImage uploadImage(String accessToken, byte[] image) {
        Utils.verifyOffMainThread();
        try {
            HttpURLConnection connection = openConnection(
                    "applications/" + APPLICATION_ID + "/attachment", accessToken);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            String boundary = UUID.randomUUID().toString();
            connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);

            ByteArrayOutputStream body = new ByteArrayOutputStream(image.length);
            body.write(("--" + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"file\"; filename=\"artwork.webp\"\r\n"
                    + "Content-Type: image/webp\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            body.write(image);
            body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            Requester.writeBody(connection, body.toByteArray());

            final int status = connection.getResponseCode();
            if (status != Requester.HTTP_STATUS_CODE_SUCCESS) {
                String error = Requester.parseErrorStringAndDisconnect(connection);
                Logger.printDebug(() -> "Image upload failed with HTTP " + status + " " + error);
                return null;
            }

            return new UploadedImage(Requester.parseJSONObjectAndDisconnect(connection)
                    .getJSONObject("attachment"));
        } catch (IOException | JSONException ex) {
            Logger.printDebug(() -> "Image upload failed", ex);
            return null;
        }
    }

    private static HttpURLConnection openConnection(String path, String accessToken) throws IOException {
        HttpURLConnection connection = Requester.openConnection(API_URL + path);
        connection.setConnectTimeout(TIMEOUT_MS);
        connection.setReadTimeout(TIMEOUT_MS);
        connection.setRequestProperty("Authorization", authorization(accessToken));
        connection.setRequestProperty("User-Agent", USER_AGENT);
        return connection;
    }
}
