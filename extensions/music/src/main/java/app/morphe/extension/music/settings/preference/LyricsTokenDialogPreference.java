/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2625
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.preference.Preference;
import android.text.InputType;
import android.util.TypedValue;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import app.morphe.extension.music.patches.lyrics.requests.AppleMusicProvider;
import app.morphe.extension.music.patches.lyrics.requests.CaptionsFetcher;
import app.morphe.extension.music.patches.lyrics.requests.DeezerProvider;
import app.morphe.extension.music.patches.lyrics.requests.MusixmatchProvider;
import app.morphe.extension.music.patches.lyrics.requests.SpicyLyricsProvider;
import app.morphe.extension.music.patches.lyrics.requests.SpotifyProvider;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

@SuppressWarnings({"unused", "deprecation"})
public class LyricsTokenDialogPreference extends Preference {

    public interface TokenValidator {
        boolean validate(String token);
    }

    private static final TokenValidator APPLE_VALIDATOR = AppleMusicProvider::validateToken;

    private final String titleRes;
    private final String instructionRes;
    private final String hintRes;
    private final String toastSavedRes;
    private final String toastClearedRes;
    private final String toastInvalidRes;
    private final StringSetting setting;
    private final String getTokenUrl;
    private final boolean multiline;
    private final TokenValidator validator;
    private final String belowHintRes;
    /** Providers that cache credentials of their own have to drop them when the token changes. */
    private Runnable onTokenChanged;
    /** Gets the token by logging in, in place of opening the website in the browser. */
    @Nullable
    private CookieLoginDialog cookieLogin;

    private LyricsTokenDialogPreference(Context context, String titleRes, String instructionRes,
                                        String hintRes, String toastSavedRes, String toastClearedRes, String toastInvalidRes,
                                        StringSetting setting, String getTokenUrl,
                                        boolean multiline, TokenValidator validator,
                                        String belowHintRes) {
        super(context);
        this.titleRes = titleRes;
        this.instructionRes = instructionRes;
        this.hintRes = hintRes;
        this.toastSavedRes = toastSavedRes;
        this.toastClearedRes = toastClearedRes;
        this.toastInvalidRes = toastInvalidRes;
        this.setting = setting;
        this.getTokenUrl = getTokenUrl;
        this.multiline = multiline;
        this.validator = validator;
        this.belowHintRes = belowHintRes;
        setSelectable(true);
        setPersistent(false);
    }

    @Nullable
    private static Dialog activeDialog;

    private void saveToken(String token) {
        setting.save(token);
        if (onTokenChanged != null) onTokenChanged.run();
    }

    private void clearToken() {
        setting.resetToDefault();
        if (onTokenChanged != null) onTokenChanged.run();
    }

    // --- Factory methods ---

    public static LyricsTokenDialogPreference apple(Context context) {
        return new LyricsTokenDialogPreference(context,
                "morphe_music_apple_music_token_title",
                "morphe_music_apple_music_token_dialog_instruction",
                "morphe_music_apple_music_token_dialog_hint",
                "morphe_music_apple_music_token_toast_saved",
                "morphe_music_apple_music_token_toast_cleared",
                "morphe_music_apple_music_token_toast_invalid",
                Settings.APPLE_MUSIC_TOKEN,
                "https://music.apple.com",
                false,
                APPLE_VALIDATOR,
                "morphe_music_apple_token_optional_hint");
    }

    public static LyricsTokenDialogPreference spotify(Context context) {
        LyricsTokenDialogPreference preference = new LyricsTokenDialogPreference(context,
                "morphe_music_spotify_token_title",
                "morphe_music_spotify_token_dialog_instruction",
                "morphe_music_spotify_token_dialog_hint",
                "morphe_music_spotify_token_toast_saved",
                "morphe_music_spotify_token_toast_cleared",
                "morphe_music_spotify_token_toast_invalid",
                Settings.SPOTIFY_TOKEN,
                "https://open.spotify.com",
                false,
                SpotifyProvider::validateToken,
                null);
        preference.onTokenChanged = SpotifyProvider::invalidateToken;
        preference.cookieLogin = new CookieLoginDialog(
                "morphe_music_spotify_login_title",
                "morphe_music_spotify_login_confirm",
                "https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F",
                "sp_dc",
                ".spotify.com",
                "https://open.spotify.com",
                "https://accounts.spotify.com",
                "https://www.spotify.com");
        return preference;
    }

