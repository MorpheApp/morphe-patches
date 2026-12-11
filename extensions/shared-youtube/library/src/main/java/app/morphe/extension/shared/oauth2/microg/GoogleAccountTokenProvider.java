/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6189
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.oauth2.microg;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Base64;
import android.util.Patterns;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.GmsCoreSupportPatch;

/**
 * Gets access tokens of other Google apps from MicroG-RE, for the account that is signed in to this app.
 */
@SuppressWarnings("unused")
public final class GoogleAccountTokenProvider {
    private static final String ACCOUNT_TYPE = GmsCoreSupportPatch.getGmsCoreVendorGroupId();
    private static final String OAUTH2_SCOPE = "oauth2:https://www.googleapis.com/auth/youtube";

    /**
     * Options of the MicroG-RE account authenticator to get a token for another app.
     * https://github.com/MorpheApp/MicroG-RE/blob/cbc2b074c55f439a7e877ed8b841c4114b04a529/play-services-core/src/main/java/org/microg/gms/auth/loginservice/AccountAuthenticator.java#L115-L116
     */
    private static final String KEY_OVERRIDE_PACKAGE = "overridePackage";
    private static final String KEY_OVERRIDE_CERTIFICATE = "overrideCertificate";

    /**
     * Email of the last active account that is not incognito.
     */
    @Nullable
    private static volatile String activeAccountName;

    /**
     * If the MicroG-RE consent dialog was shown since the app started.
     */
    private static final AtomicBoolean consentShown = new AtomicBoolean();

    private GoogleAccountTokenProvider() {
    }

    /**
     * Injection point.
     * <p>
     * Called when the app creates the identity of the active account,
     * on a cold start and when the account is switched.
     *
     * @param accountName Email of the account, or 'INCOGNITO_ACCOUNT_NAME' in incognito mode.
     */
    public static void setAccountName(String accountName) {
        // The incognito account name is not an email and is not a MicroG-RE account.
        if (Patterns.EMAIL_ADDRESS.matcher(accountName).matches() && !accountName.equals(activeAccountName)) {
            activeAccountName = accountName;
            Logger.printDebug(() -> "Account name updated: " + maskEmail(accountName));
        }
    }

    static Bundle createOptions(String packageName, String certificate) {
        Bundle options = new Bundle();
        options.putString(KEY_OVERRIDE_PACKAGE, packageName);
        options.putByteArray(KEY_OVERRIDE_CERTIFICATE, Base64.decode(certificate, Base64.DEFAULT));
        return options;
    }

    /**
     * Gets a token from MicroG-RE, which caches it and renews it before it expires.
     * If the user has not allowed the token yet, shows the MicroG-RE consent dialog once per app start.
     * Must be called off the main thread.
     *
     * @return The authorization header value, or null if no account is signed in,
     *         the user has not allowed the token, or the request failed.
     */
    @Nullable
    static String getAuthorization(Bundle options) {
        Utils.verifyOffMainThread();

        String accountName = activeAccountName;
        if (accountName == null) {
            Logger.printDebug(() -> "No signed in account");
            return null;
        }

        try {
            // Without an activity, AccountManager returns the consent dialog intent instead of starting it.
            Bundle result = AccountManager.get(Utils.getContext()).getAuthToken(
                    new Account(accountName, ACCOUNT_TYPE), OAUTH2_SCOPE, options,
                    null, null, null
            ).getResult();
            String token = result.getString(AccountManager.KEY_AUTHTOKEN);
            if (token != null && !token.isEmpty()) {
                return "Bearer " + token;
            }

            Intent consentIntent = result.getParcelable(AccountManager.KEY_INTENT);
            if (consentIntent != null) {
                showConsentDialog(consentIntent, accountName);
            } else {
                Logger.printDebug(() -> "No access token for " + maskEmail(accountName));
            }
        } catch (IOException ex) {
            // Network is not available.
            Logger.printInfo(() -> "Could not get access token", ex);
        } catch (Exception ex) {
            Logger.printException(() -> "getAuthorization failure", ex);
        }
        return null;
    }

    private static void showConsentDialog(Intent intent, String accountName) {
        if (!consentShown.compareAndSet(false, true)) {
            Logger.printDebug(() -> "Access is not allowed for " + maskEmail(accountName));
            return;
        }

        Logger.printDebug(() -> "Asking to allow access for " + maskEmail(accountName));
        Utils.runOnMainThread(() -> {
            Activity activity = Utils.getActivity();
            if (activity == null) {
                consentShown.set(false);
                return;
            }
            activity.startActivity(intent);
        });
    }

    /**
     * morphe@example.com -> mor**e@example.com
     */
    private static String maskEmail(String email) {
        return email.replaceAll("(?<=.{3}).(?=[^@]+@)", "*");
    }
}
