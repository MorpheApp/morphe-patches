/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6442
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.discordrpc;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Discord login in a WebView, for a root mounted app.
 * <p>
 * A root mounted app uses the manifest of the unpatched app, so {@link DiscordLoginActivity}
 * and {@link DiscordLoginRedirectActivity} are not declared and the browser login can not
 * return to this app. Instead the WebView catches the login redirect.
 */
public final class DiscordWebViewLogin {

    /**
     * Hosts the login can navigate to. Any other link is opened in the browser.
     */
    private static final String[] ALLOWED_HOST_SUFFIXES = {
            "discord.com",
            "discordapp.com",
    };

    private DiscordWebViewLogin() {
    }

    private static boolean isAllowedHost(@Nullable String host) {
        if (host == null) {
            return false;
        }
        for (String suffix : ALLOWED_HOST_SUFFIXES) {
            if (host.equals(suffix) || host.endsWith("." + suffix)) {
                return true;
            }
        }
        return false;
    }

    // JavaScript is required by the Discord login page.
    @SuppressLint("SetJavaScriptEnabled")
    public static void show(Context context) {
        WebView webView;
        try {
            webView = new WebView(context);
        } catch (Exception ex) {
            // WebView is missing or disabled.
            Logger.printException(() -> "Could not create the Discord login WebView", ex);
            Utils.showToastLong(str("morphe_spoof_video_streams_sign_in_mweb_toast_webview_missing"));
            return;
        }

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setSaveFormData(false);
        settings.setSupportMultipleWindows(false);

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
                    DiscordLoginActivity.completeLogin(uri);
                    return true;
                }
                if ("https".equals(uri.getScheme()) && isAllowedHost(uri.getHost())) {
                    return false;
                }
                // Help, terms and other links of the login page.
                try {
                    context.startActivity(new Intent(Intent.ACTION_VIEW, uri));
                } catch (Exception ex) {
                    Logger.printInfo(() -> "Could not open link", ex);
                }
                return true;
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                // All WebViews of the app share the renderer, which Android can stop to free memory.
                // Without this, the app is closed. The login can be started again.
                Logger.printInfo(() -> "Discord login renderer is gone, crashed: " + detail.didCrash());
                dialog.dismiss();
                return true;
            }
        });

        dialog.show();
        webView.loadUrl(DiscordAuth.startAuthorization());
    }
}
