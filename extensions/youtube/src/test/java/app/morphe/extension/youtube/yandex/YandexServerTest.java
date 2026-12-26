/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.yandex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import org.junit.Test;

import java.io.IOException;
import java.util.Map;

public class YandexServerTest {
    @Test
    public void acceptsCopiedAddresses() throws IOException {
        assertEquals("https://vot.example.com", YandexServer.proxyUrl("vot.example.com"));
        assertEquals("https://vot.example.com", YandexServer.proxyUrl(" HTTPS://vot.example.com/ "));
        assertEquals("https://vot.example.com:8443", YandexServer.proxyUrl("http://vot.example.com:8443/health?a=b"));
    }

    @Test
    public void refusesOtherText() {
        for (String address : new String[]{"", "  ", "https://", "user@example.com", "two words"}) {
            assertThrows(IOException.class, () -> YandexServer.proxyUrl(address));
        }
    }

    @Test
    public void onlyTracksOfYandexUseTheProxy() {
        assertEquals("https://vot.example.com/video-translation/audio-proxy/a.mp3?X-Amz=1",
                YandexServer.proxyAudioUrl("https://vtrans.s3-private.mds.yandex.net/tts/prod/a.mp3?X-Amz=1",
                        "https://vot.example.com"));
        assertEquals("https://example.com/a.mp3",
                YandexServer.proxyAudioUrl("https://example.com/a.mp3", "https://vot.example.com"));
    }

    @Test
    public void encodesProxyHeaders() {
        // {"A":"b?>"} needs the standard alphabet, not the one for urls.
        assertEquals("eyJBIjoiYj8+In0=", YandexTranslationClient.encodeProxyHeaders(Map.of("A", "b?>")));
    }
}