    public static LyricsTokenDialogPreference youtube(Context context) {
        return new LyricsTokenDialogPreference(context,
                "morphe_music_youtube_cookies_title",
                "morphe_music_youtube_cookies_dialog_instruction",
                "morphe_music_youtube_cookies_dialog_hint",
                "morphe_music_youtube_cookies_toast_saved",
                "morphe_music_youtube_cookies_toast_cleared",
                "morphe_music_youtube_cookies_toast_invalid",
                Settings.LYRICS_CAPTION_COOKIES,
                "https://youtube.com",
                true,
                CaptionsFetcher::validateYouTubeCookies,
                null);
    }

    public static LyricsTokenDialogPreference deezer(Context context) {
        return new LyricsTokenDialogPreference(context,
                "morphe_music_deezer_arl_title",
                "morphe_music_deezer_arl_dialog_instruction",
                "morphe_music_deezer_arl_dialog_hint",
                "morphe_music_deezer_arl_toast_saved",
                "morphe_music_deezer_arl_toast_cleared",
                "morphe_music_deezer_arl_toast_invalid",
                Settings.DEEZER_ARL,
                "https://www.deezer.com",
                false,
                DeezerProvider::validateArl,
                null);
    }

    public static LyricsTokenDialogPreference spicy(Context context) {
        return new LyricsTokenDialogPreference(context,
                "morphe_music_spicylyrics_key_title",
                "morphe_music_spicylyrics_key_dialog_instruction",
                "morphe_music_spicylyrics_key_dialog_hint",
                "morphe_music_spicylyrics_key_toast_saved",
                "morphe_music_spicylyrics_key_toast_cleared",
                "morphe_music_spicylyrics_key_toast_invalid",
                Settings.SPICY_LYRICS_KEY,
                "https://developers.spicylyrics.org/catalog",
                false,
                SpicyLyricsProvider::validateKey,
                "morphe_music_spicylyrics_key_optional_hint");
    }

    public static LyricsTokenDialogPreference musixmatch(Context context) {
        LyricsTokenDialogPreference preference = new LyricsTokenDialogPreference(context,
                "morphe_music_musixmatch_token_title",
                "morphe_music_musixmatch_token_dialog_instruction",
                "morphe_music_musixmatch_token_dialog_hint",
                "morphe_music_musixmatch_token_toast_saved",
                "morphe_music_musixmatch_token_toast_cleared",
                "morphe_music_musixmatch_token_toast_invalid",
                Settings.MUSIXMATCH_TOKEN,
                "https://www.musixmatch.com",
                false,
                MusixmatchProvider::validateToken,
                "morphe_music_musixmatch_token_optional_hint");
        preference.onTokenChanged = MusixmatchProvider::invalidateToken;
        return preference;
    }

    @Override
    protected void onClick() {
        showDialog(null);
    }

    /**
     * Saves the token after the validator accepts it, or clears the saved token if it is empty.
     */
    private void saveEnteredToken(String token, @Nullable Runnable onDismissed) {
        if (token.isEmpty()) {
            clearToken();
            Utils.showToastShort(str(toastClearedRes));
            if (onDismissed != null) onDismissed.run();
        } else if (validator != null) {
            Utils.runOnBackgroundThread(() -> {
                boolean valid = validator.validate(token);
                Utils.runOnMainThread(() -> {
                    if (!valid) {
                        Utils.showToastShort(str(toastInvalidRes));
                        if (onDismissed != null) onDismissed.run();
                        return;
                    }
                    saveToken(token);
                    Utils.showToastShort(str(toastSavedRes));
                    if (onDismissed != null) onDismissed.run();
                });
            });
        } else {
            saveToken(token);
            Utils.showToastShort(str(toastSavedRes));
            if (onDismissed != null) onDismissed.run();
        }
    }

