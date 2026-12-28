/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5751
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.settings.preference.about;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Insets;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.webkit.WebView;
import android.view.animation.PathInterpolator;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;

import androidx.annotation.Nullable;

import java.util.Locale;

import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.theme.ThemeUtils;

/**
 * Displays HTML content as a full screen dialog, the way Morphe itself shows its own. Any links a
 * user taps on are opened in an external browser.
 */
class AboutWebViewDialog extends Dialog {

    @Nullable
    private String htmlContent;

    @Nullable
    private WebView webView;

    /**
     * Shown while a dialog opened before its page was ready waits for the page.
     */
    @Nullable
    private ImageView loadingLogo;

    /**
     * CSS variables with the heights of the system bars, once the window knows them, for a page
     * drawn under them.
     */
    @Nullable
    private String systemBarHeights;

    private boolean pageLoaded;

    @Nullable
    private ObjectAnimator loadingLogoPulse;

    /**
     * If the page is pre-formatted text, such as license notices, which can be zoomed and needs no JavaScript.
     */
    private final boolean zoomableText;

    /**
     * @param htmlContent The page, or null to open the dialog before the page is ready
     *                    and set it later with {@link #setHtmlContent(String)}.
     */
    public AboutWebViewDialog(Context context, @Nullable String htmlContent, boolean zoomableText) {
        super(context, android.R.style.Theme_DeviceDefault_NoActionBar);
        this.htmlContent = htmlContent;
        this.zoomableText = zoomableText;
    }

    /**
     * @return The client driving the page. Override to handle navigation that stays inside the app;
     *         the default sends every link to an external browser.
     */
    protected WebViewClient createWebViewClient() {
        return new AboutLinksWebClient(getContext(), this);
    }

    /**
     * @return If the page opens with the head of a list, see {@link AboutDialogStyle#peopleHeader}.
     */
    protected boolean hasListHeader() {
        return false;
    }

    /**
     * The head of a list takes its band up under the status bar, which the system no longer paints
     * for the window, so the band and the status bar fade in as one. The list itself runs on under
     * the navigation bar, or it would be cut off below the buttons floating over it.
     */
    private boolean drawsUnderSystemBars() {
        return hasListHeader() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R;
    }

