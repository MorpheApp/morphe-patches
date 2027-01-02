/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.yandex;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Asks before an import turns on a Yandex voice or a proxy server. The imported settings can be
 * of somebody else, so the user may not know what is sent and to whom.
 */
public final class YandexSettingsImport implements Setting.ImportExportCallback {

    @Override
    public void settingsImported(@Nullable Activity context) {
        YandexVoice voice = Settings.VOT_YANDEX_VOICE.get();
        YandexServer server = Settings.VOT_YANDEX_SERVER.get();
        if (voice == YandexVoice.OFF && server == YandexServer.DIRECT) {
            return;
        }

        // Off until the user confirms, so nothing is sent if the dialog or the app is closed instead.
        Settings.VOT_YANDEX_VOICE.resetToDefault();
        Settings.VOT_YANDEX_SERVER.resetToDefault();
        if (context == null) {
            return;
        }

        new CustomDialog.Builder(context)
                .setTitle(str("morphe_vot_yandex_intro_title"))
                .setMessage(getMessage(voice, server))
                .setOkButton(() -> {
                    Settings.VOT_YANDEX_VOICE.save(voice);
                    Settings.VOT_YANDEX_SERVER.save(server);
                })
                .setCancelButton()
                .show();
    }

    private static String getMessage(YandexVoice voice, YandexServer server) {
        List<String> paragraphs = new ArrayList<>(3);
        if (voice != YandexVoice.OFF) {
            paragraphs.add(str("morphe_vot_yandex_intro_message"));
        }
        if (server != YandexServer.DIRECT) {
            paragraphs.add(Objects.requireNonNull(Settings.VOT_YANDEX_SERVER.userDialogMessage).toString());
        }
        if (server == YandexServer.CUSTOM) {
            paragraphs.add(Settings.VOT_YANDEX_CUSTOM_SERVER.get());
        }
        return String.join("\n\n", paragraphs);
    }

    @Override
    public void settingsExported(@Nullable Activity context) {
    }
}
