/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3891
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Preferred caption track selection and translation fallback. */
public class PreferredCaptionRoutingTest {
    @SuppressWarnings("ClassCanBeRecord")
    private static final class Track implements PreferredCaptionLanguagePatch.CaptionTrackInterface {
        final String language;
        final String vss;
        Track(String language, String vss) {
            this.language = language;
            this.vss = vss;
        }
        @Override public String patch_getLanguageCode() { return language; }
        @Override public String patch_getVssId() { return vss; }
    }

    /** No direct tracks, so a missing translation cannot be created from a source track. */
    private static PreferredCaptionLanguagePatch.CaptionTrackInterface find(
            List<PreferredCaptionLanguagePatch.CaptionTrackInterface> translated, String target) {
        return PreferredCaptionLanguagePatch.findAutoTranslatedTrack(
                List.of(), translated, null, target, Locale.ENGLISH);
    }

    @Test public void manualOnSkipsPseudoTracksWhenNativeSelectionWasOff() {
        Track off = new Track(PreferredCaptionLanguagePatch.DISABLE_OPTION, "-");
        Track translate = new Track(PreferredCaptionLanguagePatch.AUTO_TRANSLATE_OPTION, "");
        Track english = new Track("en", ".en");
        assertSame(english, PreferredCaptionLanguagePatch.firstDisplayableTrack(List.of(off, translate, english)));
        assertNull(PreferredCaptionLanguagePatch.firstDisplayableTrack(List.of(off, translate)));
        assertNull(PreferredCaptionLanguagePatch.firstDisplayableTrack(null));
    }

    @Test public void selectsAnExistingTranslation() {
        Track english = new Track("en", "ta.ar.en");
        Track turkish = new Track("tr", "ta.ar.tr");
        assertSame(turkish, find(List.of(english, turkish), "tr"));
    }

    @Test public void exactRegionalTranslationWinsOverGeneric() {
        Track generic = new Track("pt", "ta.en.pt");
        Track regional = new Track("pt-PT", "ta.en.pt-PT");
        assertSame(regional, find(List.of(generic, regional), "pt-PT"));
        assertSame(generic, find(List.of(generic), "pt-PT"));
        assertNull(find(List.of(new Track("pt-BR", "ta.en.pt-BR")), "pt-PT"));
    }

    @Test public void genericPreferencePicksRegionalUploadOverAutomaticCaptions() {
        Track automatic = new Track("en", "a.en");
        Track uploaded = new Track("en-US", ".en-US");
        Track exact = new Track("en", ".en");
        assertSame(uploaded, PreferredCaptionLanguagePatch.findBestLanguageTrack(
                List.of(automatic, uploaded), "en", true));
        assertSame(uploaded, PreferredCaptionLanguagePatch.findBestLanguageTrack(
                List.of(uploaded, automatic), "en", true));
        assertSame(exact, PreferredCaptionLanguagePatch.findBestLanguageTrack(
                List.of(uploaded, automatic, exact), "en", true));
    }

    @Test public void regionalUploadsRespectLanguageVariantsAndExplicitPreferences() {
        Map.of("pt", "pt-PT", "zh", "zh-TW", "sr", "sr-Latn", "en-GB", "en-US").forEach((target, tag) -> {
            Track automatic = new Track(target, "a." + target);
            Track uploaded = new Track(tag, "." + tag);
            assertSame(target, automatic, PreferredCaptionLanguagePatch.findBestLanguageTrack(
                    List.of(uploaded, automatic), target, true));
        });
        Track latin = new Track("sr-Latn", ".sr-Latn");
        Track regional = new Track("sr-RS", ".sr-RS");
        assertSame(latin, PreferredCaptionLanguagePatch.findBestLanguageTrack(
                List.of(latin, regional), "sr", true));
    }

    @Test public void exactDirectTrackWinsOverGenericAuthoredAndAuthoredWinsAnExactTie() {
        Track generic = new Track("en", ".en");
        Track exactAsr = new Track("en-GB", "a.en-GB");
        Track exactAuthored = new Track("en-GB", ".en-GB");
        assertSame(exactAsr, PreferredCaptionLanguagePatch.findBestLanguageTrack(
                List.of(generic, exactAsr), "en-GB", true));
        assertSame(exactAuthored, PreferredCaptionLanguagePatch.findBestLanguageTrack(
                List.of(generic, exactAsr, exactAuthored), "en-GB", true));
    }

