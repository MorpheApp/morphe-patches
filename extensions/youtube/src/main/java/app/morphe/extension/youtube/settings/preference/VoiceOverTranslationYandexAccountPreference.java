/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.Preference;
import android.preference.PreferenceManager;
import android.util.AttributeSet;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.SettingsChangeListener;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.yandex.YandexAccount;
import app.morphe.extension.youtube.yandex.YandexSignIn;

/**
 * Signs in to the Yandex account of the live voice, and signs out.
 */
@SuppressWarnings({"unused", "deprecation"})
public class VoiceOverTranslationYandexAccountPreference extends Preference {
    private final SettingsChangeListener listener = new SettingsChangeListener(this::updateUI);

    public VoiceOverTranslationYandexAccountPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        setSelectable(true);
        setPersistent(false);
    }

    private void updateUI() {
        setEnabled(Settings.VOT_ENABLED.get());
        setSummary(getAccountSummary());
    }

    private static String getAccountSummary() {
        if (!YandexAccount.isSignedIn()) {
            return str("morphe_vot_yandex_account_signed_out");
        }
        String name = YandexAccount.getName();
        return name.isEmpty()
                ? str("morphe_vot_yandex_account_signed_in")
                : str("morphe_vot_yandex_account_signed_in_name", name);
    }

    @Override
    protected void onAttachedToHierarchy(PreferenceManager preferenceManager) {
        super.onAttachedToHierarchy(preferenceManager);
        updateUI();
        listener.register();
    }

    @Override
    protected void onPrepareForRemoval() {
        super.onPrepareForRemoval();
        listener.unregister();
    }

    @Override
    protected void onClick() {
        if (!YandexAccount.isSignedIn()) {
            YandexSignIn.show(getContext(), signedIn -> updateUI());
            return;
        }
        new CustomDialog.Builder(getContext())
                .setTitle(str("morphe_vot_yandex_account_title"))
                .setMessage(getAccountSummary() + "\n\n" + str("morphe_vot_yandex_account_sign_out_message"))
                .setOkButton(str("morphe_spoof_video_streams_sign_in_android_vr_dialog_reset"), () -> {
                    YandexAccount.signOut();
                    updateUI();
                    Utils.showToastShort(str("morphe_vot_yandex_account_signed_out_toast"));
                })
                .setCancelButton()
                .show();
    }
}
