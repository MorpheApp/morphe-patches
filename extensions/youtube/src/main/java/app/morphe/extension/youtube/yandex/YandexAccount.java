/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.yandex;

import android.net.Uri;
import android.util.Base64;
import android.webkit.CookieManager;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.requests.UrlEncoding;
import app.morphe.extension.shared.ui.SignInWebView;
import app.morphe.extension.shared.utils.HashUtils;
import app.morphe.extension.youtube.settings.Settings;

/**
 * The account that the live voice requires. Signs in with OAuth2 and PKCE.
 */
public final class YandexAccount {

    /**
     * The application of the "Voice Over Translation" userscript, whose tokens the live voice accepts.
     */
    private static final String CLIENT_ID = "1666fbe22f3749c581002a4f97b2592d";
    private static final String AUTHORIZE_URL = "https://oauth.yandex.ru/authorize";
    private static final String TOKEN_URL = "https://oauth.yandex.ru/token";
    private static final String REDIRECT_URL = "https://oauth.yandex.ru/verification_code";
    private static final String PROFILE_URL = "https://login.yandex.ru/info?format=json";

    private static final String[] COOKIE_URLS = {
            "https://yandex.ru",
            "https://oauth.yandex.ru",
            "https://passport.yandex.ru",
            "https://sso.passport.yandex.ru",
            "https://ya.ru",
    };

    private static final int RANDOM_BYTES = 32;
    private static final int BASE64_URL_FLAGS = Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING;
    private static final int TIMEOUT_MILLISECONDS = 15_000;

    record Attempt(String state, String verifier) {
        static Attempt create() {
            return new Attempt(randomText(), randomText());
        }

        String pageUrl() {
            return Uri.parse(AUTHORIZE_URL).buildUpon()
                    .appendQueryParameter("response_type", "code")
                    .appendQueryParameter("client_id", CLIENT_ID)
                    .appendQueryParameter("redirect_uri", REDIRECT_URL)
                    .appendQueryParameter("force_confirm", "1")
                    .appendQueryParameter("state", state)
                    .appendQueryParameter("code_challenge", Base64.encodeToString(
                            HashUtils.hash(HashUtils.SHA_256, verifier), BASE64_URL_FLAGS))
                    .appendQueryParameter("code_challenge_method", "S256")
                    .build()
                    .toString();
        }
    }

    private YandexAccount() {
    }

    private static String randomText() {
        byte[] bytes = new byte[RANDOM_BYTES];
        new SecureRandom().nextBytes(bytes);
        return Base64.encodeToString(bytes, BASE64_URL_FLAGS);
    }

    @Nullable
    static String getToken() {
        String token = Settings.VOT_YANDEX_TOKEN.get();
        return token.isEmpty() || System.currentTimeMillis() >= Settings.VOT_YANDEX_TOKEN_EXPIRY.get()
                ? null
                : token;
    }

    public static boolean isSignedIn() {
        return getToken() != null;
    }

    public static String getName() {
        return Settings.VOT_YANDEX_ACCOUNT_NAME.get();
    }

    static boolean isRedirect(String url) {
        return url.startsWith(REDIRECT_URL + "?");
    }

    /**
     * Exchanges the code of the redirect for a token. Blocks the calling thread.
     */
    static void completeSignIn(Attempt attempt, String redirectUrl) throws IOException, JSONException {
        Utils.verifyOffMainThread();
        Uri redirect = Uri.parse(redirectUrl);
        String code = redirect.getQueryParameter("code");
        if (code == null) {
            throw new IOException("Declined: " + redirect.getQueryParameter("error"));
        }
        if (!attempt.state.equals(redirect.getQueryParameter("state"))) {
            throw new IOException("The code is of another sign in");
        }

        HttpURLConnection connection = open(TOKEN_URL);
        connection.setRequestMethod("POST");
        connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        connection.setDoOutput(true);
        String form = "grant_type=authorization_code"
                + "&client_id=" + CLIENT_ID
                + "&redirect_uri=" + UrlEncoding.encode(REDIRECT_URL)
                + "&code=" + UrlEncoding.encode(code)
                + "&code_verifier=" + UrlEncoding.encode(attempt.verifier);
        Requester.writeBody(connection, form.getBytes(StandardCharsets.UTF_8));
        JSONObject response = readJson(connection);
        String token = response.getString("access_token");

        Settings.VOT_YANDEX_ACCOUNT_NAME.save(fetchName(token));
        Settings.VOT_YANDEX_TOKEN_EXPIRY.save(System.currentTimeMillis() + response.getLong("expires_in") * 1000);
        Settings.VOT_YANDEX_TOKEN.save(token);
    }

    private static String fetchName(String token) {
        try {
            HttpURLConnection connection = open(PROFILE_URL);
            connection.setRequestProperty("Authorization", "OAuth " + token);
            return readJson(connection).optString("login");
        } catch (IOException | JSONException ex) {
            // The account works without the name.
            Logger.printInfo(() -> "Could not get the name of the Yandex account", ex);
            return "";
        }
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection connection = Requester.openConnection(url);
        connection.setConnectTimeout(TIMEOUT_MILLISECONDS);
        connection.setReadTimeout(TIMEOUT_MILLISECONDS);
        connection.setInstanceFollowRedirects(false);
        return connection;
    }

    private static JSONObject readJson(HttpURLConnection connection) throws IOException, JSONException {
        final int statusCode = connection.getResponseCode();
        if (statusCode != Requester.HTTP_STATUS_CODE_SUCCESS) {
            // The response is not logged, as it can have parts of the request.
            connection.disconnect();
            throw new IOException("HTTP " + statusCode + " of " + connection.getURL().getHost());
        }
        return Requester.parseJSONObjectAndDisconnect(connection);
    }

    /**
     * The token stays valid until the user removes the application in the settings of the Yandex account.
     */
    public static void signOut() {
        Settings.VOT_YANDEX_TOKEN.resetToDefault();
        Settings.VOT_YANDEX_TOKEN_EXPIRY.resetToDefault();
        Settings.VOT_YANDEX_ACCOUNT_NAME.resetToDefault();
    }

    static void removeCookies() {
        try {
            CookieManager cookieManager = CookieManager.getInstance();
            for (String url : COOKIE_URLS) {
                SignInWebView.removeCookies(cookieManager, url);
            }
            cookieManager.flush();
        } catch (Exception ex) {
            Logger.printInfo(() -> "Could not remove the cookies of the sign in", ex);
        }
    }
}
