/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.preference.Preference;
import android.text.InputType;
import android.util.AttributeSet;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;

import app.morphe.extension.music.patches.lyrics.derive.QuickLRCClient;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.CustomDialog;

/**
 * The key for the service that transcribes or time-aligns the lyrics of the current track, opened
 * from its row in the lyrics service list.
 */
@SuppressWarnings({"unused", "deprecation"})
public class LyricsTranscribeKeyPreference extends Preference {

    private static final String DASHBOARD_URL = "https://quicklrc.com/dashboard";

    public LyricsTranscribeKeyPreference(Context context, AttributeSet attrs, int defStyleAttr,
            int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        init();
    }

    public LyricsTranscribeKeyPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    public LyricsTranscribeKeyPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public LyricsTranscribeKeyPreference(Context context) {
        super(context);
        init();
    }

    private void init() {
        setSelectable(true);
        setPersistent(false);
        updateSummary();
    }

    @SuppressWarnings("ConstantValue")
    private void updateSummary() {
        final String key = Settings.LYRICS_TRANSCRIBE_KEY.get();
        setSummary(key == null || key.trim().isEmpty()
                ? str("morphe_music_lyrics_transcribe_key_summary")
                : str("morphe_music_lyrics_transcribe_key_set_summary"));
    }

    @Override
    protected void onClick() {
        showDialog();
    }

    /** Opens the key dialog; {@code onSaved} runs once a key the service accepted was stored. */
    void showDialog() {
        showKeyDialog(getContext(), null);
    }

    @SuppressWarnings("ConstantValue")
    static void showKeyDialog(Context context, @Nullable Runnable onSaved) {
        if (!(context instanceof Activity activity)
                || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }

        final String stored = Settings.LYRICS_TRANSCRIBE_KEY.get();
        final boolean configured = stored != null && !stored.trim().isEmpty();

        final LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);

        content.addView(ThemedInput.createInstruction(context,
                str("morphe_music_lyrics_transcribe_key_dialog_instruction")));

        final EditText keyInput = ThemedInput.create(context);
        keyInput.setHint("qlrc_...");
        keyInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        if (configured) {
            keyInput.setText(stored);
            keyInput.setSelection(stored.length());
        }
        content.addView(keyInput);

        ThemedInput.addButton(content, CustomDialog.createButton(context,
                str("morphe_music_token_dialog_get_token"),
                () -> Utils.openLink(DASHBOARD_URL)));

        final CustomDialog customDialog = new CustomDialog.Builder(context)
                .setTitle(str("morphe_music_lyrics_transcribe_key_title"))
                .setOkButton(str("morphe_settings_save"), () -> {
                    final String key = keyInput.getText().toString().trim();
                    if (key.isEmpty()) {
                        // Saving nothing clears it, which is also what the reset button does.
                        Settings.LYRICS_TRANSCRIBE_KEY.resetToDefault();
                        Utils.showToastShort(str("morphe_music_lyrics_transcribe_key_cleared"));
                        return;
                    }
                    // Checked before storing: a key that the service refuses is worth learning
                    // about now rather than at the next track, and the check costs no credit.
                    QuickLRCClient.checkKey(key, result -> {
                        if (result == QuickLRCClient.KeyCheck.REJECTED) {
                            Utils.showToastShort(
                                    str("morphe_music_lyrics_transcribe_key_rejected"));
                            return;
                        }
                        Settings.LYRICS_TRANSCRIBE_KEY.save(key);
                        Utils.showToastShort(str("morphe_music_lyrics_transcribe_key_saved"));
                        if (onSaved != null) {
                            onSaved.run();
                        }
                    });
                })
                .setNeutralButton(str("morphe_settings_reset"), () -> {
                    Settings.LYRICS_TRANSCRIBE_KEY.resetToDefault();
                    keyInput.setText("");
                    Utils.showToastShort(str("morphe_music_lyrics_transcribe_key_cleared"));
                })
                .keepOpenOnNeutralClick()
                .build();

        customDialog.addScrollableContent(content);

        try {
            customDialog.show();
        } catch (WindowManager.BadTokenException ex) {
            Logger.printDebug(() -> "Transcribe key dialog could not be shown", ex);
        }
    }
}
