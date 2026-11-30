/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;
import android.util.Pair;
import android.util.TypedValue;
import android.view.View;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import app.morphe.extension.music.patches.discordrpc.DiscordRpcManager;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

@SuppressWarnings({"unused", "deprecation"})
public class DiscordTokenPreference extends Preference {

    private static final int STATUS_COLOR_ERROR = 0xFFE53935;
    private static final int STATUS_COLOR_SUCCESS = 0xFF43A047;

    public DiscordTokenPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        init();
    }

    public DiscordTokenPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    public DiscordTokenPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public DiscordTokenPreference(Context context) {
        super(context);
        init();
    }

    private void init() {
        setSelectable(true);
        setPersistent(false);
        updateSummary();
    }

    private void updateSummary() {
        setSummary(str(isLoggedIn()
                ? "morphe_music_discord_rpc_token_summary_logged_in"
                : "morphe_music_discord_rpc_token_summary_logged_out"
        ));
    }

    private static boolean isLoggedIn() {
        return !Settings.DISCORD_RPC_TOKEN.get().isBlank();
    }

    @Override
    protected void onClick() {
        showDialog();
    }

    private void showDialog() {
        Context context = getContext();
        final boolean loggedIn = isLoggedIn();

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);

        TextView instruction = new TextView(context);
        instruction.setText(str("morphe_music_discord_rpc_token_dialog_instruction"));
        instruction.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        instruction.setTextColor(ThemeUtils.getAppForegroundColor());
        LinearLayout.LayoutParams instructionParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        instructionParams.bottomMargin = Dim.dp12;
        content.addView(instruction, instructionParams);

        EditText tokenInput = ThemedInput.create(context);
        tokenInput.setHint(str("morphe_music_discord_rpc_token_dialog_hint"));
        if (loggedIn) {
            String currentToken = Settings.DISCORD_RPC_TOKEN.get();
            tokenInput.setText(currentToken);
            tokenInput.setSelection(currentToken.length());
        }
        content.addView(tokenInput, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView status = new TextView(context);
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        status.setTextColor(ThemeUtils.getAppForegroundColor());
        status.setVisibility(View.GONE);

        Pair<Dialog, LinearLayout> dialogPair = CustomDialog.create(
                context,
                str("morphe_music_discord_rpc_token_title"),
                null,
                null,
                str("morphe_settings_save"),
                () -> {
                    String token = tokenInput.getText().toString().trim();
                    if (token.isEmpty()) {
                        Settings.DISCORD_RPC_TOKEN.resetToDefault();
                        updateSummary();
                        DiscordRpcManager.getInstance().onSettingsChanged();
                        Utils.showToastShort(str("morphe_music_discord_rpc_token_toast_cleared"));
                    } else {
                        Settings.DISCORD_RPC_TOKEN.save(token);
                        updateSummary();
                        DiscordRpcManager.getInstance().onSettingsChanged();
                        Utils.showToastShort(str("morphe_music_discord_rpc_token_toast_saved"));
                    }
                },
                null,
                loggedIn ? str("morphe_music_scrobbling_log_out") : null,
                loggedIn ? () -> {
                    Settings.DISCORD_RPC_TOKEN.resetToDefault();
                    updateSummary();
                    DiscordRpcManager.getInstance().onSettingsChanged();
                    Utils.showToastShort(str("morphe_music_scrobbling_logged_out_toast"));
                } : null,
                true
        );

        Dialog dialog = dialogPair.first;
        LinearLayout mainLayout = dialogPair.second;

        Button loginBtn = CustomDialog.createButton(context, null,
                str("morphe_music_discord_rpc_login_button"),
                () -> showWebLoginDialog(context, tokenInput, status),
                false, false);

        Button verifyBtn = CustomDialog.createButton(context, null,
                str("morphe_music_listenbrainz_token_dialog_verify"),
                () -> {
                    String token = tokenInput.getText().toString().trim();
                    if (token.isEmpty()) {
                        showStatus(status, str("morphe_music_discord_rpc_token_status_empty"), STATUS_COLOR_ERROR);
                        return;
                    }
                    showStatus(status, str("morphe_music_discord_rpc_token_status_validating"), ThemeUtils.getAppForegroundColor());
                    Utils.runOnBackgroundThread(() -> {
                        try {
                            DiscordRpcManager.TokenValidation validation = DiscordRpcManager.validateToken(token);
                            Utils.runOnMainThread(() -> {
                                if (validation.valid) {
                                    showStatus(status,
                                            str("morphe_music_discord_rpc_token_status_valid", validation.username),
                                            STATUS_COLOR_SUCCESS);
                                } else {
                                    showStatus(status,
                                            str("morphe_music_discord_rpc_token_status_invalid", validation.message),
                                            STATUS_COLOR_ERROR);
                                }
                            });
                        } catch (Exception ex) {
                            Utils.runOnMainThread(() ->
                                    showStatus(status,
                                            str("morphe_music_discord_rpc_token_status_invalid", ex.getMessage()),
                                            STATUS_COLOR_ERROR));
                        }
                    });
                },
                false, false);

        LinearLayout actionRow = new LinearLayout(context);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams actionRowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        actionRowParams.topMargin = Dim.dp12;
        LinearLayout.LayoutParams leftParams = new LinearLayout.LayoutParams(0, Dim.dp36, 1.0f);
        leftParams.rightMargin = Dim.dp4;
        LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(0, Dim.dp36, 1.0f);
        rightParams.leftMargin = Dim.dp4;
        actionRow.addView(loginBtn, leftParams);
        actionRow.addView(verifyBtn, rightParams);
        content.addView(actionRow, actionRowParams);

        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        statusParams.topMargin = Dim.dp12;
        content.addView(status, statusParams);

        mainLayout.addView(content, mainLayout.getChildCount() - 1,
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));

        dialog.show();
    }

    @SuppressLint("SetJavaScriptEnabled")
    private static void showWebLoginDialog(Context context, EditText tokenInput, TextView status) {
        Dialog webDialog = new Dialog(context);
        WebView webView = new WebView(context);
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);

        AtomicBoolean extracted = new AtomicBoolean(false);

        java.util.function.Consumer<String> deliverToken = raw -> {
            if (raw == null) return;
            String cleaned = raw.replace("\"", "").trim();
            if (cleaned.isEmpty() || "null".equalsIgnoreCase(cleaned) || "undefined".equalsIgnoreCase(cleaned)) {
                return;
            }
            if (extracted.compareAndSet(false, true)) {
                Utils.runOnMainThread(() -> {
                    tokenInput.setText(cleaned);
                    tokenInput.setSelection(cleaned.length());
                    showStatus(status, str("morphe_music_discord_rpc_token_extracted"), STATUS_COLOR_SUCCESS);
                    if (webDialog.isShowing()) {
                        webDialog.dismiss();
                    }
                });
            }
        };

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return false;
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (!extracted.get() && request != null && request.getUrl() != null) {
                    String url = request.getUrl().toString();
                    if (url.contains("discord.com/api/")) {
                        Map<String, String> headers = request.getRequestHeaders();
                        if (headers != null) {
                            String auth = headers.get("Authorization");
                            if (auth == null) auth = headers.get("authorization");
                            if (auth != null && !auth.isBlank() && !auth.startsWith("Basic ")) {
                                deliverToken.accept(auth);
                            }
                        }
                    }
                }
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                super.doUpdateVisitedHistory(view, url, isReload);
                tryExtractFromJs(view, url, deliverToken, extracted);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                tryExtractFromJs(view, url, deliverToken, extracted);
            }
        });

        webDialog.setOnDismissListener(d -> webView.destroy());
        webView.loadUrl("https://discord.com/login");
        webDialog.setContentView(webView);
        if (webDialog.getWindow() != null) {
            webDialog.getWindow().setLayout(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.MATCH_PARENT);
        }
        webDialog.show();
    }

    private static void tryExtractFromJs(
            WebView view,
            String url,
            java.util.function.Consumer<String> deliverToken,
            AtomicBoolean extracted
    ) {
        if (extracted.get() || url == null || !url.contains("discord.com/channels")) {
            return;
        }
        view.evaluateJavascript(
                "(function(){try{" +
                        "var f=document.createElement('iframe');document.body.appendChild(f);" +
                        "var t=f.contentWindow.localStorage.getItem('token');f.remove();" +
                        "if(t)return t;" +
                        "}catch(e){}" +
                        "try{" +
                        "var m=webpackChunkdiscord_app.push([[Symbol()],{},e=>{for(let c of Object.values(e.c)){try{if(c.exports?.default?.getToken)return c.exports.default.getToken();}catch(x){}}}]);" +
                        "webpackChunkdiscord_app.pop();" +
                        "return m||'';" +
                        "}catch(e){return '';}})()",
                deliverToken::accept
        );
    }

    private static void showStatus(TextView status, CharSequence text, int color) {
        status.setText(text);
        status.setTextColor(color);
        status.setVisibility(View.VISIBLE);
    }
}
