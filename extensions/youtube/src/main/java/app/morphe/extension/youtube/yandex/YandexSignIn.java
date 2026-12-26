/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.yandex;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.spoof.ClientType;
import app.morphe.extension.shared.ui.SignInWebView;
import app.morphe.extension.youtube.yandex.YandexAccount.Attempt;

/**
 * Shows the sign in page of Yandex, and takes the code from the address of its last page.
 */
public final class YandexSignIn {

    /**
     * Any other link is opened in the browser.
     */
    private static final String[] SIGN_IN_HOSTS = {
            "yandex.ru",
            "yandex.com",
            "yandex.kz",
            "yandex.by",
            "yandex.uz",
            "yandex.com.tr",
            "yandex.net",
            "ya.ru",
    };

    private final Context context;
    private final Consumer<Boolean> onFinished;
    private final Attempt attempt = Attempt.create();
    private boolean codeReceived;

    private YandexSignIn(Context context, Consumer<Boolean> onFinished) {
        this.context = context;
        this.onFinished = onFinished;
    }

    /**
     * @param onFinished Called on the main thread, with true if the user signed in.
     */
    public static void show(Context context, Consumer<Boolean> onFinished) {
        Utils.verifyOnMainThread();
        ClientType.updateWebsiteVersions();
        new YandexSignIn(context, onFinished).show();
    }

    private void show() {
        WebView webView;
        try {
            webView = new WebView(context);
        } catch (Exception ex) {
            // WebView is missing or disabled.
            Logger.printInfo(() -> "Could not create the WebView of the Yandex sign in", ex);
            Utils.showToastLong(str("morphe_spoof_video_streams_sign_in_mweb_toast_webview_missing"));
            onFinished.accept(false);
            return;
        }

        WebSettings settings = webView.getSettings();
        SignInWebView.applySettings(settings);
        // Sign in pages can refuse the user agent of a WebView.
        settings.setUserAgentString(ClientType.MWEB.getUserAgent());

        Dialog dialog = new Dialog(context, android.R.style.Theme_DeviceDefault_NoActionBar);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(webView, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        Window window = dialog.getWindow();
        if (window != null) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dialog.setOnDismissListener(d -> {
            webView.stopLoading();
            webView.destroy();
            YandexAccount.removeCookies();
            if (!codeReceived) {
                onFinished.accept(false);
            }
        });

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (takeCode(dialog, uri.toString())) {
                    return true;
                }
                if (SignInWebView.isAllowed(uri, SIGN_IN_HOSTS)) {
                    return false;
                }
                try {
                    context.startActivity(new Intent(Intent.ACTION_VIEW, uri));
                } catch (Exception ex) {
                    Logger.printInfo(() -> "Could not open link", ex);
                }
                return true;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                // A redirect that answers a form is not given to shouldOverrideUrlLoading.
                takeCode(dialog, url);
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                // Android can stop the renderer to free memory, which otherwise closes the app.
                Logger.printInfo(() -> "Yandex sign in renderer is gone, crashed: " + detail.didCrash());
                dialog.dismiss();
                return true;
            }
        });

        dialog.show();
        webView.loadUrl(attempt.pageUrl());
    }

    private boolean takeCode(Dialog dialog, String url) {
        if (!YandexAccount.isRedirect(url)) {
            return false;
        }
        if (codeReceived) {
            return true;
        }
        codeReceived = true;
        dialog.dismiss();

        Utils.runOnBackgroundThread(() -> {
            boolean signedIn = false;
            try {
                YandexAccount.completeSignIn(attempt, url);
                signedIn = true;
            } catch (Exception ex) {
                Logger.printInfo(() -> "Yandex sign in failed", ex);
                Utils.showToastLong(str("morphe_vot_yandex_sign_in_failed"));
            }
            final boolean result = signedIn;
            Utils.runOnMainThread(() -> onFinished.accept(result));
        });
        return true;
    }
}
