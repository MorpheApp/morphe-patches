/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static org.junit.Assert.assertSame;

import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.Base64;
import java.util.List;

import app.morphe.extension.shared.TestEnvironment;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.StreamTag;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.StreamTags;
import app.morphe.extension.shared.patches.BaseInAppDownloadsPatch;
import app.morphe.extension.shared.patches.BaseInAppDownloadsPatch.FormatStreamInterface;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;

public class DownloadAudioLanguageTest {

    private record Stream(int itag, String mimeType, String xtags) implements FormatStreamInterface {
        @Override
        public int patch_getItag() {
            return itag;
        }

        @Override
        public String patch_getVideoId() {
            return "pSHVbLPWA28";
        }

        @Override
        public int patch_getWidth() {
            return 0;
        }

        @Override
        public int patch_getHeight() {
            return 0;
        }

        @Override
        public String patch_getMimeType() {
            return mimeType;
        }

        @Override
        public String patch_getXtags() {
            return xtags;
        }
    }

    private static String xtags(String... keyValues) {
        StreamTags.Builder builder = StreamTags.newBuilder();
        for (int i = 0; i < keyValues.length; i += 2) {
            builder.addTags(StreamTag.newBuilder().setKey(keyValues[i]).setValue(keyValues[i + 1]));
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(builder.build().toByteArray());
    }

    private static final String ORIGINAL = xtags("acont", "original", "lang", "en-US");
    private static final String ORIGINAL_STABLE_VOLUME = xtags("acont", "original", "drc", "1", "lang", "en-US");
    private static final String DESCRIPTIVE = xtags("acont", "descriptive", "lang", "en-US");
    private static final String DUBBED = xtags("acont", "dubbed-auto", "lang", "es-US");

    private static final Stream MP4_VIDEO = new Stream(137, "video/mp4", "");
    private static final Stream WEBM_VIDEO = new Stream(248, "video/webm", "");
    private static final Stream DUBBED_AAC = new Stream(140, "audio/mp4", DUBBED);
    private static final Stream ORIGINAL_AAC = new Stream(140, "audio/mp4", ORIGINAL);
    private static final Stream ORIGINAL_OPUS = new Stream(251, "audio/webm", ORIGINAL);

    // Stable volume streams are listed before the normal streams of the same itag.
    private static final List<FormatStreamInterface> STREAMS = List.of(
            MP4_VIDEO,
            WEBM_VIDEO,
            DUBBED_AAC,
            new Stream(251, "audio/webm", DUBBED),
            new Stream(140, "audio/mp4", DESCRIPTIVE),
            new Stream(140, "audio/mp4", ORIGINAL_STABLE_VOLUME),
            ORIGINAL_AAC,
            new Stream(251, "audio/webm", ORIGINAL_STABLE_VOLUME),
            ORIGINAL_OPUS
    );

    @BeforeClass
    public static void bootstrapSettings() {
        TestEnvironment.bootstrap();
    }

    @Before
    public void useOriginalLanguage() {
        SharedYouTubeSettings.DOWNLOAD_AUDIO_LANGUAGE.save(BaseInAppDownloadsPatch.ORIGINAL_AUDIO_LANGUAGE);
    }

    @Test
    public void originalReplacesTheDubTheAppPicked() {
        assertSame(ORIGINAL_AAC,
                BaseInAppDownloadsPatch.selectDownloadAudioStream(DUBBED_AAC, MP4_VIDEO, () -> STREAMS));
        assertSame(ORIGINAL_OPUS,
                BaseInAppDownloadsPatch.selectDownloadAudioStream(DUBBED_AAC, WEBM_VIDEO, () -> STREAMS));
    }

    @Test
    public void defaultTrackIsKeptIfNoTrackIsTheOriginal() {
        Stream onlyTrack = new Stream(140, "audio/mp4", null);
        assertSame(onlyTrack, BaseInAppDownloadsPatch.selectDownloadAudioStream(
                onlyTrack, MP4_VIDEO, () -> List.of(MP4_VIDEO, onlyTrack)));
        assertSame(DUBBED_AAC, BaseInAppDownloadsPatch.selectDownloadAudioStream(
                DUBBED_AAC, MP4_VIDEO, () -> List.of(MP4_VIDEO, DUBBED_AAC)));
    }

    @Test
    public void defaultSettingKeepsTheDub() {
        SharedYouTubeSettings.DOWNLOAD_AUDIO_LANGUAGE.save("");
        assertSame(DUBBED_AAC,
                BaseInAppDownloadsPatch.selectDownloadAudioStream(DUBBED_AAC, MP4_VIDEO, () -> STREAMS));
    }
}
