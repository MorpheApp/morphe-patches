/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 *
 * Adapted from Voice Over Translation web browser extension:
 * https://github.com/ilyhalight/voice-over-translation/blob/d3f4bfa4b0bf3126ebad6dce4e9e066e7dec7796/src/videoHandler/modules/proxyShared.ts
 *
 * Voice Over Translation is distributed under the following license:
 *
 * MIT License
 *
 * Copyright (c) 2021 [sodapng](https://github.com/sodapng/voice-over-translation)
 * Copyright (c) 2022-present ilyhalight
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

/**
 * The proxy servers also give the tracks of Yandex, with another address.
 */
final class YandexAudioProxy {

    private static final String YANDEX_AUDIO_URL = "https://vtrans.s3-private.mds.yandex.net/tts/prod/";
    private static final String PROXY_AUDIO_PATH = "/video-translation/audio-proxy/";

    private YandexAudioProxy() {
    }

    /**
     * @param url Url of a track as Yandex gives it.
     */
    static String audioUrl(String url, String proxyUrl) {
        return url.startsWith(YANDEX_AUDIO_URL)
                ? proxyUrl + PROXY_AUDIO_PATH + url.substring(YANDEX_AUDIO_URL.length())
                : url;
    }
}
