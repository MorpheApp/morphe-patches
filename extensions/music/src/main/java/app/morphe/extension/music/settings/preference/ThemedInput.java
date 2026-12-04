/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3851
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.EditText;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/** The single line input the endpoint and token dialogs share. */
public final class ThemedInput {

    private ThemedInput() {
    }

    public static EditText create(Context context) {
        EditText editText = CustomDialog.createEditText(context);
        editText.setSingleLine(true);
        editText.setTextColor(ThemeUtils.getAppForegroundColor());
        editText.setPadding(Dim.dp12, Dim.dp8, Dim.dp12, Dim.dp8);
        return editText;
    }

    /** @param tag Names the caller in the log, since every dialog opens a different page. */
    public static void openInBrowser(Context context, String url, String tag) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
        } catch (Exception ex) {
            Logger.printDebug(() -> tag + " failure", ex);
        }
    }
}
