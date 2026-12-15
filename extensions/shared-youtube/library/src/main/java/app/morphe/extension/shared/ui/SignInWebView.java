/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui;

import android.annotation.SuppressLint;
import android.net.Uri;
import android.webkit.WebSettings;

import androidx.annotation.Nullable;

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
}
