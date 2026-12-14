/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5671
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.discordrpc;

import static app.morphe.extension.shared.patches.AppCheckPatch.IS_YOUTUBE_MUSIC;

import android.net.Uri;
import android.util.Base64;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;

/**
 * OAuth2 authorization of the Discord application, with PKCE since the app can not keep a client secret.
 * The access token only allows what the user approved on the Discord authorization page:
 * showing a presence and reading the basic account information.
 */
public final class DiscordAuth {

    /**
     * Registered with the Discord application. {@link DiscordLoginRedirectActivity} receives it.
     * Each app has its own, so the browser does not ask which app to open when both are installed.
     * Must match the redirect of the Discord Rich Presence patch.
     */
    public static final String REDIRECT_URI = IS_YOUTUBE_MUSIC
            ? "morphediscord://oauth2/callback"
            : "morphediscord://oauth2/youtube";

    private static final String AUTHORIZE_URL = "https://discord.com/oauth2/authorize";
    private static final String TOKEN_URL = "https://discord.com/api/v10/oauth2/token";
    private static final String REVOKE_URL = "https://discord.com/api/v10/oauth2/token/revoke";
    private static final String SCOPES = "openid sdk.social_layer_presence";

    private static final String OAUTH_ERROR_INVALID_GRANT = "invalid_grant";

    private static final int VERIFIER_BYTES = 32;
    private static final int STATE_BYTES = 16;
    private static final int BASE64_URL_FLAGS = Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING;

    /**
     * The access token is refreshed when it expires within this time, so it does not expire during a session.
     */
    private static final long REFRESH_BEFORE_EXPIRY_MS = 24 * 60 * 60 * 1000L;
    private static final int TIMEOUT_MS = 10_000;

    private static final SecureRandom random = new SecureRandom();

    private DiscordAuth() {
    }

    public static boolean isLoggedIn() {
        return !SharedYouTubeSettings.DISCORD_RPC_REFRESH_TOKEN.get().isEmpty();
    }

    /**
     * Starts an authorization, which the redirect of the login page completes.
     * The state and verifier are saved, since this app may be stopped while the browser is open.
     *
     * @return The URL of the Discord login page.
     */
    static String startAuthorization() {
        String verifier = randomBase64(VERIFIER_BYTES);
        String state = randomBase64(STATE_BYTES);
        SharedYouTubeSettings.DISCORD_RPC_LOGIN_STATE.save(state);
        SharedYouTubeSettings.DISCORD_RPC_LOGIN_VERIFIER.save(verifier);
        String url = Uri.parse(AUTHORIZE_URL).buildUpon()
                .appendQueryParameter("client_id", DiscordApi.APPLICATION_ID)
                .appendQueryParameter("response_type", "code")
                .appendQueryParameter("redirect_uri", REDIRECT_URI)
                .appendQueryParameter("scope", SCOPES)
                .appendQueryParameter("state", state)
                .appendQueryParameter("code_challenge", codeChallenge(verifier))
                .appendQueryParameter("code_challenge_method", "S256")
                .build()
                .toString();
        return url;
    }

    /**
     * Exchanges the code of the redirect for tokens, and saves them.
     *
     * @param redirect The redirect URI with the result of the login page.
     * @throws IOException If the user declined, or the exchange failed.
     */
    static void completeAuthorization(Uri redirect) throws IOException, JSONException {
        Utils.verifyOffMainThread();
        final String verifier;
        synchronized (DiscordAuth.class) {
            String state = SharedYouTubeSettings.DISCORD_RPC_LOGIN_STATE.get();
            // Another login page, or a redirect that did not come from Discord.
            if (state.isEmpty() || !state.equals(redirect.getQueryParameter("state"))) {
                throw new IOException("State mismatch");
            }
            verifier = SharedYouTubeSettings.DISCORD_RPC_LOGIN_VERIFIER.get();
            // The authorization can be completed only once.
            SharedYouTubeSettings.DISCORD_RPC_LOGIN_STATE.resetToDefault();
            SharedYouTubeSettings.DISCORD_RPC_LOGIN_VERIFIER.resetToDefault();
        }
        String error = redirect.getQueryParameter("error");
        if (error != null) {
            throw new IOException(error);
        }
        String code = redirect.getQueryParameter("code");
        if (code == null) {
            throw new IOException("No code");
        }

        JSONObject tokens = requestTokens("grant_type=authorization_code"
                + "&code=" + encode(code)
                + "&redirect_uri=" + encode(REDIRECT_URI)
                + "&code_verifier=" + encode(verifier));
        synchronized (DiscordAuth.class) {
            saveTokens(tokens);
        }
    }

