/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6189
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.oauth2.microg;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.content.Context;
import android.os.Bundle;
import android.util.Patterns;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.GmsCoreSupportPatch;

@SuppressWarnings("unused")
public class GoogleAccountTokenProvider {
    protected static final boolean REMOTE_AUTH_ENABLED = GmsCoreSupportPatch.isRemoteAuthEnabled();
    protected static final String ACCOUNT_TYPE = GmsCoreSupportPatch.getGmsCoreVendorGroupId();
    protected static final String YOUTUBE_SCOPE = "https://www.googleapis.com/auth/youtube";
    protected static final String OAUTH2_SCOPE = "oauth2:" + YOUTUBE_SCOPE;

    /**
     * Account recently used to update the access token.
     */
    private static Account account = null;
    /**
     * Account manager for MicroG-RE.
     * If a user opens MicroG-RE and adds an account, the account manager should be updated.
     */
    public static AccountManager accountManager = null;
    /**
     * Number of accounts registered in MicroG-RE.
     */
    public static int accountNum = 0;
    /**
     * Bundle recently used to update the access token.
     */
    private static Bundle options = null;

    /**
     * Email of the currently active account.
     */
    @NonNull
    public static String accountName = "";

    /**
     * Injection point.
     * <p>
     * Called whenever the access token for YouTube or YouTube Music is updated.
     * Extension for the inner class of 'com.google.android.gms:play-services-auth'.
     * See: <a href="https://github.com/jaredrummler/snet-decompiled/blob/b79d4edce3e3bfa92cdfa9c780d803ffa0b4fd08/decompiled/com/google/android/gms/auth/GoogleAuthUtilLight.java#L109-L137">AnonymousClass1</a>.
     */
    public static synchronized void onAccessTokenRequestStart(Account newAccount, String scope, Bundle newOptions, Context context) {
        if (REMOTE_AUTH_ENABLED && newAccount != null && newOptions != null && scope != null && scope.contains(YOUTUBE_SCOPE)) {
            if (!Objects.equals(account, newAccount) && !Objects.equals(options, newOptions)) {
                Logger.printDebug(() -> "New access token request, email: " + maskEmail(newAccount.name));
                Utils.runOnMainThread(() -> onAccessTokenRequestStart(newAccount));
            }
            account = newAccount;
            accountManager = AccountManager.get(context);
            accountNum = accountManager.getAccounts().length;
            options = newOptions;
        }
    }

    private static void onAccessTokenRequestStart(Account newAccount) {
        // YouTubeAccountTokenProvider.fetchAuthToken(newAccount);
        YouTubeVRAccountTokenProvider.fetchAuthToken(newAccount);
    }

    /**
     * Injection point.
     * <p>
     * {@link onAccessTokenRequestStart(Account, String, Bundle, Context)} is called not only during a cold start
     * but also when the account switcher dialog shows.
     * Set the email address of the currently active account in the field.
     * <p>
     * @param newAccountName Current account email (morphe@example.com).
     *                       In Incognito mode, this value is always 'INCOGNITO_ACCOUNT_NAME'.
     */
    public static synchronized void setAccountName(@Nullable String newAccountName) {
        if (newAccountName != null
                // Since 'new Account("INCOGNITO_ACCOUNT_NAME", ACCOUNT_TYPE);' is an invalid account, the email format must be validated.
                && Patterns.EMAIL_ADDRESS.matcher(newAccountName).matches()
                && !accountName.equals(newAccountName)) {
            accountName = newAccountName;

            Logger.printDebug(() -> "Account name updated: " + maskEmail(newAccountName));
        }
    }

    /**
     * morphe@example.com -> m****e@example.com.
     */
    public static String maskEmail(String s) {
        return s.replaceAll("(?<=.{3}).(?=[^@]+@)", "*");
    }
}