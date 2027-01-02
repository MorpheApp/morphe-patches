/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 *
 * Adapted from vot.js:
 * https://github.com/FOSWLY/vot.js/blob/3de2b0bca243a6ce165cb86826186b09204023d3/packages/core/src/providers/yandex.ts
 * https://github.com/FOSWLY/vot.js/blob/3de2b0bca243a6ce165cb86826186b09204023d3/packages/core/src/providers/votworker.ts
 * https://github.com/FOSWLY/vot.js/blob/3de2b0bca243a6ce165cb86826186b09204023d3/packages/core/src/types/providers/yandex.ts
 *
 * vot.js is distributed under the following license:
 *
 * MIT License
 *
 * Copyright (c) 2024 FOSWLY
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

package app.morphe.extension.youtube.yandex;

import com.google.protobuf.ByteString;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;

import app.morphe.extension.youtube.yandex.YandexTranslation.AudioData;
import app.morphe.extension.youtube.yandex.YandexTranslation.AudioPart;
import app.morphe.extension.youtube.yandex.YandexTranslation.AudioUploadRequest;
import app.morphe.extension.youtube.yandex.YandexTranslation.SessionRequest;
import app.morphe.extension.youtube.yandex.YandexTranslation.StateRequest;
import app.morphe.extension.youtube.yandex.YandexTranslation.StateResponse;
import app.morphe.extension.youtube.yandex.YandexTranslation.TranslateRequest;
import app.morphe.extension.youtube.yandex.YandexTranslation.TranslateResponse;
import app.morphe.extension.youtube.yandex.YandexTranslation.VoiceState;

/**
 * The requests and responses of the video translation of Yandex Browser, which has no public API.
 */
final class YandexProtocol {

    static final String SESSION_PATH = "/session/create";
    static final String STATE_PATH = "/video-translation/cache";
    static final String TRANSLATE_PATH = "/video-translation/translate";
    static final String AUDIO_PATH = "/video-translation/audio";

    static final String PROTOBUF_TYPE = "application/x-protobuf";
    /**
     * The proxy servers send these headers to Yandex, and not the headers of the request.
     */
    static final String PROXY_HEADERS = "X-VOT-Headers";

    private static final String SERVICE = "video-translation";
    private static final int PROTOCOL_VERSION = 2;
    private static final int AUDIO_FORMAT_VERSION = 1;

    enum Progress {
        FAILED,
        FINISHED,
        WAITING,
        PARTLY_FINISHED,
        AUDIO_REQUIRED,
        SIGN_IN_REQUIRED;

        static Progress of(int status) {
            return switch (status) {
                case 1 -> FINISHED;
                case 2, 3 -> WAITING;
                case 5 -> PARTLY_FINISHED;
                case 6 -> AUDIO_REQUIRED;
                case 7 -> SIGN_IN_REQUIRED;
                default -> FAILED;
            };
        }
    }

    record Translation(Progress progress, String id, String audioUrl, int remainingSeconds, String message) {
        static Translation of(TranslateResponse response) {
            return new Translation(Progress.of(response.getStatus()), response.getTranslationId(),
                    response.getAudioUrl(), response.getRemainingSeconds(), response.getMessage());
        }
    }

    enum Availability {
        READY,
        NOT_TRANSLATED,
        FAILED;

        static Availability of(StateResponse response, boolean liveVoice) {
            // A state that is ready has only default values.
            if (liveVoice ? !response.hasLive() : !response.hasRegular()) {
                return NOT_TRANSLATED;
            }
            VoiceState state = liveVoice ? response.getLive() : response.getRegular();
            return switch (state.getState()) {
                case 0 -> READY;
                case 3 -> FAILED;
                default -> NOT_TRANSLATED;
            };
        }
    }

    record Video(String id, long durationMs, String title) {
        String url() {
            return "https://youtu.be/" + id;
        }

        double durationSeconds() {
            return durationMs / 1000.0;
        }
    }

    private YandexProtocol() {
    }

    static SessionRequest sessionRequest(String deviceId) {
        return SessionRequest.newBuilder()
                .setDeviceId(deviceId)
                .setService(SERVICE)
                .build();
    }

    static StateRequest stateRequest(Video video, String sourceLanguage, String targetLanguage) {
        return StateRequest.newBuilder()
                .setVideoUrl(video.url())
                .setDurationSeconds(video.durationSeconds())
                .setSourceLanguage(sourceLanguage)
                .setTargetLanguage(targetLanguage)
                .build();
    }

    static TranslateRequest translateRequest(Video video, String sourceLanguage, String targetLanguage,
                                             boolean liveVoice) {
        return TranslateRequest.newBuilder()
                .setVideoUrl(video.url())
                .setStart(true)
                .setDurationSeconds(video.durationSeconds())
                .setConstantTrue7(true)
                .setSourceLanguage(sourceLanguage)
                .setTargetLanguage(targetLanguage)
                .setConstantTrue15(true)
                .setProtocolVersion(PROTOCOL_VERSION)
                .setLiveVoice(liveVoice)
                .setVideoTitle(video.title())
                .build();
    }

    static AudioUploadRequest audioRequest(Video video, String translationId, String fileId,
                                           int index, int partCount, byte[] part) {
        AudioPart.Builder audio = AudioPart.newBuilder()
                .setData(AudioData.newBuilder().setIndex(index).setBytes(ByteString.copyFrom(part)))
                .setFileId(fileId)
                .setFormatVersion(AUDIO_FORMAT_VERSION);
        if (index == partCount - 1) {
            audio.setPartCount(partCount);
        }
        return AudioUploadRequest.newBuilder()
                .setTranslationId(translationId)
                .setVideoUrl(video.url())
                .setPart(audio)
                .build();
    }

    static String encodeProxyHeaders(Map<String, String> headers) {
        return Base64.getEncoder().encodeToString(
                new JSONObject(headers).toString().getBytes(StandardCharsets.UTF_8));
    }
}
