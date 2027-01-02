/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;
import java.util.Locale;

import app.morphe.extension.shared.innertube.Offline.OfflineCaptionAudioTrack;
import app.morphe.extension.shared.innertube.Offline.OfflineCaptionTrack;
import app.morphe.extension.shared.innertube.Offline.OfflineCaptionTracklist;
import app.morphe.extension.shared.innertube.Offline.OfflineTranslationLanguage;
import app.morphe.extension.youtube.patches.captions.TranslatedCaptionPensPatch.CaptionRequestInterface;

public class CaptionSourceIdentityTest extends CaptionsEnabledTest {
    private static final String URL="https://www.youtube.com/api/timedtext?v=P6pcTK0wTYA&lang=en&kind=asr&sig=a%2Bb";
    private static final OfflineCaptionTrack ASR = OfflineCaptionTrack.newBuilder()
            .setLanguageCode("en").setKind("asr").setVssId("a.en").setBaseUrl(URL).build();
    private static final OfflineCaptionTrack UPLOAD = ASR.toBuilder().setVssId(".en").clearKind()
            .setBaseUrl(URL.replace("&kind=asr", "")).build();
    private static final OfflineCaptionAudioTrack FIRST_ONLY = OfflineCaptionAudioTrack.newBuilder()
            .addCaptionTrackIndices(0).build();
    private static final OfflineCaptionAudioTrack BOTH = FIRST_ONLY.toBuilder().addCaptionTrackIndices(1).build();

    private static AutoTranslateCaptionsPatch.CaptionTrackInterface track(String code, String url, String vss) {
        return new AutoTranslateCaptionsPatch.CaptionTrackInterface() {
            public String patch_getLanguageCode(){return code;}
            public String patch_getUrl(){return url;}
            public String patch_getVssId(){return vss;}
            public AutoTranslateCaptionsPatch.CaptionTrackInterface patch_copyTranslation(String code,String url,String vss,CharSequence label){throw new AssertionError("Capture never creates a second native track");}
        };
    }

    @Test public void downloadedAsrOnlyIdentifiesTheLocalDocument() {
        try {
            for (String code : List.of("en", "tr", "ar", "zh-Hant", "pt-PT")) {
                var local = track(code, "", code.equals("en") ? "a.en" : "ta.en." + code);
                CaptionRequestInterface request = () -> local;
                TranslatedCaptionPensPatch.setParsedRequest(request);
                assertTrue(TranslatedCaptionPensPatch.isParsedAutomatic());
                assertNull(AutoTranslateCaptionsPatch.sourceIdentity(local));
                TranslatedCaptionPensPatch.setResponseParsedRequest(request);
                assertFalse(TranslatedCaptionPensPatch.isParsedAutomatic());
            }
            for (var other : List.of(track("en", "", ".en"), track("tr", "", "t.en.tr"), track("fr", "", "a.en"),
                    track("", "", "a.en"), track("en", null, "a.en"), track("en", "invalid", "a.en"),
                    track("fr", "", "ta.en.tr"))) {
                TranslatedCaptionPensPatch.setParsedRequest((CaptionRequestInterface) () -> other);
                assertFalse(TranslatedCaptionPensPatch.isParsedAutomatic());
            }
        } finally {
            TranslatedCaptionPensPatch.setParsedRequest(null);
        }
    }

    private static OfflineCaptionTracklist download(OfflineCaptionTracklist input, List<String> order) {
        var tracks = input.toBuilder();
        AutoTranslateCaptionsPatch.addOfflineTranslation("P6pcTK0wTYA", tracks, order, Locale.US);
        var result = tracks.build();
        var sources = input.getCaptionTracksList();
        assertEquals(sources, result.getCaptionTracksList().subList(0, sources.size()));
        AutoTranslateCaptionsPatch.addOfflineTranslation("P6pcTK0wTYA", tracks, order, Locale.US);
        assertEquals("Repeated download", result, tracks.build());
        return result;
    }

    private static void assertSkipped(OfflineCaptionTracklist.Builder tracks) {
        var input = tracks.build();
        assertEquals(input, download(input, List.of("tr")));
    }

