/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5757
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.requests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;
import java.util.List;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.patches.lyrics.model.CreditLink;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.parsers.TTMLParser;

/** Unit tests for the static helpers of {@link SpicyLyricsProvider}. */
public class SpicyLyricsProviderStaticTest {

    @BeforeClass
    public static void bootstrap() {
        LyricsTestEnv.bootstrap();
    }

    // -- TTML output --

    private static void assertTtmlRoundTrip(Lyrics lyrics, int expectedLines, boolean expectedSynced) {
        assertEquals("ttml", lyrics.formatType());
        assertNotNull(lyrics.rawFormat());
        assertTrue(lyrics.rawFormat().contains("<tt "));
        Lyrics reread = TTMLParser.ttmlToLyrics(lyrics.rawFormat(), lyrics.providerName(),
                lyrics.sourceUrl());
        assertNotNull(reread);
        assertEquals(expectedLines, reread.lines().size());
        assertEquals(expectedSynced, reread.synced());
        for (int i = 0; i < expectedLines; i++) {
            LyricsLine line = lyrics.lines().get(i);
            LyricsLine rereadLine = reread.lines().get(i);
            assertEquals(line.text(), rereadLine.text());
            assertEquals(line.isBG(), rereadLine.isBG());
            assertEquals(line.startTimeMs(), rereadLine.startTimeMs());
            assertEquals(line.endTimeMs(), rereadLine.endTimeMs());
        }
    }

    private static JSONObject vocal(String text, double start, double end) throws JSONException {
        return new JSONObject().put("StartTime", start).put("EndTime", end)
                .put("Syllables", new JSONArray().put(new JSONObject().put("Text", text)
                        .put("StartTime", start).put("EndTime", end)));
    }

    @Test
    public void backgroundSungAheadOfItsLeadStaysWithIt() throws JSONException {
        JSONObject body = new JSONObject().put("Type", "Syllable").put("Content", new JSONArray()
                .put(new JSONObject().put("Lead", vocal("first", 5, 7))
                        .put("Background", new JSONArray().put(vocal("ooh", 4, 5))))
                .put(new JSONObject().put("Lead", vocal("second", 10, 12))
                        .put("Background", new JSONArray().put(vocal("aah", 9, 10)))));
        Lyrics lyrics = SpicyLyricsProvider.buildOfficialLyrics(body);
        assertNotNull(lyrics);
        assertEquals(List.of("first", "ooh", "second", "aah"), LyricsLine.texts(lyrics.lines()));
        assertTtmlRoundTrip(lyrics, 4, true);
    }

    // -- Unsynced official lyrics --

    private static Lyrics lyrics(String text, boolean synced) {
        return new Lyrics(List.of(new LyricsLine(synced ? 1000 : LyricsLine.NO_TIME, text)),
                "SpicyLyrics", synced, null, null, null, null, null, null, null, null, null, null);
    }

    @Test
    public void unsyncedOfficialLyricsDoNotHideSyncedFallback() throws Exception {
        Lyrics unsynced = lyrics("official", false);
        Lyrics synced = lyrics("fallback", true);
        assertSame(synced, SpicyLyricsProvider.firstSynced(() -> unsynced, () -> synced));
        assertSame(unsynced, SpicyLyricsProvider.firstSynced(() -> unsynced, () -> null));
        assertSame(unsynced, SpicyLyricsProvider.firstSynced(() -> unsynced, () -> {
            throw new IOException("offline");
        }));
    }

    @Test
    public void officialSyllableUsesTtml() throws JSONException {
        JSONObject lead = new JSONObject()
                .put("StartTime", 1.0).put("EndTime", 2.0)
                .put("Syllables", new JSONArray()
                        .put(new JSONObject().put("Text", "Hello").put("StartTime", 1.0)
                                .put("EndTime", 2.0).put("IsPartOfWord", false)));
        JSONObject body = new JSONObject()
                .put("Type", "Syllable").put("source", "spicy_lyrics")
                .put("Content", new JSONArray().put(new JSONObject().put("Type", "Vocal")
                        .put("Lead", lead)));
        Lyrics lyrics = SpicyLyricsProvider.buildOfficialLyrics(body);
        assertNotNull(lyrics);
        assertTtmlRoundTrip(lyrics, 1, true);
        assertEquals(1, lyrics.lines().get(0).words().size());
    }

    @Test
    public void officialStaticUsesUnsyncedTtml() throws JSONException {
        JSONObject body = new JSONObject().put("Type", "Static")
                .put("Lines", new JSONArray()
                        .put(new JSONObject().put("Text", "Line one"))
                        .put(new JSONObject().put("Text", ""))
                        .put(new JSONObject().put("Text", "Line two")));
        Lyrics lyrics = SpicyLyricsProvider.buildOfficialLyrics(body);
        assertNotNull(lyrics);
        assertTtmlRoundTrip(lyrics, 2, false);
    }

    @Test
    public void fallbackLineLyricsUseTtml() throws JSONException {
        JSONObject root = new JSONObject().put("hasLyrics", true)
                .put("lineLyrics", new JSONArray()
                        .put(new JSONObject().put("text", "First").put("time", 1.0))
                        .put(new JSONObject().put("text", "Second").put("time", 2.0)));
        Lyrics lyrics = SpicyLyricsProvider.buildFallbackLyrics(root);
        assertNotNull(lyrics);
        assertTtmlRoundTrip(lyrics, 2, true);
    }

    // -- usableUrl --

    @Test
    public void usableUrlNullReturnsNull() {
        assertNull(SpicyLyricsProvider.usableUrl(null));
    }

