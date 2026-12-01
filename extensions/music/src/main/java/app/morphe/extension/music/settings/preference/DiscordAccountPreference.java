/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5671
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.Preference;
import android.util.AttributeSet;

import app.morphe.extension.music.patches.discordrpc.DiscordAuth;
import app.morphe.extension.music.patches.discordrpc.DiscordLoginActivity;
import app.morphe.extension.music.patches.discordrpc.DiscordRpcPatch;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.ui.CustomDialog;

/**
 * Logs in to Discord with OAuth2 in the browser, and logs out.
 */
@SuppressWarnings({"unused", "deprecation"})
public class DiscordAccountPreference extends Preference {

    /**
     * Updates the summary when the login completes, which happens after the browser closed.
     * Shared preferences keep listeners as weak references, so this field keeps it.
     */
    private final SharedPreferences.OnSharedPreferenceChangeListener accountListener = (preferences, key) -> {
        if (Settings.DISCORD_RPC_REFRESH_TOKEN.key.equals(key)
                || Settings.DISCORD_RPC_USER_NAME.key.equals(key)) {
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
            summary = str("morphe_music_discord_rpc_account_summary_logged_in", getUserName());
        } else if (DiscordRpcPatch.isDiscordAppInstalled()) {
            summary = str("morphe_music_discord_rpc_account_summary_discord_app");
        } else {
            summary = str("morphe_music_discord_rpc_account_summary_logged_out");
        }
        setSummary(summary);
    }

    private static String getUserName() {
        String name = Settings.DISCORD_RPC_USER_NAME.get();
        return name.isEmpty() ? "Discord" : name;
    }

    @Override
    protected void onClick() {
        if (!DiscordAuth.isLoggedIn()) {
            DiscordLoginActivity.start(getContext());
            return;
        }

        CustomDialog.create(
                getContext(),
                // Title.
                str("morphe_music_discord_rpc_account_title"),
                // Message.
                str("morphe_music_discord_rpc_account_summary_logged_in", getUserName()),
                // No EditText.
                null,
                // OK button text.
                str("morphe_music_scrobbling_log_out"),
                // OK button action.
                () -> {
                    DiscordAuth.logOut();
                    onLoginChanged();
                    Utils.showToastShort(str("morphe_music_scrobbling_logged_out_toast"));
                },
                // Cancel button action.
                () -> {
                },
                // Neutral button text.
                null,
                // Neutral button action.
                null,
                // Dismiss dialog when onNeutralClick.
                true
        ).first.show();
    }

    private void onLoginChanged() {
        updateSummary();
        DiscordRpcPatch.onLoginChanged();
    }
}