    @Test public void downloadLinksTranslationOnlyToAudioWithTheSource() {
        var original = OfflineCaptionTracklist.newBuilder().addCaptionTracks(ASR.toBuilder().setBaseUrl(URL + "#id"))
                .addAudioTracks(FIRST_ONLY).addAudioTracks(OfflineCaptionAudioTrack.getDefaultInstance()).build();
        for (String language : List.of("tr", "ar", "ja", "pt-PT", "zh-Hant", "zh-Hans")) {
            var tracks = download(original, List.of(language));
            assertEquals(2, tracks.getCaptionTracksCount());
            assertEquals(BOTH, tracks.getAudioTracks(0));
            assertEquals(original.getAudioTracks(1), tracks.getAudioTracks(1));
            var target = tracks.getCaptionTracks(1);
            assertEquals(URL + "&tlang=" + language + "#id", target.getBaseUrl());
            assertEquals("ta.en." + language, target.getVssId());
            assertEquals(language, target.getLanguageCode());
            assertFalse(target.getName().getRuns(0).getText().isEmpty());
            assertTrue(AutoTranslateCaptionsPatch.isAutomaticCaption(target.getVssId(), target.getBaseUrl()));
        }
        for (String order : List.of("off", "video", "tr,en-US", "default", "und")) {
            assertEquals(order, original, download(original, CaptionLanguage.parseOrder(order)));
        }
        var mismatched = UPLOAD.toBuilder().setBaseUrl(URL + "#id");
        assertSkipped(original.toBuilder().setCaptionTracks(0, mismatched));
        assertSkipped(original.toBuilder().addCaptionTracks(mismatched).setAudioTracks(0, BOTH));
        assertSkipped(original.toBuilder().clearAudioTracks());
        assertSkipped(original.toBuilder().setCaptionTracks(0, ASR.toBuilder().setBaseUrl(URL + "&tlang=ar")));
        String otherVideo = URL.replace("P6pcTK0wTYA", "ICptdNWO4S0");
        assertSkipped(original.toBuilder().setCaptionTracks(0, ASR.toBuilder().setBaseUrl(otherVideo)));
    }

    @Test public void downloadFollowsTheNativeTranslationSourceForEachAudio() {
        var upload = UPLOAD.toBuilder().setBaseUrl(URL.replace("&kind=asr", "&name=English")).build();
        var firstOnly = FIRST_ONLY.toBuilder().setHasDefaultTrack(true).setDefaultCaptionTrackIndex(1).build();
        var both = firstOnly.toBuilder().addCaptionTrackIndices(1);
        var tracks = OfflineCaptionTracklist.newBuilder().addCaptionTracks(ASR).addCaptionTracks(upload)
                .addAudioTracks(both).addAudioTracks(firstOnly).addAudioTracks(both).build();
        var general = tracks.toBuilder().addTranslationSourceIndices(0).build();
        var specific = general.toBuilder().addTranslationLanguages(OfflineTranslationLanguage.newBuilder()
                .setLanguageCode("tr").addSourceIndices(1).addExcludedAudioIndices(2)).build();
        assertSources(tracks, upload, List.of(0, 3), List.of(0, 1, 2));
        assertSources(general, ASR, List.of(0, 2), List.of(0, 1, 2));
        assertSources(specific, upload, List.of(0, 3), List.of(0, 1));
    }

    private static void assertSources(OfflineCaptionTracklist input, OfflineCaptionTrack source,
                                      List<Integer> secondAudio, List<Integer> thirdAudio) {
        var result = download(input, List.of("tr"));
        var translated = result.getCaptionTracks(2);
        assertEquals("t" + source.getVssId() + ".tr", translated.getVssId());
        assertEquals(source.getBaseUrl() + "&tlang=tr", translated.getBaseUrl());
        assertEquals(List.of(0, 1, 2), result.getAudioTracks(0).getCaptionTrackIndicesList());
        assertEquals(secondAudio, result.getAudioTracks(1).getCaptionTrackIndicesList());
        assertEquals(thirdAudio, result.getAudioTracks(2).getCaptionTrackIndicesList());
    }

