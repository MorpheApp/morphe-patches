/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;

/**
 * Helpers of the WebViews that show the sign in page of a website.
 */
public final class SignInWebView {

    private SignInWebView() {
    }

    /**
     * Allows what a sign in page needs, and nothing that would reach the files of the app.
     */
    // JavaScript is required by the sign in pages.
    @SuppressLint("SetJavaScriptEnabled")
    @SuppressWarnings("deprecation")
    public static void applySettings(WebSettings settings) {
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setSaveFormData(false);
        settings.setSupportMultipleWindows(false);
    }

    /**
     * @param listener Called after the WebView is destroyed.
     * @return A fullscreen dialog with the WebView, which is not shown yet.
     */
    public static Dialog createDialog(Context context, WebView webView,
                                      @Nullable DialogInterface.OnDismissListener listener) {
        Dialog dialog = new Dialog(context, android.R.style.Theme_DeviceDefault_NoActionBar);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(webView, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        dialog.setOnDismissListener(d -> {
            webView.stopLoading();
            webView.destroy();
            if (listener != null) {
                listener.onDismiss(d);
            }
        });
        return dialog;
    }

    /**
     * Opens a link that is not part of the sign in, such as help or privacy.
     */
    public static void openInBrowser(Context context, Uri uri) {
        try {
            context.startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (Exception ex) {
            Logger.printInfo(() -> "Could not open link", ex);
        }
    }

    /**
     * @param hostSuffixes Hosts that are allowed with their subdomains, such as "google.com".
     * @return If the link is https and to one of the hosts, which the sign in page opens itself.
     */
    public static boolean isAllowed(@Nullable Uri uri, String[] hostSuffixes) {
        if (uri == null || !"https".equals(uri.getScheme())) {
            return false;
        }
        String host = uri.getHost();
        if (host == null) {
            return false;
        }
        for (String suffix : hostSuffixes) {
            if (host.equals(suffix) || host.endsWith("." + suffix)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Removes the cookies sent to a url, without the cookies of other sites the app may have.
     * Cookies cannot be removed by domain, so each one is replaced with an expired cookie.
     */
    public static void removeCookies(CookieManager cookieManager, String url) {
        String cookies = cookieManager.getCookie(url);
        if (cookies == null) {
            return;
        }
        String host = Uri.parse(url).getHost();
        for (String cookie : cookies.split(";")) {
            final int separator = cookie.indexOf('=');
            String name = (separator < 0 ? cookie : cookie.substring(0, separator)).trim();
            if (name.isEmpty()) {
                continue;
            }
            String expired = name + "=; Max-Age=0; Path=/; Secure";
            // A cookie of the host and a cookie of its parent domains can have the same name.
            cookieManager.setCookie(url, expired);
            if (host != null && !name.startsWith("__Host-")) {
                for (int dot = host.indexOf('.'); dot >= 0; dot = host.indexOf('.', dot + 1)) {
                    String domain = host.substring(dot);
                    if (domain.indexOf('.', 1) < 0) {
                        // Not a top level domain.
                        break;
                    }
                    cookieManager.setCookie(url, expired + "; Domain=" + domain);
                }
                cookieManager.setCookie(url, expired + "; Domain=" + host);
            }
        }
    }
}
