/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5671
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.discordrpc;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.utils.ActivityUtils;

/**
 * Opens the Discord login page in the browser, and completes the login with its redirect.
 * <p>
 * The login page opens in the browser and not in a WebView of this app, so this app
 * can not see the Discord login page or its cookies, as RFC 8252 asks of native apps:
 * https://www.rfc-editor.org/rfc/rfc8252#section-8.12
 * <p>
 * This activity has no UI and stays below the browser while the login page is open.
 * The redirect arrives at {@link DiscordLoginRedirectActivity}, which brings this activity
 * back to the top. That also closes the Custom Tab of the browser, if it is in the same task.
 * Chrome opens it in a task of its own after its first run screens, and then the task of
 * this activity comes to the front.
 */
@SuppressWarnings({"unused", "deprecation"})
public class DiscordLoginActivity extends Activity {

    /**
     * Makes browsers that support Custom Tabs show the page on top of this app,
     * instead of in the browser app. Other browsers ignore it.
     */
    private static final String EXTRA_CUSTOM_TABS_SESSION = "android.support.customtabs.extra.SESSION";

    private static final String SAVED_LOGIN_PAGE_OPENED = "login_page_opened";

    /**
     * The login activity that waits below the browser.
     */
    private static volatile WeakReference<DiscordLoginActivity> waiting = new WeakReference<>(null);

    private boolean loginPageOpened;

    public static void start(Context context) {
        context.startActivity(new Intent(context, DiscordLoginActivity.class));
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            loginPageOpened = savedInstanceState.getBoolean(SAVED_LOGIN_PAGE_OPENED);
        }
        handleRedirect(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleRedirect(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (isFinishing()) return;

        if (loginPageOpened) {
            // Back from the browser without a redirect, the user canceled.
            Logger.printDebug(() -> "Discord login canceled");
            finish();
            return;
        }
        loginPageOpened = true;
        openLoginPage();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(SAVED_LOGIN_PAGE_OPENED, loginPageOpened);
    }

    @Override
    public void finish() {
        super.finish();
        // This activity has no UI, so it opens and closes without an animation.
        overridePendingTransition(0, 0);
    }

    private void openLoginPage() {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(DiscordAuth.startAuthorization()));
        Bundle extras = new Bundle();
        extras.putBinder(EXTRA_CUSTOM_TABS_SESSION, null);
        intent.putExtras(extras);
        try {
            startActivity(intent);
            waiting = new WeakReference<>(this);
        } catch (ActivityNotFoundException ex) {
            Logger.printInfo(() -> "No browser for the Discord login", ex);
            Utils.showToastLong(str("morphe_discord_rpc_account_no_browser"));
            finish();
        }
    }

    /**
     * Starts the intent from the login activity that waits below the browser, so the intent
     * goes to the task of that activity and brings it to the front.
     *
     * @return If a login activity waits.
     */
    static boolean startFromWaitingActivity(Intent intent) {
        DiscordLoginActivity activity = waiting.get();
        if (!ActivityUtils.isActive(activity)) return false;
        activity.startActivity(intent);
        return true;
    }

    private void handleRedirect(Intent intent) {
        Uri redirect = intent.getData();
        if (redirect == null) return;
        finish();
        completeLogin(redirect);
    }

    /**
     * Exchanges the code of the login redirect for tokens, off the main thread.
     */
    static void completeLogin(Uri redirect) {
        Utils.runOnBackgroundThread(() -> {
            try {
                DiscordAuth.completeAuthorization(redirect);
                try {
                    SharedYouTubeSettings.DISCORD_RPC_USER_NAME.save(DiscordApi.fetchUserName(
                            SharedYouTubeSettings.DISCORD_RPC_ACCESS_TOKEN.get()));
                } catch (Exception ex) {
                    // Only the account summary shows the name.
                    Logger.printInfo(() -> "Could not fetch the Discord user name", ex);
                }
                Utils.runOnMainThread(() -> {
                    DiscordRpcPatch.onLoginChanged();
                    String name = SharedYouTubeSettings.DISCORD_RPC_USER_NAME.get();
                    Utils.showToastShort(str("morphe_discord_rpc_account_summary_logged_in",
                            name.isEmpty() ? "Discord" : name));
                });
            } catch (Exception ex) {
                Logger.printInfo(() -> "Discord login failed", ex);
                Utils.runOnMainThread(() -> Utils.showToastLong(
                        str("morphe_discord_rpc_account_login_failed", ex.getMessage())));
            }
        });
    }
}