    @Test public void genericVariantWinsOverSiblingAndConflictingScriptsDoNotMatch() {
        Track frenchCanadian = new Track("fr-CA", "ta.en.fr-CA");
        Track french = new Track("fr", "ta.en.fr");
        assertSame(french, find(List.of(frenchCanadian, french), "fr-FR"));
        assertNull(find(List.of(new Track("sr-Latn", "ta.en.sr-Latn")), "sr-Cyrl"));
    }

    @Test public void secondaryAppLanguageUsesTheConfiguredLocaleAndSupportedTranslationTarget() {
        assertEquals("pt-pt", CaptionLanguage.secondaryTranslationTarget("default", Locale.forLanguageTag("pt-PT")));
        assertEquals("zh-hant", CaptionLanguage.secondaryTranslationTarget("default", Locale.TAIWAN));
        assertEquals("fr", CaptionLanguage.secondaryTranslationTarget("default", Locale.CANADA_FRENCH));
        assertEquals("tr", CaptionLanguage.secondaryTranslationTarget("tr", Locale.JAPAN));
        assertNull(CaptionLanguage.secondaryTranslationTarget("default", Locale.ROOT));
    }

    @Test public void priorityListUsesDirectTracksInOrderAndKeepsVariantIdentity() {
        List<String> targets = CaptionLanguage.orderedTargets(Locale.CANADA_FRENCH, List.of("tr", "default", "fr"));
        assertEquals(List.of("tr", "fr-ca", "fr"), targets);
        Track generic = new Track("fr", ".fr");
        Track canadian = new Track("fr-CA", "a.fr-CA");
        Track turkish = new Track("tr", ".tr");
        assertSame(turkish, PreferredCaptionLanguagePatch.findOrderedTrack(targets,
                code -> PreferredCaptionLanguagePatch.findBestLanguageTrack(
                        List.of(generic, canadian, turkish), code, true), code -> null));
        assertSame(canadian, PreferredCaptionLanguagePatch.findOrderedTrack(targets,
                code -> PreferredCaptionLanguagePatch.findBestLanguageTrack(
                        List.of(generic, canadian), code, true), code -> null));
        assertEquals(List.of("he"), CaptionLanguage.orderedTargets(Locale.ENGLISH, List.of("iw", "he", "off")));
        assertEquals(List.of(), CaptionLanguage.orderedTargets(Locale.ENGLISH,
                CaptionLanguage.legacyChoices(true, "off", "fr", "tr")));
    }

    @Test public void prioritizesExistingTracksOverTranslation() {
        Track fallback = new Track("fr", ".fr");
        Track first = new Track("it", "t.en.it");
        Track authored = new Track("it", ".it");
        Track asr = new Track("it", "a.it");
        assertSame(fallback, PreferredCaptionLanguagePatch.findOrderedTrack(List.of("it", "fr"),
                target -> target.equals("fr") ? fallback : null,
                target -> target.equals("it") ? first : null));
        assertSame(first, PreferredCaptionLanguagePatch.findOrderedTrack(List.of("it", "fr"),
                target -> null,
                target -> target.equals("it") ? first : null));
        assertSame(authored, PreferredCaptionLanguagePatch.findOrderedTrack(List.of("it", "fr"),
                target -> PreferredCaptionLanguagePatch.findBestLanguageTrack(List.of(asr, authored, fallback), target, true),
                target -> { throw new AssertionError("Direct track must take priority"); }));
        assertSame(fallback, PreferredCaptionLanguagePatch.findOrderedTrack(List.of("video", "fr"),
                target -> target.equals("fr") ? fallback : null,
                target -> null));
    }

