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

import java.util.Objects;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.GmsCoreSupportPatch;

@SuppressWarnings("unused")
public class GoogleAccountTokenProvider {
    protected static final boolean REMOTE_AUTH_ENABLED = GmsCoreSupportPatch.isRemoteAuthEnabled();
    protected static final String ACCOUNT_TYPE = GmsCoreSupportPatch.getGmsCoreVendorGroupId();
    protected static final String OAUTH2_SCOPE = "oauth2:https://www.googleapis.com/auth/youtube";

    public static Account account = null;
    public static AccountManager accountManager = null;
    public static int accountNum = 0;
    public static Bundle options = null;

    /**
     * Injection point.
     * Called whenever the access token for YouTube or YouTube Music is updated.
     */
    public static void onAccessTokenRequestStart(Account newAccount, String scope, Bundle newOptions, Context context) {
        if (REMOTE_AUTH_ENABLED && newAccount != null && newOptions != null) {
            if (!Objects.equals(account, newAccount) && !Objects.equals(options, newOptions)) {
                Logger.printDebug(() -> "new access token request, email: " + newAccount.name + ", scope: " + scope);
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

}