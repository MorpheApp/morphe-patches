/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.preference.Preference;
import android.provider.DocumentsContract;

import java.lang.ref.WeakReference;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.utils.DocumentPicker;

@SuppressWarnings("deprecation")
public final class CustomFontFilePreference extends Preference {
    public static final int READ_FONT_REQUEST_CODE = 0xC001;

    private static WeakReference<CustomFontFilePreference> pendingPreference = new WeakReference<>(null);

    private final StringSetting filePathSetting;
    private final String defaultSummary;

    public CustomFontFilePreference(Context context, StringSetting filePathSetting) {
        super(context);
        this.filePathSetting = filePathSetting;

        setTitle(str(filePathSetting.key + "_title"));
        setKey(filePathSetting.key);

        this.defaultSummary = str(filePathSetting.key + "_summary");
        refreshSummary();

        setOnPreferenceClickListener(preference -> openPicker());
    }

    private boolean openPicker() {
        pendingPreference = new WeakReference<>(this);
        DocumentPicker.open(READ_FONT_REQUEST_CODE, DocumentPicker.MIME_TYPE_ANY,
                "font/ttf",
                "font/otf",
                "application/x-font-ttf",
                "application/x-font-opentype");
        return true;
    }

    public static void handleActivityResult(Context context, int resultCode, Intent data) {
        Uri uri = DocumentPicker.getPickedFile(resultCode, data);
        CustomFontFilePreference preference = pendingPreference.get();
        if (uri == null || preference == null) return;

        if (!DocumentPicker.isFontFileName(DocumentPicker.getFileName(context, uri))) {
            Utils.showToastLong(str("morphe_custom_font_invalid_file"));
            return;
        }

        final int readFlag = data.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION;
        if (readFlag != 0) {
            try {
                context.getContentResolver().takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ex) {
                // Some providers do not support persistable grants.
                Logger.printDebug(() -> "Failed to take persistable URI permission", ex);
            }
        }

        preference.filePathSetting.save(uri.toString());
        preference.refreshSummary();

        // Restart is only needed if custom font rendering is currently active.
        if (Settings.CUSTOM_FONT.get()) {
            AbstractPreferenceFragment.setRestartNeeded();
        }
    }

    private void refreshSummary() {
        String configured = filePathSetting.get().trim();
        if (configured.isBlank()) {
            setSummary(defaultSummary);
            return;
        }

        Uri uri = Uri.parse(configured);
        String friendlyPath = getFriendlyPath(uri, configured);

        setSummary(str("morphe_custom_font_selected_font", friendlyPath));
    }

    private static String getFriendlyPath(Uri uri, String configured) {
        try {
            // SAF providers usually expose a stable document ID such as "primary:Docs/Font.ttf".
            String documentId = DocumentsContract.getDocumentId(uri);
            int colonIndex = documentId.indexOf(':');
            if (colonIndex >= 0 && colonIndex + 1 < documentId.length()) {
                return documentId.substring(colonIndex + 1);
            }
            if (!documentId.isEmpty()) {
                return documentId;
            }
        } catch (Exception ex) {
            // Ignore and fall back to URI path parsing.
            Logger.printDebug(() -> "Failed to parse document ID", ex);
        }

        String tail = uri.getLastPathSegment();
        if (tail == null || tail.isEmpty()) {
            return configured;
        }

        int colonIndex = tail.indexOf(':');
        if (colonIndex >= 0 && colonIndex + 1 < tail.length()) {
            return tail.substring(colonIndex + 1);
        }

        return tail;
    }
}