    @Test public void uploadedDownloadsRespectDirectPreferencesAndDoNotTranslateForcedTracks() {
        var catalog = OfflineCaptionTracklist.newBuilder().addCaptionTracks(UPLOAD).addAudioTracks(FIRST_ONLY).build();
        assertEquals("t.en.tr", download(catalog, List.of("tr")).getCaptionTracks(1).getVssId());
        var turkish = UPLOAD.toBuilder().setVssId(".tr").setLanguageCode("tr")
                .setBaseUrl(UPLOAD.getBaseUrl().replace("lang=en", "lang=tr"));
        var forced = FIRST_ONLY.toBuilder().setHasForcedTrack(true).setForcedCaptionTrackIndex(0);
        assertSkipped(catalog.toBuilder().setAudioTracks(0, forced));
        assertSkipped(catalog.toBuilder().setAudioTracks(0, BOTH)); // Missing second track.
        assertSkipped(catalog.toBuilder().setAudioTracks(0, BOTH).addCaptionTracks(turkish).addTranslationSourceIndices(0));
    }

    @Test public void selectedSourceIdentitySurvivesNativeTranslationAndOpaqueSignatures() {
        String source=AutoTranslateCaptionsPatch.sourceIdentity(track("en",URL,"a.en.audio_1"));
        assertNotNull(source);
        assertEquals(source,AutoTranslateCaptionsPatch.sourceIdentity(track("de",URL+"&tlang=de","ta.en.audio_1.de")));
        assertEquals(source,AutoTranslateCaptionsPatch.sourceIdentity(track("en",URL.replace("a%2Bb","other"),"a.en.audio_1")));
        assertNotEquals(source,AutoTranslateCaptionsPatch.sourceIdentity(track("en",URL,"a.en.audio_2")));
    }
    @Test public void mismatchedOrUntrustedSourcesAreRejected() {
        assertNull(AutoTranslateCaptionsPatch.sourceIdentity(track("de",URL+"&tlang=fr","ta.en.fr")));
        assertNull(AutoTranslateCaptionsPatch.sourceIdentity(track("en",URL.replace("www.youtube.com","youtube.com.invalid"),"a.en")));
        assertNull(AutoTranslateCaptionsPatch.sourceIdentity(track("en",URL.replace("kind=asr","kind=manual"),"a.en")));
        assertNull(AutoTranslateCaptionsPatch.sourceIdentity(track("en",URL.replace("v=P6pcTK0wTYA","v=bad"),"a.en")));
    }
    @Test public void translationCheckDoesNotFailForUrlsThatAreNotCaptionUrls() {
        assertFalse(AutoTranslateCaptionsPatch.isTranslationTrack(track("en",URL,"a.en")));
        assertTrue(AutoTranslateCaptionsPatch.isTranslationTrack(track("de",URL+"&tlang=de","ta.en.de")));
        assertFalse(AutoTranslateCaptionsPatch.isTranslationTrack(track("en","https://example.com/","a.en")));
        assertFalse(AutoTranslateCaptionsPatch.isTranslationTrack(track("en",null,"a.en")));
    }

    @Test public void sourceIdentityDoesNotCollapseDistinctRegionsScriptsOrAsrVariants() {
        String english = URL.replace("lang=en", "lang=en-GB");
        assertNotNull(AutoTranslateCaptionsPatch.sourceIdentity(track("en-GB", english, "a.en-GB")));
        assertNull(AutoTranslateCaptionsPatch.sourceIdentity(track("en-US", english, "a.en-GB")));
        assertNull(AutoTranslateCaptionsPatch.sourceIdentity(track("en-GB", english, "a.en-US")));
        String cyrillic = URL.replace("lang=en", "lang=sr-Cyrl");
        assertNull(AutoTranslateCaptionsPatch.sourceIdentity(track("sr-Latn", cyrillic, "a.sr-Cyrl")));
        String regular = AutoTranslateCaptionsPatch.sourceIdentity(track("en", URL, "a.en"));
        String enhanced = AutoTranslateCaptionsPatch.sourceIdentity(track("en", URL + "&variant=gemini", "a.en"));
        assertNotNull(enhanced);
        assertNotEquals(regular, enhanced);
        assertNotEquals(regular, AutoTranslateCaptionsPatch.sourceIdentity(track("en", URL + "&name=null", "a.en")));
        assertEquals(enhanced, AutoTranslateCaptionsPatch.sourceIdentity(
                track("de", URL + "&variant=gemini&tlang=de", "ta.en.de")));
    }
}
