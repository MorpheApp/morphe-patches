/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.yandex;

import android.net.Uri;
import android.webkit.CookieManager;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.ui.SignInWebView;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.yandex.YandexOAuth.Attempt;

/**
 * The account that the live voice requires.
 */
public final class YandexAccount {

    private static final String[] COOKIE_URLS = {
            "https://yandex.ru",
            "https://oauth.yandex.ru",
            "https://passport.yandex.ru",
            "https://sso.passport.yandex.ru",
            "https://ya.ru",
    };

    private static final int TIMEOUT_MILLISECONDS = 15_000;

    private YandexAccount() {
    }

    @Nullable
    static String getToken() {
        String token = Settings.VOT_YANDEX_TOKEN.get();
        return token.isEmpty() || System.currentTimeMillis() >= Settings.VOT_YANDEX_TOKEN_EXPIRY.get()
                ? null
                : token;
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    public static boolean isSignedIn() {
        return getToken() != null;
    }

    public static String getName() {
        return Settings.VOT_YANDEX_ACCOUNT_NAME.get();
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
        if (!attempt.state().equals(redirect.getQueryParameter("state"))) {
            throw new IOException("The code is of another sign in");
        }

        HttpURLConnection connection = open(YandexOAuth.TOKEN_URL);
        connection.setRequestMethod("POST");
        connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        connection.setDoOutput(true);
        Requester.writeBody(connection, attempt.tokenForm(code).getBytes(StandardCharsets.UTF_8));
        JSONObject response = readJson(connection);
        String token = response.getString("access_token");
        String name = fetchName(token);
        save(token, System.currentTimeMillis() + response.getLong("expires_in") * 1000, name == null ? "" : name);
    }

    /**
     * Signs in with a token the user already has. Blocks the calling thread.
     *
     * @return False if the text has no token, or Yandex rejects it.
     */
    static boolean signInWithToken(String text) {
        Utils.verifyOffMainThread();
        String token = YandexOAuth.findToken(text);
        String name = token == null ? null : fetchName(token);
        if (name == null) {
            return false;
        }
        // The lifetime is not known, and the live voice signs out once Yandex rejects the token.
        save(token, Long.MAX_VALUE, name);
        return true;
    }

    private static void save(String token, long expiry, String name) {
        Settings.VOT_YANDEX_ACCOUNT_NAME.save(name);
        Settings.VOT_YANDEX_TOKEN_EXPIRY.save(expiry);
        Settings.VOT_YANDEX_TOKEN.save(token);
    }

    /**
     * @return The name, empty if it is not available, or null if Yandex rejects the token.
     */
    @Nullable
    private static String fetchName(String token) {
        try {
            HttpURLConnection connection = open(YandexOAuth.PROFILE_URL);
            connection.setRequestProperty("Authorization", YandexOAuth.authorizationHeader(token));
            if (connection.getResponseCode() == HttpURLConnection.HTTP_UNAUTHORIZED) {
                connection.disconnect();
                return null;
            }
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
