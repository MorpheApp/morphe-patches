/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 *
 * Adapted from vot.js:
 * https://github.com/FOSWLY/vot.js/blob/3de2b0bca243a6ce165cb86826186b09204023d3/packages/shared/src/secure.ts
 * https://github.com/FOSWLY/vot.js/blob/3de2b0bca243a6ce165cb86826186b09204023d3/packages/shared/src/data/config.ts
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

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.Map;

import app.morphe.extension.shared.utils.HashUtils;

/**
 * Signs the requests like Yandex Browser. The constants may have to be updated with new versions of the browser.
 */
final class YandexBrowser {

    static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
            + " (KHTML, like Gecko) Chrome/154.0.0.0 YaBrowser/26.11.0.0 Safari/537.36";
    static final int MAX_AUDIO_PART_BYTES = 5_295_308;

    private static final String VERSION = "26.11.3.960";
    private static final String SIGNING_KEY = "bt8xH3VOlb4mqf0nqAibnDOoiPlXsisf";
    private static final String SIGNATURE_HEADER = "Vtrans-Signature";
    private static final int DEVICE_ID_BYTES = 16;

    private YandexBrowser() {
    }

    static String createDeviceId() {
        byte[] id = new byte[DEVICE_ID_BYTES];
        new SecureRandom().nextBytes(id);
        return HashUtils.toHex(id).toUpperCase(Locale.ROOT);
    }

    /**
     * @return The headers of the request that creates a session.
     */
    static Map<String, String> signedHeaders(byte[] body) {
        return Map.of(SIGNATURE_HEADER, sign(body));
    }

    /**
     * @param secretKey The key of the session that was created for the device id.
     */
    static Map<String, String> signedHeaders(byte[] body, String path, String deviceId, String secretKey) {
        String token = deviceId + ":" + path + ":" + VERSION;
        return Map.of(
                SIGNATURE_HEADER, sign(body),
                "Sec-Vtrans-Sk", secretKey,
                "Sec-Vtrans-Token", sign(token.getBytes(StandardCharsets.UTF_8)) + ":" + token);
    }

    static String sign(byte[] data) {
        return HashUtils.toHex(HashUtils.hmac(HashUtils.HMAC_SHA_256, SIGNING_KEY, data));
    }
}
