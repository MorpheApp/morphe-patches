/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6876
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Dialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.ContextThemeWrapper;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.CustomDialog;

/**
 * Tells users of MicroG 7 and older to install the new MicroG, instead of opening the app.
 * <p>
 * This is not a dialog of the main activity, because without MicroG the app closes
 * its own activities within a second of launch, and the dialog with them.
 */
public class OldMicroGActivity extends Activity {

    @Nullable
    private Dialog dialog;

    /**
     * Closes the app and shows only this activity, in a new process.
     * The main activity must not continue, because it fails in many ways without MicroG.
     */
    static void replaceApp(Activity mainActivity) {
        // Not started from the main activity, because YouTube overrides startActivity()
        // with code that does not work until the main activity is created.
        mainActivity.getApplicationContext().startActivity(
                Intent.makeRestartActivityTask(new ComponentName(mainActivity, OldMicroGActivity.class)));
        // In YouTube Music this activity has its own task. Unless the main activity is finished,
        // Android opens it again below this activity, which closes and opens the app endlessly.
        mainActivity.finish();
        System.exit(0);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            // The window of this activity has the old platform theme, as it must be translucent.
            Context context = new ContextThemeWrapper(this, Utils.isDarkModeEnabled()
                    ? android.R.style.Theme_Material_NoActionBar
                    : android.R.style.Theme_Material_Light_NoActionBar);

            dialog = new CustomDialog.Builder(context)
                    .setTitle(str("gms_core_dialog_old_microg_title"))
                    .setMessage(str("gms_core_dialog_old_microg_message"))
                    .setOkButton(str("gms_core_dialog_open_website_text"),
                            () -> GmsCoreSupportPatch.openGmsCoreDownload(this))
                    .build()
                    .getDialog();
            dialog.setCancelable(false);
            dialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "onCreate failure", ex);
        }
    }

    @Override
    protected void onDestroy() {
        if (dialog != null) {
            dialog.dismiss();
            dialog = null;
        }
        super.onDestroy();
    }
}