    // JS required to hide any broken images. No remote JavaScript is ever loaded.
    @SuppressWarnings("deprecation")
    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE); // Remove default title bar.

        // The window fills the screen, so its own background and the system bars are painted the
        // same color the page is, rather than whatever the device theme happens to be.
        Window window = getWindow();
        if (window != null) {
            final int backgroundColor = ThemeUtils.getAppBackgroundColor();
            window.setBackgroundDrawable(new ColorDrawable(backgroundColor));
            window.setStatusBarColor(backgroundColor);
            window.setNavigationBarColor(backgroundColor);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.setNavigationBarContrastEnforced(true);
            }
            // Dark system bar icons only on a light background.
            window.getDecorView().setSystemUiVisibility(Utils.isDarkModeEnabled()
                    ? 0
                    : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }

        webView = new WebView(getContext());
        webView.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        if (zoomableText) {
            webView.getSettings().setJavaScriptEnabled(false);
            webView.getSettings().setUseWideViewPort(true);
            webView.getSettings().setLoadWithOverviewMode(true);
            webView.getSettings().setSupportZoom(true);
            webView.getSettings().setBuiltInZoomControls(true);
            webView.getSettings().setDisplayZoomControls(false);
        } else {
            webView.setVerticalScrollBarEnabled(false); // Disable the vertical scrollbar.
            webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
            webView.getSettings().setJavaScriptEnabled(true);
        }
        // A WebView paints white until the page is parsed, which flashes as the dialog opens.
        webView.setBackgroundColor(ThemeUtils.getAppBackgroundColor());
        webView.setWebViewClient(createWebViewClient());
        // Faded in after the page is loaded, so its layout is not seen.
        webView.setAlpha(0f);
        FrameLayout content = new FrameLayout(getContext());
        content.addView(webView);
        if (htmlContent == null) {
            loadingLogo = addLoadingLogo(content);
        }
        loadPageWhenReady();

        setContentView(content);
        applyInsetsToContentView();
    }

    /**
     * Shows the page of a dialog that was opened before the page was ready.
     */
    void setHtmlContent(String htmlContent) {
        this.htmlContent = htmlContent;
        loadPageWhenReady();
        hideLoadingLogo();
    }

    /**
     * The pulsing logo of the loading indicator of Morphe Manager. It shows only after a moment,
     * so a page that is ready at once never flashes it.
     */
    private ImageView addLoadingLogo(FrameLayout content) {
        ImageView logo = new ImageView(getContext());
        logo.setImageResource(ResourceUtils.getDrawableIdentifier("morphe_settings_logo"));
        logo.setVisibility(View.INVISIBLE);
        final int size = Dim.dp(180);
        content.addView(logo, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));

        logo.postDelayed(() -> {
            if (loadingLogo != logo) return;

            logo.setVisibility(View.VISIBLE);
            loadingLogoPulse = ObjectAnimator.ofPropertyValuesHolder(logo,
                    PropertyValuesHolder.ofFloat(View.SCALE_X, 0.82f, 1f),
                    PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.82f, 1f),
                    PropertyValuesHolder.ofFloat(View.ALPHA, 0.45f, 1f));
            loadingLogoPulse.setDuration(900);
            // FastOutSlowIn.
            loadingLogoPulse.setInterpolator(new PathInterpolator(0.4f, 0f, 0.2f, 1f));
            loadingLogoPulse.setRepeatMode(ValueAnimator.REVERSE);
            loadingLogoPulse.setRepeatCount(ValueAnimator.INFINITE);
            loadingLogoPulse.start();
        }, 300);

        return logo;
    }

    private void hideLoadingLogo() {
        ImageView logo = loadingLogo;
        if (logo == null) return;

        loadingLogo = null;
        if (loadingLogoPulse != null) {
            loadingLogoPulse.cancel();
            loadingLogoPulse = null;
        }
        logo.animate().alpha(0f).setDuration(150).withEndAction(() -> {
            if (logo.getParent() instanceof ViewGroup parent) {
                parent.removeView(logo);
            }
        });
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (loadingLogoPulse != null) {
            loadingLogoPulse.cancel();
        }
    }

    private void loadPageWhenReady() {
        if (pageLoaded || webView == null || htmlContent == null) return;
        // A page drawn under the system bars waits for their heights, so it never lays out twice.
        if (drawsUnderSystemBars() && systemBarHeights == null) return;

        String page = systemBarHeights == null
                ? htmlContent
                : htmlContent.replaceFirst("<html ", "<html style=\"" + systemBarHeights + "\" ");
        pageLoaded = true;
        webView.loadDataWithBaseURL(null, page, "text/html", "utf-8", null);
        webView.animate().alpha(1f).setStartDelay(100).setDuration(200);
    }

    private void setSystemBarHeights(int statusBarPixels, int navigationBarPixels) {
        final float density = getContext().getResources().getDisplayMetrics().density;
        String heights = String.format(Locale.US,
                "--status-bar-height: %.2fpx; --navigation-bar-height: %.2fpx",
                statusBarPixels / density, navigationBarPixels / density);
        if (heights.equals(systemBarHeights)) return;
        systemBarHeights = heights;

        if (pageLoaded && webView != null) {
            webView.evaluateJavascript("document.documentElement.style.cssText = '" + heights + "';", null);
        } else {
            loadPageWhenReady();
        }
    }

    /**
     * Keeps the page clear of the system bars and the display cutout.
     */
    private void applyInsetsToContentView() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return;

        Window window = getWindow();
        if (window == null) return;

        ViewGroup rootView = (ViewGroup) window.getDecorView()
                .findViewById(android.R.id.content)
                .getParent();

        rootView.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets statusInsets = insets.getInsets(WindowInsets.Type.statusBars());
            Insets navInsets = insets.getInsets(WindowInsets.Type.navigationBars());
            Insets cutoutInsets = insets.getInsets(WindowInsets.Type.displayCutout());

            final boolean underSystemBars = drawsUnderSystemBars();
            v.setPadding(
                    cutoutInsets.left,
                    underSystemBars ? 0 : statusInsets.top,
                    cutoutInsets.right,
                    underSystemBars ? 0 : navInsets.bottom
            );
            if (underSystemBars) {
                setSystemBarHeights(statusInsets.top, navInsets.bottom);
            }
            return insets;
        });
    }
}
