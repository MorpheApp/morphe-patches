/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5671
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.preference.Preference;
import android.util.AttributeSet;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import app.morphe.extension.music.patches.discordrpc.DiscordApi;
import app.morphe.extension.music.patches.discordrpc.DiscordAuth;
import app.morphe.extension.music.patches.discordrpc.DiscordRpcPatch;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.CustomDialog;

/**
 * Logs in to Discord with OAuth2 in a WebView, and logs out.
 */
@SuppressWarnings({"unused", "deprecation"})
public class DiscordAccountPreference extends Preference {

    public DiscordAccountPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        init();
    }

    public DiscordAccountPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    public DiscordAccountPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public DiscordAccountPreference(Context context) {
        super(context);
        init();
    }

    private void init() {
        setSelectable(true);
        setPersistent(false);
        updateSummary();
    }

    private void updateSummary() {
        final String summary;
        if (DiscordAuth.isLoggedIn()) {
            summary = str("morphe_music_discord_rpc_account_summary_logged_in", getUserName());
        } else if (DiscordRpcPatch.isDiscordAppInstalled()) {
            summary = str("morphe_music_discord_rpc_account_summary_discord_app");
        } else {
            summary = str("morphe_music_discord_rpc_account_summary_logged_out");
        }
        setSummary(summary);
    }

    private static String getUserName() {
        String name = Settings.DISCORD_RPC_USER_NAME.get();
        return name.isEmpty() ? "Discord" : name;
    }

    @Override
    protected void onClick() {
        if (!DiscordAuth.isLoggedIn()) {
            showLoginDialog();
            return;
        }

        CustomDialog.create(
                getContext(),
                // Title.
                str("morphe_music_discord_rpc_account_title"),
                // Message.
                str("morphe_music_discord_rpc_account_summary_logged_in", getUserName()),
                // No EditText.
                null,
                // OK button text.
                str("morphe_music_scrobbling_log_out"),
                // OK button action.
                () -> {
                    DiscordAuth.logOut();
                    onLoginChanged();
                    Utils.showToastShort(str("morphe_music_scrobbling_logged_out_toast"));
                },
                // Cancel button action.
                () -> {
                },
                // Neutral button text.
                null,
                // Neutral button action.
                null,
                // Dismiss dialog when onNeutralClick.
                true
        ).first.show();
    }

    private void onLoginChanged() {
        updateSummary();
        DiscordRpcPatch.onLoginChanged();
    }

    // JavaScript is required by the Discord login page.
    @SuppressLint("SetJavaScriptEnabled")
    private void showLoginDialog() {
        Context context = getContext();
        WebView webView;
        try {
            webView = new WebView(context);
        } catch (Exception ex) {
            // WebView is missing or disabled.
            Logger.printException(() -> "Could not create the Discord login WebView", ex);
            return;
        }

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setSaveFormData(false);

        DiscordAuth.Authorization authorization = DiscordAuth.startAuthorization();

        Dialog dialog = new Dialog(context, android.R.style.Theme_DeviceDefault_NoActionBar);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(webView, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        dialog.setOnDismissListener(d -> {
            webView.stopLoading();
            webView.destroy();
        });

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (uri.toString().startsWith(DiscordAuth.REDIRECT_URI)) {
                    dialog.dismiss();
                    completeLogin(authorization, uri);
                    return true;
                }
                if ("https".equals(uri.getScheme())) {
                    return false;
                }
                // Links to other apps.
                try {
                    context.startActivity(new Intent(Intent.ACTION_VIEW, uri));
                } catch (Exception ex) {
                    Logger.printInfo(() -> "Could not open link", ex);
                }
                return true;
            }
        });

        dialog.show();
        webView.loadUrl(authorization.url);
    }

    private void completeLogin(DiscordAuth.Authorization authorization, Uri redirect) {
        Utils.runOnBackgroundThread(() -> {
            try {
                DiscordAuth.completeAuthorization(authorization, redirect);
                try {
                    Settings.DISCORD_RPC_USER_NAME.save(DiscordApi.fetchUserName(
                            Settings.DISCORD_RPC_ACCESS_TOKEN.get()));
                } catch (Exception ex) {
                    // Only the summary shows the name.
                    Logger.printInfo(() -> "Could not fetch the Discord user name", ex);
                }
                Utils.runOnMainThread(() -> {
                    onLoginChanged();
                    Utils.showToastShort(str("morphe_music_discord_rpc_account_summary_logged_in",
                            getUserName()));
                });
            } catch (Exception ex) {
                Logger.printInfo(() -> "Discord login failed", ex);
                Utils.runOnMainThread(() -> Utils.showToastLong(
                        str("morphe_music_discord_rpc_account_login_failed", ex.getMessage())));
            }
        });
    }
}
