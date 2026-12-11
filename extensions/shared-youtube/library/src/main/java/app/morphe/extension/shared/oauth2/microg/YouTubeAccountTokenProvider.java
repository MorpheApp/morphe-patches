/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6189
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.oauth2.microg;

import static app.morphe.extension.shared.StringRef.str;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.accounts.AccountManagerCallback;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Base64;

import java.util.Collections;
import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

@SuppressWarnings("unused")
public class YouTubeAccountTokenProvider extends GoogleAccountTokenProvider {
    private static final String CLIENT_PACKAGE_NAME = "com.google.android.youtube";
    private static final String CLIENT_CERTIFICATION =
            "MIICUjCCAbsCBEk0mH4wDQYJKoZIhvcNAQEEBQAwcDELMAkGA1UEBhMCVVMxCzAJBgNVBAgTAkNBMRYwFAYDVQQHEw1Nb3VudGFpbiBWaWV3MRQwEgYDVQQKEwtHb29nbGUsIEluYzEUMBIGA1UECxMLR29vZ2xlLCBJbmMxEDAOBgNVBAMTB1Vua25vd24wHhcNMDgxMjAyMDIwNzU4WhcNMzYwNDE5MDIwNzU4WjBwMQswCQYDVQQGEwJVUzELMAkGA1UECBMCQ0ExFjAUBgNVBAcTDU1vdW50YWluIFZpZXcxFDASBgNVBAoTC0dvb2dsZSwgSW5jMRQwEgYDVQQLEwtHb29nbGUsIEluYzEQMA4GA1UEAxMHVW5rbm93bjCBnzANBgkqhkiG9w0BAQEFAAOBjQAwgYkCgYEAn0gDGZD5sUcmOE4EU9GPjAu/jcd7JQSksSB8TGxEurwArcZhD6a2qy2oDjPy7vFrJqP2uFua+sqQn/u+s/TJT36BIqeY4OunXO090in6c2X0FRZBWqnBYX3Vg84Zuuigu9iF/BeptL0mQIBRIarbk3fetAATOBQYiC7FIoL8WA0CAwEAATANBgkqhkiG9w0BAQQFAAOBgQBAhmae1jHaQ4Td0GHSJuBzuYzEuZ34teS+njy+l1Aeg98cb6lZwM5gXE/SrG0chM7eIEdsurGb6PIgOv93F61lLY/MiQcI0SFtqERXWSZJ4OnTxLtM9Y2hnbHU/EG8uVhPZOZfQQ0FKf1baIOMFB0Km9HbEZHLKg33kOoMsS2zpA==";
    private static final Map<String, String> cache = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(accountNum));
    private static final AccountManagerCallback<Bundle> OAUTH2_CALLBACK = future -> {
        try {
            Bundle result = future.getResult();
            if (result != null) {
                String email = result.getString(AccountManager.KEY_ACCOUNT_NAME);
                // Same format as 'app.morphe.extension.shared.oauth2.object.AccessTokenData.accessToken'
                String accessToken = result.getString(AccountManager.KEY_AUTHTOKEN);
                if (!TextUtils.isEmpty(email) && !TextUtils.isEmpty(accessToken)) {
                    String oldAccessToken = cache.get(email);
                    if (!accessToken.equals(oldAccessToken)) {
                        cache.put(email, accessToken);
                        Logger.printDebug(() -> "AccessToken updated for " + maskEmail(email));

                        // If there is a previously issued access token, send a token expiration request to MicroG-RE.
                        revokeToken(oldAccessToken);
                    }
                } else {
                    Logger.printDebug(() -> "Email or accessToken is null");
                }
            } else {
                Logger.printDebug(() -> "Failed to generate accessToken");
            }
        } catch (Exception e) {
            Utils.showToastShort(str("morphe_gms_core_remote_auth_failure_denied"));
            Logger.printDebug(() -> "Failed to run callback", e);
        }
    };

    private static boolean isEnabled() {
        // TODO: Restore the Android Reel client and integrate PotHelper into MicroG-RE.
        // return SpoofVideoStreamsPatch.isSpoofingEnabled() && SpoofVideoStreamsPatch.getPreferredClient() == ClientType.ANDROID_REEL;
        return false;
    }

    public static void fetchAuthToken() {
        if (!TextUtils.isEmpty(accountName)) {
            fetchAuthToken(new Account(accountName, ACCOUNT_TYPE));
        }
    }

    public static void fetchAuthToken(Account account) {
        if (!isEnabled()) {
            return;
        }

        try {
            // https://github.com/MorpheApp/MicroG-RE/blob/cbc2b074c55f439a7e877ed8b841c4114b04a529/play-services-core/src/main/java/org/microg/gms/auth/loginservice/AccountAuthenticator.java#L115-L116.
            Bundle options = new Bundle();
            options.putString("overridePackage", CLIENT_PACKAGE_NAME);
            options.putByteArray("overrideCertificate", Base64.decode(CLIENT_CERTIFICATION, Base64.DEFAULT));

            Handler handler = new Handler(Looper.getMainLooper());
            accountManager.getAuthToken(
                    account,
                    OAUTH2_SCOPE,
                    options,
                    Utils.getActivity(),
                    OAUTH2_CALLBACK,
                    handler
            );
        } catch (Exception e) {
            Logger.printException(() -> "Failed to fetch auth token", e);
            OAUTH2_CALLBACK.run(null);
        }
    }

    public static synchronized String getAccessToken() {
        if (!TextUtils.isEmpty(accountName)) {
            String authToken = cache.get(accountName);
            if (!TextUtils.isEmpty(authToken)) {
                return "Bearer " + authToken;
            } else {
                Logger.printDebug(() -> "AccessToken is empty: " + accountName);
            }
        } else {
            Logger.printDebug(() -> "Email is empty");
        }

        return null;
    }

    public static void revokeToken(String oldAccessToken) {
        if (accountManager != null) {
            accountManager.invalidateAuthToken(ACCOUNT_TYPE, oldAccessToken);
        }
    }
}