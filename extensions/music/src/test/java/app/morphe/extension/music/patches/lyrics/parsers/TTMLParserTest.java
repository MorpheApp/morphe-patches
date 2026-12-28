/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4439
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.parsers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.util.List;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.settings.Settings;

public class TTMLParserTest {

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
    }

    @Test
    public void parseTimeMmSsMmmFormat() {
        assertEquals(1000L, TTMLParser.parseTime("00:01.000"));
        assertEquals(62030L, TTMLParser.parseTime("01:02.030"));
        assertEquals(0L, TTMLParser.parseTime("00:00.000"));
    }

    @Test
    public void parseTimeMmSsFormat() {
        assertEquals(1000L, TTMLParser.parseTime("00:01"));
        assertEquals(62000L, TTMLParser.parseTime("01:02"));
    }

    @Test
    public void parseTimeSecondsFormat() {
        assertEquals(1000L, TTMLParser.parseTime("1s"));
        assertEquals(60000L, TTMLParser.parseTime("60s"));
    }

    @Test
    public void parseTimeMillisFormat() {
        assertEquals(1000L, TTMLParser.parseTime("1000ms"));
        assertEquals(500L, TTMLParser.parseTime("500ms"));
    }

    @Test
    public void parseTimeMinutesFormat() {
        assertEquals(60000L, TTMLParser.parseTime("1m"));
    }

    @Test
    public void parseTimeHoursFormat() {
        assertEquals(3600000L, TTMLParser.parseTime("1h"));
    }

    @Test
    public void parseTimeInvalidReturnsZero() {
        assertEquals(0L, TTMLParser.parseTime(null));
        assertEquals(0L, TTMLParser.parseTime(""));
        assertEquals(0L, TTMLParser.parseTime("invalid"));
    }

    @Test
    public void isContinuousCjkWithHan() {
        assertTrue(TTMLParser.isContinuousCjk("你好世界"));
    }

    @Test
    public void isContinuousCjkWithKana() {
        assertTrue(TTMLParser.isContinuousCjk("こんにちは"));
    }

    @Test
    public void isContinuousCjkWithHangul() {
        // Hangul is NOT included in isContinuousCjk - only Han and Kana
        assertFalse(TTMLParser.isContinuousCjk("안녕하세요"));
    }

    @Test
    public void isContinuousCjkWithLatin() {
        assertFalse(TTMLParser.isContinuousCjk("Hello world"));
    }

    @Test
    public void isContinuousCjkWithMixed() {
        // Only the last code point matters: "Hello 你好" ends with Han, "你好 Hello" with Latin.
        assertTrue(TTMLParser.isContinuousCjk("Hello 你好"));
        assertFalse(TTMLParser.isContinuousCjk("你好 Hello"));
    }

    @Test
    public void isContinuousCjkNull() {
        assertFalse(TTMLParser.isContinuousCjk(null));
    }

    @Test
    public void isContinuousCjkEmpty() {
        assertFalse(TTMLParser.isContinuousCjk(""));
    }

    @Test
    public void isContinuousCjkPunctuationOnly() {
        assertFalse(TTMLParser.isContinuousCjk("!?."));
    }

    @Test
    public void isContinuousCjkSingleCjkChar() {
        assertTrue(TTMLParser.isContinuousCjk("字"));
    }

    @Test
    public void thaiLineWithoutSpacesIsNotReconstructed() {
        // A Thai line whose spans have no whitespace must keep its text as-is,
        // not be rebuilt with a space between every word.
        String ttml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<tt xmlns=\"http://www.w3.org/ns/ttml\">"
                + "<head></head><body><div><p begin=\"00:01.000\" end=\"00:02.000\">"
                + "<span begin=\"00:01.000\" end=\"00:01.200\">เดี่ยว</span>"
                + "<span begin=\"00:01.200\" end=\"00:01.400\">นี้</span>"
                + "<span begin=\"00:01.400\" end=\"00:01.600\">ไม่</span>"
                + "<span begin=\"00:01.600\" end=\"00:01.800\">ตอบ</span>"
                + "<span begin=\"00:01.800\" end=\"00:02.000\">นะ</span>"
                + "</p></div></body></tt>";
        Lyrics lyrics = TTMLParser.ttmlToLyrics(ttml, "TestProvider", null);
        assertNotNull(lyrics);
        assertEquals(1, lyrics.lines().size());
        assertEquals("เดี่ยวนี้ไม่ตอบนะ",
                lyrics.lines().get(0).text());
        for (var word : lyrics.lines().get(0).words()) {
            assertFalse("No Thai word should be marked endsWithSpace", word.endsWithSpace());
        }
    }

    @Test
    public void thaiLineWithSpaceKeepsOnlyThatSpace() {
        // A space in the source is the only one that should survive.
        String ttml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<tt xmlns=\"http://www.w3.org/ns/ttml\">"
                + "<head></head><body><div><p begin=\"00:01.000\" end=\"00:02.000\">"
                + "<span begin=\"00:01.000\" end=\"00:01.200\">ทัก</span>"
                + "<span begin=\"00:01.200\" end=\"00:01.400\">ไป</span>"
                + "<span begin=\"00:01.400\" end=\"00:01.600\">แล้ว</span> "
                + "<span begin=\"00:01.600\" end=\"00:01.800\">ไม่</span>"
                + "<span begin=\"00:01.800\" end=\"00:02.000\">ตอบ</span>"
                + "</p></div></body></tt>";
        Lyrics lyrics = TTMLParser.ttmlToLyrics(ttml, "TestProvider", null);
        assertNotNull(lyrics);
        assertEquals(1, lyrics.lines().size());
        assertEquals("ทักไปแล้ว ไม่ตอบ",
                lyrics.lines().get(0).text());
        var words = lyrics.lines().get(0).words();
        assertEquals(5, words.size());
        assertFalse(words.get(0).endsWithSpace());
        assertFalse(words.get(1).endsWithSpace());
        assertTrue(words.get(2).endsWithSpace());
        assertFalse(words.get(3).endsWithSpace());
        assertFalse(words.get(4).endsWithSpace());
    }

    @Test
    public void audioLyricOffsetTagIsBakedIntoTimestamps() {
        String ttml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<tt xmlns=\"http://www.w3.org/ns/ttml\""
                + " xmlns:itunes=\"http://music.apple.com/lyric-ttml-internal\">"
                + "<head><iTunesMetadata><audio lyricOffset=\"0.940\" role=\"base\"/></iTunesMetadata></head>"
                + "<body><div><p begin=\"00:01.000\" end=\"00:01.500\">Hello</p></div></body>"
                + "</tt>";
        Lyrics lyrics = TTMLParser.ttmlToLyrics(ttml, "TestProvider", null);
        assertNotNull(lyrics);
        assertEquals(1, lyrics.lines().size());
        assertEquals(1940L, lyrics.lines().get(0).startTimeMs());
        assertEquals(2440L, lyrics.lines().get(0).endTimeMs());
    }

    @Test
    public void noAudioTagLeavesTimestampsUnchanged() {
        String ttml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<tt xmlns=\"http://www.w3.org/ns/ttml\">"
                + "<head></head><body><div><p begin=\"00:01.000\" end=\"00:01.500\">Hello</p></div></body>"
                + "</tt>";
        Lyrics lyrics = TTMLParser.ttmlToLyrics(ttml, "TestProvider", null);
        assertNotNull(lyrics);
        assertEquals(1000L, lyrics.lines().get(0).startTimeMs());
        assertEquals(1500L, lyrics.lines().get(0).endTimeMs());
    }

    @Test
    public void negativeLyricOffsetShiftsTimestampsBackward() {
        String ttml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<tt xmlns=\"http://www.w3.org/ns/ttml\""
                + " xmlns:itunes=\"http://music.apple.com/lyric-ttml-internal\">"
                + "<head><iTunesMetadata><audio lyricOffset=\"-0.500\" role=\"base\"/></iTunesMetadata></head>"
                + "<body><div><p begin=\"00:01.000\" end=\"00:01.500\">Hello</p></div></body>"
                + "</tt>";
        Lyrics lyrics = TTMLParser.ttmlToLyrics(ttml, "TestProvider", null);
        assertNotNull(lyrics);
        assertEquals(500L, lyrics.lines().get(0).startTimeMs());
        assertEquals(1000L, lyrics.lines().get(0).endTimeMs());
    }

    private static String ttmlWithBody(String body) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<tt xmlns=\"http://www.w3.org/ns/ttml\""
                + " xmlns:itunes=\"http://music.apple.com/lyric-ttml-internal\">"
                + "<head></head><body>" + body + "</body></tt>";
    }

    @Test
    public void emptyDivSongPartFallsBackToHyphenatedAttribute() {
        String ttml = ttmlWithBody("<div itunes:songPart=\"\" itunes:song-part=\"Chorus\">"
                + "<p begin=\"00:01.000\" end=\"00:02.000\">Hello</p></div>");
        Lyrics lyrics = TTMLParser.ttmlToLyrics(ttml, "TestProvider", null);
        assertNotNull(lyrics);
        assertEquals(1, lyrics.lines().size());
        assertEquals("Chorus", lyrics.lines().get(0).songPart());
    }

    @Test
    public void nestedDivWithoutSongPartKeepsOuterLabel() {
        String ttml = ttmlWithBody("<div itunes:songPart=\"Verse\">"
                + "<p begin=\"00:01.000\" end=\"00:02.000\">One</p>"
                + "<div><p begin=\"00:02.000\" end=\"00:03.000\">Two</p></div>"
                + "<p begin=\"00:03.000\" end=\"00:04.000\">Three</p></div>");
        Lyrics lyrics = TTMLParser.ttmlToLyrics(ttml, "TestProvider", null);
        assertNotNull(lyrics);
        assertEquals(3, lyrics.lines().size());
        assertEquals("Verse", lyrics.lines().get(0).songPart());
        assertEquals("Verse", lyrics.lines().get(1).songPart());
        assertEquals("Verse", lyrics.lines().get(2).songPart());
    }

    @Test
    public void paragraphSongPartIsUsedWhenDivHasNone() {
        String ttml = ttmlWithBody("<div><p itunes:songPart=\"Bridge\""
                + " begin=\"00:01.000\" end=\"00:02.000\">Hello</p></div>");
        Lyrics lyrics = TTMLParser.ttmlToLyrics(ttml, "TestProvider", null);
        assertNotNull(lyrics);
        assertEquals(1, lyrics.lines().size());
        assertEquals("Bridge", lyrics.lines().get(0).songPart());
    }

    @Test
    public void paragraphSongPartOverridesDiv() {
        String ttml = ttmlWithBody("<div itunes:songPart=\"Verse\"><p itunes:songPart=\"Bridge\""
                + " begin=\"00:01.000\" end=\"00:02.000\">Hello</p></div>");
        Lyrics lyrics = TTMLParser.ttmlToLyrics(ttml, "TestProvider", null);
        assertNotNull(lyrics);
        assertEquals("Bridge", lyrics.lines().get(0).songPart());
    }

    @Test
    public void sequentialDivsResetSongPart() {
        String ttml = ttmlWithBody("<div itunes:songPart=\"Verse\">"
                + "<p begin=\"00:01.000\" end=\"00:02.000\">One</p></div>"
                + "<div itunes:songPart=\"Chorus\">"
                + "<p begin=\"00:02.000\" end=\"00:03.000\">Two</p></div>"
                + "<div><p begin=\"00:03.000\" end=\"00:04.000\">Three</p></div>");
        Lyrics lyrics = TTMLParser.ttmlToLyrics(ttml, "TestProvider", null);
        assertNotNull(lyrics);
        assertEquals(3, lyrics.lines().size());
        assertEquals("Verse", lyrics.lines().get(0).songPart());
        assertEquals("Chorus", lyrics.lines().get(1).songPart());
        assertNull(lyrics.lines().get(2).songPart());
    }

    @Test
    public void sidecarTransliterationPreservesSpacesBetweenSpans() {
        String ttml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<tt xmlns=\"http://www.w3.org/ns/ttml\""
                + " xmlns:itunes=\"http://music.apple.com/lyric-ttml-internal\">"
                + "<head><iTunesMetadata><transliterations>"
                + "<transliteration xml:lang=\"ja-Latn\">"
                + "<text for=\"L1\">"
                + "<span begin=\"00:01.000\" end=\"00:01.500\">By my side </span>"
                + "<span begin=\"00:01.500\" end=\"00:02.000\">kimi</span> "
                + "<span begin=\"00:02.000\" end=\"00:02.500\">to waraitai</span>"
                + "</text>"
                + "</transliteration></transliterations></iTunesMetadata></head>"
                + "<body><div><p itunes:key=\"L1\" begin=\"00:01.000\" end=\"00:02.500\">"
                + "<span begin=\"00:01.000\" end=\"00:01.500\">By my side </span>"
                + "<span begin=\"00:01.500\" end=\"00:02.000\">君と</span>"
                + "<span begin=\"00:02.000\" end=\"00:02.500\">笑いたい</span>"
                + "</p></div></body></tt>";
        Lyrics lyrics = TTMLParser.ttmlToLyrics(ttml, "TestProvider", null);
        assertNotNull(lyrics);
        assertNotNull(lyrics.romanization());
        assertEquals(1, lyrics.romanization().size());
        assertEquals("By my side kimi to waraitai", lyrics.romanization().get(0).text());
    }

    @Test
    public void emptySidecarTransliterationKeepsTheFollowingLines() {
        String ttml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<tt xmlns=\"http://www.w3.org/ns/ttml\""
                + " xmlns:itunes=\"http://music.apple.com/lyric-ttml-internal\">"
                + "<head><iTunesMetadata><transliterations>"
                + "<transliteration xml:lang=\"ja-Latn\">"
                + "<text for=\"L1\"></text>"
                + "<text for=\"L2\"><span begin=\"00:02.000\" end=\"00:03.000\">waraitai</span></text>"
                + "</transliteration></transliterations></iTunesMetadata></head>"
                + "<body><div>"
                + "<p itunes:key=\"L1\" begin=\"00:01.000\" end=\"00:02.000\">Hello</p>"
                + "<p itunes:key=\"L2\" begin=\"00:02.000\" end=\"00:03.000\">"
                + "<span begin=\"00:02.000\" end=\"00:03.000\">笑いたい</span></p>"
                + "</div></body></tt>";
        Lyrics lyrics = TTMLParser.ttmlToLyrics(ttml, "TestProvider", null);
        assertNotNull(lyrics);
        assertEquals(2, lyrics.lines().size());
        assertNotNull(lyrics.romanization());
        assertEquals("waraitai", lyrics.romanization().get(1).text());
    }

    @Test
    public void partialSidecarAlignmentLeavesWordsCleanForWholeLineMode() {
        String ttml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<tt xmlns=\"http://www.w3.org/ns/ttml\""
                + " xmlns:itunes=\"http://music.apple.com/lyric-ttml-internal\">"
                + "<head><iTunesMetadata><transliterations>"
                + "<transliteration xml:lang=\"ja-Latn\">"
                + "<text for=\"L1\">"
                + "<span begin=\"00:01.500\" end=\"00:02.000\">kimi ga fuchidotta ai no kaotsuki</span>"
                + "</text>"
                + "</transliteration></transliterations></iTunesMetadata></head>"
                + "<body><div><p itunes:key=\"L1\" begin=\"00:01.000\" end=\"00:03.000\">"
                + "<span begin=\"00:01.000\" end=\"00:01.500\">君が</span>"
                + "<span begin=\"00:01.500\" end=\"00:02.000\">縁取</span>"
                + "<span begin=\"00:02.000\" end=\"00:03.000\">った愛の顔つき</span>"
                + "</p></div></body></tt>";
        Lyrics lyrics = TTMLParser.ttmlToLyrics(ttml, "TestProvider", null);
        assertNotNull(lyrics);
        assertNotNull(lyrics.romanization());
        assertEquals("kimi ga fuchidotta ai no kaotsuki", lyrics.romanization().get(0).text());
        for (app.morphe.extension.music.patches.lyrics.model.Word w : lyrics.lines().get(0).words()) {
            assertNull(w.romaji());
        }
    }

    @Test
    public void sidecarTransliterationPreservesLeadingSpaceBeforeMixedTextNode() {
        String ttml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<tt xmlns=\"http://www.w3.org/ns/ttml\""
                + " xmlns:itunes=\"http://music.apple.com/lyric-ttml-internal\">"
                + "<head><iTunesMetadata><transliterations>"
                + "<transliteration xml:lang=\"ja-Latn\">"
                + "<text for=\"L1\">"
                + "<span begin=\"00:01.000\" end=\"00:01.500\">kimi</span>"
                + " no "
                + "<span begin=\"00:02.000\" end=\"00:02.500\">na</span>"
                + "</text>"
                + "</transliteration></transliterations></iTunesMetadata></head>"
                + "<body><div><p itunes:key=\"L1\" begin=\"00:01.000\" end=\"00:02.500\">"
                + "<span begin=\"00:01.000\" end=\"00:01.500\">君</span>"
                + "<span begin=\"00:01.500\" end=\"00:02.000\">の</span>"
                + "<span begin=\"00:02.000\" end=\"00:02.500\">名</span>"
                + "</p></div></body></tt>";
        Lyrics lyrics = TTMLParser.ttmlToLyrics(ttml, "TestProvider", null);
        assertNotNull(lyrics);
        assertNotNull(lyrics.romanization());
        assertEquals("kimi no na", lyrics.romanization().get(0).text());
    }

    @Test
    public void timedSidecarWithEqualSpanCountDoesNotForceWrongIndexPairing() {
        String ttml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<tt xmlns=\"http://www.w3.org/ns/ttml\""
                + " xmlns:itunes=\"http://music.apple.com/lyric-ttml-internal\">"
                + "<head><iTunesMetadata><transliterations>"
                + "<transliteration xml:lang=\"ja-Latn\">"
                + "<text for=\"L1\">"
                + "<span begin=\"00:01.000\" end=\"00:01.250\">kimi</span> "
                + "<span begin=\"00:01.250\" end=\"00:01.500\">wo</span> "
                + "<span begin=\"00:01.500\" end=\"00:02.000\">omotte</span> "
                + "<span begin=\"00:02.000\" end=\"00:02.500\">iru</span>"
                + "</text>"
                + "</transliteration></transliterations></iTunesMetadata></head>"
                + "<body><div><p itunes:key=\"L1\" begin=\"00:01.000\" end=\"00:02.500\">"
                + "<span begin=\"00:01.000\" end=\"00:01.500\">君を</span>"
                + "<span begin=\"00:01.500\" end=\"00:01.800\">想</span>"
                + "<span begin=\"00:01.800\" end=\"00:02.100\">って</span>"
                + "<span begin=\"00:02.100\" end=\"00:02.500\">いる</span>"
                + "</p></div></body></tt>";
        Lyrics lyrics = TTMLParser.ttmlToLyrics(ttml, "TestProvider", null);
        assertNotNull(lyrics);
        assertNotNull(lyrics.romanization());
        assertEquals("kimi wo omotte iru", lyrics.romanization().get(0).text());
        for (app.morphe.extension.music.patches.lyrics.model.Word w : lyrics.lines().get(0).words()) {
            assertNull(w.romaji());
        }
    }

    private static String ttmlWithHead(String headInner) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<tt xmlns=\"http://www.w3.org/ns/ttml\">"
                + "<head>" + headInner + "</head>"
                + "<body><div><p begin=\"00:01.000\" end=\"00:02.000\">Hello</p>"
                + "</div></body></tt>";
    }

    @Test
    public void parsesStandardHeadMetadataIntoCredits() {
        String ttml = ttmlWithHead(
                "<metadata>"
                        + "<title>Bohemian Rhapsody</title>"
                        + "<artist>Queen</artist>"
                        + "<album>A Night at the Opera</album>"
                        + "</metadata>");
        Lyrics lyrics = TTMLParser.ttmlToLyrics(ttml, "Unison", null);
        assertNotNull(lyrics);
        assertNotNull(lyrics.credits());
        assertTrue(lyrics.credits().contains("Title: Bohemian Rhapsody"));
        assertTrue(lyrics.credits().contains("Artist: Queen"));
        assertTrue(lyrics.credits().contains("Album: A Night at the Opera"));
    }

    @Test
    public void parsesAgentNameAttributeChildAndMissingNameFallbackSeparately() {
        String named = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<tt xmlns=\"http://www.w3.org/ns/ttml\""
                + " xmlns:ttm=\"http://www.w3.org/ns/ttml#metadata\">"
                + "<head>"
                + "<ttm:agent xml:id=\"v1\" type=\"person\" name=\"Alice\"/>"
                + "<ttm:agent xml:id=\"v2\" type=\"person\"><ttm:name>Bob</ttm:name></ttm:agent>"
                + "<ttm:agent xml:id=\"v3\" type=\"person\"/>"
                + "</head><body><div><p begin=\"00:01.000\" end=\"00:02.000\" ttm:agent=\"v1\">Hello</p>"
                + "</div></body></tt>";
        Lyrics lyrics = TTMLParser.ttmlToLyrics(named, "Unison", null);
        assertNotNull(lyrics);
        assertNotNull(lyrics.agentNames());
        assertEquals("Alice", lyrics.agentNames().get("v1"));
        assertEquals("Bob", lyrics.agentNames().get("v2"));
        assertFalse(lyrics.agentNames().containsKey("v3"));
    }

    @Test
    public void parsesInlineAgentWithoutXmlIdAsCredit() {
        // An inline agent has no xml:id to key a line tag by, but must still surface.
        String ttml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<tt xmlns=\"http://www.w3.org/ns/ttml\""
                + " xmlns:ttm=\"http://www.w3.org/ns/ttml#metadata\">"
                + "<head><ttm:agent type=\"person\">Queen</ttm:agent></head>"
                + "<body><div><p begin=\"00:01.000\" end=\"00:02.000\">Hello</p>"
                + "</div></body></tt>";
        Lyrics lyrics = TTMLParser.ttmlToLyrics(ttml, "Unison", null);
        assertNotNull(lyrics);
        assertNotNull(lyrics.credits());
        assertTrue(lyrics.credits().contains("Queen"));
    }

    @Test
    public void parsesMorpheMetadataInCanonicalNamespace() {
        String ttml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<tt xmlns=\"http://www.w3.org/ns/ttml\""
                + " xmlns:morphe=\"https://morphe.software/ttml\">"
                + "<head><morphe:source>LRCLIB</morphe:source>"
                + "<morphe:credits>Submitted by Alice</morphe:credits></head>"
                + "<body><div><p begin=\"00:01.000\" end=\"00:02.000\">Hello</p>"
                + "</div></body></tt>";
        Lyrics lyrics = TTMLParser.ttmlToLyrics(ttml, "", null);
        assertNotNull(lyrics);
        assertEquals("LRCLIB", lyrics.providerName());
        assertNotNull(lyrics.credits());
        assertTrue(lyrics.credits().contains("Submitted by Alice"));
    }

    @Test
    public void parsesMorpheMetadataInLegacyNamespace() {
        String ttml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<tt xmlns=\"http://www.w3.org/ns/ttml\""
                + " xmlns:morphe=\"http://morphe.app/lyrics\">"
                + "<head><morphe:source>LRCLIB</morphe:source>"
                + "<morphe:credits>Submitted by Alice</morphe:credits></head>"
                + "<body><div><p begin=\"00:01.000\" end=\"00:02.000\">Hello</p>"
                + "</div></body></tt>";
        Lyrics lyrics = TTMLParser.ttmlToLyrics(ttml, "", null);
        assertNotNull(lyrics);
        assertEquals("LRCLIB", lyrics.providerName());
        assertNotNull(lyrics.credits());
        assertTrue(lyrics.credits().contains("Submitted by Alice"));
    }

    @Test
    public void standardAndMetaCreditsForSameFieldAreNotDuplicated() {
        String ttml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<tt xmlns=\"http://www.w3.org/ns/ttml\""
                + " xmlns:amll=\"http://www.example.com/ns/amll\">"
                + "<head>"
                + "<metadata><title>Test Song</title><artist>Solo Artist</artist>"
                + "<album>Test Album (Deluxe)</album></metadata>"
                + "<amll:meta key=\"title\" value=\"Test Song\"/>"
                + "<amll:meta key=\"artists\" value=\"Solo Artist, Guest Artist\"/>"
                + "<amll:meta key=\"album\" value=\"Test Album (Deluxe)\"/>"
                + "<morphe:credits xmlns:morphe=\"https://morphe.software/ttml\">"
                + "Submitted by tester</morphe:credits>"
                + "</head>"
                + "<body><div><p begin=\"00:01.000\" end=\"00:02.000\">Hello</p>"
                + "</div></body></tt>";
        Lyrics lyrics = TTMLParser.ttmlToLyrics(ttml, "Unison", null);
        assertNotNull(lyrics);
        assertNotNull(lyrics.credits());
        List<String> credits = lyrics.credits();
        // Each field appears exactly once, ignoring label case and singular/plural.
        int titles = 0, albums = 0, artists = 0;
        for (String credit : credits) {
            String lower = credit.toLowerCase();
            if (lower.startsWith("title:")) titles++;
            if (lower.startsWith("album:")) albums++;
            if (lower.startsWith("artist")) artists++;
        }
        assertEquals(1, titles);
        assertEquals(1, albums);
        assertEquals(1, artists);
        // The richer artists value survives; the unrelated lines remain.
        assertTrue(credits.contains("artists: Solo Artist, Guest Artist"));
        assertTrue(credits.contains("Submitted by tester"));
    }

    @Test
    public void bgRubyInsideTimedWordDoesNotLeakIntoMainLine() {
        String ttml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<tt xmlns=\"http://www.w3.org/ns/ttml\""
                + " xmlns:ttm=\"http://www.w3.org/ns/ttml#metadata\""
                + " xmlns:tts=\"http://www.w3.org/ns/ttml#styling\""
                + " xmlns:itunes=\"http://music.apple.com/lyric-ttml-internal\""
                + " itunes:timing=\"Word\" xml:lang=\"ja\">"
                + "<body><div><p itunes:key=\"L1\" begin=\"00:01.000\" end=\"00:04.500\">"
                + "<span begin=\"00:01.000\" end=\"00:02.000\">夜空を</span>"
                + "<span ttm:role=\"x-bg\">"
                + "(<span begin=\"00:02.300\" end=\"00:03.000\">"
                + "<span tts:ruby=\"container\"><span tts:ruby=\"base\">明日</span>"
                + "<span tts:ruby=\"textContainer\"><span tts:ruby=\"text\">あした</span></span></span>の</span>"
                + "<span begin=\"00:03.000\" end=\"00:03.800\">"
                + "<span tts:ruby=\"container\"><span tts:ruby=\"base\">夢</span>"
                + "<span tts:ruby=\"textContainer\"><span tts:ruby=\"text\">ゆめ</span></span></span>を</span>"
                + "<span begin=\"00:03.800\" end=\"00:04.500\">見て</span>)"
                + "</span></p></div></body></tt>";
        Lyrics lyrics = TTMLParser.ttmlToLyrics(ttml, "TestProvider", null);
        assertNotNull(lyrics);
        assertEquals(2, lyrics.lines().size());
        assertEquals("夜空を", lyrics.lines().get(0).text());
        assertTrue(lyrics.lines().get(1).isBG());
        assertEquals("明日の夢を見て", lyrics.lines().get(1).text());
    }

    @Test
    public void lineBreakInRubyOfBackgroundWordStaysInRuby() {
        String ttml = "<tt xmlns=\"http://www.w3.org/ns/ttml\""
                + " xmlns:ttm=\"http://www.w3.org/ns/ttml#metadata\""
                + " xmlns:tts=\"http://www.w3.org/ns/ttml#styling\">"
                + "<body><div><p begin=\"00:01.000\" end=\"00:04.000\">"
                + "<span begin=\"00:01.000\" end=\"00:02.000\">そら</span>"
                + "<span ttm:role=\"x-bg\"><span begin=\"00:02.000\" end=\"00:03.000\">"
                + "<span tts:ruby=\"container\"><span tts:ruby=\"base\">夢</span>"
                + "<span tts:ruby=\"textContainer\"><span tts:ruby=\"text\">ゆ<br/>め</span></span></span>"
                + "を</span></span></p></div></body></tt>";
        Lyrics lyrics = TTMLParser.ttmlToLyrics(ttml, "TestProvider", null);
        assertNotNull(lyrics);
        assertEquals("夢を", lyrics.lines().get(1).text());
        assertEquals("ゆ め", lyrics.lines().get(1).words().get(0).ruby());
    }

    @Test
    public void backgroundBracketsNeedTheSplitSwitch() {
        String ttml = "<tt xmlns=\"http://www.w3.org/ns/ttml\""
                + " xmlns:ttm=\"http://www.w3.org/ns/ttml#metadata\""
                + " xmlns:tts=\"http://www.w3.org/ns/ttml#styling\""
                + " xmlns:itunes=\"http://music.apple.com/lyric-ttml-internal\""
                + " itunes:timing=\"Word\" xml:lang=\"ja\">"
                + "<body><div><p begin=\"00:01.000\" end=\"00:04.000\">"
                + "<span begin=\"00:01.000\" end=\"00:02.000\">そら</span>"
                + "<span ttm:role=\"x-bg\" begin=\"00:02.000\" end=\"00:03.000\">(oh yeah)</span>"
                + "</p></div></body></tt>";
        boolean prevSplit = Settings.LYRICS_SPLIT_BACKGROUND.get();
        boolean prevPreserve = Settings.LYRICS_PRESERVE_BACKGROUND_BRACKETS.get();
        try {
            Settings.LYRICS_PRESERVE_BACKGROUND_BRACKETS.save(true);
            Settings.LYRICS_SPLIT_BACKGROUND.save(false);
            Lyrics stripped = TTMLParser.ttmlToLyrics(ttml, "TestProvider", null);
            assertNotNull(stripped);
            assertEquals("oh yeah", stripped.lines().get(1).text());
            Settings.LYRICS_SPLIT_BACKGROUND.save(true);
            Lyrics kept = TTMLParser.ttmlToLyrics(ttml, "TestProvider", null);
            assertNotNull(kept);
            assertEquals("(oh yeah)", kept.lines().get(1).text());
        } finally {
            Settings.LYRICS_SPLIT_BACKGROUND.save(prevSplit);
            Settings.LYRICS_PRESERVE_BACKGROUND_BRACKETS.save(prevPreserve);
        }
    }

    @Test
    public void rubyPiecesShareTheTimedWordSpanInOrder() {
        String ttml = "<tt xmlns=\"http://www.w3.org/ns/ttml\""
                + " xmlns:ttm=\"http://www.w3.org/ns/ttml#metadata\""
                + " xmlns:tts=\"http://www.w3.org/ns/ttml#styling\">"
                + "<body><div><p begin=\"00:01.000\" end=\"00:04.000\">"
                + "<span begin=\"00:01.000\" end=\"00:02.000\">そら</span>"
                + "<span ttm:role=\"x-bg\"><span begin=\"00:02.300\" end=\"00:03.000\">"
                + "<span tts:ruby=\"container\"><span tts:ruby=\"base\">明日</span>"
                + "<span tts:ruby=\"textContainer\"><span tts:ruby=\"text\">あした</span></span></span>"
                + "の</span></span></p></div></body></tt>";
        Lyrics lyrics = TTMLParser.ttmlToLyrics(ttml, "TestProvider", null);
        assertNotNull(lyrics);
        assertEquals("明日の", lyrics.lines().get(1).text());
        var words = lyrics.lines().get(1).words();
        assertEquals(2, words.size());
        assertEquals("明日", words.get(0).text());
        assertEquals(2300, words.get(0).startMs());
        assertTrue(words.get(0).endMs() > words.get(0).startMs());
        assertTrue(words.get(0).endMs() < 3000);
        assertEquals("の", words.get(1).text());
        assertEquals(words.get(0).endMs(), words.get(1).startMs());
        assertEquals(3000, words.get(1).endMs());
    }

    @Test
    public void plainNestedSpanInsideTimedBackgroundWordStaysInBackground() {
        String ttml = "<tt xmlns=\"http://www.w3.org/ns/ttml\""
                + " xmlns:ttm=\"http://www.w3.org/ns/ttml#metadata\""
                + " xmlns:tts=\"http://www.w3.org/ns/ttml#styling\">"
                + "<body><div><p begin=\"00:01.000\" end=\"00:04.000\">"
                + "<span begin=\"00:01.000\" end=\"00:02.000\">そら</span>"
                + "<span ttm:role=\"x-bg\"><span begin=\"00:02.000\" end=\"00:03.000\">"
                + "a<span>b</span>c</span><span begin=\"00:03.000\" end=\"00:04.000\">d</span>"
                + "</span></p></div></body></tt>";
        Lyrics lyrics = TTMLParser.ttmlToLyrics(ttml, "TestProvider", null);
        assertNotNull(lyrics);
        assertEquals(2, lyrics.lines().size());
        assertEquals("そら", lyrics.lines().get(0).text());
        assertTrue(lyrics.lines().get(1).isBG());
        assertEquals("abcd", lyrics.lines().get(1).text());
        assertEquals(2, lyrics.lines().get(1).words().size());
        assertEquals("abc", lyrics.lines().get(1).words().get(0).text());
        assertEquals(2000, lyrics.lines().get(1).words().get(0).startMs());
        assertEquals(3000, lyrics.lines().get(1).words().get(0).endMs());
    }

    @Test
    public void spansInsideATranslationKeepTheirText() {
        String ttml = "<tt xmlns=\"http://www.w3.org/ns/ttml\""
                + " xmlns:ttm=\"http://www.w3.org/ns/ttml#metadata\""
                + " xmlns:itunes=\"http://music.apple.com/lyric-ttml-internal\""
                + " itunes:timing=\"Word\" xml:lang=\"ja\">"
                + "<head><metadata><iTunesMetadata xmlns=\"http://music.apple.com/lyric-ttml-internal\">"
                + "<translations><translation type=\"subtitle\" xml:lang=\"en\">"
                + "<text for=\"L1\"><span ttm:role=\"x-bg\">"
                + "<span begin=\"00:03.000\" end=\"00:03.500\">oh</span> "
                + "<span begin=\"00:03.500\" end=\"00:04.000\">yes</span></span>"
                + "<span begin=\"00:01.000\" end=\"00:02.000\">s<span>k</span>y</span></text>"
                + "<text for=\"L2\"><span>sea</span></text>"
                + "<text for=\"L3\">land</text>"
                + "</translation></translations></iTunesMetadata></metadata></head><body><div>"
                + "<p begin=\"00:01.000\" end=\"00:04.000\" itunes:key=\"L1\">"
                + "<span begin=\"00:01.000\" end=\"00:02.000\">そら</span>"
                + "<span ttm:role=\"x-bg\"><span begin=\"00:03.000\" end=\"00:04.000\">ああ</span></span></p>"
                + "<p begin=\"00:05.000\" end=\"00:06.000\" itunes:key=\"L2\">うみ</p>"
                + "<p begin=\"00:07.000\" end=\"00:08.000\" itunes:key=\"L3\">りく</p>"
                + "</div></body></tt>";
        Lyrics lyrics = TTMLParser.ttmlToLyrics(ttml, "TestProvider", null);
        assertNotNull(lyrics);
        assertNotNull(lyrics.translations());
        var main = lyrics.translations().get("en");
        assertEquals("sky", main.get(0).text());
        assertEquals("sea", main.get(2).text());
        assertEquals("land", main.get(3).text());
        var background = lyrics.translations().get("bg:en").get(1);
        assertEquals("oh yes", background.text());
        assertEquals(2, background.words().size());
    }
}