    @Test public void dualPrioritizesExistingTracksOverTranslation() {
        for (boolean asr : List.of(false, true)) {
            String url = "https://www.youtube.com/api/timedtext?v=8mAITcNt710&lang=en"
                    + (asr ? "&kind=asr" : "");
            Source direct = new Source("en", url, asr ? "a.en" : ".en");
            Source translated = new Source("it", url + "&tlang=it", "t" + direct.vss + ".it");
            var manager = new PreferredCaptionLanguagePatch.SubtitleManagerInterface() {
                public List<PreferredCaptionLanguagePatch.CaptionTrackInterface> patch_getDirectCaptionTracks() {
                    return List.of(direct);
                }
                public List<PreferredCaptionLanguagePatch.CaptionTrackInterface> patch_getAllCaptionTracks() {
                    return List.of(direct, translated);
                }
                public List<PreferredCaptionLanguagePatch.CaptionTrackInterface> patch_getAutoTranslateCaptionTracks() {
                    return List.of(translated);
                }
                public PreferredCaptionLanguagePatch.CaptionTrackInterface patch_getCaptionTranslationSource() {
                    return direct;
                }
                public PreferredCaptionLanguagePatch.CaptionTrackInterface patch_getCurrentAudioCaptionSource() {
                    return direct;
                }
            };
            var outputs = new java.util.ArrayList<String>();
            assertSame(direct, PreferredCaptionLanguagePatch.preferredDualTrack(manager, translated,
                    List.of("it", "en"), Locale.ENGLISH, (source, output) -> {
                        assertSame(direct, source);
                        outputs.add(output);
                        return true;
                    }));
            assertEquals(List.of("en"), outputs);
            // Provider availability must not change direct track priority.
            assertSame(direct, PreferredCaptionLanguagePatch.preferredDualTrack(manager, translated,
                    List.of("it", "en"), Locale.ENGLISH, (source, output) -> false));
            // Without a preferred direct track, translation remains available.
            outputs.clear();
            assertSame(direct, PreferredCaptionLanguagePatch.preferredDualTrack(manager, translated,
                    List.of("it"), Locale.ENGLISH, (source, output) -> {
                        assertSame(direct, source);
                        outputs.add(output);
                        return true;
                    }));
            assertEquals(List.of("it"), outputs);
            assertSame(translated, PreferredCaptionLanguagePatch.preferredDualTrack(manager, translated,
                    List.of("it"), Locale.ENGLISH, (source, output) -> false));
        }
    }

    @Test public void missingTargetDoesNotSelectAnotherLanguage() {
        Track french = new Track("fr", "ta.en.fr");
        assertNull(find(List.of(french), "tr"));
        assertNull(find(List.of(), "tr"));
        assertNull(find(null, "tr"));
    }

    @Test public void simplifiedAndTraditionalChineseNeverCrossMatch() {
        Track traditional = new Track("zh-Hant", "ta.en.zh-Hant");
        Track simplified = new Track("zh-Hans", "ta.en.zh-Hans");
        assertSame(simplified, find(List.of(traditional, simplified), "zh-Hans"));
        assertSame(traditional, find(List.of(simplified, traditional), "zh-Hant"));
        assertNull(find(List.of(simplified), "zh-Hant"));
    }

    @Test public void matchesLegacyLanguageCode() {
        Track hebrew = new Track("iw", "ta.en.iw");
        assertSame(hebrew, find(List.of(hebrew), "he"));
    }
    @Test public void chineseRegionRulesDoNotRejectOtherLanguages() {
        Track english = new Track("en-TW", "ta.ar.en-TW");
        Track german = new Track("de-CN", "ta.ar.de-CN");
        assertSame(english, find(List.of(english), "en-CN"));
        assertSame(german, find(List.of(german), "de-HK"));
    }

    @Test public void explicitChineseScriptTakesPriorityOverRegion() {
        Track simplified = new Track("zh-Hans-TW", "ta.en.zh-Hans-TW");
        Track traditional = new Track("zh-Hant-CN", "ta.en.zh-Hant-CN");
        assertSame(simplified, find(List.of(simplified), "zh-CN"));
        assertSame(traditional, find(List.of(traditional), "zh-TW"));
        assertNull(find(List.of(simplified), "zh-Hant"));
        assertNull(find(List.of(traditional), "zh-Hans"));
    }

    @Test public void legacyAliasesPreserveExactRegionalSelection() {
        Track generic = new Track("fil", "ta.en.fil");
        Track regional = new Track("tl-PH", "ta.en.tl-PH");
        Track norwegian = new Track("nb", "ta.en.nb");
        assertSame(regional, find(List.of(generic, regional), "fil-PH"));
        assertSame(norwegian, find(List.of(norwegian), "no"));
    }

    @SuppressWarnings("ClassCanBeRecord")
    private static final class Source implements AutoTranslateCaptionsPatch.CaptionTrackInterface {
        final String language, url, vss;
        Source(String language, String url, String vss) { this.language=language; this.url=url; this.vss=vss; }
        public String patch_getLanguageCode() { return language; }
        public String patch_getUrl() { return url; }
        public String patch_getVssId() { return vss; }
        public AutoTranslateCaptionsPatch.CaptionTrackInterface patch_copyTranslation(String language, String url, String vss, CharSequence label) {
            return new Source(language, url, vss);
        }
    }

