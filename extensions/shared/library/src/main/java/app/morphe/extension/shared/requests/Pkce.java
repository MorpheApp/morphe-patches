/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.requests;

import android.util.Base64;

import java.security.SecureRandom;

import app.morphe.extension.shared.utils.HashUtils;

/**
 * Protects the code of an OAuth2 sign in, since an app can not keep a client secret.
 */
public final class Pkce {

    /**
     * Value of the "code_challenge_method" parameter for {@link #challenge(String)}.
     */
    public static final String CHALLENGE_METHOD = "S256";

    private static final int BASE64_URL_FLAGS = Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING;

    private static final SecureRandom random = new SecureRandom();

    private Pkce() {
    }

    /**
     * @return Random text for a verifier or a state.
     */
    public static String randomText(int byteCount) {
        byte[] bytes = new byte[byteCount];
        random.nextBytes(bytes);
        return Base64.encodeToString(bytes, BASE64_URL_FLAGS);
    }

    public static String challenge(String verifier) {
        return Base64.encodeToString(HashUtils.hash(HashUtils.SHA_256, verifier), BASE64_URL_FLAGS);
    }
}
