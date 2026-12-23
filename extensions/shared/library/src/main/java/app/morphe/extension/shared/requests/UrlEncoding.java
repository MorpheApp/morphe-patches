/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.requests;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;

/**
 * URL encoding with UTF-8. The Java methods with a Charset parameter need API 33, and the ones with
 * the name of a charset declare an exception that is never thrown for UTF-8.
 */
@SuppressWarnings("CharsetObjectCanBeUsed")
public final class UrlEncoding {

    private static final String UTF_8 = "UTF-8";

    private UrlEncoding() {
    }

    public static String encode(String value) {
        try {
            return URLEncoder.encode(value, UTF_8);
        } catch (UnsupportedEncodingException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /**
     * @throws IllegalArgumentException If the value has a percent sign without a valid code.
     */
    public static String decode(String value) {
        try {
            return URLDecoder.decode(value, UTF_8);
        } catch (UnsupportedEncodingException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
