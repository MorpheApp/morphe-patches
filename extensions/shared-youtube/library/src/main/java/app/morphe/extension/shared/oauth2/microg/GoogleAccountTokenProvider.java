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
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.Base64;
import android.util.Patterns;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.GmsCoreSupportPatch;

/**
 * Gets access tokens of other Google apps from Morphe MicroG, for the account that is signed in to this app.
 */
public final class GoogleAccountTokenProvider {
    private static final String ACCOUNT_TYPE = GmsCoreSupportPatch.getGmsCoreVendorGroupId();
    private static final String OAUTH2_SCOPE = "oauth2:https://www.googleapis.com/auth/youtube";

    /**
     * Options of the Morphe MicroG account authenticator to get a token for another app.
     * https://github.com/MorpheApp/MicroG-RE/blob/cbc2b074c55f439a7e877ed8b841c4114b04a529/play-services-core/src/main/java/org/microg/gms/auth/loginservice/AccountAuthenticator.java#L115-L116
     */
    private static final String KEY_OVERRIDE_PACKAGE = "overridePackage";
    private static final String KEY_OVERRIDE_CERTIFICATE = "overrideCertificate";

    /**
     * Morphe MicroG renews a token when less than this is left,
     * so a token it gives out is valid for at least this long.
     */
    private static final long MICROG_RENEW_BEFORE_EXPIRY_MILLIS = TimeUnit.MINUTES.toMillis(5);

    /**
     * Lifetime of a newly issued token.
     */
    private static final long TOKEN_LIFETIME_MILLIS = TimeUnit.HOURS.toMillis(1);

    /**
     * Time left unused at the end of the life of a cached token, for the request that uses it.
     */
    private static final long EXPIRY_MARGIN_MILLIS = TimeUnit.MINUTES.toMillis(1);

    /**
     * Preferences of the app, where it saves the account that is signed in.
     */
    private static final String APP_PREFERENCES_NAME = "youtube";

    /**
     * Email of the signed in account, or 'INCOGNITO_ACCOUNT_NAME' in incognito mode.
     * Removed when the user signs out.
     */
    private static final String APP_PREFERENCES_ACCOUNT_NAME_KEY = "user_account";

    /**
     * If the Morphe MicroG consent dialog was shown since the app started.
     */
    private static final AtomicBoolean consentShown = new AtomicBoolean();

    private GoogleAccountTokenProvider() {
    }

    /**
     * @return Email of the account that is signed in to this app,
     *         or null if no account is signed in or the app is in incognito mode.
     */
    @Nullable
    private static String getSignedInAccountName() {
        String accountName = Utils.getContext()
                .getSharedPreferences(APP_PREFERENCES_NAME, Context.MODE_PRIVATE)
                .getString(APP_PREFERENCES_ACCOUNT_NAME_KEY, null);
        // The incognito account name is not an email and is not a Morphe MicroG account.
        return accountName != null && Patterns.EMAIL_ADDRESS.matcher(accountName).matches()
                ? accountName
                : null;
    }

    /**
     * Token of one app, cached so that Morphe MicroG is not asked for it with each video.
     */
    static final class AppToken {
        private final Bundle options;

        /**
         * Account of {@link #token}, or null if no token was given out yet.
         */
        @Nullable
        private String accountName;

        @Nullable
        private String token;

        private long expiresAt;

        AppToken(String packageName, String certificate) {
            options = new Bundle();
            options.putString(KEY_OVERRIDE_PACKAGE, packageName);
            options.putByteArray(KEY_OVERRIDE_CERTIFICATE, Base64.decode(certificate, Base64.DEFAULT));
        }

        /**
         * If the cached token has expired, gets a token from Morphe MicroG.
         * If the user has not allowed the token yet, shows the Morphe MicroG consent dialog once per app start.
         * Must be called off the main thread.
         *
         * @return The authorization header value, or null if no account is signed in,
         *         the user has not allowed the token, or the request failed.
         */
        @Nullable
        synchronized String getAuthorization() {
            Utils.verifyOffMainThread();

            String currentAccountName = getSignedInAccountName();
            if (currentAccountName == null) {
                Logger.printDebug(() -> "No signed in account, or incognito mode");
                return null;
            }

            final long now = System.currentTimeMillis();
            final boolean sameAccount = currentAccountName.equals(accountName);
            if (sameAccount && now < expiresAt) {
                return "Bearer " + token;
            }

            String newToken = requestToken(currentAccountName, options);
            if (newToken == null) {
                return null;
            }

            // Morphe MicroG gives out a stored token until it is about to expire, so its age is not known.
            // A token that differs from the last one of the account was just issued.
            final boolean newlyIssued = sameAccount && !newToken.equals(token);
            final long validMillis = (newlyIssued ? TOKEN_LIFETIME_MILLIS : MICROG_RENEW_BEFORE_EXPIRY_MILLIS)
                    - EXPIRY_MARGIN_MILLIS;
            accountName = currentAccountName;
            token = newToken;
            expiresAt = now + validMillis;
            Logger.printDebug(() -> "Access token cached for " + TimeUnit.MILLISECONDS.toMinutes(validMillis)
                    + " minutes: " + maskEmail(currentAccountName));

            return "Bearer " + newToken;
        }
    }

    /**
     * @return The token, or null if the user has not allowed the token or the request failed.
     */
    @Nullable
    private static String requestToken(String accountName, Bundle options) {
        try {
            // Without an activity, AccountManager returns the consent dialog intent instead of starting it.
            Bundle result = AccountManager.get(Utils.getContext()).getAuthToken(
                    new Account(accountName, ACCOUNT_TYPE), OAUTH2_SCOPE, options,
                    null, null, null
            ).getResult();
            String token = result.getString(AccountManager.KEY_AUTHTOKEN);
            if (token != null && !token.isEmpty()) {
                return token;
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
            Logger.printException(() -> "requestToken failure", ex);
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
