/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.yandex;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import app.morphe.extension.shared.utils.HashUtils;
import app.morphe.extension.youtube.yandex.YandexProtocol.Availability;
import app.morphe.extension.youtube.yandex.YandexProtocol.Progress;
import app.morphe.extension.youtube.yandex.YandexProtocol.Video;
import app.morphe.extension.youtube.yandex.YandexTranslation.StateResponse;
import app.morphe.extension.youtube.yandex.YandexTranslation.VoiceState;

/**
 * The expected bytes are of requests that the server accepted.
 */
public class YandexProtocolTest {
    private static final Video VIDEO = new Video("aircAruvnKk", 1_120_500, "Title");

    @Test
    public void signsLikeTheBrowser() {
        assertEquals("6386fcffe4724170489aa84fbf5a54eb2bbdb0b1bc0cad2dfed3d81af0dd4cba",
                YandexBrowser.sign("video-translation".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    public void encodesTranslateRequest() {
        assertEquals("1a1c68747470733a2f2f796f7574752e62652f61697263417275766e4b6b280131000000000082914038014202656e7202727578018001029001019a01055469746c65",
                HashUtils.toHex(YandexProtocol.translateRequest(VIDEO, "en", "ru", true).toByteArray()));
    }

    @Test
    public void encodesAudioPart() {
        assertEquals("0a026964121c68747470733a2f2f796f7574752e62652f61697263417275766e4b6b22130a070801120301020310021a0466696c652001",
                HashUtils.toHex(YandexProtocol.audioRequest(
                        VIDEO, "id", "file", 1, 2, new byte[]{1, 2, 3}).toByteArray()));
    }

    @Test
    public void stateWithoutFieldsIsReady() throws Exception {
        // An empty regular voice, and a live voice with state 2.
        StateResponse response = StateResponse.parseFrom(new byte[]{0x0A, 0, 0x12, 2, 0x08, 2});
        assertEquals(Availability.READY, Availability.of(response, false));
        assertEquals(Availability.NOT_TRANSLATED, Availability.of(response, true));
        assertEquals(Availability.FAILED, Availability.of(
                StateResponse.newBuilder().setRegular(VoiceState.newBuilder().setState(3)).build(), false));
    }

    @Test
    public void unknownStatusIsFailure() {
        assertEquals(Progress.WAITING, Progress.of(3));
        assertEquals(Progress.AUDIO_REQUIRED, Progress.of(6));
        assertEquals(Progress.FAILED, Progress.of(0));
        assertEquals(Progress.FAILED, Progress.of(99));
    }

    @Test
    public void encodesProxyHeaders() {
        // {"A":"b?>"} needs the standard alphabet, not the one for urls.
        assertEquals("eyJBIjoiYj8+In0=", YandexProtocol.encodeProxyHeaders(Map.of("A", "b?>")));
    }
}
