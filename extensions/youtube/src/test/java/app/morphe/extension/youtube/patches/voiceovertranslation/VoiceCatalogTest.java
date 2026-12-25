/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3840
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.voiceovertranslation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

import org.junit.After;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public class VoiceCatalogTest {
    @After
    public void clearCatalog() {
        VoiceCatalog.setAvailableVoices(Collections.emptyList());
        VoiceCatalog.retrySilentVoices();
    }

    @Test
    public void emptyCatalogHasNoBuiltInVoices() {
        VoiceCatalog.setAvailableVoices(Collections.emptyList());
        assertNull(VoiceCatalog.getVoice("tr-TR-EmelNeural"));
        assertNull(VoiceCatalog.getVoicesForLang("tr-TR"));
        assertNull(VoiceCatalog.resolve("tr-TR", null));
    }

    @Test
    public void dynamicCatalogPreservesNativeLanguageAndMultilingualFiltering() {
        VoiceCatalog.setAvailableVoices(Arrays.asList(
                new VoiceCatalog.Voice(true, "tr-TR-AhmetNeural"),
                new VoiceCatalog.Voice(false, "de-DE-KatjaNeural"),
                new VoiceCatalog.Voice(false, "en-US-EmmaMultilingualNeural")));

        List<VoiceCatalog.Voice> turkish = VoiceCatalog.getVoicesForLang("tr-TR");
        List<VoiceCatalog.Voice> german = VoiceCatalog.getVoicesForLang("de-DE");
        assertNotNull(turkish);
        assertNotNull(german);
        assertEquals(2, turkish.size());
        assertEquals(2, german.size());
        assertEquals("tr-TR-AhmetNeural", turkish.get(0).id);
        assertEquals("de-DE-KatjaNeural", german.get(0).id);
        assertEquals("en-US-EmmaMultilingualNeural", turkish.get(1).id);
        assertEquals("en-US-EmmaMultilingualNeural", german.get(1).id);
    }

    @Test
    public void selectedVoiceAndLanguageFallbackUseDownloadedVoices() {
        VoiceCatalog.setAvailableVoices(Arrays.asList(
                new VoiceCatalog.Voice(true, "tr-TR-AhmetNeural"),
                new VoiceCatalog.Voice(false, "de-DE-KatjaNeural"),
                new VoiceCatalog.Voice(false, "en-US-EmmaMultilingualNeural")));
        assertEquals("tr-TR-AhmetNeural", VoiceCatalog.resolve("tr-TR", "tr-TR-AhmetNeural"));
        assertEquals("tr-TR-AhmetNeural", VoiceCatalog.resolve("tr-TR", "de-DE-KatjaNeural"));
        assertEquals("en-US-EmmaMultilingualNeural", VoiceCatalog.resolve("fr-FR", null));
        assertThrows(UnsupportedOperationException.class,
                () -> Objects.requireNonNull(VoiceCatalog.getVoicesForLang("tr")).clear());
    }

    @Test
    public void silentVoiceIsReplacedByNativeVoiceUntilRetried() {
        VoiceCatalog.setAvailableVoices(Arrays.asList(
                new VoiceCatalog.Voice(false, "pt-BR-FranciscaNeural"),
                new VoiceCatalog.Voice(true, "pt-PT-DuarteNeural"),
                new VoiceCatalog.Voice(false, "pt-PT-RaquelNeural"),
                new VoiceCatalog.Voice(false, "en-US-EmmaMultilingualNeural")));

        VoiceCatalog.setNotResponding("pt-PT-DuarteNeural");
        assertEquals("pt-PT-RaquelNeural", VoiceCatalog.resolveResponding("pt-PT", "pt-PT-DuarteNeural"));
        assertEquals("pt-PT-DuarteNeural", VoiceCatalog.resolve("pt-PT", "pt-PT-DuarteNeural"));

        VoiceCatalog.setNotResponding("pt-PT-RaquelNeural");
        assertEquals("pt-BR-FranciscaNeural", VoiceCatalog.resolveResponding("pt-PT", "pt-PT-DuarteNeural"));
        VoiceCatalog.setNotResponding("pt-BR-FranciscaNeural");
        assertNull(VoiceCatalog.resolveResponding("pt-PT", "pt-PT-DuarteNeural"));

        VoiceCatalog.retrySilentVoices();
        assertEquals("pt-PT-DuarteNeural", VoiceCatalog.resolveResponding("pt-PT", "pt-PT-DuarteNeural"));
    }

    @Test
    public void replacingSnapshotRemovesVoicesMissingFromNewCatalog() {
        VoiceCatalog.setAvailableVoices(Collections.singletonList(
                new VoiceCatalog.Voice(false, "tr-TR-EmelNeural")));
        VoiceCatalog.setAvailableVoices(Collections.singletonList(
                new VoiceCatalog.Voice(false, "en-US-EmmaMultilingualNeural")));
        assertNull(VoiceCatalog.getVoice("tr-TR-EmelNeural"));
        assertEquals("en-US-EmmaMultilingualNeural", VoiceCatalog.resolve("tr-TR", null));
    }
}
