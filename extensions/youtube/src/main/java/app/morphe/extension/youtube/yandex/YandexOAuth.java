/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 *
 * Adapted from Voice Over Translation:
 * https://github.com/ilyhalight/voice-over-translation/blob/d3f4bfa4b0bf3126ebad6dce4e9e066e7dec7796/src/modules/auth/yandex.ts
 * https://github.com/ilyhalight/voice-over-translation/blob/d3f4bfa4b0bf3126ebad6dce4e9e066e7dec7796/src/modules/auth/consts.ts
 *
 * Voice Over Translation is distributed under the following license:
 *
 * MIT License
 *
 * Copyright (c) 2021 [sodapng](https://github.com/sodapng/voice-over-translation)
 * Copyright (c) 2022-present ilyhalight
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

package app.morphe.extension.youtube.yandex;

import android.net.Uri;

import androidx.annotation.Nullable;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.shared.requests.Pkce;
import app.morphe.extension.shared.requests.UrlEncoding;

/**
 * The OAuth2 sign in of Yandex, with PKCE since the app can not keep a client secret.
 */
final class YandexOAuth {

    /**
     * The application of the "Voice Over Translation" userscript, whose tokens the live voice accepts.
     */
    // TODO: Morphe registered its own OAuth application and is waiting for Yandex to approve it.
    //       Use the client ID of Morphe here after the approval, if signing in and the live voice work with it.
    private static final String CLIENT_ID = "1666fbe22f3749c581002a4f97b2592d";
    private static final String AUTHORIZE_URL = "https://oauth.yandex.ru/authorize";
    private static final String REDIRECT_URL = "https://oauth.yandex.ru/verification_code";
    static final String TOKEN_URL = "https://oauth.yandex.ru/token";
    static final String PROFILE_URL = "https://login.yandex.ru/info?format=json";

    private static final int RANDOM_BYTES = 32;

    /**
     * A token, also as part of an authorization header or of the address Yandex redirects to.
     */
    private static final Pattern TOKEN = Pattern.compile("(?:OAuth\\s+|\\S*[#?&]access_token=)?([\\w.-]+)(?:&\\S*)?");

    record Attempt(String state, String verifier) {
        static Attempt create() {
            return new Attempt(Pkce.randomText(RANDOM_BYTES), Pkce.randomText(RANDOM_BYTES));
        }

        String pageUrl() {
            return Uri.parse(AUTHORIZE_URL).buildUpon()
                    .appendQueryParameter("response_type", "code")
                    .appendQueryParameter("client_id", CLIENT_ID)
                    .appendQueryParameter("redirect_uri", REDIRECT_URL)
                    .appendQueryParameter("force_confirm", "1")
                    .appendQueryParameter("state", state)
                    .appendQueryParameter("code_challenge", Pkce.challenge(verifier))
                    .appendQueryParameter("code_challenge_method", Pkce.CHALLENGE_METHOD)
                    .build()
                    .toString();
        }

        /**
         * @return The body of the request that exchanges the code for a token.
         */
        String tokenForm(String code) {
            return "grant_type=authorization_code"
                    + "&client_id=" + CLIENT_ID
                    + "&redirect_uri=" + UrlEncoding.encode(REDIRECT_URL)
                    + "&code=" + UrlEncoding.encode(code)
                    + "&code_verifier=" + UrlEncoding.encode(verifier);
        }
    }

    private YandexOAuth() {
    }

    static boolean isRedirect(String url) {
        return url.startsWith(REDIRECT_URL + "?");
    }

    /**
     * @param text What the user pasted.
     * @return The token, or null if the text has none.
     */
    @Nullable
    static String findToken(String text) {
        Matcher matcher = TOKEN.matcher(text.trim());
        return matcher.matches() ? matcher.group(1) : null;
    }

    static String authorizationHeader(String token) {
        return "OAuth " + token;
    }
}
