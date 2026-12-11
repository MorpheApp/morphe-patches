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
import app.morphe.extension.shared.spoof.SpoofVideoStreamsPatch;

@SuppressWarnings("unused")
public class YouTubeVRAccountTokenProvider extends GoogleAccountTokenProvider {
    private static final String CLIENT_PACKAGE_NAME = "com.google.android.apps.youtube.vr";
    private static final String CLIENT_CERTIFICATION =
            "MIID0TCCArmgAwIBAgIJAJlUIInu1Y1DMA0GCSqGSIb3DQEBBQUAMH8xCzAJBgNVBAYTAlVTMRMwEQYDVQQIDApDYWxpZm9ybmlhMRYwFAYDVQQHDA1Nb3VudGFpbiBWaWV3MRQwEgYDVQQKDAtHb29nbGUgSW5jLjEQMA4GA1UECwwHQW5kcm9pZDEbMBkGA1UEAwwSeW91dHViZV9hbmRyb2lkX3ZyMB4XDTE1MTEyMjE4NTI0NloXDTQzMDQwOTE4NTI0NlowfzELMAkGA1UEBhMCVVMxEzARBgNVBAgMCkNhbGlmb3JuaWExFjAUBgNVBAcMDU1vdW50YWluIFZpZXcxFDASBgNVBAoMC0dvb2dsZSBJbmMuMRAwDgYDVQQLDAdBbmRyb2lkMRswGQYDVQQDDBJ5b3V0dWJlX2FuZHJvaWRfdnIwggEiMA0GCSqGSIb3DQEBAQUAA4IBDwAwggEKAoIBAQDVcevdE6kbCRJx8Xah0Ez1uesbv7WmHWKH00msXGtOAsXSxhnsyVUrzFgPRBX8V9zYVCJ0ynxZm+WPcyjoHOtYaO+6B9OvQhZDtYlApvFc4imVFZQV67WmEIASp+fpjtJzl807qPL0Hk9abvqhZJhosnnxHzPdiFmUFSxQqcG63ApiQTDIGRgTwkQrGVAjegxJ4FAc2EL9Fx5A4f/21dwQ2rEuIZnVic8SFZEDplu5VYrNcrh+p7yOPZALK942YmJ7qe4AwlsaXVE+n/8fO8KajaRpoLl1ueKwBoAAZegLo6vjWrugt+8UBaYU8GTnUEyXqzLDVNjrXLApFPMH50dlAgMBAAGjUDBOMB0GA1UdDgQWBBRcbphM6+R6MDba+1DyncZw8sYksjAfBgNVHSMEGDAWgBRcbphM6+R6MDba+1DyncZw8sYksjAMBgNVHRMEBTADAQH/MA0GCSqGSIb3DQEBBQUAA4IBAQBl04jow0PQT+u+72cKmlBGMxDPUrziF1SxaJYq9Mvm14ex57/A9t1Z3d9LfAe8EAaXmSTUguIXZObOE64rVM6Dbxs5dTXzYgJ2mCb5QOXlLtfC62G0r6zzA7qpRZ3IwPuabe3bELlN+qyPEd2LFTT9yvIR80KkgJE5ZyuH9WOrvK/A8MDDdBv+ajpmAfHFTQlI4EaFsfd1Brg86MFRmONyX0SDmUcY39+2jnlFwtVwcadNwrKolr3e20GBb0CViG0kfqpWaZ9q6h+csY3KUGblJbj2GEvduWJu4aQzOpjhAizMofrASGuP+pknlTIpRQHFrgbjSQnVMWu8MYuAcriG";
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
        return SpoofVideoStreamsPatch.isSpoofingEnabled() && SpoofVideoStreamsPatch.getPreferredClient().supportsOAuth2;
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