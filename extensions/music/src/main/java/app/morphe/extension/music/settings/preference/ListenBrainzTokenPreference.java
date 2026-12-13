/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/1856
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import app.morphe.extension.music.patches.scrobbling.listenbrainz.ListenBrainz;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;

@SuppressWarnings({"unused", "deprecation"})
public class ListenBrainzTokenPreference extends Preference {

    private static final int STATUS_COLOR_ERROR = 0xFFE53935;
    private static final int STATUS_COLOR_SUCCESS = 0xFF43A047;

    public ListenBrainzTokenPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        init();
    }

    public ListenBrainzTokenPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    public ListenBrainzTokenPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public ListenBrainzTokenPreference(Context context) {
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
                ? "morphe_music_listenbrainz_token_summary_logged_in"
                : "morphe_music_scrobbling_summary_logged_out"
        ));
    }

    private static boolean isLoggedIn() {
        return !Settings.LISTENBRAINZ_USER_TOKEN.get().isBlank();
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

        content.addView(ThemedInput.createInstruction(context,
                str("morphe_music_listenbrainz_token_dialog_instruction")));

        EditText tokenInput = ThemedInput.create(context);
        tokenInput.setHint(str("morphe_music_listenbrainz_token_dialog_hint"));
        if (loggedIn) {
            String currentToken = Settings.LISTENBRAINZ_USER_TOKEN.get();
            tokenInput.setText(currentToken);
            tokenInput.setSelection(currentToken.length());
        }
        content.addView(tokenInput);

        TextView status = ThemedInput.createStatus(context);

        CustomDialog customDialog = new CustomDialog.Builder(context)
                .setTitle(str("morphe_music_listenbrainz_token_title"))
                .setOkButton(str("morphe_settings_save"), () -> {
                    String token = tokenInput.getText().toString().trim();
                    if (token.isEmpty()) {
                        Settings.LISTENBRAINZ_USER_TOKEN.resetToDefault();
                        updateSummary();
                        Utils.showToastShort(str("morphe_music_listenbrainz_token_toast_cleared"));
                    } else {
                        Settings.LISTENBRAINZ_USER_TOKEN.save(token);
                        updateSummary();
                        Utils.showToastShort(str("morphe_music_listenbrainz_token_toast_saved"));
                        Utils.runOnBackgroundThread(() -> {
                            try {
                                ListenBrainz.TokenValidation validation = ListenBrainz.validateToken(token);
                                if (!validation.valid) {
                                    Utils.showToastLong(str("morphe_music_listenbrainz_token_toast_invalid_warning"));
                                }
                            } catch (Exception ex) {
                                Logger.printDebug(() -> "ListenBrainz validateToken failure", ex);
                            }
                        });
                    }
                })
                .setNeutralButton(loggedIn ? str("morphe_music_scrobbling_log_out") : null, loggedIn ? () -> {
                    Settings.LISTENBRAINZ_USER_TOKEN.resetToDefault();
                    updateSummary();
                    Utils.showToastShort(str("morphe_music_scrobbling_logged_out_toast"));
                } : null)
                .build();

        Button getBtn = CustomDialog.createButton(context,
                str("morphe_music_token_dialog_get_token"),
                () -> Utils.openLink("https://listenbrainz.org/profile/"));

        Button verifyBtn = CustomDialog.createButton(context,
                str("morphe_music_listenbrainz_token_dialog_verify"),
                () -> {
                    String token = tokenInput.getText().toString().trim();
                    if (token.isEmpty()) {
                        ThemedInput.showStatus(status,
                                str("morphe_music_listenbrainz_token_status_empty"), STATUS_COLOR_ERROR);
                        return;
                    }
                    ThemedInput.showStatus(status, str("morphe_music_listenbrainz_token_status_validating"),
                            ThemeUtils.getAppForegroundColor());
                    Utils.runOnBackgroundThread(() -> {
                        try {
                            ListenBrainz.TokenValidation validation = ListenBrainz.validateToken(token);
                            Utils.runOnMainThread(() -> {
                                if (validation.valid) {
                                    ThemedInput.showStatus(status,
                                            str("morphe_music_listenbrainz_token_status_valid", validation.userName),
                                            STATUS_COLOR_SUCCESS);
                                } else {
                                    String reason = validation.message != null
                                            ? validation.message
                                            : str("morphe_music_listenbrainz_token_status_invalid_unknown");
                                    ThemedInput.showStatus(status,
                                            str("morphe_music_listenbrainz_token_status_invalid", reason),
                                            STATUS_COLOR_ERROR);
                                }
                            });
                        } catch (Exception ex) {
                            Utils.runOnMainThread(() ->
                                    ThemedInput.showStatus(status,
                                            str("morphe_music_listenbrainz_token_status_failed", ex.getMessage()),
                                            STATUS_COLOR_ERROR));
                        }
                    });
                });

        content.addView(CustomDialog.createButtonRow(context, getBtn, verifyBtn));
        content.addView(status);

        customDialog.addScrollableContent(content);
        customDialog.show();
    }
}
