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
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import app.morphe.extension.music.patches.discordrpc.DiscordApi;
import app.morphe.extension.music.patches.discordrpc.DiscordRpcPatch;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

@SuppressWarnings({"unused", "deprecation"})
public class DiscordTokenPreference extends Preference {

    private static final int STATUS_COLOR_ERROR = 0xFFE53935;
    private static final int STATUS_COLOR_SUCCESS = 0xFF43A047;

    private static final String LOGIN_URL = "https://discord.com/login";
    /**
     * Discord opens the app at this path after the login.
     */
    private static final String LOGGED_IN_PATH = "discord.com/channels";

    /**
     * Reads the token of the logged in web app. Returns an empty string if there is none.
     */
    private static final String READ_TOKEN_SCRIPT = "(function(){try{"
            + "var f=document.createElement('iframe');document.body.appendChild(f);"
            + "var t=f.contentWindow.localStorage.getItem('token');f.remove();"
            + "if(t)return t;"
            + "}catch(e){}"
            + "try{"
            + "var m=webpackChunkdiscord_app.push([[Symbol()],{},e=>{for(let c of Object.values(e.c)){try{if(c.exports?.default?.getToken)return c.exports.default.getToken();}catch(x){}}}]);"
            + "webpackChunkdiscord_app.pop();"
            + "return m||'';"
            + "}catch(e){return '';}})()";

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

    private void saveToken(String token, String toastKey) {
        if (token.isEmpty()) {
            Settings.DISCORD_RPC_TOKEN.resetToDefault();
        } else {
            Settings.DISCORD_RPC_TOKEN.save(token);
        }
        updateSummary();
        DiscordRpcPatch.onTokenChanged();
        Utils.showToastShort(str(toastKey));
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
        LinearLayout.LayoutParams instructionParams = matchWidth();
        instructionParams.bottomMargin = Dim.dp12;
        content.addView(instruction, instructionParams);

        EditText tokenInput = ThemedInput.create(context);
        tokenInput.setHint(str("morphe_music_discord_rpc_token_dialog_hint"));
        if (loggedIn) {
            setText(tokenInput, Settings.DISCORD_RPC_TOKEN.get());
        }
        content.addView(tokenInput, matchWidth());

        TextView status = new TextView(context);
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        status.setVisibility(View.GONE);

        Pair<Dialog, LinearLayout> dialogPair = CustomDialog.create(
                context,
                str("morphe_music_discord_rpc_token_title"),
                null,
                null,
                str("morphe_settings_save"),
                () -> {
                    String token = tokenInput.getText().toString().trim();
                    saveToken(token, token.isEmpty()
                            ? "morphe_music_discord_rpc_token_toast_cleared"
                            : "morphe_music_discord_rpc_token_toast_saved");
                },
                null,
                loggedIn ? str("morphe_music_scrobbling_log_out") : null,
                loggedIn ? () -> saveToken("", "morphe_music_scrobbling_logged_out_toast") : null,
                true
        );

        Button loginButton = CustomDialog.createButton(context, null,
                str("morphe_music_discord_rpc_login_button"),
                () -> showLoginDialog(context, tokenInput, status),
                false, false);

        Button verifyButton = CustomDialog.createButton(context, null,
                str("morphe_music_listenbrainz_token_dialog_verify"),
                () -> verifyToken(tokenInput.getText().toString().trim(), status),
                false, false);

        LinearLayout actionRow = new LinearLayout(context);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams actionRowParams = matchWidth();
        actionRowParams.topMargin = Dim.dp12;
        LinearLayout.LayoutParams leftParams = new LinearLayout.LayoutParams(0, Dim.dp36, 1.0f);
        leftParams.rightMargin = Dim.dp4;
        LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(0, Dim.dp36, 1.0f);
        rightParams.leftMargin = Dim.dp4;
        actionRow.addView(loginButton, leftParams);
        actionRow.addView(verifyButton, rightParams);
        content.addView(actionRow, actionRowParams);

        LinearLayout.LayoutParams statusParams = matchWidth();
        statusParams.topMargin = Dim.dp12;
        content.addView(status, statusParams);

        // CustomDialog layout order: [title, buttonContainer]. Insert custom content before the buttons.
        LinearLayout mainLayout = dialogPair.second;
        mainLayout.addView(content, mainLayout.getChildCount() - 1, matchWidth());

        dialogPair.first.show();
    }

    private static void verifyToken(String token, TextView status) {
        if (token.isEmpty()) {
            showStatus(status, str("morphe_music_discord_rpc_token_status_empty"), STATUS_COLOR_ERROR);
            return;
        }

        showStatus(status, str("morphe_music_discord_rpc_token_status_validating"),
                ThemeUtils.getAppForegroundColor());
        Utils.runOnBackgroundThread(() -> {
            try {
                String userName = DiscordApi.fetchUserName(token);
                Utils.runOnMainThread(() -> showStatus(status,
                        str("morphe_music_discord_rpc_token_status_valid", userName),
                        STATUS_COLOR_SUCCESS));
            } catch (Exception ex) {
                Logger.printDebug(() -> "Discord token verification failed", ex);
                Utils.runOnMainThread(() -> showStatus(status,
                        str("morphe_music_discord_rpc_token_status_invalid", ex.getMessage()),
                        STATUS_COLOR_ERROR));
            }
        });
    }

    /**
     * Opens the Discord login page, and fills in the token of the account once logged in.
     */
    @SuppressLint("SetJavaScriptEnabled")
    private static void showLoginDialog(Context context, EditText tokenInput, TextView status) {
        Dialog dialog = new Dialog(context);
        WebView webView = new WebView(context);
        webView.getSettings().setJavaScriptEnabled(true);
        webView.getSettings().setDomStorageEnabled(true);

        AtomicBoolean found = new AtomicBoolean();
        TokenReceiver receiver = token -> {
            if (token == null) return;
            String cleaned = token.replace("\"", "").trim();
            if (cleaned.isEmpty() || cleaned.equals("null") || !found.compareAndSet(false, true)) {
                return;
            }
            Utils.runOnMainThread(() -> {
                setText(tokenInput, cleaned);
                showStatus(status, str("morphe_music_discord_rpc_token_extracted"), STATUS_COLOR_SUCCESS);
                dialog.dismiss();
            });
        };

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                // Called on a background thread.
                if (!found.get() && request.getUrl().toString().contains("discord.com/api/")) {
                    Map<String, String> headers = request.getRequestHeaders();
                    String authorization = headers.get("Authorization");
                    if (authorization == null) authorization = headers.get("authorization");
                    if (authorization != null && !authorization.startsWith("Basic ")) {
                        receiver.receive(authorization);
                    }
                }
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                super.doUpdateVisitedHistory(view, url, isReload);
                readToken(view, url);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                readToken(view, url);
            }

            private void readToken(WebView view, @Nullable String url) {
                if (!found.get() && url != null && url.contains(LOGGED_IN_PATH)) {
                    view.evaluateJavascript(READ_TOKEN_SCRIPT, receiver::receive);
                }
            }
        });

        dialog.setOnDismissListener(d -> webView.destroy());
        dialog.setContentView(webView);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT);
        }
        webView.loadUrl(LOGIN_URL);
        dialog.show();
    }

    private interface TokenReceiver {
        void receive(@Nullable String token);
    }

    private static LinearLayout.LayoutParams matchWidth() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private static void setText(EditText input, String text) {
        input.setText(text);
        input.setSelection(text.length());
    }

    private static void showStatus(TextView status, CharSequence text, int color) {
        status.setText(text);
        status.setTextColor(color);
        status.setVisibility(View.VISIBLE);
    }
}
