/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3851
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import android.content.Context;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/** The input, its texts and its buttons that the endpoint and token dialogs share. */
public final class ThemedInput {

    private static final int STATUS_COLOR_ERROR = 0xFFE53935;
    private static final int STATUS_COLOR_SUCCESS = 0xFF43A047;

    private ThemedInput() {
    }

    public static EditText create(Context context) {
        EditText editText = CustomDialog.createEditText(context);
        editText.setSingleLine(true);
        return editText;
    }

    /** Text above the first input that says what to enter. */
    static TextView createInstruction(Context context, String text) {
        TextView instruction = CustomDialog.createText(context, text, 14);
        instruction.setPadding(0, 0, 0, Dim.dp12);
        return instruction;
    }

    /** The name of the input below it. */
    static TextView createLabel(Context context, String text) {
        TextView label = CustomDialog.createText(context, text, 14);
        label.setPadding(0, Dim.dp12, 0, Dim.dp8);
        return label;
    }

    /** A dimmed note below an input. */
    static TextView createNote(Context context, String text) {
        TextView note = CustomDialog.createSecondaryText(context, text, 12);
        note.setPadding(0, Dim.dp8, 0, 0);
        return note;
    }

    /** Hidden until one of the status methods reports the result of a check. */
    static TextView createStatus(Context context) {
        TextView status = CustomDialog.createText(context, "", 12);
        status.setPadding(0, Dim.dp12, 0, 0);
        status.setVisibility(View.GONE);
        return status;
    }

    static void showProgress(TextView status, CharSequence text) {
        showStatus(status, text, ThemeUtils.getAppForegroundColor());
    }

    static void showSuccess(TextView status, CharSequence text) {
        showStatus(status, text, STATUS_COLOR_SUCCESS);
    }

    static void showError(TextView status, CharSequence text) {
        showStatus(status, text, STATUS_COLOR_ERROR);
    }

    private static void showStatus(TextView status, CharSequence text, int color) {
        status.setText(text);
        status.setTextColor(color);
        status.setVisibility(View.VISIBLE);
    }

    /** Adds a button as wide as the dialog below the inputs. */
    public static void addButton(LinearLayout content, Button button) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Dim.dp36);
        params.topMargin = Dim.dp12;
        content.addView(button, params);
    }
}
