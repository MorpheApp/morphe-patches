/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4376
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.*;

import org.junit.Test;

import java.lang.ref.Reference;
import java.lang.ref.WeakReference;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

public class UploadedCaptionTracksTest {
    @Test
    public void callbackMustBelongToTheExactHandlerRequestAndPlaybackCatalog() {
        Object handler = new Object(), catalog = new Object();
        // The native request can compare equal across two loads of the same track.
        Object request = new String("same track");
        Object repeated = new String("same track");
        assertEquals(request, repeated);
        var origin = new CaptionTracks.NativeRequest(new WeakReference<>(handler),
                new WeakReference<>(request), new WeakReference<>(catalog));
        assertTrue(origin.matches(handler, request, catalog));
        assertFalse(origin.matches(handler, repeated, catalog));
        assertFalse(origin.matches(new Object(), request, catalog));
        assertFalse(origin.matches(handler, request, new Object()));
        assertFalse(origin.matches(handler, request, null));
        var auth = app.morphe.extension.shared.innertube.utils.AuthUtils.isIncognito();
        try {
            app.morphe.extension.shared.innertube.utils.AuthUtils.setIncognitoStatus(!auth);
            assertFalse(origin.matches(handler, request, catalog));
        } finally {
            app.morphe.extension.shared.innertube.utils.AuthUtils.setIncognitoStatus(auth);
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    public void capturingSelectedSingleAsrKeepsTheMeasuredBlockPath() throws Exception {
        var type = Class.forName(CaptionTracks.class.getName() + "$Track");
        var constructor = type.getDeclaredConstructor(
                String.class, String.class, String.class, String.class, boolean.class, boolean.class);
        constructor.setAccessible(true);
        String id = "26P1KyvrmjI";
        Object track = constructor.newInstance("source", "en", null, id, true, false);
        var parsingField = CaptionTracks.class.getDeclaredField("parsing");
        var videoField = CaptionTracks.class.getDeclaredField("video");
        var sessionField = CaptionTracks.class.getDeclaredField("translatedSession");
        for (var field : List.of(parsingField, videoField, sessionField)) field.setAccessible(true);
        var parsing = (ThreadLocal<Object>) parsingField.get(null);
        Object oldVideo = videoField.get(null);
        Object oldSession = sessionField.get(null);
        try {
            videoField.set(null, id);
            sessionField.set(null, null);
            parsing.set(track);
            var state = new StableCaptionBlocks.State(true);
            state.policy = StableCaptionBlockPolicy.parse(CaptionXml.read("""
                    <timedtext format='3'><body><w t='0' id='1'/>
                    <p w='1' t='1000' d='2000'>Stable text</p></body></timedtext>
                    """.getBytes(StandardCharsets.UTF_8)));
            assertNotNull(state.policy);
            CaptionTracks.observe(null, state);
            assertNotNull(state.captured);
            assertNull("a single source needs a measured plan, not a translation session", state.translation);
        } finally {
            sessionField.set(null, oldSession);
            videoField.set(null, oldVideo);
            parsing.remove();
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    public void prefetchedNativeTrackKeepsMetadataWithoutReplacingSelectedSession() throws Exception {
        var type = Class.forName(CaptionTracks.class.getName() + "$Track");
        var constructor = type.getDeclaredConstructor(
            String.class, String.class, String.class, String.class, boolean.class, boolean.class);
        constructor.setAccessible(true);
        Object track = constructor.newInstance("prefetched-source", "de", "tr", "26P1KyvrmjI", false, false);
        var parsingField = CaptionTracks.class.getDeclaredField("parsing");
        parsingField.setAccessible(true);
        var videoField = CaptionTracks.class.getDeclaredField("video");
        videoField.setAccessible(true);
        Object oldVideo = videoField.get(null);
        var sessionField = CaptionTracks.class.getDeclaredField("translatedSession");
        sessionField.setAccessible(true);
        Object oldSession = sessionField.get(null);
        ThreadLocal<Object> parsing = (ThreadLocal<Object>) parsingField.get(null);
        assertNotNull(parsing);
        try {
            videoField.set(null, "other-video");
            parsing.set(track);
            var state = new StableCaptionBlocks.State(false);
            CaptionTracks.observe(
                CaptionXml.read(
                    "<timedtext format='3'><body><p t='1000' d='1000'>Original</p></body></timedtext>"
                        .getBytes(StandardCharsets.UTF_8)),
                state);
            assertNotNull("cached prefetch must remain capturable when selected later", state.captured);
            assertNull("provider metadata cannot enable measured Stable Blocks", state.policy);
            assertNull("prefetch cannot become the active output", state.translation);
            assertSame(oldSession, sessionField.get(null));
        } finally {
            videoField.set(null, oldVideo);
            parsing.remove();
        }
    }
    record Track(String language, String vss, String url)
        implements AutoTranslateCaptionsPatch.CaptionTrackInterface {
        public String patch_getLanguageCode() {
            return language;
        }
        public String patch_getVssId() {
            return vss;
        }
        public String patch_getUrl() {
            return url;
        }
        public AutoTranslateCaptionsPatch.CaptionTrackInterface patch_copyTranslation(
            String a, String b, String c, CharSequence d) {
            throw new AssertionError("Probe must not manufacture translation descriptors");
        }
    }
    private Track authored(String language) {
        return new Track(language, "." + language,
            "https://www.youtube.com/api/timedtext?v=26P1KyvrmjI&lang=" + language + "&caps=asr");
    }
    private static Object track(CaptionTracks.UploadedCandidate candidate) {
        assertNotNull(candidate);
        return candidate.track();
    }
    @Test
    public void findsSecondLanguageInFullCatalogWithoutSelectingAnotherTrack() {
        var tr = authored("tr");
        var de = authored("de");
        assertSame(de, track(CaptionTracks.findUploadedTrack(List.of(tr, de), "de")));
        assertSame(tr, track(CaptionTracks.findUploadedTrack(List.of(de, tr), "tr")));
    }
    @Test
    public void rejectsAsrAndTranslatedCandidates() {
        var asr =
            new Track("tr", "a.tr", "https://www.youtube.com/api/timedtext?v=26P1KyvrmjI&lang=tr&kind=asr");
        var translated = new Track(
            "tr", "t.en.tr", "https://www.youtube.com/api/timedtext?v=26P1KyvrmjI&lang=en&tlang=tr");
        assertNull(CaptionTracks.findUploadedTrack(List.of(asr, translated), "tr"));
    }

    @Test
    public void originalSecondaryUsesAnAsrTrackBeforeTranslation() {
        var asr = new Track("ja", "a.ja",
                "https://www.youtube.com/api/timedtext?v=26P1KyvrmjI&lang=ja&kind=asr");
        var translated = new Track("ja", "t.en.ja",
                "https://www.youtube.com/api/timedtext?v=26P1KyvrmjI&lang=en&tlang=ja");
        var authored = authored("ja");
        var regionalAsr = new Track("ja-JP", "a.ja-JP", asr.url().replace("lang=ja", "lang=ja-JP"));
        var otherVideo = new Track("ja", ".ja", authored.url().replace("26P1KyvrmjI", "P6pcTK0wTYA"));
        assertSame(asr, track(CaptionTracks.findOriginalSecondaryTrack(
                List.of(translated, otherVideo, asr), "26P1KyvrmjI", "ja", "en")));
        assertSame(authored, track(CaptionTracks.findOriginalSecondaryTrack(
                List.of(regionalAsr, authored), "26P1KyvrmjI", "ja-JP", "en")));
        assertSame(regionalAsr, PreferredCaptionLanguagePatch.findOriginalTrack(
                List.of(authored, regionalAsr), "26P1KyvrmjI", "ja-JP"));
        assertNull(CaptionTracks.findOriginalSecondaryTrack(
                List.of(translated, otherVideo), "26P1KyvrmjI", "ja", "en"));
        assertNull(CaptionTracks.findOriginalSecondaryTrack(
                List.of(authored, asr), "26P1KyvrmjI", "ja-JP", "ja"));
    }

    @Test
    public void originalSecondaryDoesNotRepeatTheResolvedDirectTrackLanguage() {
        var generic = authored("pt");
        assertNull(CaptionTracks.findOriginalSecondaryTrack(
                List.of(generic), "26P1KyvrmjI", "pt-PT", "pt"));
        var european = authored("pt-PT");
        assertSame(european, track(CaptionTracks.findOriginalSecondaryTrack(
                List.of(european, generic), "26P1KyvrmjI", "pt-PT", "pt-BR")));
    }

    @Test
    public void originalSecondaryCanKeepADirectTrackInALanguageWithoutTranslationSupport() {
        var uncommon = authored("qaa");
        assertSame(uncommon, track(CaptionTracks.findOriginalSecondaryTrack(
                List.of(uncommon), "26P1KyvrmjI", "qaa", "en")));
        assertEquals("qaa", CaptionTracks.originalSecondaryOutput("qaa", "en", "en", true, true));
        assertNull(CaptionTracks.originalSecondaryOutput("qaa", "en", "en", false, true));
        assertEquals("qaa", CaptionTracks.originalSecondaryOutput("qaa", "qaa", "en", false, true));
    }
    @Test
    public void regionsAndScriptsDoNotCollapse() {
        assertNull(CaptionTracks.findUploadedTrack(List.of(authored("pt-BR")), "pt-PT"));
        assertNull(CaptionTracks.findUploadedTrack(List.of(authored("zh-Hans")), "zh-Hant"));
        assertNull(CaptionTracks.findUploadedTrack(List.of(authored("sr-Cyrl")), "sr-Latn"));
    }
    @Test
    public void canonicalAliasKeepsOriginalDescriptor() {
        var legacy = authored("iw");
        assertSame(legacy, track(CaptionTracks.findUploadedTrack(List.of(legacy), "he")));
    }
    @Test
    public void doesNotInventMissingLanguage() {
        assertNull(CaptionTracks.findUploadedTrack(List.of(authored("en")), "tr"));
    }
    @Test
    public void rejectsDuplicateIdentityParameters() {
        var bad = new Track("tr", ".tr", authored("tr").url() + "&lang=de");
        assertNull(CaptionTracks.findUploadedTrack(List.of(bad), "tr"));
    }
    @Test
    public void invalidNativeIdentifierIsRejectedWithoutCrashingCatalogScan() {
        var invalid = new Track("tr", null, authored("tr").url());
        assertNull(CaptionTracks.findUploadedTrack(List.of(invalid), "tr"));
    }

    @Test
    public void selectedVideoStateRequiresAnActualEnabledSelection() throws Exception {
        var type = CaptionTracks.class;
        var video = type.getDeclaredField("video");
        var source = type.getDeclaredField("source");
        var disabled = type.getDeclaredField("selectionDisabled");
        video.setAccessible(true);
        source.setAccessible(true);
        disabled.setAccessible(true);
        Object oldVideo = video.get(null), oldSource = source.get(null), oldDisabled = disabled.get(null);
        try {
            video.set(null, "26P1KyvrmjI");
            source.set(null, "source");
            disabled.set(null, false);
            assertTrue(CaptionTracks.isSelectedVideo("26P1KyvrmjI"));
            assertFalse(CaptionTracks.isSelectedVideo("differentId"));
            disabled.set(null, true);
            assertFalse(CaptionTracks.isSelectedVideo("26P1KyvrmjI"));
            disabled.set(null, false);
            source.set(null, null);
            assertFalse(CaptionTracks.isSelectedVideo("26P1KyvrmjI"));
            assertFalse(CaptionTracks.isSelectedVideo(null));
        } finally {
            video.set(null, oldVideo);
            source.set(null, oldSource);
            disabled.set(null, oldDisabled);
        }
    }

    @Test
    public void lateUploadedResultOnlyReloadsWhileCaptionsAreEnabled() throws Exception {
        var type = CaptionTracks.class;
        var disabled = type.getDeclaredField("selectionDisabled");
        var uploadedHandler = type.getDeclaredField("uploadedHandler");
        var selectedHandler = type.getDeclaredField("selectedHandler");
        var uploadedCatalog = type.getDeclaredField("uploadedCatalog");
        var reload = type.getDeclaredMethod("reloadUploaded");
        disabled.setAccessible(true);
        uploadedHandler.setAccessible(true);
        selectedHandler.setAccessible(true);
        uploadedCatalog.setAccessible(true);
        reload.setAccessible(true);
        final boolean oldDisabled = disabled.getBoolean(null);
        Object oldHandler = uploadedHandler.get(null);
        Object oldSelectedHandler = selectedHandler.get(null);
        Object oldCatalog = uploadedCatalog.get(null);

        AtomicInteger reloads = new AtomicInteger();
        Object catalog = new Object();
        Object[] currentCatalog = { catalog };
        var manager = (PreferredCaptionLanguagePatch.SubtitleManagerInterface) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{PreferredCaptionLanguagePatch.SubtitleManagerInterface.class},
                (proxy, method, args) -> currentCatalog[0]);
        var handler = new CaptionTracks.CaptionTrackHandlerInterface() {
            @Override public PreferredCaptionLanguagePatch.SubtitleManagerInterface patch_getCaptionManager() { return manager; }
            @Override
            public void patch_fetchCaption(Object track, CaptionTracks.UploadedCaptionCallback callback) {
                fail("Reload must use the selected native track");
            }

            @Override
            public void patch_reloadCaption() {
                reloads.incrementAndGet();
            }

            @Override
            public void patch_updateCaption(long time, float speed) {
                fail("Reload must not advance the playback clock");
            }
        };
        try {
            uploadedHandler.set(null, new WeakReference<>(handler));
            selectedHandler.set(null, new WeakReference<>(handler));
            uploadedCatalog.set(null, new WeakReference<>(catalog));
            disabled.setBoolean(null, false);
            reload.invoke(null);
            assertEquals(1, reloads.get());
            disabled.setBoolean(null, false);
            currentCatalog[0] = new Object();
            reload.invoke(null);
            assertEquals(1, reloads.get());
            disabled.setBoolean(null, true);
            reload.invoke(null);
            assertEquals(1, reloads.get());
        } finally {
            disabled.setBoolean(null, oldDisabled);
            uploadedHandler.set(null, oldHandler);
            selectedHandler.set(null, oldSelectedHandler);
            uploadedCatalog.set(null, oldCatalog);
            Reference.reachabilityFence(handler);
        }
    }

    @Test
    public void appDefaultCanUseGenericUploadedLanguage() {
        var english = authored("en");
        assertSame(english, track(CaptionTracks.findUploadedTrack(
            List.of(english), Locale.US.toLanguageTag(), true)));
        var turkish = authored("tr");
        assertSame(turkish, track(CaptionTracks.findUploadedTrack(List.of(turkish), "tr-TR", true)));
    }

    @Test
    public void appDefaultPrefersExactAndPreservesExplicitIdentity() {
        var generic = authored("en");
        var regional = authored("en-US");
        assertSame(regional, track(CaptionTracks.findUploadedTrack(
            List.of(generic, regional), "en-US", true)));
        assertNull(CaptionTracks.findUploadedTrack(List.of(generic), "en-US", false));
        assertNull(CaptionTracks.findUploadedTrack(List.of(authored("pt-BR")), "pt-PT", true));
        assertNull(CaptionTracks.findUploadedTrack(List.of(authored("pt")), "pt-PT", true));
    }

    @Test
    public void appDefaultNeverDropsAnExplicitScript() {
        assertNull(CaptionTracks.findUploadedTrack(List.of(authored("sr")), "sr-Cyrl", true));
        assertNull(CaptionTracks.findUploadedTrack(List.of(authored("zh-Hans")), "zh-Hant-TW", true));
        var traditional = authored("zh-Hant");
        assertSame(traditional, track(CaptionTracks.findUploadedTrack(
            List.of(traditional), "zh-Hant-TW", true)));
    }
}
