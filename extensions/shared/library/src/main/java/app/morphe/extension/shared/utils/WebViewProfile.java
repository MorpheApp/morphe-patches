/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7240
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.utils;

import android.os.Build;
import android.webkit.CookieManager;
import android.webkit.WebStorage;
import android.webkit.WebView;

import androidx.annotation.Nullable;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.util.Arrays;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * A profile of the WebView, with its own cookies and storage. All other WebViews of the app share the default profile.
 * <p>
 * Android has no API for profiles. The androidx library of the app calls them through the interfaces
 * of the support library of the WebView, and the same calls are made here: the WebView gives each interface
 * as an InvocationHandler, which runs the method of the WebView with the same name.
 * <p>
 * The profiles are used on the main thread only, as the androidx library uses them.
 */
public final class WebViewProfile {
    private static final String MULTI_PROFILE_FEATURE = "MULTI_PROFILE";

    private static final String SUPPORT_LIBRARY_GLUE_CLASS = "org.chromium.support_lib_glue.SupportLibReflectionUtil";

    private static final String BOUNDARY_INTERFACE_PACKAGE = "org.chromium.support_lib_boundary.";

    private final String name;

    /**
     * The support library of the WebView.
     */
    private final InvocationHandler webViewFactory;

    private final InvocationHandler profile;

    private final CookieManager cookieManager;

    private WebViewProfile(String name, InvocationHandler webViewFactory, InvocationHandler profile,
                           CookieManager cookieManager) {
        this.name = name;
        this.webViewFactory = webViewFactory;
        this.profile = profile;
        this.cookieManager = cookieManager;
    }

    /**
     * Calls a method of an interface of the support library of the WebView.
     */
    @Nullable
    private static Object call(InvocationHandler handler, String interfaceName, String methodName,
                               Class<?>[] parameterTypes, Object... arguments) throws Exception {
        Method method = Class.forName(BOUNDARY_INTERFACE_PACKAGE + interfaceName)
                .getMethod(methodName, parameterTypes);
        try {
            return handler.invoke(null, method, arguments);
        } catch (Exception ex) {
            throw ex;
        } catch (Throwable throwable) {
            throw new IllegalStateException(throwable);
        }
    }

    /**
     * Main thread only.
     *
     * @return The profile, which is created if it does not exist yet, or null if the WebView has no profiles.
     */
    @Nullable
    public static WebViewProfile getOrCreate(String name) {
        Utils.verifyOnMainThread();
        try {
            // The class loader of the WebView is available since Android 9. Before it, the WebView has no profiles.
            InvocationHandler factory = null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                Class<?> glue = Class.forName(SUPPORT_LIBRARY_GLUE_CLASS, false, WebView.getWebViewClassLoader());
                factory = (InvocationHandler) glue.getDeclaredMethod("createWebViewProviderFactory").invoke(null);
            }
            String[] features = factory == null ? null : (String[]) call(factory,
                    "WebViewProviderFactoryBoundaryInterface", "getSupportedFeatures", new Class<?>[0]);
            if (features == null || !Arrays.asList(features).contains(MULTI_PROFILE_FEATURE)) {
                Logger.printDebug(() -> "The WebView has no profiles");
                return null;
            }

            InvocationHandler store = (InvocationHandler) call(factory,
                    "WebViewProviderFactoryBoundaryInterface", "getProfileStore", new Class<?>[0]);
            InvocationHandler profile = store == null ? null : (InvocationHandler) call(store,
                    "ProfileStoreBoundaryInterface", "getOrCreateProfile",
                    new Class<?>[]{String.class}, name);
            CookieManager cookieManager = profile == null ? null : (CookieManager) call(profile,
                    "ProfileBoundaryInterface", "getCookieManager", new Class<?>[0]);
            return cookieManager == null ? null : new WebViewProfile(name, factory, profile, cookieManager);
        } catch (Exception ex) {
            Logger.printInfo(() -> "Could not use the profiles of the WebView", ex);
            return null;
        }
    }

    public CookieManager getCookieManager() {
        return cookieManager;
    }

    /**
     * Main thread only.
     *
     * @return The storage of the websites, or null if it could not be read.
     */
    @Nullable
    public WebStorage getWebStorage() {
        try {
            return (WebStorage) call(profile, "ProfileBoundaryInterface", "getWebStorage", new Class<?>[0]);
        } catch (Exception ex) {
            Logger.printInfo(() -> "Could not read the storage of the profile " + name, ex);
            return null;
        }
    }

    /**
     * Makes a new WebView use this profile.
     * Called right after the WebView is made, before it loads anything. Main thread only.
     *
     * @return If the WebView uses the profile.
     */
    public boolean setProfileOf(WebView webView) {
        try {
            InvocationHandler provider = (InvocationHandler) call(webViewFactory,
                    "WebViewProviderFactoryBoundaryInterface", "createWebView",
                    new Class<?>[]{WebView.class}, webView);
            if (provider == null) {
                return false;
            }
            call(provider, "WebViewProviderBoundaryInterface", "setProfile",
                    new Class<?>[]{String.class}, name);
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "Could not set the profile " + name, ex);
            return false;
        }
    }
}