    @Test
    public void usableUrlEmptyReturnsNull() {
        assertNull(SpicyLyricsProvider.usableUrl(""));
    }

    @Test
    public void usableUrlWhitespaceReturnsNull() {
        assertNull(SpicyLyricsProvider.usableUrl("   "));
    }

    @Test
    public void usableUrlProtocolRelativeAddsHttps() {
        assertEquals("https://example.com", SpicyLyricsProvider.usableUrl("//example.com"));
    }

    @Test
    public void usableUrlNoSchemeAddsHttps() {
        assertEquals("https://example.com", SpicyLyricsProvider.usableUrl("example.com"));
    }

    @Test
    public void usableUrlWithSchemeKeeps() {
        assertEquals("https://example.com", SpicyLyricsProvider.usableUrl("https://example.com"));
    }

    @Test
    public void usableUrlTrimsWhitespace() {
        assertEquals("https://example.com", SpicyLyricsProvider.usableUrl("  example.com  "));
    }

    @Test
    public void usableUrlHttpKeeps() {
        assertEquals("http://example.com", SpicyLyricsProvider.usableUrl("http://example.com"));
    }

    // -- key validation --

    @Test
    public void validateKeyAcceptsPublishableKey() {
        assertTrue(SpicyLyricsProvider.validateKey("sl_pk_1234567890abcdef"));
    }

    @Test
    public void validateKeyRejectsSecretKey() {
        assertFalse(SpicyLyricsProvider.validateKey("sl_sk_1234567890abcdef"));
    }

    @Test
    public void validateKeyRejectsShortKey() {
        assertFalse(SpicyLyricsProvider.validateKey("sl_pk_"));
    }

    // -- parseContent --

    @Test
    public void parseContentBuildsWordsFromSyllables() throws JSONException {
        JSONObject lead = new JSONObject()
                .put("StartTime", 1.0).put("EndTime", 2.0)
                .put("Syllables", new JSONArray()
                        .put(new JSONObject().put("Text", "Hel").put("StartTime", 1.0)
                                .put("EndTime", 1.5).put("IsPartOfWord", true))
                        .put(new JSONObject().put("Text", "lo").put("StartTime", 1.5)
                                .put("EndTime", 2.0).put("IsPartOfWord", false)));
        JSONArray content = new JSONArray().put(new JSONObject().put("Type", "Vocal").put("Lead", lead));

        List<LyricsLine> lines = SpicyLyricsProvider.parseContent(content);
        assertEquals(1, lines.size());
        LyricsLine line = lines.get(0);
        assertEquals("Hello", line.text());
        assertEquals(1000, line.startTimeMs());
        assertEquals(2000, line.endTimeMs());
        assertEquals(2, line.words().size());
        assertFalse(line.words().get(0).endsWithSpace());
    }

    @Test
    public void parseContentSeparatesWords() throws JSONException {
        JSONObject lead = new JSONObject()
                .put("StartTime", 1.0).put("EndTime", 2.0)
                .put("Syllables", new JSONArray()
                        .put(new JSONObject().put("Text", "Hello").put("StartTime", 1.0)
                                .put("EndTime", 1.5).put("IsPartOfWord", false))
                        .put(new JSONObject().put("Text", "world").put("StartTime", 1.5)
                                .put("EndTime", 2.0).put("IsPartOfWord", false)));
        JSONArray content = new JSONArray().put(new JSONObject().put("Type", "Vocal").put("Lead", lead));

        LyricsLine line = SpicyLyricsProvider.parseContent(content).get(0);
        assertEquals("Hello world", line.text());
        assertEquals(2, line.words().size());
        assertTrue(line.words().get(0).endsWithSpace());
        assertFalse(line.words().get(1).endsWithSpace());
    }

    @Test
    public void parseContentKeepsBackgroundSeparate() throws JSONException {
        JSONObject lead = new JSONObject().put("StartTime", 1.0).put("EndTime", 2.0)
                .put("Syllables", new JSONArray().put(new JSONObject().put("Text", "lead")
                        .put("StartTime", 1.0).put("EndTime", 2.0)));
        JSONObject background = new JSONObject().put("StartTime", 1.0).put("EndTime", 2.0)
                .put("Syllables", new JSONArray().put(new JSONObject().put("Text", "bg")
                        .put("StartTime", 1.0).put("EndTime", 2.0)));
        JSONArray content = new JSONArray().put(new JSONObject()
                .put("Type", "Vocal").put("Lead", lead)
                .put("Background", new JSONArray().put(background)));

        List<LyricsLine> lines = SpicyLyricsProvider.parseContent(content);
        assertEquals(2, lines.size());
        assertFalse(lines.get(0).isBG());
        assertTrue(lines.get(1).isBG());
    }

    @Test
    public void parseContentEmptyForNull() {
        assertTrue(SpicyLyricsProvider.parseContent(null).isEmpty());
    }

    @Test
    public void creditAppliesHiddenLinkInsteadOfRawUrl() {
        String credit = SpicyLyricsProvider.creditWithOptionalLink(
                "Uploaded by someone", "https://spicy.example/user/1");
        CreditLink.Decoded decoded = CreditLink.decode(credit);
        org.junit.Assert.assertNotNull(decoded);
        assertEquals("Uploaded by someone", decoded.text());
        assertEquals("https://spicy.example/user/1", decoded.url());
        assertFalse(decoded.text().contains("https://"));
    }

    @Test
    public void creditStaysPlainWithoutUrl() {
        String credit = SpicyLyricsProvider.creditWithOptionalLink("Made by someone", null);
        assertEquals("Made by someone", credit);
        assertNull(CreditLink.decode(credit));
    }
}