    /**
     * @return The access token, refreshed if it expires soon, or null if logged out
     *         or the token could not be refreshed now.
     */
    @Nullable
    static synchronized String getAccessToken() {
        Utils.verifyOffMainThread();
        String refreshToken = SharedYouTubeSettings.DISCORD_RPC_REFRESH_TOKEN.get();
        if (refreshToken.isEmpty()) return null;

        String accessToken = SharedYouTubeSettings.DISCORD_RPC_ACCESS_TOKEN.get();
        final long expiresAt = SharedYouTubeSettings.DISCORD_RPC_TOKEN_EXPIRY.get();
        final long now = System.currentTimeMillis();
        if (!accessToken.isEmpty() && now < expiresAt - REFRESH_BEFORE_EXPIRY_MS) {
            return accessToken;
        }

        try {
            saveTokens(requestTokens("grant_type=refresh_token&refresh_token=" + encode(refreshToken)));
            Logger.printDebug(() -> "Discord access token refreshed");
            return SharedYouTubeSettings.DISCORD_RPC_ACCESS_TOKEN.get();
        } catch (InvalidGrantException ex) {
            // The user removed the authorization in the Discord settings.
            Logger.printInfo(() -> "Discord authorization is no longer valid", ex);
            clearTokens();
            return null;
        } catch (IOException | JSONException ex) {
            Logger.printInfo(() -> "Could not refresh the Discord access token", ex);
            // The current token still works until it expires.
            return accessToken.isEmpty() || now >= expiresAt ? null : accessToken;
        }
    }

    /**
     * Makes the next {@link #getAccessToken()} refresh the token, after Discord refused it.
     */
    static synchronized void invalidateAccessToken() {
        SharedYouTubeSettings.DISCORD_RPC_TOKEN_EXPIRY.resetToDefault();
    }

    /**
     * Removes the tokens, and revokes the authorization so it no longer shows in the Discord settings.
     */
    public static void logOut() {
        final String refreshToken;
        synchronized (DiscordAuth.class) {
            refreshToken = SharedYouTubeSettings.DISCORD_RPC_REFRESH_TOKEN.get();
            clearTokens();
        }
        if (refreshToken.isEmpty()) return;

        Utils.runOnBackgroundThread(() -> {
            try {
                HttpURLConnection connection = postForm(REVOKE_URL, "token=" + encode(refreshToken)
                        + "&token_type_hint=refresh_token");
                final int status = connection.getResponseCode();
                connection.disconnect();
                if (status != Requester.HTTP_STATUS_CODE_SUCCESS) {
                    Logger.printInfo(() -> "Could not revoke the Discord authorization: HTTP " + status);
                }
            } catch (IOException ex) {
                Logger.printInfo(() -> "Could not revoke the Discord authorization", ex);
            }
        });
    }

    private static void saveTokens(JSONObject tokens) throws JSONException {
        SharedYouTubeSettings.DISCORD_RPC_ACCESS_TOKEN.save(tokens.getString("access_token"));
        SharedYouTubeSettings.DISCORD_RPC_REFRESH_TOKEN.save(tokens.getString("refresh_token"));
        SharedYouTubeSettings.DISCORD_RPC_TOKEN_EXPIRY.save(System.currentTimeMillis()
                + tokens.getLong("expires_in") * 1000);
    }

    private static void clearTokens() {
        SharedYouTubeSettings.DISCORD_RPC_ACCESS_TOKEN.resetToDefault();
        SharedYouTubeSettings.DISCORD_RPC_REFRESH_TOKEN.resetToDefault();
        SharedYouTubeSettings.DISCORD_RPC_TOKEN_EXPIRY.resetToDefault();
        SharedYouTubeSettings.DISCORD_RPC_USER_NAME.resetToDefault();
    }

    private static final class InvalidGrantException extends IOException {
        InvalidGrantException(String message) {
            super(message);
        }
    }

    /**
     * @param form Form parameters of the grant, without the client id.
     */
    private static JSONObject requestTokens(String form) throws IOException, JSONException {
        HttpURLConnection connection = postForm(TOKEN_URL, form);
        final int status = connection.getResponseCode();
        if (status == Requester.HTTP_STATUS_CODE_SUCCESS) {
            return Requester.parseJSONObjectAndDisconnect(connection);
        }

        String body = Requester.parseErrorStringAndDisconnect(connection);
        String message = "HTTP " + status + ": " + body;
        if (status == Requester.HTTP_STATUS_CODE_BAD_REQUEST && body.contains(OAUTH_ERROR_INVALID_GRANT)) {
            throw new InvalidGrantException(message);
        }
        throw new IOException(message);
    }

    private static HttpURLConnection postForm(String url, String form) throws IOException {
        HttpURLConnection connection = Requester.openConnection(url);
        connection.setConnectTimeout(TIMEOUT_MS);
        connection.setReadTimeout(TIMEOUT_MS);
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        byte[] body = ("client_id=" + DiscordApi.APPLICATION_ID + "&" + form).getBytes(StandardCharsets.UTF_8);
        try (OutputStream out = connection.getOutputStream()) {
            out.write(body);
        }
        return connection;
    }

    private static String randomBase64(int byteCount) {
        byte[] bytes = new byte[byteCount];
        random.nextBytes(bytes);
        return Base64.encodeToString(bytes, BASE64_URL_FLAGS);
    }

    private static String codeChallenge(String verifier) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.encodeToString(hash, BASE64_URL_FLAGS);
        } catch (NoSuchAlgorithmException ex) {
            // Every Android version has SHA-256.
            throw new IllegalStateException(ex);
        }
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (UnsupportedEncodingException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
