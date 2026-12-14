/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5671
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.Preference;
import android.util.AttributeSet;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.discordrpc.DiscordAuth;
import app.morphe.extension.shared.discordrpc.DiscordLoginActivity;
import app.morphe.extension.shared.discordrpc.DiscordRpcPatch;
import app.morphe.extension.shared.discordrpc.DiscordWebViewLogin;
import app.morphe.extension.shared.patches.GmsCoreSupportPatch;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.ui.CustomDialog;

/**
 * Logs in to Discord with OAuth2 in the browser, or in a WebView if root mounted, and logs out.
 */
@SuppressWarnings({"unused", "deprecation"})
public class DiscordAccountPreference extends Preference {

    /**
     * Updates the summary when the login completes, which happens after the browser closed.
     * Shared preferences keep listeners as weak references, so this field keeps it.
     */
    private final SharedPreferences.OnSharedPreferenceChangeListener accountListener = (preferences, key) -> {
        if (SharedYouTubeSettings.DISCORD_RPC_REFRESH_TOKEN.key.equals(key)
                || SharedYouTubeSettings.DISCORD_RPC_USER_NAME.key.equals(key)) {
            updateSummary();
        }
    };

    public DiscordAccountPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        init();
    }

    public DiscordAccountPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    public DiscordAccountPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public DiscordAccountPreference(Context context) {
        super(context);
        init();
    }

    private void init() {
        setSelectable(true);
        setPersistent(false);
        updateSummary();
        Setting.preferences.preferences.registerOnSharedPreferenceChangeListener(accountListener);
    }

    private void updateSummary() {
        final String summary;
        if (DiscordAuth.isLoggedIn()) {
            summary = str("morphe_discord_rpc_account_summary_logged_in", getUserName());
        } else if (DiscordRpcPatch.isDiscordAppInstalled()) {
            summary = str("morphe_discord_rpc_account_summary_discord_app");
        } else {
            summary = str("morphe_discord_rpc_account_summary_logged_out");
        }
        setSummary(summary);
    }

    private static String getUserName() {
        String name = SharedYouTubeSettings.DISCORD_RPC_USER_NAME.get();
        return name.isEmpty() ? "Discord" : name;
    }

    @Override
    protected void onClick() {
        if (!DiscordAuth.isLoggedIn()) {
            if (GmsCoreSupportPatch.isPackageNameOriginal()) {
                // Root mounted, the login activities are not declared in the manifest.
                DiscordWebViewLogin.show(getContext());
            } else {
                DiscordLoginActivity.start(getContext());
            }
            return;
        }

        new CustomDialog.Builder(getContext())
                .setTitle(str("morphe_discord_rpc_account_title"))
                .setMessage(str("morphe_discord_rpc_account_summary_logged_in", getUserName()))
                .setOkButton(str("morphe_discord_rpc_account_log_out"), () -> {
                    DiscordAuth.logOut();
                    onLoginChanged();
                    Utils.showToastShort(str("morphe_discord_rpc_account_logged_out_toast"));
                })
                .setCancelButton(() -> {
                })
                .show();
    }

    private void onLoginChanged() {
        updateSummary();
        DiscordRpcPatch.onLoginChanged();
    }
}