    @Test public void originalPreferenceUsesOnlyDirectTracksOfTheSameVideo() {
        var authored = new Source("ja", "https://www.youtube.com/api/timedtext?v=P6pcTK0wTYA&lang=ja", ".ja");
        var asr = new Source("ja", authored.url + "&kind=asr", "a.ja");
        var dubbed = new Source("en", "https://www.youtube.com/api/timedtext?v=P6pcTK0wTYA&lang=en", ".en");
        var translated = new Source("ja", dubbed.url + "&tlang=ja", "t.en.ja");
        var anotherVideo = new Source("ja", authored.url.replace("P6pcTK0wTYA", "bYsvNgA-tEE"), ".ja");
        assertSame(authored, PreferredCaptionLanguagePatch.findOriginalTrack(
                List.of(dubbed, translated, asr, anotherVideo, authored), "P6pcTK0wTYA", "ja"));
        assertSame(asr, PreferredCaptionLanguagePatch.findOriginalTrack(
                List.of(dubbed, translated, asr, anotherVideo), "P6pcTK0wTYA", "ja"));
        assertNull(PreferredCaptionLanguagePatch.findOriginalTrack(
                List.of(dubbed, translated, anotherVideo), "P6pcTK0wTYA", "ja"));
    }
    private static PreferredCaptionLanguagePatch.CaptionTrackInterface source(List<PreferredCaptionLanguagePatch.CaptionTrackInterface> tracks,
            PreferredCaptionLanguagePatch.CaptionTrackInterface currentAudio) {
        return PreferredCaptionLanguagePatch.blockTranslationSource(new PreferredCaptionLanguagePatch.SubtitleManagerInterface() {
            public List<PreferredCaptionLanguagePatch.CaptionTrackInterface> patch_getDirectCaptionTracks() { return tracks; }
            public List<PreferredCaptionLanguagePatch.CaptionTrackInterface> patch_getAllCaptionTracks() { return patch_getDirectCaptionTracks(); }
            public List<PreferredCaptionLanguagePatch.CaptionTrackInterface> patch_getAutoTranslateCaptionTracks() { return List.of(); }
            public PreferredCaptionLanguagePatch.CaptionTrackInterface patch_getCaptionTranslationSource() { return null; }
            public PreferredCaptionLanguagePatch.CaptionTrackInterface patch_getCurrentAudioCaptionSource() { return currentAudio; }
        }, null);
    }
    @Test public void sourceTranslationUsesTheValidatedCurrentAudioAsr() {
        Source english = new Source("en", "https://www.youtube.com/api/timedtext?v=P6pcTK0wTYA&lang=en&kind=asr", "a.en");
        Source german = new Source("de", "https://www.youtube.com/api/timedtext?v=P6pcTK0wTYA&lang=de&kind=asr", "a.de");
        assertSame(english, source(List.of(english), null));
        assertSame(german, source(List.of(english, german), german));
        assertNull(source(List.of(english, german), null));
    }
    @Test public void sourceTranslationAcceptsAuthoredButRejectsUnrelatedTracks() {
        Source authored = new Source("en", "https://www.youtube.com/api/timedtext?v=P6pcTK0wTYA&lang=en", ".en");
        Source other = new Source("de", "https://www.youtube.com/api/timedtext?v=bYsvNgA-tEE&lang=de&kind=asr", "a.de");
        assertSame(authored, source(List.of(authored), authored));
        assertNull(source(List.of(authored, other), other));
        assertNull(source(List.of(), null));
    }
    @Test public void sourceTranslationPreservesAnAuthoredSelection() {
        Source asr = new Source("en", "https://www.youtube.com/api/timedtext?v=P6pcTK0wTYA&lang=en&kind=asr", "a.en");
        Source authored = new Source("en", "https://www.youtube.com/api/timedtext?v=P6pcTK0wTYA&lang=en", ".en");
        var manager = new PreferredCaptionLanguagePatch.SubtitleManagerInterface() {
            public List<PreferredCaptionLanguagePatch.CaptionTrackInterface> patch_getDirectCaptionTracks() { return List.of(asr, authored); }
            public List<PreferredCaptionLanguagePatch.CaptionTrackInterface> patch_getAllCaptionTracks() { return patch_getDirectCaptionTracks(); }
            public List<PreferredCaptionLanguagePatch.CaptionTrackInterface> patch_getAutoTranslateCaptionTracks() { return List.of(); }
            public PreferredCaptionLanguagePatch.CaptionTrackInterface patch_getCaptionTranslationSource() { return asr; }
            public PreferredCaptionLanguagePatch.CaptionTrackInterface patch_getCurrentAudioCaptionSource() { return null; }
        };
        assertSame(authored, PreferredCaptionLanguagePatch.blockTranslationSource(manager, authored));
        assertSame(asr, PreferredCaptionLanguagePatch.blockTranslationSource(manager, asr));
    }
    @Test public void explicitSourceSelectionWinsOverConfiguredOutputLanguage() {
        assertEquals("de", CaptionTracks.Delivery.target("de", "tr", true, Locale.ENGLISH));
        assertEquals("tr", CaptionTracks.Delivery.target("en", "tr", false, Locale.ENGLISH));
        assertEquals("en", CaptionTracks.Delivery.target("en", "off", false, Locale.ENGLISH));
        assertEquals("de-DE", CaptionTracks.Delivery.target("en", "default", false, Locale.GERMANY));
    }
    @Test public void nativeTranslationResolvesItsExactOriginalSource() {
        Source english = new Source("en", "https://www.youtube.com/api/timedtext?v=P6pcTK0wTYA&lang=en&kind=asr", "a.en");
        Source german = new Source("de", "https://www.youtube.com/api/timedtext?v=P6pcTK0wTYA&lang=de&kind=asr", "a.de");
        Source translated = new Source("fr", english.url + "&tlang=fr", "ta.en.fr");
        var manager = new PreferredCaptionLanguagePatch.SubtitleManagerInterface() {
            public List<PreferredCaptionLanguagePatch.CaptionTrackInterface> patch_getDirectCaptionTracks() { return List.of(english, german); }
            public List<PreferredCaptionLanguagePatch.CaptionTrackInterface> patch_getAllCaptionTracks() { return patch_getDirectCaptionTracks(); }
            public List<PreferredCaptionLanguagePatch.CaptionTrackInterface> patch_getAutoTranslateCaptionTracks() { return List.of(translated); }
            public PreferredCaptionLanguagePatch.CaptionTrackInterface patch_getCaptionTranslationSource() { return german; }
            public PreferredCaptionLanguagePatch.CaptionTrackInterface patch_getCurrentAudioCaptionSource() { return null; }
        };
        assertSame(english, PreferredCaptionLanguagePatch.blockTranslationSource(manager, translated));
        Source missing = new Source("fr", english.url.replace("a.en", "a.es").replace("lang=en", "lang=es") + "&tlang=fr", "ta.es.fr");
        assertNull(PreferredCaptionLanguagePatch.blockTranslationSource(manager, missing));
        assertSame(german, PreferredCaptionLanguagePatch.blockTranslationSource(manager, german));
    }

