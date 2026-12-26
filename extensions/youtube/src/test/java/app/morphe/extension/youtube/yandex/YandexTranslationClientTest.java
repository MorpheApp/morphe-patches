/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.yandex;

import static org.junit.Assert.assertEquals;

import com.google.protobuf.ByteString;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

import app.morphe.extension.shared.utils.HashUtils;
import app.morphe.extension.youtube.yandex.YandexTranslation.AudioData;
import app.morphe.extension.youtube.yandex.YandexTranslation.AudioPart;
import app.morphe.extension.youtube.yandex.YandexTranslation.AudioUploadRequest;
import app.morphe.extension.youtube.yandex.YandexTranslation.StateResponse;
import app.morphe.extension.youtube.yandex.YandexTranslation.TranslateRequest;
import app.morphe.extension.youtube.yandex.YandexTranslation.VoiceState;
import app.morphe.extension.youtube.yandex.YandexTranslationClient.Availability;
import app.morphe.extension.youtube.yandex.YandexTranslationClient.Progress;

/**
 * The expected bytes are of requests that the server accepted.
 */
public class YandexTranslationClientTest {
    private static final String VIDEO_URL = "https://youtu.be/aircAruvnKk";

    @Test
    public void signsLikeTheBrowser() {
        assertEquals("6386fcffe4724170489aa84fbf5a54eb2bbdb0b1bc0cad2dfed3d81af0dd4cba",
                YandexTranslationClient.sign("video-translation".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    public void encodesTranslateRequest() {
        assertEquals("1a1c68747470733a2f2f796f7574752e62652f61697263417275766e4b6b280131000000000082914038014202656e7202727578018001029001019a01055469746c65",
                HashUtils.toHex(TranslateRequest.newBuilder()
                        .setVideoUrl(VIDEO_URL)
                        .setStart(true)
                        .setDurationSeconds(1120.5)
                        .setConstantTrue7(true)
                        .setSourceLanguage("en")
                        .setTargetLanguage("ru")
                        .setConstantTrue15(true)
                        .setProtocolVersion(2)
                        .setLiveVoice(true)
                        .setVideoTitle("Title")
                        .build().toByteArray()));
    }

    @Test
    public void encodesAudioPart() {
        assertEquals("0a026964121c68747470733a2f2f796f7574752e62652f61697263417275766e4b6b22130a070801120301020310021a0466696c652001",
                HashUtils.toHex(AudioUploadRequest.newBuilder()
                        .setTranslationId("id")
                        .setVideoUrl(VIDEO_URL)
                        .setPart(AudioPart.newBuilder()
                                .setData(AudioData.newBuilder().setIndex(1)
                                        .setBytes(ByteString.copyFrom(new byte[]{1, 2, 3})))
                                .setPartCount(2)
                                .setFileId("file")
                                .setFormatVersion(1))
                        .build().toByteArray()));
    }

    @Test
    public void stateWithoutFieldsIsReady() throws Exception {
        // An empty regular voice, and a live voice with state 2.
        StateResponse response = StateResponse.parseFrom(new byte[]{0x0A, 0, 0x12, 2, 0x08, 2});
        assertEquals(Availability.READY, Availability.of(response.getRegular()));
        assertEquals(Availability.NOT_TRANSLATED, Availability.of(response.getLive()));
        assertEquals(Availability.FAILED, Availability.of(VoiceState.newBuilder().setState(3).build()));
    }

    @Test
    public void unknownStatusIsFailure() {
        assertEquals(Progress.WAITING, Progress.of(3));
        assertEquals(Progress.AUDIO_REQUIRED, Progress.of(6));
        assertEquals(Progress.FAILED, Progress.of(0));
        assertEquals(Progress.FAILED, Progress.of(99));
    }
}