    public void showDialog(@Nullable Runnable onDismissed) {
        Context context = getContext();
        if (context instanceof Activity activity
                && (activity.isFinishing() || activity.isDestroyed())) {
            if (onDismissed != null) {
                onDismissed.run();
            }
            return;
        }
        if (activeDialog != null && activeDialog.isShowing()) {
            return;
        }

        final String storedToken = setting.get();
        final boolean configured = !storedToken.isBlank();

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);

        TextView instruction = new TextView(context);
        instruction.setText(str(instructionRes));
        instruction.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        instruction.setTextColor(ThemeUtils.getAppForegroundColor());
        LinearLayout.LayoutParams instructionParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        instructionParams.bottomMargin = Dim.dp12;
        content.addView(instruction, instructionParams);

        EditText tokenInput = ThemedInput.create(context);
        tokenInput.setHint(str(hintRes));
        tokenInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        if (multiline) {
            tokenInput.setSingleLine(false);
            tokenInput.setMinLines(3);
            // A full cookie string is long. Scroll inside the field
            // so the dialog buttons are not pushed off the screen.
            tokenInput.setMaxLines(6);
            tokenInput.setVerticalScrollBarEnabled(true);
        }
        if (configured) {
            tokenInput.setText(storedToken);
            tokenInput.setSelection(storedToken.length());
        }
        content.addView(tokenInput, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        if (belowHintRes != null) {
            TextView belowHint = new TextView(context);
            belowHint.setText(str(belowHintRes));
            belowHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            belowHint.setTextColor(ThemeUtils.getAppForegroundColor() & 0xAAFFFFFF);
            LinearLayout.LayoutParams belowHintParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            belowHintParams.topMargin = Dim.dp8;
            content.addView(belowHint, belowHintParams);
        }

        CustomDialog customDialog = new CustomDialog.Builder(context)
                .setTitle(str(titleRes))
                .setOkButton(str("morphe_settings_save"),
                        () -> saveEnteredToken(tokenInput.getText().toString().trim(), onDismissed))
                .setNeutralButton(str("morphe_music_scrobbling_log_out"), configured ? () -> {
                    clearToken();
                    Utils.showToastShort(str(toastClearedRes));
                    if (onDismissed != null) onDismissed.run();
                } : null)
                .build();

        Dialog dialog = customDialog.getDialog();

        final CookieLoginDialog login = cookieLogin;
        if (login != null) {
            Button loginBtn = CustomDialog.createButton(context,
                    str("morphe_music_token_dialog_log_in"),
                    () -> login.show(context, token -> {
                        // Saves the token as if it was pasted.
                        dialog.dismiss();
                        saveEnteredToken(token, onDismissed);
                    }));

            LinearLayout.LayoutParams loginParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Dim.dp36);
            loginParams.topMargin = Dim.dp12;
            content.addView(loginBtn, loginParams);
        } else if (getTokenUrl != null) {
            Button getTokenBtn = CustomDialog.createButton(context,
                    str("morphe_music_token_dialog_get_token"),
                    () -> ThemedInput.openInBrowser(context, getTokenUrl, "Get token button"));

            LinearLayout.LayoutParams getTokenParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Dim.dp36);
            getTokenParams.topMargin = Dim.dp12;
            content.addView(getTokenBtn, getTokenParams);
        }

        customDialog.addContent(content,
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));

        activeDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (activeDialog == d) {
                activeDialog = null;
            }
        });
        try {
            dialog.show();
        } catch (WindowManager.BadTokenException ex) {
            Logger.printDebug(() -> "Could not show the token dialog", ex);
            activeDialog = null;
        }
    }
}
