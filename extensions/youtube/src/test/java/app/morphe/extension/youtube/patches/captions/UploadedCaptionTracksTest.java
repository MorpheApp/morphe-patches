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
    @Test public void pairingUsesOnlyAutomaticTranslationInputAndLeavesNativeIntervalsIntact() {
        var policy = StableCaptionBlockPolicyTest.policy(StableCaptionBlockPolicyTest.p(0, 5600,
                "<s t='0'>We found a quiet path through the woods.</s><s t='2800'> The bridge is still closed.</s>"));
        var automatic = new CaptionTracks.Track("asr", "en", "video", true, false, "");
        var uploaded = new CaptionTracks.Track("manual", "en", "video", false, false, "");
        var source = new CaptionTracks.Captured(automatic, policy, null);
        assertEquals(1, source.intervals(false).size());
        assertEquals(2, source.intervals(true).size());
        assertEquals(1, new CaptionTracks.Captured(uploaded, policy, null).intervals(true).size());
        var nativeCues = List.of(new CaptionInterval.Text(90, 2376, "Independent upload."));
        var nativeSource = new CaptionTracks.Captured(automatic, null, nativeCues);
        assertSame(nativeCues, nativeSource.intervals(true));
        assertSame(nativeCues, nativeSource.intervals(false));
    }

    @Test
    public void callbackMustBelongToTheExactHandlerRequestAndPlaybackCatalog() {
        Object catalog = new Object();
        Object[] activeCatalog = {catalog};
        String[] nonce = {"first"};
        var type = PreferredCaptionLanguagePatch.SubtitleManagerInterface.class;
        Class<?>[] interfaces = {type, KnownCaptionLanguages.Dispatcher.class};
        java.lang.reflect.InvocationHandler managerAccess = (proxy, method, args) ->
                method.getName().equals("patch_captionPlaybackNonce") ? nonce[0] : activeCatalog[0];
        var manager = type.cast(Proxy.newProxyInstance(type.getClassLoader(), interfaces, managerAccess));
        var replacement = type.cast(Proxy.newProxyInstance(type.getClassLoader(), interfaces, managerAccess));
        var installed = new PreferredCaptionLanguagePatch.SubtitleManagerInterface[]{manager};
        var handlerType = CaptionTracks.CaptionTrackHandlerInterface.class;
        var handler = handlerType.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{handlerType},
                (proxy, method, args) -> installed[0]));
        Object request = new String("same track"), repeated = new String("same track");
        assertEquals(request, repeated);
        var origin = new CaptionTracks.NativeRequest(CaptionTracks.SelectionOwner.from(handler),
                new WeakReference<>(request));
        assertTrue(origin.identifies(handler, request));
        assertTrue(origin.owner().isInstalled());
        assertFalse(origin.identifies(handler, repeated));
        assertFalse(origin.identifies(new Object(), request));
        installed[0] = replacement;
        assertFalse(origin.owner().isInstalled());
        installed[0] = manager;
        activeCatalog[0] = new Object();
        assertFalse(origin.owner().isInstalled());
        activeCatalog[0] = catalog;
        nonce[0] = null;
        assertFalse(origin.owner().isInstalled());
        var legacy = CaptionTracks.SelectionOwner.from(handler);
        assertTrue(legacy.isInstalled());
        installed[0] = replacement;
        assertFalse(legacy.isInstalled());
        installed[0] = manager;
        activeCatalog[0] = new Object();
        assertFalse(legacy.isInstalled());
        activeCatalog[0] = catalog;
        nonce[0] = "next";
        assertFalse(origin.owner().isInstalled());
        nonce[0] = "first";
        var auth = app.morphe.extension.shared.innertube.utils.AuthUtils.isIncognito();
        try {
            app.morphe.extension.shared.innertube.utils.AuthUtils.setIncognitoStatus(!auth);
            assertFalse(origin.owner().isInstalled());
        } finally {
            app.morphe.extension.shared.innertube.utils.AuthUtils.setIncognitoStatus(auth);
        }
    }

    @Test
    public void selectionUsesExactRenditionEvenWhenProviderLanguageAndSourceMatch() {
        var cyrillic = new CaptionTracks.Track("source", "sr-Cyrl", "video", false, false, "");
        var latin = new CaptionTracks.Track("source", "sr-Latn", "video", false, false, "");
        var translated = new CaptionTracks.Track("source", "sr-Cyrl", "video", false, true, "");
        assertEquals(cyrillic.language, latin.language);
        assertFalse(cyrillic.sameRendition(latin));
        assertFalse(cyrillic.sameRendition(translated));
        assertFalse(cyrillic.sameRendition(null));
        var norwegian = new CaptionTracks.Track("shared", "no", "video", false, true, "");
        var bokmal = new CaptionTracks.Track("shared", "nb", "video", false, true, "");
        assertEquals(norwegian.language, bokmal.language);
        assertFalse(norwegian.sameRendition(bokmal));
        assertTrue(cyrillic.sameRendition(new CaptionTracks.Track("source", "sr-Cyrl", "video", false, false, "")));
    }

    @Test
    public void capturingSelectedSingleAsrKeepsTheMeasuredBlockPath() throws Exception {
        String id = "26P1KyvrmjI";
        var track = new CaptionTracks.Track("source", "en", id, true, false, "");
        var documentField = CaptionTracks.class.getDeclaredField("acceptedSource");
        documentField.setAccessible(true);
        Object originalDocument = documentField.get(null);
        try {
            documentField.set(null, null);
            var state = new StableCaptionBlocks.State(true);
            state.policy = StableCaptionBlockPolicy.parseSource(CaptionXml.read("""
                    <timedtext format='3'><body><w t='0' id='1'/>
                    <p w='1' t='1000' d='2000'>Stable text</p></body></timedtext>
                    """.getBytes(StandardCharsets.UTF_8)));
            assertNotNull(state.policy);
            state.captured = CaptionTracks.Captured.fromXml(track, null, state.policy);
            assertNotNull(state.captured);
            assertNull("a single source needs a measured plan, not a translation session", CaptionTracks.currentTranslation(state, state.nativeRequest));
        } finally {
            documentField.set(null, originalDocument);
        }
    }

    @Test
    public void prefetchedNativeTrackKeepsMetadataWithoutReplacingSelectedSession() throws Exception {
        var track = new CaptionTracks.Track("prefetched-source", "de", "26P1KyvrmjI", false, false, "");
        var documentField = CaptionTracks.class.getDeclaredField("acceptedSource");
        documentField.setAccessible(true);
        Object originalDocument = documentField.get(null);
        var state = new StableCaptionBlocks.State(false);
        state.captured = CaptionTracks.Captured.fromXml(track,
            CaptionXml.read(
                "<timedtext format='3'><body><p t='1000' d='1000'>Original</p></body></timedtext>"
                    .getBytes(StandardCharsets.UTF_8)),
            state.policy);
        assertNotNull("cached prefetch must remain capturable when selected later", state.captured);
        assertNull("provider metadata cannot enable measured Stable Blocks", state.policy);
        assertNull("prefetch cannot become the active output", CaptionTracks.currentTranslation(state, state.nativeRequest));
        assertSame(originalDocument, documentField.get(null));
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
    private static CaptionTracks.Track descriptor(Track track) {
        return new CaptionTracks.Track(AutoTranslateCaptionsPatch.sourceIdentity(track), track.language(), "26P1KyvrmjI", false, false, "");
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
    public void nativeReuseRequiresTheExactSelectedFile() {
        var selected = authored("en");
        var first = CaptionTracks.findUploadedTrack(List.of(selected), "en", false, "26P1KyvrmjI");
        assertNotNull(first);
        assertTrue(first.matches(descriptor(selected)));
        assertTrue(first.matches(descriptor(new Track("en", ".en", selected.url + "&sig=renewed"))));
        var unrelated = new Track("en", ".en", selected.url.replace("26P1KyvrmjI", "12345678901"));
        assertSame(selected, track(CaptionTracks.findUploadedTrack(List.of(unrelated, selected), "en", false, "26P1KyvrmjI")));
        assertTrue(first.matches(descriptor(authored("en"))));
        assertFalse(first.matches(descriptor(new Track("en", ".en", selected.url + "&name=description"))));
        assertFalse(first.matches(descriptor(new Track("en", ".en.alternate", selected.url))));
        assertFalse(first.matches(descriptor(new Track("en-GB", ".en", selected.url))));
        assertFalse(first.matches(descriptor(new Track("en", ".en", selected.url.replace("26P1KyvrmjI", "12345678901")))));
    }

    @Test
    public void genericSecondLanguageUsesRegionalUploadBeforeTranslation() {
        var regional = authored("en-US");
        var exact = authored("en");
        var otherVideo = new Track("en-US", ".en-US", regional.url.replace("26P1KyvrmjI", "12345678901"));
        assertSame(regional, track(CaptionTracks.findUploadedTrack(
                List.of(otherVideo, regional), "en", false, "26P1KyvrmjI", "fr")));
        assertSame(exact, track(CaptionTracks.findUploadedTrack(
                List.of(regional, exact), "en", false, "26P1KyvrmjI", "fr")));
        assertNull(CaptionTracks.findUploadedTrack(List.of(regional), "en", false, "26P1KyvrmjI", "en"));
        assertNull(CaptionTracks.findUploadedTrack(List.of(regional), "en-GB", false, "26P1KyvrmjI", "fr"));
        assertNull(CaptionTracks.findUploadedTrack(List.of(authored("pt-PT")), "pt", false, "26P1KyvrmjI", "fr"));
        assertNull(CaptionTracks.findUploadedTrack(List.of(authored("sr-Latn")), "sr", false, "26P1KyvrmjI", "fr"));
    }

    @Test
    public void findsSecondLanguageInFullCatalogWithoutSelectingAnotherTrack() {
        var tr = authored("tr");
        var de = authored("de");
        assertSame(de, track(CaptionTracks.findUploadedTrack(List.of(tr, de), "de", false, "26P1KyvrmjI")));
        assertSame(tr, track(CaptionTracks.findUploadedTrack(List.of(de, tr), "tr", false, "26P1KyvrmjI")));
    }
    @Test
    public void rejectsAsrAndTranslatedCandidates() {
        var asr =
            new Track("tr", "a.tr", "https://www.youtube.com/api/timedtext?v=26P1KyvrmjI&lang=tr&kind=asr");
        var translated = new Track(
            "tr", "t.en.tr", "https://www.youtube.com/api/timedtext?v=26P1KyvrmjI&lang=en&tlang=tr");
        assertNull(CaptionTracks.findUploadedTrack(List.of(asr, translated), "tr", false, "26P1KyvrmjI"));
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
        assertNull(CaptionTracks.originalSecondaryTarget("qaa", "en", "en", true));
        assertEquals("qaa", CaptionTracks.originalSecondaryTarget("qaa", "qaa", "en", true));
    }
    @Test
    public void genericChineseUploadMatchesSimplifiedAlias() {
        var simplified = authored("zh-Hans");
        assertSame(simplified, track(CaptionTracks.findUploadedTrack(
                List.of(simplified), "zh", false, "26P1KyvrmjI")));
        var generic = authored("zh");
        assertSame(generic, track(CaptionTracks.findUploadedTrack(
                List.of(generic), "zh-Hans", false, "26P1KyvrmjI")));
        assertNull(CaptionTracks.findUploadedTrack(
                List.of(authored("zh-Hant")), "zh", false, "26P1KyvrmjI"));
    }
    @Test
    public void regionsAndScriptsDoNotCollapse() {
        assertNull(CaptionTracks.findUploadedTrack(List.of(authored("pt-BR")), "pt-PT", false, "26P1KyvrmjI"));
        assertNull(CaptionTracks.findUploadedTrack(List.of(authored("zh-Hans")), "zh-Hant", false, "26P1KyvrmjI"));
        assertNull(CaptionTracks.findUploadedTrack(List.of(authored("sr-Cyrl")), "sr-Latn", false, "26P1KyvrmjI"));
    }
    @Test
    public void canonicalAliasKeepsOriginalDescriptor() {
        var legacy = authored("iw");
        assertSame(legacy, track(CaptionTracks.findUploadedTrack(List.of(legacy), "he", false, "26P1KyvrmjI")));
    }
    @Test
    public void doesNotInventMissingLanguage() {
        assertNull(CaptionTracks.findUploadedTrack(List.of(authored("en")), "tr", false, "26P1KyvrmjI"));
    }
    @Test
    public void rejectsDuplicateIdentityParameters() {
        var bad = new Track("tr", ".tr", authored("tr").url() + "&lang=de");
        assertNull(CaptionTracks.findUploadedTrack(List.of(bad), "tr", false, "26P1KyvrmjI"));
    }
    @Test
    public void invalidNativeIdentifierIsRejectedWithoutCrashingCatalogScan() {
        var invalid = new Track("tr", null, authored("tr").url());
        assertNull(CaptionTracks.findUploadedTrack(List.of(invalid), "tr", false, "26P1KyvrmjI"));
    }

    @Test
    public void selectedVideoStateRequiresAnActualEnabledSelection() throws Exception {
        var type = CaptionTracks.class;
        var selection = type.getDeclaredField("installedSelection");
        selection.setAccessible(true);
        Object oldSelection = selection.get(null);
        try {
            var descriptor = new CaptionTracks.Track("source", "en", "26P1KyvrmjI", false, false, "");
            selection.set(null, new CaptionTracks.InstalledSelection(null, descriptor, null));
            assertTrue(CaptionTracks.isSelectedVideo("26P1KyvrmjI"));
            assertFalse(CaptionTracks.isSelectedVideo("differentId"));
            selection.set(null, null);
            assertFalse(CaptionTracks.isSelectedVideo("26P1KyvrmjI"));
            assertFalse(CaptionTracks.isSelectedVideo(null));
        } finally {
            selection.set(null, oldSelection);
        }
    }

    @Test
    public void lateUploadedResultOnlyReloadsWhileCaptionsAreEnabled() throws Exception {
        var type = CaptionTracks.class;
        var selection = type.getDeclaredField("installedSelection");
        var reload = type.getDeclaredMethod("reloadUploaded", CaptionTracks.SelectionOwner.class,
                CaptionTracks.UploadedCaptionCallback.class);
        selection.setAccessible(true);
        reload.setAccessible(true);
        Object oldSelection = selection.get(null);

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
            var origin = CaptionTracks.SelectionOwner.from(handler);
            var descriptor = new CaptionTracks.Track("source", "en", "26P1KyvrmjI", false, false, "");
            selection.set(null, new CaptionTracks.InstalledSelection(origin, descriptor, null));
            reload.invoke(null, origin, null);
            assertEquals(1, reloads.get());
            currentCatalog[0] = new Object();
            reload.invoke(null, origin, null);
            assertEquals(1, reloads.get());
            currentCatalog[0] = catalog;
            selection.set(null, null);
            reload.invoke(null, origin, null);
            assertEquals(1, reloads.get());
            selection.set(null, new CaptionTracks.InstalledSelection(CaptionTracks.SelectionOwner.from(handler), descriptor, null));
            reload.invoke(null, origin, null);
            assertEquals(1, reloads.get());
        } finally {
            selection.set(null, oldSelection);
            Reference.reachabilityFence(handler);
        }
    }

    @Test
    public void appDefaultCanUseGenericUploadedLanguage() {
        var english = authored("en");
        assertSame(english, track(CaptionTracks.findUploadedTrack(
            List.of(english), Locale.US.toLanguageTag(), true, "26P1KyvrmjI")));
        var turkish = authored("tr");
        assertSame(turkish, track(CaptionTracks.findUploadedTrack(List.of(turkish), "tr-TR", true, "26P1KyvrmjI")));
    }

    @Test
    public void appDefaultPrefersExactAndPreservesExplicitIdentity() {
        var generic = authored("en");
        var regional = authored("en-US");
        assertSame(regional, track(CaptionTracks.findUploadedTrack(
            List.of(generic, regional), "en-US", true, "26P1KyvrmjI")));
        assertNull(CaptionTracks.findUploadedTrack(List.of(generic), "en-US", false, "26P1KyvrmjI"));
        assertNull(CaptionTracks.findUploadedTrack(List.of(authored("pt-BR")), "pt-PT", true, "26P1KyvrmjI"));
        assertNull(CaptionTracks.findUploadedTrack(List.of(authored("pt")), "pt-PT", true, "26P1KyvrmjI"));
    }

    @Test
    public void appDefaultNeverDropsAnExplicitScript() {
        assertNull(CaptionTracks.findUploadedTrack(List.of(authored("sr")), "sr-Cyrl", true, "26P1KyvrmjI"));
        assertNull(CaptionTracks.findUploadedTrack(List.of(authored("sr")), "sr_Cyrl", true, "26P1KyvrmjI"));
        assertNull(CaptionTracks.findUploadedTrack(List.of(authored("zh-Hans")), "zh-Hant-TW", true, "26P1KyvrmjI"));
        var traditional = authored("zh-Hant");
        assertSame(traditional, track(CaptionTracks.findUploadedTrack(
            List.of(traditional), "zh-Hant-TW", true, "26P1KyvrmjI")));
    }
}
