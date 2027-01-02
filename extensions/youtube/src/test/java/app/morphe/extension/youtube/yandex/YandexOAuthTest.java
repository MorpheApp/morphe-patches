/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.yandex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class YandexOAuthTest {

    private static final String TOKEN = "y0__xAB-cd_12.34";

    @Test
    public void findsTheTokenInPastedText() {
        for (String text : new String[]{
                TOKEN,
                " " + TOKEN + "\n",
                "OAuth " + TOKEN,
                "https://oauth.yandex.ru/verification_code#access_token=" + TOKEN + "&token_type=bearer&expires_in=31536000",
                "https://oauth.yandex.ru/verification_code#state=a&access_token=" + TOKEN,
        }) {
            assertEquals(TOKEN, YandexOAuth.findToken(text));
        }
    }

    @Test
    public void refusesOtherText() {
        for (String text : new String[]{
                "", "  ", "two words", TOKEN + "\n" + TOKEN, "токен",
                "https://oauth.yandex.ru/verification_code?code=1234567",
        }) {
            assertNull(text, YandexOAuth.findToken(text));
        }
    }
}
