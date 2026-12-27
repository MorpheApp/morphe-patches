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
import android.graphics.Bitmap;
import android.net.Uri;
import android.text.InputType;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;

import java.util.concurrent.Callable;
import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.spoof.ClientType;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.SignInWebView;
import app.morphe.extension.youtube.yandex.YandexOAuth.Attempt;

/**
 * Shows the sign-in page of Yandex, and takes the code from the address of its last page.
 * The user can also enter a token, as the page can fail in a WebView, such as with a passkey.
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
     *                   Not called if the user cancels the dialogs before the sign-in page.
     */
    public static void show(Context context, Consumer<Boolean> onFinished) {
        Utils.verifyOnMainThread();
        ClientType.updateWebsiteVersions();
        new CustomDialog.Builder(context)
                .setTitle(str("morphe_vot_yandex_account_title"))
                .setMessage(str("morphe_vot_yandex_account_signed_out"))
                .setOkButton(str("morphe_vot_yandex_sign_in"), () -> new YandexSignIn(context, onFinished).showPage())
                .setNeutralButton(str("morphe_vot_yandex_token_title"), () -> showTokenDialog(context, onFinished))
                .setCancelButton()
                .show();
    }

    private static void showTokenDialog(Context context, Consumer<Boolean> onFinished) {
        EditText editText = new EditText(context);
        editText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        new CustomDialog.Builder(context)
                .setTitle(str("morphe_vot_yandex_token_title"))
                .setMessage(str("morphe_vot_yandex_token_message"))
                .setEditText(editText)
                .setOkButton(str("morphe_vot_yandex_sign_in"), () -> {
                    String text = editText.getText().toString();
                    signIn(() -> YandexAccount.signInWithToken(text), "morphe_vot_yandex_token_invalid", onFinished);
                })
                .setCancelButton()
                .build()
                .showWithKeyboard(editText);
    }

    /**
     * @param action Signs in on a background thread, and returns if it succeeded.
     */
    private static void signIn(Callable<Boolean> action, String failureKey, Consumer<Boolean> onFinished) {
        Utils.runOnBackgroundThread(() -> {
            boolean signedIn = false;
            try {
                signedIn = action.call();
            } catch (Exception ex) {
                Logger.printInfo(() -> "Yandex sign in failed", ex);
            }
            if (!signedIn) {
                Utils.showToastLong(str(failureKey));
            }
            final boolean result = signedIn;
            Utils.runOnMainThread(() -> onFinished.accept(result));
        });
    }

    // A dialog window is not drawn edge to edge, so resizing for the keyboard still applies to it.
    @SuppressWarnings("deprecation")
    private void showPage() {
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

        Dialog dialog = SignInWebView.createDialog(context, webView, d -> {
            YandexAccount.removeCookies();
            if (!codeReceived) {
                onFinished.accept(false);
            }
        });
        Window window = dialog.getWindow();
        if (window != null) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }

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
                SignInWebView.openInBrowser(context, uri);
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
        if (!YandexOAuth.isRedirect(url)) {
            return false;
        }
        if (codeReceived) {
            return true;
        }
        codeReceived = true;
        dialog.dismiss();

        signIn(() -> {
            YandexAccount.completeSignIn(attempt, url);
            return true;
        }, "morphe_vot_yandex_sign_in_failed", onFinished);
        return true;
    }
}
