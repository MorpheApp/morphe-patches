/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.translation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.json.JSONException;
import org.junit.After;
import org.junit.Test;

import java.net.URLDecoder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import app.morphe.extension.shared.requests.FakeHttpConnection;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.translation.TextTranslator.Translation;
import app.morphe.extension.shared.translation.TextTranslator.TranslationHttpException;

public class TextTranslatorTest {

    private record Response(int code, String body) {
    }

    private final List<FakeHttpConnection> connections = new ArrayList<>();

    /**
     * @param responses One response for each expected request.
     */
    private void respond(Response... responses) {
        Deque<Response> remaining = new ArrayDeque<>(List.of(responses));
        Requester.setConnectionProvider(url -> {
            Response response = remaining.remove();
            FakeHttpConnection connection = new FakeHttpConnection(url, response.code, response.body);
            connections.add(connection);
            return connection;
        });
    }

    private void respond(String body) {
        respond(new Response(200, body));
    }

    private String getSentText(int request) throws Exception {
        String body = connections.get(request).getSentBody();
        assertTrue(body.startsWith("q="));
        return URLDecoder.decode(body.substring(2), "UTF-8");
    }

    @After
    public void resetConnectionProvider() {
        Requester.setConnectionProvider(null);
    }

    @Test
    public void resolvesLanguagesToGoogleCodes() {
        assertEquals("tl", TextTranslator.resolveLanguage("fil"));
        assertEquals("no", TextTranslator.resolveLanguage("nb"));
        assertEquals("he", TextTranslator.resolveLanguage("iw"));
        assertEquals("zh-CN", TextTranslator.resolveLanguage("zh-Hans"));
        assertEquals("zh-TW", TextTranslator.resolveLanguage("zh-Hant"));
        assertEquals("pt-PT", TextTranslator.resolveLanguage("pt-PT"));
        assertEquals("uk", TextTranslator.resolveLanguage("uk"));
    }

    @Test
    public void splitsLinesWithinBudget() {
        // Each line also counts the line break after it.
        assertEquals(List.of(List.of("aaaa", "bbbb"), List.of("cccc")),
                TextTranslator.splitByCharacterBudget(List.of("aaaa", "bbbb", "cccc"), 10));
    }

    @Test
    public void lineLongerThanBudgetIsItsOwnBatch() {
        assertEquals(List.of(List.of("a"), List.of("bbbbbbbbbb"), List.of("c")),
                TextTranslator.splitByCharacterBudget(List.of("a", "bbbbbbbbbb", "c"), 5));
    }

    @Test
    public void translateJoinsSentencesAndSplitsLines() throws Exception {
        respond("[[[\"Hallo\\n\",\"Hello\\n\"],[\"schöne \",\"beautiful \"],[\"Welt\",\"world\"]],null,\"en\"]");

        assertEquals(List.of("Hallo", "schöne Welt"),
                TextTranslator.translate(List.of("Hello", "beautiful world"), "de"));
        assertEquals("Hello\nbeautiful world", getSentText(0));
        assertTrue(connections.get(0).getURL().getQuery().endsWith("&tl=de"));
        assertTrue(connections.get(0).isDisconnected());
    }

    @Test
    public void translateUsesFallbackForErrorThatRetryCannotFix() throws Exception {
        respond(new Response(400, "bad"), new Response(200, "[[[\"Hallo\",\"Hello\"]]]"));

        assertEquals(List.of("Hallo"), TextTranslator.translate(List.of("Hello"), "de"));
        assertEquals(2, connections.size());
        assertTrue(connections.get(1).getURL().getQuery().contains("client=dict-chrome-ex"));
    }

    @Test
    public void translateThrowsFirstErrorIfFallbackFails() {
        respond(new Response(400, "x".repeat(1000)), new Response(500, "fallback"));

        TranslationHttpException ex = assertThrows(TranslationHttpException.class,
                () -> TextTranslator.translate(List.of("Hello"), "de"));

        assertEquals(400, ex.statusCode);
        assertTrue("Only the start of the response is logged", ex.getMessage().length() < 300);
    }

    @Test
    public void gtxReportsLanguageOfSingleText() throws Exception {
        respond("[[[\"Hallo Welt\",\"Hello world\"]],null,\"en\"]");

        assertEquals(List.of(new Translation("Hallo Welt", "en")),
                TextTranslator.translateTextsWithGtx(List.of("Hello\nworld"), "de"));
        // A line break of the text would be mistaken for the next text.
        assertEquals("Hello world", getSentText(0));
    }

    @Test
    public void gtxThrowsIfLineCountDiffers() {
        respond("[[[\"Hallo Welt\",\"Hello\\nworld\"]],null,\"en\"]");

        assertThrows(JSONException.class,
                () -> TextTranslator.translateTextsWithGtx(List.of("Hello", "world"), "de"));
    }

    @Test
    public void romanizeRequestsLinesWithBarIfLinesAreMerged() throws Exception {
        respond(new Response(200, "[[[null,null,null,\"kon'nichiwa sekai\"]]]"),
                new Response(200, "[[[null,null,null,\"kon'nichiwa | sekai\"]]]"));

        assertEquals(List.of("kon'nichiwa", "sekai"),
                TextTranslator.romanize(List.of("こんにちは", "世界"), "DEFAULT"));
        assertEquals("こんにちは | 世界", getSentText(1));
    }

    @Test
    public void romanizeKeepsMergedLinesIfLineHasBar() throws Exception {
        respond("[[[null,null,null,\"kon'nichiwa | sekai\"]]]");

        assertEquals(List.of("kon'nichiwa | sekai"),
                TextTranslator.romanize(List.of("こんにちは|", "世界"), "DEFAULT"));
        assertEquals(1, connections.size());
    }
}
