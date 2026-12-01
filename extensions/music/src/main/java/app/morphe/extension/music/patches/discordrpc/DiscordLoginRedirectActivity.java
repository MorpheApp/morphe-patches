/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5671
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.discordrpc;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;

/**
 * Receives the redirect of the Discord login page from the browser,
 * and passes it to {@link DiscordLoginActivity}.
 * <p>
 * Any app can open this activity, so the redirect is only trusted after
 * {@link DiscordAuth#completeAuthorization(Uri)} checks its state.
 */
@SuppressWarnings("unused")
public class DiscordLoginRedirectActivity extends Activity {

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            Uri redirect = getIntent().getData();
            if (redirect != null && redirect.toString().startsWith(DiscordAuth.REDIRECT_URI)) {
                // Returns to the login activity that waits below the browser, and clears the browser
                // if it is in the same task. Without a waiting login activity, such as after this app
                // was stopped, this starts a new login activity that completes the login the same way.
                Intent login = new Intent(this, DiscordLoginActivity.class)
                        .setData(redirect)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                if (!DiscordLoginActivity.startFromWaitingActivity(login)) {
                    startActivity(login);
                }
            } else {
                Logger.printInfo(() -> "Ignoring Discord login redirect: " + redirect);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onCreate failure", ex);
        }
        finish();
    }
}
