/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5208
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.spoof;

import android.webkit.CookieManager;
import android.webkit.WebStorage;
import android.webkit.WebView;

import androidx.annotation.Nullable;

import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.utils.WebViewProfile;

/**
 * Profiles of the WebView, each with its own cookies and storage, so each web client has its own web sign in:
 * Mobile Web uses the default profile, and Web uses a profile of its own.
 * If the WebView has no profiles, Web uses the default profile, and the web clients share the web sign in.
 * <p>
 * The profiles are used on the main thread only, as the androidx library uses them.
 */
public final class WebViewProfiles {
    /**
     * Profile of the Web client.
     */
    private static final String WEB_PROFILE_NAME = "MorpheWeb";

    /**
     * How long a call off the main thread waits for the main thread to find the profile.
     */
    private static final long MAIN_THREAD_TIMEOUT_MILLISECONDS = 5000;

    /**
     * The profile of Web, or null if it was not found yet, or the WebView has no profiles. Main thread only.
     */
    @Nullable
    private static WebViewProfile webProfile;

    /**
     * The cookies of Web: of its profile, or the default cookies if the WebView has no profiles.
     * Null until the profile is looked for.
     */
    @Nullable
    private static volatile CookieManager webCookieManager;

    private WebViewProfiles() {
    }

    /**
     * Looks for the profile of Web once. Main thread only.
     *
     * @return The cookies of Web.
     */
    private static CookieManager findWebProfile() {
        Utils.verifyOnMainThread();
        CookieManager cookieManager = webCookieManager;
        if (cookieManager != null) {
            return cookieManager;
        }
        WebViewProfile profile = WebViewProfile.getOrCreate(WEB_PROFILE_NAME);
        webProfile = profile;
        cookieManager = profile == null ? CookieManager.getInstance() : profile.getCookieManager();
        webCookieManager = cookieManager;
        return cookieManager;
    }

    /**
     * The cookies of the profile of a web client. Off the main thread, it waits for the main thread
     * the first time.
     *
     * @return The cookies, or null if the WebView is missing or broken,
     *         or the main thread could not find the profile in time.
     */
    @Nullable
    public static CookieManager getCookieManager(ClientType client) {
        try {
            if (client != ClientType.WEB) {
                return CookieManager.getInstance();
            }
            CookieManager cookieManager = webCookieManager;
            if (cookieManager != null) {
                return cookieManager;
            }
            if (Utils.isCurrentlyOnMainThread()) {
                return findWebProfile();
            }
            FutureTask<CookieManager> task = new FutureTask<>(WebViewProfiles::findWebProfile);
            Utils.runOnMainThread(task);
            return task.get(MAIN_THREAD_TIMEOUT_MILLISECONDS, TimeUnit.MILLISECONDS);
        } catch (Exception ex) {
            // WebView is missing or broken.
            Logger.printInfo(() -> "Could not read the cookies of " + client, ex);
            return null;
        }
    }

    /**
     * The storage of the websites of the profile of a web client. Main thread only.
     */
    public static WebStorage getWebStorage(ClientType client) {
        if (client == ClientType.WEB) {
            findWebProfile();
            WebViewProfile profile = webProfile;
            WebStorage storage = profile == null ? null : profile.getWebStorage();
            if (storage != null) {
                return storage;
            }
        }
        return WebStorage.getInstance();
    }

    /**
     * Makes a new WebView use the profile of a web client.
     * Called right after the WebView is made, before it loads anything. Main thread only.
     */
    public static void setProfile(WebView webView, ClientType client) {
        if (client != ClientType.WEB) {
            return;
        }
        findWebProfile();
        WebViewProfile profile = webProfile;
        if (profile != null) {
            profile.setProfileOf(webView);
        }
    }
}