    @Test public void selectedSourceWinsOverDefaultTranslationSource() {
        Source english = new Source("en", "https://www.youtube.com/api/timedtext?v=sleuwTieVeE&lang=en&kind=asr", "a.en");
        Source turkish = new Source("tr", "https://www.youtube.com/api/timedtext?v=sleuwTieVeE&lang=tr&kind=asr", "a.tr");
        var manager = new PreferredCaptionLanguagePatch.SubtitleManagerInterface() {
            public List<PreferredCaptionLanguagePatch.CaptionTrackInterface> patch_getDirectCaptionTracks() { return List.of(english, turkish); }
            public List<PreferredCaptionLanguagePatch.CaptionTrackInterface> patch_getAllCaptionTracks() { return patch_getDirectCaptionTracks(); }
            public List<PreferredCaptionLanguagePatch.CaptionTrackInterface> patch_getAutoTranslateCaptionTracks() { return List.of(); }
            public PreferredCaptionLanguagePatch.CaptionTrackInterface patch_getCaptionTranslationSource() { return english; }
            public PreferredCaptionLanguagePatch.CaptionTrackInterface patch_getCurrentAudioCaptionSource() { return turkish; }
        };
        assertSame(turkish, PreferredCaptionLanguagePatch.blockTranslationSource(manager, turkish));
        assertSame(turkish, PreferredCaptionLanguagePatch.blockTranslationSource(manager, null));
        Source stale = new Source("tr", turkish.url.replace("sleuwTieVeE", "RE3_PGwDwhw"), "a.tr");
        assertNull(PreferredCaptionLanguagePatch.blockTranslationSource(manager, stale));
    }

    @Test public void lookupPreservesEveryAdvertisedCodeAndCanonicalAlias() {
        for (String code : CaptionLanguage.translationLanguages("")) {
            assertEquals(code, CaptionLanguage.translationLanguage(code));
            assertEquals(code, CaptionLanguage.translationLanguage(CaptionLanguage.getLanguageKey(code)));
        }
        assertNull(CaptionLanguage.translationLanguage("yue"));
        assertEquals("zh-Hans", CaptionLanguage.translationLanguage("zh"));
        assertEquals("zh-Hant", CaptionLanguage.translationLanguage("zh-TW"));
        assertEquals("iw", CaptionLanguage.translationLanguage("he-IL"));
    }
}
