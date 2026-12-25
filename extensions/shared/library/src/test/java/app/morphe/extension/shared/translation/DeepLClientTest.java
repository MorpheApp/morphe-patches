/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.translation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.util.List;

import app.morphe.extension.shared.requests.FakeHttpConnection;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.translation.TextTranslator.Translation;
import app.morphe.extension.shared.translation.TextTranslator.TranslationHttpException;

public class DeepLClientTest {

    private FakeHttpConnection connection;

    private void respond(int code, String response) {
        Requester.setConnectionProvider(url -> connection = new FakeHttpConnection(url, code, response));
    }

    @After
    public void resetConnectionProvider() {
        Requester.setConnectionProvider(null);
    }

    @Test
    public void translatesLinesInOrder() throws Exception {
        respond(200, "{\"translations\":[{\"text\":\"Hallo\"},{\"text\":\"Welt\"}]}");

        assertEquals(List.of("Hallo", "Welt"),
                DeepLClient.translate(List.of("Hello", "World"), "de", "key"));

        JSONObject body = new JSONObject(connection.getSentBody());
        assertEquals("[\"Hello\",\"World\"]", body.getJSONArray("text").toString());
        assertEquals("DE", body.getString("target_lang"));
        assertEquals("DeepL-Auth-Key key", connection.getRequestProperty("Authorization"));
    }

    @Test
    public void freeKeysUseFreeEndpoint() throws Exception {
        respond(200, "{\"translations\":[]}");

        DeepLClient.translate(List.of("a"), "de", "key:fx");
        assertEquals("api-free.deepl.com", connection.getURL().getHost());

        DeepLClient.translate(List.of("a"), "de", "key");
        assertEquals("api.deepl.com", connection.getURL().getHost());
    }

    @Test
    public void reportsDetectedLanguage() throws Exception {
        respond(200, "{\"translations\":[{\"detected_source_language\":\"EN\",\"text\":\"Hallo\"},"
                + "{\"text\":\"Welt\"}]}");

        List<Translation> translations = DeepLClient.translateTexts(List.of("Hello", "World"), "de", "key");

        assertEquals(new Translation("Hallo", "EN"), translations.get(0));
        assertNull(translations.get(1).detectedLanguage());
    }

    @Test
    public void mapsLanguagesToDeepLCodes() throws Exception {
        respond(200, "{\"translations\":[]}");

        String[][] languages = {
                {"en", "EN-US"},
                {"en-GB", "EN-US"},
                {"pt", "PT-BR"},
                {"pt-PT", "PT-PT"},
                {"zh-CN", "ZH-HANS"},
                {"zh-TW", "ZH-HANT"},
                {"in", "ID"},
                {"iw", "HE"},
                {"no", "NB"},
                {"es-419", "ES"},
                {" uk ", "UK"},
        };
        for (String[] language : languages) {
            DeepLClient.translate(List.of("a"), language[0], "key");
            assertEquals(language[0], language[1],
                    new JSONObject(connection.getSentBody()).getString("target_lang"));
        }
    }

    @Test
    public void errorHasStatusCode() {
        respond(456, "Quota exceeded");

        TranslationHttpException ex = assertThrows(TranslationHttpException.class,
                () -> DeepLClient.translate(List.of("a"), "de", "key"));

        assertEquals(456, ex.statusCode);
    }
}
