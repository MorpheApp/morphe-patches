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

public class CaptionSourceIdentityTest {
    private static final String URL="https://www.youtube.com/api/timedtext?v=P6pcTK0wTYA&lang=en&kind=asr&sig=a%2Bb";
    private static AutoTranslateCaptionsPatch.CaptionTrackInterface track(String code, String url, String vss) {
        return new AutoTranslateCaptionsPatch.CaptionTrackInterface() {
            public String patch_getLanguageCode(){return code;}
            public String patch_getUrl(){return url;}
            public String patch_getVssId(){return vss;}
            public AutoTranslateCaptionsPatch.CaptionTrackInterface patch_copyTranslation(String code,String url,String vss,CharSequence label){throw new AssertionError("Capture never creates a second native track");}
        };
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
