/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import org.json.JSONObject;
import org.junit.Test;

import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.patches.captions.CaptionTrackRequest.Captions;
import app.morphe.extension.youtube.patches.captions.CaptionTrackRequest.Track;

import static org.junit.Assert.*;

public class TranscriptExportSourceTest {
    private static final String VIDEO = "abcdefghijk";
    private static final String BASE = "https://www.youtube.com/api/timedtext?v=" + VIDEO + "&lang=";

    private static Track track(String code, String query, boolean automatic) {
        return new Track(BASE + code + query, code, automatic, true);
    }

    @Test
    public void actualScriptAndSourceAreConfirmedEvenIfTheCatalogLaterChanges() {
        var latin = track("sr-Latn", "", false);
        var cyrillic = track("sr-Cyrl", "&name=Second+edition&sig=A%2Fb%3D", false);
        var first = TranscriptExportSource.choices(VIDEO, new Captions(List.of(latin, cyrillic), 0), "sr-Cyrl");
        assertEquals(2, first.size());
        var chosen = first.get(0);
        assertEquals(cyrillic, chosen.track());
        assertEquals("Second edition", chosen.name());
        assertNull(chosen.target());

        var replacement = track("sr-Cyrl", "&name=Another+edition", false);
        var next = TranscriptExportSource.choices(VIDEO, new Captions(List.of(replacement), 0), "sr-Cyrl");
        assertEquals(replacement.url(), next.get(0).url());
        assertEquals(cyrillic.url(), chosen.url());
    }

    @Test
    public void invalidSignedUrlDoesNotEnterTheDiagnosticLog() {
        String marker = "synthetic-export-sig";
        assertNull(AutoTranslateCaptionsPatch.timedTextUri(BASE + "en&sig=" + marker + "%zz"));
        assertTrue(Logger.getLogBuffer().stream().anyMatch(line -> line.contains("Invalid timed text URL")));
        assertFalse(Logger.getLogBuffer().stream().anyMatch(line -> line.contains(marker)));
    }

    @Test
    public void directRowsMustMatchTheVideoLanguageKindAndTransport() {
        var valid = track("en", "&kind=asr&variant=gemini", true);
        var invalid = List.of(
                new Track(BASE + "en", "en", true), new Track(BASE + "en&kind=asr", "en", false),
                new Track(BASE + "sr-Latn", "sr-Cyrl", false), new Track(BASE + "en&v=OTHER", "en", false),
                new Track(BASE.replace(VIDEO, "OTHER") + "en", "en", false),
                new Track(BASE.replace("youtube.com", "example.org") + "en", "en", false),
                track("en", "#fragment", false), track("en", "&tlang=fr", false),
                track("en", "&l%61ng=en", false), track("en", "&kind=unknown", false));
        for (var t : invalid) assertTrue(TranscriptExportSource.choices(VIDEO, new Captions(List.of(t), 0), "en").isEmpty());
        assertEquals(valid, TranscriptExportSource.choices(VIDEO, new Captions(List.of(valid), 0), "en").get(0).track());
    }

    @Test
    public void advertisedTargetsComeFromThisCatalogAndItsTranslatableDefault() throws Exception {
        var response = new JSONObject("""
                {"captions":{"playerCaptionsTracklistRenderer":{
                  "captionTracks":[{"baseUrl":"https://www.youtube.com/api/timedtext?v=abcdefghijk&lang=en&sig=A%2Fb%3D",
                    "languageCode":"en","isTranslatable":true}],
                  "translationLanguages":[null,{},{"languageCode":5},{"languageCode":"sr-Latn"},
                    {"languageCode":"sr"},{"languageCode":"sr-Cyrl"},{"languageCode":"fr&malformed=value"}]
                }}}
                """);
        Captions catalog = CaptionTrackRequest.parseCaptions(response);
        assertEquals(4, catalog.translationLanguages().size());
        var choices = TranscriptExportSource.choices(VIDEO, catalog, "sr-Cyrl");
        assertEquals(2, choices.size());
        assertEquals("sr-Cyrl", choices.get(0).target());
        assertEquals(BASE + "en&sig=A%2Fb%3D&tlang=sr-Cyrl", choices.get(0).url());
        assertNull(choices.get(1).target());

        assertEquals(1, TranscriptExportSource.choices(VIDEO, catalog, "fr").size());
        var source = catalog.tracks().get(0);
        var restricted = new Captions(List.of(new Track(source.url(), "en", false, false)), 0, List.of("sr-Cyrl"));
        assertEquals(1, TranscriptExportSource.choices(VIDEO, restricted, "sr-Cyrl").size());
        var unproven = new Captions(List.of(source), 0, List.of("sr", "sr-Latn"));
        assertEquals(1, TranscriptExportSource.choices(VIDEO, unproven, "sr-Cyrl").size());
        var chinese = new Captions(List.of(source), 0, List.of("zh-CN", "zh-TW"));
        assertEquals("zh-TW", TranscriptExportSource.choices(VIDEO, chinese, "zh-Hant").get(0).target());
    }

    @Test
    public void originalAudioAndProvenanceOrderArePreservedWithoutHidingOtherSources() {
        var gb = track("en-GB", "", false);
        var enhanced = track("en-US", "&kind=asr&variant=gemini", true);
        var standard = track("en-US", "&kind=asr", true);
        var authored = track("en-US", "&name=Publisher", false);
        var catalog = new Captions(List.of(gb, enhanced, standard), 1);
        assertEquals(enhanced, TranscriptExportSource.choices(VIDEO, catalog, null).get(0).track());
        var ordered = TranscriptExportSource.choices(VIDEO, catalog, "en-US");
        assertEquals(3, ordered.size());
        assertEquals(standard, ordered.get(0).track());
        assertEquals(authored, TranscriptExportSource.choices(VIDEO,
                new Captions(List.of(enhanced, standard, authored), 0), "en-US").get(0).track());
    }

    @Test public void languageAliasesKeepTheSignedUrlAndAmbiguousAudioIsNotADefault() {
        for (var pair : List.of("he iw", "id in", "fil tl")) {
            var codes = pair.split(" ");
            var track = new Track(BASE + codes[1] + "&sig=A%2Fb", codes[0], false, true);
            var catalog = new Captions(List.of(track, track("en", "", false)), -1, List.of("fr"));
            var choices = TranscriptExportSource.choices(VIDEO, catalog, "fr");
            assertEquals(2, choices.size());
            assertEquals(track.url(), choices.get(0).url());
        }
    }
}
